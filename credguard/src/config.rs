use std::{
    collections::HashMap,
    fs::{self, OpenOptions},
    io::Write,
    path::Path,
};

use anyhow::Context;
use credguard_common::EventKind;
use log::warn;
use serde::{Deserialize, Serialize};

use crate::procfs::ProcSnapshot;

const HARD_EXCLUDED_SELINUX_TOKENS: &[&str] = &[
    "_app:",
    "isolated_app",
    "ephemeral_app",
    "u:r:shell:",
    "u:r:su:",
    "u:r:magisk:",
    "u:r:ksu:",
];

const ALLOWED_KTHREADD_UMH_EXES: &[&str] = &[
    "/sbin/modprobe",
    "/system/bin/modprobe",
    "/vendor/bin/modprobe",
    "/sbin/hotplug",
    "/system/bin/reboot",
    "/system/bin/poweroff",
];

/// Multi-dimensional suppression rule requiring simultaneous binding across event kind,
/// read-only executable path, SELinux domain, and parent lineage (never `comm`-only).
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct SuppressionRule {
    pub name: String,
    pub events: Vec<String>,
    pub exe_prefixes: Vec<String>,
    pub selinux_prefixes: Vec<String>,
    pub selinux_exclude: Vec<String>,
    pub allowed_ppids: Vec<u32>,
    pub parent_exe_prefixes: Vec<String>,
    pub drop_silently: bool,
}

impl SuppressionRule {
    /// Default hardened policy for init-spawned read-only system/vendor daemons performing
    /// verified `uid_restoration` transitions.
    pub fn default_rules() -> Vec<Self> {
        vec![Self {
            name: "protected_daemon_uid_restoration".to_string(),
            events: vec!["uid_restoration".to_string()],
            exe_prefixes: vec![
                "/system/bin/".to_string(),
                "/vendor/bin/".to_string(),
                "/odm/bin/".to_string(),
                "/system_ext/bin/".to_string(),
                "/apex/".to_string(),
            ],
            selinux_prefixes: vec!["u:r:".to_string()],
            selinux_exclude: HARD_EXCLUDED_SELINUX_TOKENS
                .iter()
                .map(|s| (*s).to_string())
                .collect(),
            allowed_ppids: vec![1],
            parent_exe_prefixes: vec!["/system/bin/init".to_string()],
            drop_silently: false,
        }]
    }

    /// Ensures every rule binds all 4 dimensions (`events`, `exe_prefixes`, `selinux_prefixes`,
    /// and parent lineage) so single-attribute spoofing is impossible.
    pub fn is_valid(&self) -> bool {
        !self.events.is_empty()
            && !self.exe_prefixes.is_empty()
            && !self.selinux_prefixes.is_empty()
            && (!self.allowed_ppids.is_empty() || !self.parent_exe_prefixes.is_empty())
    }

    /// Evaluates the multi-dimensional rule strictly against kernel-backed `/proc` anchors.
    /// Deliberately ignores spoofable `comm` and `cmdline`.
    pub fn matches(&self, kind: EventKind, snapshot: &ProcSnapshot) -> bool {
        if !self.is_valid() {
            return false;
        }
        if !self.events.iter().any(|e| e == kind.as_str()) {
            return false;
        }

        let Some(exe) = snapshot.exe.as_deref() else {
            return false;
        };
        if exe.ends_with(" (deleted)") || !self.exe_prefixes.iter().any(|p| exe.starts_with(p)) {
            return false;
        }

        let Some(ctx) = snapshot.selinux.as_deref() else {
            return false;
        };
        if HARD_EXCLUDED_SELINUX_TOKENS
            .iter()
            .any(|tok| ctx.contains(tok))
            || self.selinux_exclude.iter().any(|tok| ctx.contains(tok))
        {
            return false;
        }
        if !self.selinux_prefixes.iter().any(|p| ctx.starts_with(p)) {
            return false;
        }

        let ppid_ok = snapshot
            .ppid
            .is_some_and(|p| self.allowed_ppids.contains(&p));
        let pexe_ok = snapshot.parent_exe.as_deref().is_some_and(|pe| {
            !pe.ends_with(" (deleted)")
                && self
                    .parent_exe_prefixes
                    .iter()
                    .any(|prefix| pe.starts_with(prefix))
        });

        ppid_ok || pexe_ok
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct Config {
    /// Also track `AID_SHELL` (`uid == 2000`) for syscall probes and UID escalation.
    pub watch_shell_uid: bool,
    /// Emit regular UID escalation events. Probe attachment and independent domains stay intact.
    pub watch_uid_escalation: bool,
    pub suppression_enabled: bool,
    /// Also track `AID_SYSTEM` (`uid == 1000`) for syscall probes and UID escalation.
    pub watch_system_uid: bool,
    /// Include Android isolated app sandboxes (`90000..=99999`) within the monitored UID range.
    pub watch_isolated_uid: bool,
    /// Minimum app-id (`uid % 100000`) monitored by eBPF probes (`1..=99999`).
    pub uid_min: u32,
    /// Maximum app-id (`uid % 100000`) monitored by eBPF probes (`1..=99999`).
    pub uid_max: u32,
    /// Maximum target app-id treated as a privilege escalation destination (`0..=99999`).
    pub target_uid_max: u32,
    /// Attach `raw_syscalls:sys_exit` to detect DKOM UID tampering that bypasses `commit_creds()`.
    pub watch_raw_sys_exit: bool,
    /// Attach kernel module loading probes (`init_module` / `finit_module` / `module_load`).
    pub watch_module_load: bool,
    /// Attach real-time SELinux enforce write probes (`sel_write_enforce` / `setenforce`).
    pub watch_selinux_write: bool,
    /// Attach kTLS initialization probes (`tls_init` / `tcp_set_ulp`).
    pub watch_ktls: bool,
    /// Inspect `uid == 0` `sched_process_exec` for anomalous parents, paths, or SELinux domains.
    pub watch_privileged_exec: bool,
    /// Log every `uid == 0` exec (noisy; disabled by default so only suspicious execs are logged).
    pub log_all_privileged_exec: bool,
    /// Detect non-UID capability escalation (`CapEscalation`) and seccomp filter disarming (`SeccompBypass`).
    pub watch_cap_and_seccomp: bool,
    /// Watch `/data/adb` persistence scripts, module configs, and Root allowlists via `inotify`.
    pub watch_adb_persistence: bool,
    /// High-risk syscall names to monitor via `kprobe/__arm64_sys_<name>`.
    pub watched_syscalls: Vec<String>,
    /// Per-(event, uid, comm) or per-(event, pid) rate limit window in seconds for non-bypassed events.
    pub rate_limit_secs: u64,
    /// Group rate-limit buckets by `(event, uid, comm)` instead of `(event, pid)`.
    pub rate_limit_by_uid_comm: bool,
    /// Suppress routine Android ART/Zygote `userfaultfd` + `memfd_create` startup calls.
    pub suppress_art_startup_noise: bool,
    /// Rotate JSONL log file once its size exceeds this threshold in bytes.
    pub max_log_bytes: u64,
    /// Poll interval in seconds for `/sys/fs/selinux/enforce` fallback monitoring (`0` disables).
    pub selinux_poll_secs: u64,
    /// Poll interval in seconds for read-only binary SHA-256 integrity checks (`0` disables).
    pub integrity_poll_secs: u64,
    /// Critical read-only binaries/libraries baselined at startup for tamper detection.
    pub integrity_files: Vec<String>,
    /// System daemon parent `comm` names that should never spawn an interactive `sh`.
    pub watched_parent_daemons: Vec<String>,
    /// Untrusted execution path prefixes flagged when executed with `uid == 0`.
    pub suspicious_exec_prefixes: Vec<String>,
    /// Post Android system notifications via `/system/bin/cmd notification post`.
    pub notify_enabled: bool,
    /// Preferred Android control app package to wake for native notifications (empty disables).
    pub notify_app_package: String,
    /// Fallback to `com.android.shell` only when the target app is unavailable or package is empty.
    pub notify_fallback_shell: bool,
    /// Minimum severity to notify: `"critical"` or `"info"`.
    pub notify_min_severity: String,
    /// Cooldown window in seconds per event kind before posting another notification.
    pub notify_cooldown_secs: u64,
    /// Notification tag grouping: `"per_event"` or `"single"`.
    pub notify_tag_mode: String,
    /// Optional explicit event list for notifications (empty = notify on all matching severity).
    pub notify_events: Vec<String>,
    /// Automatically allow CredGuard itself and known/dynamic Root managers (`packages.list`, APK v2 cert, Magisk requester).
    pub auto_allow_self_and_managers: bool,
    /// Automatically allow apps already granted Root in KernelSU/BakaSU `.allowlist`, Magisk `magisk.db`, or APatch `package_config`.
    pub auto_allow_root_granted_apps: bool,
    /// Enhanced Mode: enables global `raw_syscalls:sys_exit` DKOM sweep, active SELinux polling, and full-event SELinux context capture (higher overhead & detection surface).
    pub enhanced_mode: bool,
    /// Emit kernel-deduplicated `uid_restoration` info events to userspace for audit & multi-dimensional suppression.
    pub emit_uid_restoration: bool,
    /// Multi-dimensional suppression rules (`events` + read-only `exe` + `selinux` + parent lineage).
    pub suppression_rules: Vec<SuppressionRule>,
    /// Notification fallback language: `"auto"`, `"zh-CN"`, `"zh-TW"`, or `"en"`.
    pub language: String,
    /// App/Shell UIDs allowed to trigger root/system escalation (recorded with `suppressed = true`).
    pub allowed_escalation_uids: Vec<u32>,
    /// Exact executable paths allowed to perform UID escalation (e.g. `su`, `ksud`, `magisk`).
    pub allowed_escalation_exes: Vec<String>,
    /// Task `comm` names allowed to escalate.
    /// Note: `comm` can be spoofed via `prctl(PR_SET_NAME)`; prefer `allowed_escalation_uids` or `allowed_escalation_exes`.
    pub allowed_escalation_comms: Vec<String>,
    /// Per-syscall `comm` allowlist (e.g. `ptrace = ["crashpad_handle"]`, `ktls = [...]`, `"*"`).
    pub allowed_syscall_comms: HashMap<String, Vec<String>>,
}

impl Default for Config {
    fn default() -> Self {
        Self {
            watch_shell_uid: true,
            watch_uid_escalation: true,
            suppression_enabled: true,
            watch_system_uid: false,
            watch_isolated_uid: true,
            uid_min: 10_000,
            uid_max: 99_999,
            target_uid_max: 9_999,
            watch_raw_sys_exit: false,
            watch_module_load: true,
            watch_selinux_write: true,
            watch_ktls: true,
            watch_privileged_exec: true,
            log_all_privileged_exec: false,
            watch_cap_and_seccomp: true,
            watch_adb_persistence: true,
            watched_syscalls: vec![
                "io_uring_setup".to_string(),
                "userfaultfd".to_string(),
                "bpf".to_string(),
                "ptrace".to_string(),
                "memfd_create".to_string(),
                "perf_event_open".to_string(),
                "unshare".to_string(),
                "splice".to_string(),
            ],
            rate_limit_secs: 10,
            rate_limit_by_uid_comm: true,
            suppress_art_startup_noise: true,
            max_log_bytes: 5 * 1024 * 1024,
            selinux_poll_secs: 0,
            integrity_poll_secs: 15,
            integrity_files: vec![
                "/system/bin/iptables".to_string(),
                "/system/bin/iptables-restore".to_string(),
                "/system/bin/sh".to_string(),
                "/apex/com.android.runtime/bin/crash_dump64".to_string(),
                "/system/lib64/libc++.so".to_string(),
            ],
            watched_parent_daemons: vec![
                "netd".to_string(),
                "iptables".to_string(),
                "iptables-restore".to_string(),
                "ip6tables-restore".to_string(),
                "crash_dump64".to_string(),
                "system_server".to_string(),
                "servicemanager".to_string(),
                "zygote64".to_string(),
            ],
            suspicious_exec_prefixes: vec![
                "/data/local/tmp/".to_string(),
                "/dev/".to_string(),
                "/sdcard/".to_string(),
                "/storage/".to_string(),
                "memfd:".to_string(),
            ],
            notify_enabled: true,
            notify_app_package: "com.credguard.app".to_string(),
            notify_fallback_shell: true,
            notify_min_severity: "critical".to_string(),
            notify_cooldown_secs: 3,
            notify_tag_mode: "per_event".to_string(),
            notify_events: Vec::new(),
            auto_allow_self_and_managers: true,
            auto_allow_root_granted_apps: true,
            enhanced_mode: false,
            emit_uid_restoration: true,
            suppression_rules: SuppressionRule::default_rules(),
            language: "auto".to_string(),
            allowed_escalation_uids: Vec::new(),
            allowed_escalation_exes: vec![
                "/system/bin/su".to_string(),
                "/debug_ramdisk/su".to_string(),
                "/data/adb/ksud".to_string(),
                "/data/adb/ksu/bin/ksud".to_string(),
                "/data/adb/magisk/magisk".to_string(),
                "/data/adb/magisk/magisk64".to_string(),
                "/data/adb/magisk/magisk32".to_string(),
                "/data/adb/ap/bin/apd".to_string(),
            ],
            allowed_escalation_comms: Vec::new(),
            allowed_syscall_comms: HashMap::new(),
        }
    }
}

impl Config {
    pub fn load(path: &Path) -> anyhow::Result<Self> {
        Self::parse(&fs::read_to_string(path)?)
    }

    /// Editing and backup import must not silently discard newer options on save.
    pub fn load_editable(path: &Path) -> anyhow::Result<Self> {
        let table: toml::Table = toml::from_str(&fs::read_to_string(path)?)?;
        let known = serde_json::to_value(Self::default())?;
        if table.keys().any(|key| known.get(key).is_none()) {
            anyhow::bail!("Unsupported configuration field");
        }
        Self::from_table(table)
    }

    pub(crate) fn parse(raw: &str) -> anyhow::Result<Self> {
        Self::from_table(toml::from_str(raw)?)
    }

    fn from_table(mut table: toml::Table) -> anyhow::Result<Self> {
        if table.is_empty() {
            anyhow::bail!("Empty configuration");
        }
        // Older shipped templates accidentally nested global options under the first rule.
        let mut recovered = Vec::new();
        if let Some(rule) = table
            .get_mut("suppression_rules")
            .and_then(|r| r.as_array_mut())
            .filter(|rules| rules.len() == 1)
            .and_then(|rules| rules[0].as_table_mut())
            .filter(|r| {
                r.get("name").and_then(|n| n.as_str()) == Some("protected_daemon_uid_restoration")
                    && r.contains_key("watch_module_load")
            })
        {
            for key in serde_json::to_value(Self::default())?
                .as_object()
                .unwrap()
                .keys()
            {
                if let Some(v) = rule.remove(key) {
                    recovered.push((key.clone(), v));
                }
            }
        }
        for (key, v) in recovered {
            table.entry(key).or_insert(v);
        }
        let mut cfg: Self = table.try_into()?;
        cfg.validate();
        Ok(cfg)
    }

    pub fn load_or_default(path: &Path) -> Self {
        Self::load(path).unwrap_or_else(|err| {
            warn!("Failed to load {}: {err}, using defaults", path.display());
            Self::default()
        })
    }

    /// Mirrors configure_bpf_flags and attach_probes. Compare against the live daemon,
    /// since someone may also have edited the file outside the control app.
    pub fn kernel_key(&self) -> String {
        use sha2::{Digest, Sha256};
        let mut syscalls = self.watched_syscalls.clone();
        syscalls.sort_unstable();
        syscalls.dedup();
        let flags = (
            self.uid_min,
            self.uid_max,
            self.target_uid_max,
            self.watch_shell_uid,
            self.watch_system_uid,
            self.watch_isolated_uid,
            self.emit_uid_restoration,
            self.watch_cap_and_seccomp,
            self.effective_watch_raw_sys_exit(),
            self.watch_module_load,
            self.watch_selinux_write,
            self.watch_ktls,
        );
        format!("{:x}", Sha256::digest(format!("{flags:?}{syscalls:?}")))
    }

    /// Normalizes UID range bounds and string enums into safe ranges.
    pub fn validate(&mut self) {
        self.uid_min = self.uid_min.clamp(1, 99_999);
        self.uid_max = self.uid_max.clamp(1, 99_999);
        if self.uid_min > self.uid_max {
            std::mem::swap(&mut self.uid_min, &mut self.uid_max);
        }
        self.target_uid_max = self.target_uid_max.min(99_999);
        let trimmed_pkg = self.notify_app_package.trim();
        if !trimmed_pkg.is_empty()
            && !trimmed_pkg
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'_')
        {
            self.notify_app_package = "com.credguard.app".to_string();
        } else {
            self.notify_app_package = trimmed_pkg.to_string();
        }
        self.notify_min_severity = if self.notify_min_severity == "info" {
            "info".to_string()
        } else {
            "critical".to_string()
        };
        self.notify_tag_mode = if self.notify_tag_mode == "single" {
            "single".to_string()
        } else {
            "per_event".to_string()
        };
        self.language = match self.language.trim() {
            "zh-CN" | "zh_CN" | "zh-Hans" => "zh-CN".to_string(),
            "zh-TW" | "zh_TW" | "zh-HK" | "zh_HK" | "zh-Hant" => "zh-TW".to_string(),
            "en" | "en-US" | "en_US" => "en".to_string(),
            _ => "auto".to_string(),
        };
        for rule in &mut self.suppression_rules {
            if rule.name.trim().is_empty() {
                rule.name = "custom_suppression_rule".to_string();
            }
        }
    }

    /// Returns whether `raw_syscalls:sys_exit` should be attached at runtime.
    pub fn effective_watch_raw_sys_exit(&self) -> bool {
        self.watch_raw_sys_exit || self.enhanced_mode
    }

    /// Computes effective SELinux polling interval in seconds.
    pub fn effective_selinux_poll_secs(&self, selinux_kprobe_attached: bool) -> u64 {
        if self.selinux_poll_secs > 0 {
            return self.selinux_poll_secs;
        }
        if self.enhanced_mode {
            return 5;
        }
        if self.watch_selinux_write && !selinux_kprobe_attached {
            return 10;
        }
        0
    }

    /// Atomically writes validated TOML configuration to `path` with `0600` permissions.
    pub fn write_toml_atomic(&self, path: &Path) -> anyhow::Result<()> {
        if let Some(parent) = path.parent() {
            if !parent.as_os_str().is_empty() {
                fs::create_dir_all(parent)
                    .with_context(|| format!("failed to create dir {}", parent.display()))?;
            }
        }
        let encoded = toml::to_string_pretty(self).context("failed to serialize config to TOML")?;
        let tmp_path = path.with_extension(format!("toml.{}.tmp", std::process::id()));
        let mut opts = OpenOptions::new();
        opts.create_new(true).write(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            opts.mode(0o600);
        }
        let mut file = opts
            .open(&tmp_path)
            .with_context(|| format!("failed to open {}", tmp_path.display()))?;
        let result = (|| {
            file.write_all(encoded.as_bytes())
                .with_context(|| format!("failed to write {}", tmp_path.display()))?;
            file.sync_all()
                .with_context(|| format!("failed to sync {}", tmp_path.display()))?;
            fs::rename(&tmp_path, path).with_context(|| {
                format!(
                    "failed to replace {} with {}",
                    path.display(),
                    tmp_path.display()
                )
            })
        })();
        if result.is_err() {
            let _ = fs::remove_file(&tmp_path);
        }
        result
    }

    /// Returns `true` for noisy routine ART GC/Zygote/USAP startup syscalls.
    pub fn is_art_startup_noise(&self, kind: EventKind, snapshot: &ProcSnapshot) -> bool {
        if !self.suppress_art_startup_noise {
            return false;
        }
        if !matches!(
            kind,
            EventKind::SyscallUserfaultfd | EventKind::SyscallMemfdCreate
        ) {
            return false;
        }
        if snapshot.exe.as_deref() != Some("/system/bin/app_process64") {
            return false;
        }
        snapshot.cmdline.as_deref().is_some_and(|cmd| {
            cmd == "zygote64"
                || cmd == "zygote"
                || cmd == "usap64"
                || cmd == "usap32"
                || cmd == "<pre-initialized>"
                || cmd.ends_with("_zygote")
                || cmd.starts_with("app_process ")
        })
    }

    /// Evaluates configured multi-dimensional suppression rules and returns the first matching rule.
    pub fn match_suppression_rule(
        &self,
        kind: EventKind,
        snapshot: &ProcSnapshot,
    ) -> Option<&SuppressionRule> {
        if !self.suppression_enabled {
            return None;
        }
        self.suppression_rules
            .iter()
            .find(|rule| rule.matches(kind, snapshot))
    }

    /// Returns `true` if the event matches a configured allowlist entry.
    pub fn is_allowed(&self, kind: EventKind, old_uid: u32, comm: &str, exe: Option<&str>) -> bool {
        match kind {
            EventKind::UidEscalation
            | EventKind::CommitCreds
            | EventKind::CapEscalation
            | EventKind::SeccompBypass => {
                let app_id = old_uid % credguard_common::AID_USER_OFFSET;
                if self.allowed_escalation_uids.iter().any(|&u| {
                    u == old_uid || (u < credguard_common::AID_USER_OFFSET && u == app_id)
                }) {
                    return true;
                }
                if let Some(exe_path) = exe {
                    if self.allowed_escalation_exes.iter().any(|p| p == exe_path) {
                        return true;
                    }
                }
                self.allowed_escalation_comms.iter().any(|c| c == comm)
            }
            EventKind::ModuleLoad | EventKind::SelinuxWriteEnforce | EventKind::PrivilegedExec => {
                false
            }
            EventKind::KtlsAttach => {
                matches_comm_list(self.allowed_syscall_comms.get("ktls"), comm)
                    || matches_comm_list(self.allowed_syscall_comms.get("*"), comm)
            }
            _ => {
                if let Some(syscall) = kind.syscall_name() {
                    if matches_comm_list(self.allowed_syscall_comms.get(syscall), comm) {
                        return true;
                    }
                    if matches_comm_list(self.allowed_syscall_comms.get("*"), comm) {
                        return true;
                    }
                }
                false
            }
        }
    }

    /// Checks whether a `uid == 0` execution exhibits post-exploitation indicators.
    pub fn suspicious_exec_reason(&self, snapshot: &ProcSnapshot) -> Option<&'static str> {
        if snapshot.ppid == Some(2) || snapshot.parent_comm.as_deref() == Some("kthreadd") {
            let allowed_umh = snapshot.exe.as_deref().is_some_and(|exe| {
                !exe.ends_with(" (deleted)") && ALLOWED_KTHREADD_UMH_EXES.contains(&exe)
            });
            if !allowed_umh {
                return Some("kthreadd_usermodehelper_exec");
            }
        }

        if let Some(exe) = snapshot.exe.as_deref() {
            if self
                .suspicious_exec_prefixes
                .iter()
                .any(|prefix| exe.starts_with(prefix))
            {
                return Some("exec_from_untrusted_path");
            }

            if is_shell_binary(exe) && self.is_watched_daemon_parent(snapshot) {
                return Some("daemon_spawned_shell");
            }
        }

        if let Some(ctx) = snapshot.selinux.as_deref() {
            if ctx.starts_with("u:r:su:") || ctx.starts_with("u:r:magisk:") {
                return Some("unexpected_su_domain");
            }
        }

        None
    }

    fn is_watched_daemon_parent(&self, snapshot: &ProcSnapshot) -> bool {
        if let Some(pcomm) = snapshot.parent_comm.as_deref() {
            if self.watched_parent_daemons.iter().any(|d| d == pcomm) {
                return true;
            }
        }
        if let Some(pctx) = snapshot.parent_selinux.as_deref() {
            if [
                "u:r:netd:",
                "u:r:crash_dump:",
                "u:r:system_server:",
                "u:r:servicemanager:",
                "u:r:zygote:",
            ]
            .iter()
            .any(|prefix| pctx.starts_with(prefix))
            {
                return true;
            }
        }
        false
    }
}

fn is_shell_binary(exe: &str) -> bool {
    exe == "/system/bin/sh"
        || exe.ends_with("/sh")
        || exe.ends_with("/bash")
        || exe.ends_with("/ash")
}

fn matches_comm_list(list: Option<&Vec<String>>, comm: &str) -> bool {
    list.is_some_and(|entries| entries.iter().any(|entry| entry == comm))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reload_boundary() {
        let a = Config::default();
        let mut b = a.clone();
        b.watch_adb_persistence = !b.watch_adb_persistence;
        b.notify_enabled = !b.notify_enabled;
        b.watch_privileged_exec = !b.watch_privileged_exec;
        b.integrity_poll_secs += 1;
        b.allowed_escalation_uids.push(12345);
        b.watched_syscalls.reverse();
        assert_eq!(a.kernel_key(), b.kernel_key());
        b.uid_min += 1;
        assert_ne!(a.kernel_key(), b.kernel_key());
        b = a.clone();
        b.emit_uid_restoration = !b.emit_uid_restoration;
        assert_ne!(a.kernel_key(), b.kernel_key());
        b = a.clone();
        b.enhanced_mode = true;
        assert_ne!(a.kernel_key(), b.kernel_key());
        let mut c = b.clone();
        c.watch_raw_sys_exit = true;
        assert_eq!(b.kernel_key(), c.kernel_key());
    }

    #[test]
    fn module_template_and_legacy_rules() {
        let raw = include_str!("../../module/config.toml");
        let table: toml::Table = toml::from_str(raw).unwrap();
        let defaults = serde_json::to_value(Config::default()).unwrap();
        for key in defaults.as_object().unwrap().keys() {
            assert!(table.contains_key(key), "Missing global option {key}");
        }
        let cfg =
            Config::parse(&raw.replace("watch_module_load = true", "watch_module_load = false"))
                .unwrap();
        assert!(!cfg.watch_module_load);
        assert!(cfg.suppression_rules[0].is_valid());
        let old = "[[suppression_rules]]\nname='protected_daemon_uid_restoration'\n\
                   watch_module_load=false\nrate_limit_secs=77";
        assert_eq!(Config::parse(old).unwrap().rate_limit_secs, 77);
        let existing = Config::parse(&format!("rate_limit_secs=25\n{old}")).unwrap();
        assert_eq!(existing.rate_limit_secs, 25);
        assert!(!existing.watch_module_load);
        assert!(Config::parse("uid_min=oops").is_err());
    }

    #[test]
    fn editable_config_roundtrips_and_rejects_unreadable_policies() {
        let dir = std::env::temp_dir().join(format!("credguard-config-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let path = dir.join("config.toml");
        assert!(Config::load_editable(&path).is_err());
        let mut cfg = Config::parse(include_str!("../../module/config.toml")).unwrap();
        cfg.watch_uid_escalation = false;
        cfg.suppression_enabled = false;
        cfg.notify_app_package.clear();
        cfg.write_toml_atomic(&path).unwrap();
        let loaded = Config::load_editable(&path).unwrap();
        assert_eq!(
            serde_json::to_value(&cfg).unwrap(),
            serde_json::to_value(&loaded).unwrap()
        );
        assert_eq!(cfg.kernel_key(), Config::load(&path).unwrap().kernel_key());
        for invalid in ["", "# truncated", "uid_min=oops", "unknown=1"] {
            fs::write(&path, invalid).unwrap();
            assert!(Config::load_editable(&path).is_err());
            assert_eq!(fs::read_to_string(&path).unwrap(), invalid);
        }
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn critical_events_ignore_syscall_allowlists() {
        let mut cfg = Config::default();
        cfg.allowed_syscall_comms
            .insert("*".to_string(), vec!["evil_app".to_string()]);
        cfg.allowed_syscall_comms
            .insert("ptrace".to_string(), vec!["crashpad_handle".to_string()]);

        assert!(!cfg.is_allowed(EventKind::UidEscalation, 10_123, "evil_app", None));
        assert!(!cfg.is_allowed(EventKind::CommitCreds, 10_123, "crashpad_handle", None));
        assert!(!cfg.is_allowed(EventKind::CapEscalation, 10_123, "evil_app", None));
        assert!(!cfg.is_allowed(EventKind::SeccompBypass, 10_123, "evil_app", None));
        assert!(!cfg.is_allowed(EventKind::ModuleLoad, 0, "evil_app", Some("/system/bin/su")));
        assert!(!cfg.is_allowed(EventKind::SelinuxWriteEnforce, 0, "evil_app", None));
        assert!(cfg.is_allowed(EventKind::SyscallPtrace, 10_123, "crashpad_handle", None));
        assert!(cfg.is_allowed(EventKind::SyscallBpf, 10_123, "evil_app", None));
    }

    #[test]
    fn escalation_allowlist_matches_uid_exe_and_comm() {
        let mut cfg = Config::default();
        cfg.allowed_escalation_uids.push(10_555);
        cfg.allowed_escalation_comms
            .push("trusted_helper".to_string());

        assert!(cfg.is_allowed(EventKind::UidEscalation, 10_555, "sh", None));
        assert!(cfg.is_allowed(EventKind::CommitCreds, 10_200, "su", Some("/data/adb/ksud")));
        assert!(cfg.is_allowed(EventKind::UidEscalation, 10_200, "trusted_helper", None));
        assert!(!cfg.is_allowed(
            EventKind::UidEscalation,
            10_200,
            "sh",
            Some("/data/local/tmp/exploit")
        ));
    }

    #[test]
    fn suspicious_privileged_exec_rules() {
        let cfg = Config::default();

        let from_tmp = ProcSnapshot {
            exe: Some("/data/local/tmp/dwroot/ksud".to_string()),
            ..Default::default()
        };
        assert_eq!(
            cfg.suspicious_exec_reason(&from_tmp),
            Some("exec_from_untrusted_path")
        );

        let netd_shell = ProcSnapshot {
            exe: Some("/system/bin/sh".to_string()),
            parent_comm: Some("iptables-restore".to_string()),
            parent_selinux: Some("u:r:netd:s0".to_string()),
            ..Default::default()
        };
        assert_eq!(
            cfg.suspicious_exec_reason(&netd_shell),
            Some("daemon_spawned_shell")
        );

        let su_domain = ProcSnapshot {
            exe: Some("/system/bin/sh".to_string()),
            selinux: Some("u:r:su:s0".to_string()),
            ..Default::default()
        };
        assert_eq!(
            cfg.suspicious_exec_reason(&su_domain),
            Some("unexpected_su_domain")
        );
    }

    #[test]
    fn kthreadd_usermodehelper_exec_flags_non_allowlisted_children() {
        let cfg = Config::default();

        let malicious_umh = ProcSnapshot {
            ppid: Some(2),
            exe: Some("/data/local/tmp/pwn".to_string()),
            ..Default::default()
        };
        assert_eq!(
            cfg.suspicious_exec_reason(&malicious_umh),
            Some("kthreadd_usermodehelper_exec")
        );

        let kthreadd_sh = ProcSnapshot {
            parent_comm: Some("kthreadd".to_string()),
            exe: Some("/system/bin/sh".to_string()),
            ..Default::default()
        };
        assert_eq!(
            cfg.suspicious_exec_reason(&kthreadd_sh),
            Some("kthreadd_usermodehelper_exec")
        );

        let deleted_modprobe = ProcSnapshot {
            ppid: Some(2),
            exe: Some("/system/bin/modprobe (deleted)".to_string()),
            ..Default::default()
        };
        assert_eq!(
            cfg.suspicious_exec_reason(&deleted_modprobe),
            Some("kthreadd_usermodehelper_exec")
        );

        let missing_exe = ProcSnapshot {
            ppid: Some(2),
            exe: None,
            ..Default::default()
        };
        assert_eq!(
            cfg.suspicious_exec_reason(&missing_exe),
            Some("kthreadd_usermodehelper_exec")
        );

        let legit_modprobe = ProcSnapshot {
            ppid: Some(2),
            parent_comm: Some("kthreadd".to_string()),
            exe: Some("/system/bin/modprobe".to_string()),
            ..Default::default()
        };
        assert_eq!(cfg.suspicious_exec_reason(&legit_modprobe), None);
    }

    #[test]
    fn validate_clamps_bounds_and_json_roundtrip() {
        let mut cfg = Config {
            uid_min: 50_000,
            uid_max: 0,
            target_uid_max: 200_000,
            notify_min_severity: "bogus".to_string(),
            notify_tag_mode: "bogus".to_string(),
            ..Default::default()
        };
        cfg.validate();
        assert_eq!(cfg.uid_min, 1);
        assert_eq!(cfg.uid_max, 50_000);
        assert_eq!(cfg.target_uid_max, 99_999);
        assert_eq!(cfg.notify_min_severity, "critical");
        assert_eq!(cfg.notify_tag_mode, "per_event");

        let json = serde_json::to_string(&cfg).unwrap();
        let parsed: Config = serde_json::from_str(&json).unwrap();
        assert_eq!(parsed.uid_max, 50_000);
        assert!(parsed.notify_enabled);
    }

    #[test]
    fn detects_art_startup_noise() {
        let cfg = Config::default();
        let zygote_app = ProcSnapshot {
            cmdline: Some("zygote64".to_string()),
            exe: Some("/system/bin/app_process64".to_string()),
            ..Default::default()
        };
        assert!(cfg.is_art_startup_noise(EventKind::SyscallUserfaultfd, &zygote_app));
        assert!(cfg.is_art_startup_noise(EventKind::SyscallMemfdCreate, &zygote_app));
        assert!(!cfg.is_art_startup_noise(EventKind::SyscallBpf, &zygote_app));

        for usap_cmd in ["usap64", "usap32", "<pre-initialized>"] {
            let usap_proc = ProcSnapshot {
                cmdline: Some(usap_cmd.to_string()),
                exe: Some("/system/bin/app_process64".to_string()),
                ..Default::default()
            };
            assert!(cfg.is_art_startup_noise(EventKind::SyscallMemfdCreate, &usap_proc));
            assert!(cfg.is_art_startup_noise(EventKind::SyscallUserfaultfd, &usap_proc));
        }

        let custom_app = ProcSnapshot {
            cmdline: Some("/data/local/tmp/exploit".to_string()),
            exe: Some("/data/local/tmp/exploit".to_string()),
            ..Default::default()
        };
        assert!(!cfg.is_art_startup_noise(EventKind::SyscallUserfaultfd, &custom_app));
    }

    #[test]
    fn multidimensional_suppression_policy_rejects_spoofing_and_true_escalations() {
        let cfg = Config::default();

        // Legitimate vendor HAL uid_restoration (all 4 dimensions match)
        let hal = ProcSnapshot {
            exe: Some("/vendor/bin/hw/vendor.oplus.hardware.performance-service".to_string()),
            ppid: Some(1),
            selinux: Some("u:r:vendor_hal_perf_default:s0".to_string()),
            ..Default::default()
        };
        let matched = cfg.match_suppression_rule(EventKind::UidRestoration, &hal);
        assert_eq!(
            matched.map(|r| r.name.as_str()),
            Some("protected_daemon_uid_restoration")
        );

        // True escalation from the same binary is NEVER suppressed by the restoration rule
        assert!(cfg
            .match_suppression_rule(EventKind::CommitCreds, &hal)
            .is_none());
        assert!(cfg
            .match_suppression_rule(EventKind::UidEscalation, &hal)
            .is_none());

        // Untrusted app SELinux context rejected even with ppid == 1 and /system/bin/app_process64
        let app = ProcSnapshot {
            exe: Some("/system/bin/app_process64".to_string()),
            ppid: Some(1),
            selinux: Some("u:r:untrusted_app:s0".to_string()),
            ..Default::default()
        };
        assert!(cfg
            .match_suppression_rule(EventKind::UidRestoration, &app)
            .is_none());

        // Writable path (/data/local/tmp) or deleted binary rejected even with spoofed parent/SELinux
        let from_tmp = ProcSnapshot {
            exe: Some("/data/local/tmp/SCENARIOD".to_string()),
            ppid: Some(1),
            selinux: Some("u:r:vendor_hal_perf_default:s0".to_string()),
            ..Default::default()
        };
        assert!(cfg
            .match_suppression_rule(EventKind::UidRestoration, &from_tmp)
            .is_none());

        let deleted_bin = ProcSnapshot {
            exe: Some("/vendor/bin/hw/perf (deleted)".to_string()),
            ppid: Some(1),
            selinux: Some("u:r:vendor_hal_perf_default:s0".to_string()),
            ..Default::default()
        };
        assert!(cfg
            .match_suppression_rule(EventKind::UidRestoration, &deleted_bin)
            .is_none());

        // Non-init parent without matching parent_exe rejected
        let rogue_parent = ProcSnapshot {
            exe: Some("/vendor/bin/hw/perf".to_string()),
            ppid: Some(4321),
            parent_exe: Some("/data/local/tmp/launcher".to_string()),
            selinux: Some("u:r:vendor_hal_perf_default:s0".to_string()),
            ..Default::default()
        };
        assert!(cfg
            .match_suppression_rule(EventKind::UidRestoration, &rogue_parent)
            .is_none());

        // Incomplete single-dimension rule is rejected by `is_valid()`
        let weak_rule = SuppressionRule {
            name: "weak".to_string(),
            events: vec!["uid_restoration".to_string()],
            exe_prefixes: vec!["/vendor/bin/".to_string()],
            selinux_prefixes: vec![],
            allowed_ppids: vec![1],
            ..Default::default()
        };
        assert!(!weak_rule.is_valid());
        assert!(!weak_rule.matches(EventKind::UidRestoration, &hal));
    }

    #[test]
    fn toml_partial_override_preserves_defaults() {
        let cfg: Config = toml::from_str("rate_limit_secs = 30\n").unwrap();
        assert_eq!(cfg.rate_limit_secs, 30);
        assert!(cfg.watch_shell_uid);
        assert!(cfg.watch_module_load);
        assert!(cfg.watch_cap_and_seccomp);
        assert!(cfg.watch_adb_persistence);
        assert!(!cfg.watch_raw_sys_exit);
        assert!(!cfg.enhanced_mode);
        assert_eq!(cfg.selinux_poll_secs, 0);
        assert!(cfg.auto_allow_self_and_managers);
        assert!(cfg.auto_allow_root_granted_apps);
        assert_eq!(cfg.language, "auto");
        assert!(cfg.watched_syscalls.contains(&"splice".to_string()));
    }

    #[test]
    fn enhanced_mode_controls_effective_intrusive_probes() {
        let mut cfg = Config::default();
        assert!(!cfg.effective_watch_raw_sys_exit());
        assert_eq!(cfg.effective_selinux_poll_secs(true), 0);
        assert_eq!(cfg.effective_selinux_poll_secs(false), 10);

        cfg.enhanced_mode = true;
        assert!(cfg.effective_watch_raw_sys_exit());
        assert_eq!(cfg.effective_selinux_poll_secs(true), 5);

        cfg.language = "zh_TW".to_string();
        cfg.validate();
        assert_eq!(cfg.language, "zh-TW");
    }
}
