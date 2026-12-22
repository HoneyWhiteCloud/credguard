use std::{
    collections::HashMap,
    process::Stdio,
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};

use anyhow::{bail, Context};
use credguard_common::AID_SHELL;
use log::{debug, warn};
use tokio::sync::mpsc;

use crate::config::Config;

const CMD_BIN: &str = "/system/bin/cmd";
const ALERT_ACTION: &str = "com.credguard.app.ACTION_ALERT";
const ALERT_RECEIVER_SUFFIX: &str = "/.receiver.AlertReceiver";
const BROADCAST_FLAGS: &str = "0x10000020";
const RESULT_OK_MARKER: &str = "result=-1";
const RESULT_MUTED_MARKER: &str = "result=2";
const NOTIFY_QUEUE_CAP: usize = 16;
const NOTIFY_RECHECK_DELAYS_MS: &[u64] = &[250, 350, 600, 800];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum BroadcastOutcome {
    Delivered,
    MutedByUser,
    Unavailable,
}

#[derive(Debug, Clone, Default)]
pub struct NotifyMeta {
    pub reason: Option<String>,
    pub pid: Option<u32>,
    pub old_uid: Option<u32>,
    pub new_uid: Option<u32>,
    pub comm: Option<String>,
    pub exe: Option<String>,
    pub extra_path: Option<String>,
    /// Stable JSONL record identifier (see `JsonlLogger::next_event_id`) used by the app to
    /// deep-link a notification tap to the exact event.
    pub event_id: Option<String>,
}

struct NotifyJob {
    event: String,
    severity: String,
    tag: String,
    title: String,
    body: String,
    ts_ms: u64,
    meta: NotifyMeta,
}

#[derive(Debug, Clone)]
pub struct NotifyFilter {
    pub enabled: bool,
    pub min_info: bool,
    pub cooldown: Duration,
    pub per_event_tag: bool,
    pub allowed_events: Vec<String>,
    last_sent: HashMap<String, Instant>,
}

impl NotifyFilter {
    pub fn from_config(config: &Config) -> Self {
        Self {
            enabled: config.notify_enabled,
            min_info: config.notify_min_severity == "info",
            cooldown: Duration::from_secs(config.notify_cooldown_secs),
            per_event_tag: config.notify_tag_mode != "single",
            allowed_events: config.notify_events.clone(),
            last_sent: HashMap::new(),
        }
    }

    pub fn should_send(&mut self, event: &str, severity: &str, now: Instant) -> bool {
        if !self.enabled {
            return false;
        }
        if !self.min_info && severity != "critical" {
            return false;
        }
        if !self.allowed_events.is_empty()
            && !self.allowed_events.iter().any(|allowed| allowed == event)
        {
            return false;
        }

        if !self.cooldown.is_zero() {
            if let Some(&prev) = self.last_sent.get(event) {
                if now.duration_since(prev) < self.cooldown {
                    return false;
                }
            }
        }

        self.last_sent.insert(event.to_string(), now);
        true
    }

    pub fn tag_for(&self, event: &str) -> String {
        if self.per_event_tag {
            format!("credguard_{event}")
        } else {
            "credguard_alert".to_string()
        }
    }
}

pub struct Notifier {
    filter: NotifyFilter,
    tx: mpsc::Sender<NotifyJob>,
}

impl Notifier {
    pub fn spawn(config: &Config) -> Self {
        let filter = NotifyFilter::from_config(config);
        let app_package = config.notify_app_package.trim().to_string();
        let fallback_shell = config.notify_fallback_shell;
        let (tx, mut rx) = mpsc::channel::<NotifyJob>(NOTIFY_QUEUE_CAP);

        tokio::spawn(async move {
            while let Some(job) = rx.recv().await {
                if !app_package.is_empty() {
                    let mut bcast_cmd = build_app_broadcast_cmd(
                        &app_package,
                        &job.event,
                        &job.severity,
                        &job.tag,
                        &job.title,
                        &job.body,
                        job.ts_ms,
                        &job.meta,
                    );
                    bcast_cmd
                        .stdin(Stdio::null())
                        .stdout(Stdio::piped())
                        .stderr(Stdio::piped());
                    let outcome = match tokio::process::Command::from(bcast_cmd).output().await {
                        Ok(out) => {
                            let stdout = String::from_utf8_lossy(&out.stdout);
                            let classified =
                                classify_broadcast_output(out.status.success(), &stdout);
                            if classified == BroadcastOutcome::Unavailable {
                                debug!(
                                    "App broadcast unavailable for {app_package} (status={}): {}",
                                    out.status,
                                    stdout.trim()
                                );
                            }
                            classified
                        }
                        Err(err) => {
                            warn!("Failed to execute {CMD_BIN} broadcast for {app_package}: {err}");
                            BroadcastOutcome::Unavailable
                        }
                    };

                    match outcome {
                        BroadcastOutcome::Delivered => {
                            debug!("Delivered alert via {app_package} tag={}", job.tag);
                            continue;
                        }
                        BroadcastOutcome::MutedByUser => {
                            debug!("Alert received by {app_package} but app notifications muted");
                            continue;
                        }
                        BroadcastOutcome::Unavailable => {
                            if !fallback_shell {
                                warn!(
                                    "Broadcast to {app_package} unconfirmed and shell fallback is disabled (tag={})",
                                    job.tag
                                );
                                continue;
                            }
                            let pkg_enabled = is_package_enabled_async(&app_package).await;
                            if pkg_enabled {
                                let pkg = app_package.clone();
                                let tag = job.tag.clone();
                                let title = job.title.clone();
                                let body = job.body.clone();
                                tokio::spawn(async move {
                                    let visible =
                                        wait_for_notification_visible_async(&pkg, &tag).await;
                                    if !should_fallback_to_shell(outcome, true, true, visible) {
                                        debug!(
                                            "App notification visible for {pkg} tag={tag}; skipping shell fallback"
                                        );
                                        return;
                                    }
                                    let total_ms: u64 = NOTIFY_RECHECK_DELAYS_MS.iter().sum();
                                    warn!(
                                        "App broadcast unconfirmed and no active notification found after {total_ms}ms; falling back to shell (tag={tag})"
                                    );
                                    post_shell_fallback_async(tag, title, body).await;
                                });
                                continue;
                            }
                        }
                    }
                } else if !fallback_shell {
                    continue;
                }

                post_shell_fallback_async(job.tag, job.title, job.body).await;
            }
        });

        Self { filter, tx }
    }

    pub fn notify(
        &mut self,
        event: &str,
        severity: &str,
        title: String,
        body: String,
        meta: NotifyMeta,
    ) {
        if !self.filter.should_send(event, severity, Instant::now()) {
            return;
        }
        let job = NotifyJob {
            event: event.to_string(),
            severity: severity.to_string(),
            tag: self.filter.tag_for(event),
            title,
            body,
            ts_ms: current_unix_ts_ms(),
            meta,
        };
        if let Err(err) = self.tx.try_send(job) {
            debug!("Dropping notification for {event}: {err}");
        }
    }
}

pub fn send_test_notification_sync(
    app_package: &str,
    fallback_shell: bool,
    title: &str,
    body: &str,
) -> anyhow::Result<String> {
    let app_package = app_package.trim();
    let ts_ms = current_unix_ts_ms();
    if !app_package.is_empty() {
        let out = build_app_broadcast_cmd(
            app_package,
            "test",
            "critical",
            "credguard_test",
            title,
            body,
            ts_ms,
            &NotifyMeta::default(),
        )
        .output()
        .with_context(|| format!("failed to execute {CMD_BIN} broadcast"))?;

        let stdout = String::from_utf8_lossy(&out.stdout).trim().to_string();
        let outcome = classify_broadcast_output(out.status.success(), &stdout);
        match outcome {
            BroadcastOutcome::Delivered => {
                return Ok(format!("Delivered via {app_package}"));
            }
            BroadcastOutcome::MutedByUser => {
                bail!("{app_package} received test broadcast, but notifications are disabled in system settings");
            }
            BroadcastOutcome::Unavailable => {
                debug!(
                    "Test broadcast to {app_package} unavailable (status={}): {}",
                    out.status, stdout
                );
                let pkg_enabled = is_package_enabled_sync(app_package);
                let visible = if pkg_enabled {
                    wait_for_notification_visible_sync(app_package, "credguard_test")
                } else {
                    false
                };
                if pkg_enabled && visible {
                    return Ok(format!(
                        "Delivered via {app_package} (verified in notification list)"
                    ));
                }
                if !should_fallback_to_shell(outcome, fallback_shell, pkg_enabled, visible) {
                    if pkg_enabled {
                        bail!("{app_package} is installed but notification did not appear, and shell fallback is disabled");
                    }
                    bail!("{app_package} is not installed and shell fallback is disabled");
                }
            }
        }
    } else if !fallback_shell {
        bail!("notify_app_package is empty and shell fallback is disabled");
    }

    let out = build_notify_cmd("credguard_test", title, body, true)
        .output()
        .with_context(|| format!("failed to execute {CMD_BIN}"))?;

    let stdout = String::from_utf8_lossy(&out.stdout).trim().to_string();
    let stderr = String::from_utf8_lossy(&out.stderr).trim().to_string();
    if !out.status.success() {
        bail!(
            "notification command exited with {}: {} {}",
            out.status,
            stdout,
            stderr
        );
    }
    if stdout.contains("couldn't find notification") {
        bail!("notification was dropped by Android NotificationService: {stdout}");
    }
    let detail = if stdout.is_empty() {
        "Notification posted"
    } else {
        stdout.as_str()
    };
    Ok(format!("Fallback via com.android.shell: {detail}"))
}

fn current_unix_ts_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn classify_broadcast_output(success: bool, stdout: &str) -> BroadcastOutcome {
    if !success {
        return BroadcastOutcome::Unavailable;
    }
    if stdout.contains(RESULT_OK_MARKER) {
        return BroadcastOutcome::Delivered;
    }
    if stdout.contains(RESULT_MUTED_MARKER) {
        return BroadcastOutcome::MutedByUser;
    }
    BroadcastOutcome::Unavailable
}

fn should_fallback_to_shell(
    outcome: BroadcastOutcome,
    fallback_enabled: bool,
    package_enabled: bool,
    notification_visible: bool,
) -> bool {
    matches!(outcome, BroadcastOutcome::Unavailable)
        && fallback_enabled
        && (!package_enabled || !notification_visible)
}

fn is_enabled_package_in_list(stdout: &str, pkg: &str) -> bool {
    let expected = format!("package:{pkg}");
    stdout.lines().any(|line| line.trim() == expected)
}

fn has_active_notification_in_list(stdout: &str, pkg: &str, tag: &str) -> bool {
    let pkg_tok = format!("|{pkg}|");
    let tag_tok = format!("|{tag}|");
    stdout
        .lines()
        .any(|line| line.contains(&pkg_tok) && line.contains(&tag_tok))
}

fn build_package_enabled_cmd(pkg: &str) -> std::process::Command {
    let mut cmd = std::process::Command::new(CMD_BIN);
    cmd.args(["package", "list", "packages", "-e", pkg]);
    cmd.stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::null());
    cmd
}

fn build_notification_list_cmd() -> std::process::Command {
    let mut cmd = std::process::Command::new(CMD_BIN);
    cmd.args(["notification", "list"]);
    cmd.stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::null());
    cmd
}

async fn is_package_enabled_async(pkg: &str) -> bool {
    match tokio::process::Command::from(build_package_enabled_cmd(pkg))
        .output()
        .await
    {
        Ok(out) if out.status.success() => {
            is_enabled_package_in_list(&String::from_utf8_lossy(&out.stdout), pkg)
        }
        _ => false,
    }
}

fn is_package_enabled_sync(pkg: &str) -> bool {
    match build_package_enabled_cmd(pkg).output() {
        Ok(out) if out.status.success() => {
            is_enabled_package_in_list(&String::from_utf8_lossy(&out.stdout), pkg)
        }
        _ => false,
    }
}

async fn post_shell_fallback_async(tag: String, title: String, body: String) {
    let mut std_cmd = build_notify_cmd(&tag, &title, &body, false);
    std_cmd
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::piped());
    let res = tokio::process::Command::from(std_cmd).output().await;

    match res {
        Ok(out) if out.status.success() => {
            debug!("Posted fallback notification tag={tag}");
        }
        Ok(out) => {
            let err = String::from_utf8_lossy(&out.stderr);
            warn!(
                "cmd notification post failed (status={}): {}",
                out.status,
                err.trim()
            );
        }
        Err(err) => {
            warn!("Failed to spawn {CMD_BIN} for notification: {err}");
        }
    }
}

async fn wait_for_notification_visible_async(pkg: &str, tag: &str) -> bool {
    for &ms in NOTIFY_RECHECK_DELAYS_MS {
        tokio::time::sleep(Duration::from_millis(ms)).await;
        if is_notification_visible_async(pkg, tag).await {
            return true;
        }
    }
    false
}

fn wait_for_notification_visible_sync(pkg: &str, tag: &str) -> bool {
    for &ms in NOTIFY_RECHECK_DELAYS_MS {
        std::thread::sleep(Duration::from_millis(ms));
        if is_notification_visible_sync(pkg, tag) {
            return true;
        }
    }
    false
}

async fn is_notification_visible_async(pkg: &str, tag: &str) -> bool {
    match tokio::process::Command::from(build_notification_list_cmd())
        .output()
        .await
    {
        Ok(out) if out.status.success() => {
            has_active_notification_in_list(&String::from_utf8_lossy(&out.stdout), pkg, tag)
        }
        _ => false,
    }
}

fn is_notification_visible_sync(pkg: &str, tag: &str) -> bool {
    match build_notification_list_cmd().output() {
        Ok(out) if out.status.success() => {
            has_active_notification_in_list(&String::from_utf8_lossy(&out.stdout), pkg, tag)
        }
        _ => false,
    }
}

#[allow(clippy::too_many_arguments)]
fn build_app_broadcast_cmd(
    app_package: &str,
    event: &str,
    severity: &str,
    tag: &str,
    title: &str,
    body: &str,
    ts_ms: u64,
    meta: &NotifyMeta,
) -> std::process::Command {
    let mut cmd = std::process::Command::new(CMD_BIN);
    let component = format!("{app_package}{ALERT_RECEIVER_SUFFIX}");
    let ts_str = ts_ms.to_string();
    cmd.args([
        "activity",
        "broadcast",
        "--user",
        "0",
        "-a",
        ALERT_ACTION,
        "-n",
        &component,
        "-f",
        BROADCAST_FLAGS,
        "--es",
        "event",
        event,
        "--es",
        "severity",
        severity,
        "--es",
        "tag",
        tag,
        "--es",
        "title",
        title,
        "--es",
        "body",
        body,
        "--el",
        "ts",
        &ts_str,
    ]);
    if let Some(ref reason) = meta.reason {
        cmd.args(["--es", "reason", reason]);
    }
    if let Some(pid) = meta.pid {
        cmd.args(["--es", "pid", &pid.to_string()]);
    }
    if let Some(old_uid) = meta.old_uid {
        cmd.args(["--es", "old_uid", &old_uid.to_string()]);
    }
    if let Some(new_uid) = meta.new_uid {
        cmd.args(["--es", "new_uid", &new_uid.to_string()]);
    }
    if let Some(ref comm) = meta.comm {
        cmd.args(["--es", "comm", comm]);
    }
    if let Some(ref exe) = meta.exe {
        cmd.args(["--es", "exe", exe]);
    }
    if let Some(ref event_id) = meta.event_id {
        cmd.args(["--es", "event_id", event_id]);
    }
    if let Some(ref extra_path) = meta.extra_path {
        cmd.args(["--es", "extra_path", extra_path]);
    }
    cmd
}

fn build_notify_cmd(tag: &str, title: &str, body: &str, verbose: bool) -> std::process::Command {
    let mut cmd = std::process::Command::new(CMD_BIN);
    cmd.args(["notification", "post"]);
    if verbose {
        cmd.arg("-v");
    }
    cmd.args(["-S", "bigtext", "-t", title, tag, body]);

    #[cfg(unix)]
    {
        use std::os::unix::process::CommandExt;
        // Android's NotificationManagerService silently drops `cmd notification post` when called
        // as UID 0 (`pkg=root`); dropping to `AID_SHELL` (2000) posts as `com.android.shell`.
        // SAFETY: `geteuid()` is a trivial thread-safe syscall wrapper.
        if unsafe { libc::geteuid() } == 0 {
            cmd.uid(AID_SHELL).gid(AID_SHELL);
        }
    }

    cmd
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn filter_respects_severity_cooldown_and_allowlist() {
        let mut cfg = Config {
            notify_cooldown_secs: 5,
            notify_events: vec!["module_load".to_string(), "ktls_attach".to_string()],
            ..Default::default()
        };

        let mut filter = NotifyFilter::from_config(&cfg);
        let t0 = Instant::now();

        assert!(!filter.should_send("module_load", "info", t0));
        assert!(!filter.should_send("ptrace", "critical", t0));
        assert!(filter.should_send("module_load", "critical", t0));
        assert!(!filter.should_send("module_load", "critical", t0 + Duration::from_secs(2)));
        assert!(filter.should_send("module_load", "critical", t0 + Duration::from_secs(6)));
        assert_eq!(filter.tag_for("module_load"), "credguard_module_load");

        cfg.notify_tag_mode = "single".to_string();
        let single = NotifyFilter::from_config(&cfg);
        assert_eq!(single.tag_for("module_load"), "credguard_alert");
    }

    #[test]
    fn classifies_app_broadcast_outcomes() {
        assert_eq!(
            classify_broadcast_output(
                true,
                "Broadcasting: Intent {...}\nBroadcast completed: result=-1"
            ),
            BroadcastOutcome::Delivered
        );
        assert_eq!(
            classify_broadcast_output(true, "Broadcast completed: result=2"),
            BroadcastOutcome::MutedByUser
        );
        assert_eq!(
            classify_broadcast_output(true, "Broadcast completed: result=0"),
            BroadcastOutcome::Unavailable
        );
        assert_eq!(
            classify_broadcast_output(false, "Broadcast completed: result=-1"),
            BroadcastOutcome::Unavailable
        );
    }

    #[test]
    fn fallback_handles_package_visibility_and_recheck() {
        assert!(!should_fallback_to_shell(
            BroadcastOutcome::Delivered,
            true,
            false,
            false
        ));
        assert!(!should_fallback_to_shell(
            BroadcastOutcome::MutedByUser,
            true,
            false,
            false
        ));
        assert!(!should_fallback_to_shell(
            BroadcastOutcome::Unavailable,
            false,
            false,
            false
        ));
        assert!(!should_fallback_to_shell(
            BroadcastOutcome::Unavailable,
            false,
            true,
            false
        ));
        assert!(!should_fallback_to_shell(
            BroadcastOutcome::Unavailable,
            true,
            true,
            true
        ));
        assert!(should_fallback_to_shell(
            BroadcastOutcome::Unavailable,
            true,
            true,
            false
        ));
        assert!(should_fallback_to_shell(
            BroadcastOutcome::Unavailable,
            true,
            false,
            false
        ));

        assert!(is_enabled_package_in_list(
            "package:com.credguard.app\n",
            "com.credguard.app"
        ));
        assert!(!is_enabled_package_in_list(
            "package:com.credguard.app.helper\n",
            "com.credguard.app"
        ));
        assert!(!is_enabled_package_in_list("", "com.credguard.app"));

        let active_list = "0|com.credguard.app|2020|credguard_test|10476\n0|com.android.shell|2020|credguard_ktls_attach|2000\n";
        assert!(has_active_notification_in_list(
            active_list,
            "com.credguard.app",
            "credguard_test"
        ));
        assert!(!has_active_notification_in_list(
            active_list,
            "com.credguard.app",
            "credguard_ktls_attach"
        ));
    }
}
