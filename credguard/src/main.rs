mod adb_watch;
mod btf;
mod config;
mod environment;
mod integrity;
mod logger;
mod notify;
mod procfs;
mod selinux;
mod status;
mod trust;

use std::{
    collections::HashMap,
    fs,
    mem::size_of,
    path::{Path, PathBuf},
    process::Command,
    ptr,
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};

use anyhow::{bail, Context};
use aya::{
    maps::{Array, MapData, RingBuf},
    programs::{KProbe, TracePoint},
    Ebpf,
};
use credguard_common::{
    CredDiag, CredUidQuad, Event, EventKind, CFG_FLAG_CAP_EFF_OFF_VALID, CFG_FLAG_CAP_OFF_VALID,
    CFG_FLAG_EMIT_RESTORATION, CFG_FLAG_OFFSETS_VALID, CFG_FLAG_SECCOMP_OFF_VALID,
    CFG_FLAG_USER_NS_OFF_VALID, CFG_FLAG_WATCH_CAP_SECCOMP, CFG_FLAG_WATCH_ISOLATED,
    CFG_FLAG_WATCH_SHELL, CFG_FLAG_WATCH_SYSTEM, CFG_IDX_CRED_CAP_EFF_OFF,
    CFG_IDX_CRED_CAP_PERM_OFF, CFG_IDX_CRED_EUID_OFF, CFG_IDX_CRED_FSUID_OFF, CFG_IDX_CRED_GID_OFF,
    CFG_IDX_CRED_SUID_OFF, CFG_IDX_CRED_UID_OFF, CFG_IDX_CRED_USAGE_OFF, CFG_IDX_CRED_USER_NS_OFF,
    CFG_IDX_DAEMON_TGID, CFG_IDX_FLAGS, CFG_IDX_TARGET_UID_MAX, CFG_IDX_TASK_CRED_OFF,
    CFG_IDX_TASK_REAL_CRED_OFF, CFG_IDX_TASK_SECCOMP_OFF, CFG_IDX_UID_MAX, CFG_IDX_UID_MIN,
    CRED_FLAG_FULL_QUAD_VALID, CRED_FLAG_REAL_CRED_DIFFERED, CRED_FLAG_TID_ROOT_ORIGIN,
    DIAG_REASON_BAD_PTR, DIAG_REASON_BAD_UID, DIAG_REASON_BAD_USAGE, DIAG_REASON_BAD_USER_NS,
    DIAG_REASON_READ_FAIL, MAX_COMM_LEN,
};
use log::{error, info, warn};
use serde::Serialize;
use tokio::io::{unix::AsyncFd, Interest};
use tokio::signal::unix::{signal, SignalKind};

use crate::{
    adb_watch::{AdbWatchEvent, AdbWatcher},
    btf::{KernelOffsets, VMLINUX_BTF_PATH},
    config::Config,
    integrity::{IntegrityMonitor, IntegrityViolation, SysctlBaselineMonitor, SysctlViolation},
    logger::JsonlLogger,
    notify::{send_test_notification_sync, Notifier, NotifyMeta},
    procfs::ProcSnapshot,
    selinux::{read_enforce_file, SelinuxMonitor, SelinuxTransition, SELINUX_ENFORCE_PATH},
    trust::{AllowedSessionTracker, RootGrantDiff, TrustedRegistry},
};

const DEFAULT_CONFIG_PATH: &str = "/data/adb/credguard/config.toml";
const DEFAULT_BPF_PATH: &str = "/data/adb/modules/credguard/bin/credguard.bpf.o";
const DEFAULT_LOG_PATH: &str = "/data/adb/credguard/events.jsonl";
const RATE_LIMIT_STALE_SECS: u64 = 300;
const RATE_LIMIT_PRUNE_INTERVAL: usize = 256;
const RELEASE_CHANNEL_BADGE: &str = match option_env!("CREDGUARD_CHANNEL_BADGE") {
    Some(badge) => badge,
    None => "[E]",
};
const MODULE_LOAD_DEDUP_SECS: u64 = 1;

struct CliArgs {
    config: PathBuf,
    bpf: PathBuf,
    log: PathBuf,
    check_env: bool,
    env_info_json: bool,
    validate_config: bool,
    dump_config_json: bool,
    list_auto_allow_json: bool,
    write_config_json: Option<PathBuf>,
    test_notify: bool,
    reset_baseline: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum LocaleKind {
    ZhCn,
    ZhTw,
    En,
}

impl LocaleKind {
    fn resolve(cfg_lang: &str) -> Self {
        match cfg_lang.trim() {
            "zh-CN" | "zh_CN" | "zh-Hans" => Self::ZhCn,
            "zh-TW" | "zh_TW" | "zh-HK" | "zh_HK" | "zh-Hant" => Self::ZhTw,
            "en" | "en-US" | "en_US" => Self::En,
            _ => Self::from_system_locale(),
        }
    }

    fn from_system_locale() -> Self {
        for prop in ["persist.sys.locale", "ro.product.locale"] {
            if let Ok(out) = Command::new("/system/bin/getprop").arg(prop).output() {
                if out.status.success() {
                    let s = String::from_utf8_lossy(&out.stdout)
                        .trim()
                        .to_ascii_lowercase();
                    if !s.is_empty() {
                        if s.starts_with("zh") {
                            if s.contains("tw")
                                || s.contains("hk")
                                || s.contains("mo")
                                || s.contains("hant")
                            {
                                return Self::ZhTw;
                            }
                            return Self::ZhCn;
                        }
                        return Self::En;
                    }
                }
            }
        }
        Self::En
    }
}

#[derive(Debug, Serialize)]
struct CredQuadRecord {
    uid: u32,
    euid: u32,
    suid: u32,
    fsuid: u32,
}

impl From<CredUidQuad> for CredQuadRecord {
    fn from(q: CredUidQuad) -> Self {
        Self {
            uid: q.uid,
            euid: q.euid,
            suid: q.suid,
            fsuid: q.fsuid,
        }
    }
}

#[derive(Debug, Serialize, PartialEq, Eq)]
struct CredDiagRecord {
    reasons: Vec<&'static str>,
    old_cred_ptr: String,
    new_cred_ptr: String,
    old_user_ns: String,
    new_user_ns: String,
    new_usage: u64,
    regs: [String; 4],
    read_err: i32,
}

impl CredDiagRecord {
    fn from_diag(d: &CredDiag) -> Self {
        let mut reasons = Vec::new();
        if (d.diag_reason & DIAG_REASON_BAD_PTR) != 0 {
            reasons.push("bad_ptr");
        }
        if (d.diag_reason & DIAG_REASON_READ_FAIL) != 0 {
            reasons.push("read_fail");
        }
        if (d.diag_reason & DIAG_REASON_BAD_USAGE) != 0 {
            reasons.push("bad_usage");
        }
        if (d.diag_reason & DIAG_REASON_BAD_USER_NS) != 0 {
            reasons.push("bad_user_ns");
        }
        if (d.diag_reason & DIAG_REASON_BAD_UID) != 0 {
            reasons.push("bad_uid");
        }
        Self {
            reasons,
            old_cred_ptr: format!("0x{:016x}", d.old_cred_ptr),
            new_cred_ptr: format!("0x{:016x}", d.new_cred_ptr),
            old_user_ns: format!("0x{:016x}", d.old_user_ns),
            new_user_ns: format!("0x{:016x}", d.new_user_ns),
            new_usage: d.new_usage,
            regs: [
                format!("0x{:016x}", d.regs[0]),
                format!("0x{:016x}", d.regs[1]),
                format!("0x{:016x}", d.regs[2]),
                format!("0x{:016x}", d.regs[3]),
            ],
            read_err: d.read_err,
        }
    }
}

#[derive(Debug, Serialize)]
struct LogRecord {
    /// Stable per-record identifier shared with the wake-up broadcast (`--es event_id`).
    #[serde(skip_serializing_if = "Option::is_none")]
    event_id: Option<String>,
    unix_ts_ms: u64,
    #[serde(skip_serializing_if = "Option::is_none")]
    ktime_ns: Option<u64>,
    severity: &'static str,
    event: &'static str,
    #[serde(skip_serializing_if = "Option::is_none")]
    reason: Option<&'static str>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pid: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    tid: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    old_uid: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    new_uid: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    old_cred: Option<CredQuadRecord>,
    #[serde(skip_serializing_if = "Option::is_none")]
    new_cred: Option<CredQuadRecord>,
    #[serde(skip_serializing_if = "Option::is_none")]
    real_cred_uid: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    cred_overridden: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    tid_root_origin: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    gid: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    comm: Option<String>,
    suppressed: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    allow_source: Option<&'static str>,
    #[serde(skip_serializing_if = "Option::is_none")]
    matched_rule: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    suppressed_repeats: Option<u64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    selinux_enforce: Option<u8>,
    #[serde(skip_serializing_if = "Option::is_none")]
    cap_old: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    cap_new: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    target_pid: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    aux_path: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    integrity: Option<IntegrityViolation>,
    #[serde(skip_serializing_if = "Option::is_none")]
    sysctl: Option<SysctlViolation>,
    #[serde(skip_serializing_if = "Option::is_none")]
    diag: Option<CredDiagRecord>,
    #[serde(skip_serializing_if = "Option::is_none")]
    proc: Option<ProcSnapshot>,
}

enum RateLimitOutcome {
    Emit { skipped_since_last: u64 },
    Drop,
}

type RateKey = (u32, u32, [u8; MAX_COMM_LEN]);

struct RateLimiter {
    window: Duration,
    by_uid_comm: bool,
    entries: HashMap<RateKey, (Instant, u64)>,
    checks: usize,
}

impl RateLimiter {
    fn new(window_secs: u64, by_uid_comm: bool) -> Self {
        Self {
            window: Duration::from_secs(window_secs),
            by_uid_comm,
            entries: HashMap::new(),
            checks: 0,
        }
    }

    fn check(
        &mut self,
        kind: EventKind,
        pid: u32,
        uid: u32,
        comm: [u8; MAX_COMM_LEN],
        now: Instant,
    ) -> RateLimitOutcome {
        if kind.bypass_rate_limit() || self.window.is_zero() {
            return RateLimitOutcome::Emit {
                skipped_since_last: 0,
            };
        }
        self.check_inner(kind, pid, uid, comm, now)
    }

    fn check_forced_window(
        &mut self,
        kind: EventKind,
        pid: u32,
        uid: u32,
        comm: [u8; MAX_COMM_LEN],
        now: Instant,
    ) -> RateLimitOutcome {
        if self.window.is_zero() {
            return RateLimitOutcome::Emit {
                skipped_since_last: 0,
            };
        }
        self.check_inner(kind, pid, uid, comm, now)
    }

    fn check_inner(
        &mut self,
        kind: EventKind,
        pid: u32,
        uid: u32,
        comm: [u8; MAX_COMM_LEN],
        now: Instant,
    ) -> RateLimitOutcome {
        self.checks = self.checks.wrapping_add(1);
        if self.checks.is_multiple_of(RATE_LIMIT_PRUNE_INTERVAL) {
            self.prune(now);
        }

        let key = if self.by_uid_comm {
            (kind as u32, uid, comm)
        } else {
            (kind as u32, pid, [0u8; MAX_COMM_LEN])
        };

        match self.entries.get_mut(&key) {
            Some((last_emit, dropped)) => {
                if now.duration_since(*last_emit) < self.window {
                    *dropped += 1;
                    RateLimitOutcome::Drop
                } else {
                    let skipped = *dropped;
                    *last_emit = now;
                    *dropped = 0;
                    RateLimitOutcome::Emit {
                        skipped_since_last: skipped,
                    }
                }
            }
            None => {
                self.entries.insert(key, (now, 0));
                RateLimitOutcome::Emit {
                    skipped_since_last: 0,
                }
            }
        }
    }

    fn prune(&mut self, now: Instant) {
        let max_age = Duration::from_secs(RATE_LIMIT_STALE_SECS).max(self.window);
        self.entries
            .retain(|_, (last_emit, _)| now.duration_since(*last_emit) <= max_age);
    }
}

struct RuntimeContext<'a> {
    config: &'a Config,
    locale: LocaleKind,
    trusted: &'a mut TrustedRegistry,
    sessions: &'a mut AllowedSessionTracker,
    rate_limiter: &'a mut RateLimiter,
    module_load_dedup: &'a mut HashMap<u32, Instant>,
    integrity: &'a mut IntegrityMonitor,
    notifier: &'a mut Notifier,
    logger: &'a mut JsonlLogger,
    pending_selinux_check: &'a mut Option<tokio::time::Instant>,
}

#[tokio::main(flavor = "current_thread")]
async fn main() -> anyhow::Result<()> {
    env_logger::Builder::from_env(env_logger::Env::default().default_filter_or("info")).init();

    let args = match parse_args()? {
        Some(args) => args,
        None => return Ok(()),
    };

    if args.env_info_json {
        println!(
            "{}",
            serde_json::to_string(&environment::RootEnvironmentProfile::detect())?
        );
        return Ok(());
    }
    if args.check_env {
        print_env_report();
        return Ok(());
    }
    if args.dump_config_json || args.validate_config {
        // The editor must never replace an unreadable policy with defaults on its next save.
        let cfg = Config::load_editable(&args.config)
            .with_context(|| format!("failed to read config {}", args.config.display()))?;
        if args.validate_config {
            println!("{}", serde_json::to_string(&cfg)?);
        } else {
            println!("{}", serde_json::to_string_pretty(&cfg)?);
        }
        return Ok(());
    }
    if args.list_auto_allow_json {
        let cfg = Config::load_or_default(&args.config);
        let mut reg = TrustedRegistry::from_config(&cfg);
        println!("{}", serde_json::to_string_pretty(&reg.list_all_eager())?);
        return Ok(());
    }
    if let Some(json_path) = &args.write_config_json {
        let raw = fs::read_to_string(json_path)
            .with_context(|| format!("failed to read {}", json_path.display()))?;
        let mut cfg: Config = serde_json::from_str(&raw)
            .with_context(|| format!("failed to parse JSON config from {}", json_path.display()))?;
        cfg.validate();
        cfg.write_toml_atomic(&args.config)?;
        println!("Saved config to {}", args.config.display());
        println!("kernel_key={}", cfg.kernel_key());
        return Ok(());
    }
    if args.test_notify {
        let cfg = Config::load_or_default(&args.config);
        let locale = LocaleKind::resolve(&cfg.language);
        let (title, body) = test_notification_text(locale);
        let out = send_test_notification_sync(
            &cfg.notify_app_package,
            cfg.notify_fallback_shell,
            title,
            body,
        )?;
        println!("{out}");
        return Ok(());
    }
    let baseline_path = args.log.with_file_name("baseline.json");
    if args.reset_baseline {
        if baseline_path.exists() {
            fs::remove_file(&baseline_path)
                .with_context(|| format!("failed to remove {}", baseline_path.display()))?;
        }
        println!(
            "Cleared integrity baseline cache {}",
            baseline_path.display()
        );
        return Ok(());
    }

    let mut config = Config::load_or_default(&args.config);
    let mut locale = LocaleKind::resolve(&config.language);
    let mut trusted = TrustedRegistry::from_config(&config);
    let mut sessions = AllowedSessionTracker::new();
    let mut logger = JsonlLogger::new(args.log.clone(), config.max_log_bytes)?;
    let mut notifier = Notifier::spawn(&config);
    let mut integrity = IntegrityMonitor::new_with_cache(&config.integrity_files, &baseline_path);
    info!(
        "Integrity monitor baselined {} read-only files",
        integrity.len()
    );
    let mut sysctl_mon = SysctlBaselineMonitor::new_default();
    info!(
        "UMH sysctl monitor baselined {} kernel parameter paths",
        sysctl_mon.len()
    );

    for violation in integrity.poll_all() {
        log_integrity_violation(&mut logger, &mut notifier, locale, violation, None);
    }

    let mut adb_watcher = if config.watch_adb_persistence {
        match AdbWatcher::android_default() {
            Ok(w) => {
                info!(
                    "Watching /data/adb persistence across {} directories",
                    w.watched_count()
                );
                Some(w)
            }
            Err(err) => {
                warn!("Failed to initialize /data/adb inotify watcher (continuing): {err:#}");
                None
            }
        }
    } else {
        None
    };

    bump_memlock_rlimit();

    info!("Loading eBPF object from {}", args.bpf.display());
    let mut bpf = Ebpf::load_file(&args.bpf)
        .with_context(|| format!("failed to load eBPF object {}", args.bpf.display()))?;

    let (kernel_offsets, mode) = KernelOffsets::resolve(&mut bpf);
    configure_bpf_flags(&mut bpf, &config, kernel_offsets.as_ref())?;
    let (selinux_kprobe_attached, hooks) = attach_probes(&mut bpf, &config)?;

    let ring_map = bpf
        .take_map("EVENTS")
        .context("eBPF object missing EVENTS ring buffer map")?;
    let ring = RingBuf::try_from(ring_map).context("EVENTS map is not a RingBuf")?;
    // SAFETY: `ring` owns a valid open BPF ringbuf fd for the lifetime of `AsyncFd`.
    let mut async_ring = unsafe { AsyncFd::register_with_interest(ring, Interest::READABLE) }
        .map_err(|err| anyhow::anyhow!("failed to register RingBuf with epoll: {err}"))?;

    let mut selinux_mon = SelinuxMonitor::new(SELINUX_ENFORCE_PATH);
    if let Some(transition) = selinux_mon.init() {
        log_selinux_transition(&mut logger, &mut notifier, locale, transition);
    }

    let mut rate_limiter = RateLimiter::new(config.rate_limit_secs, config.rate_limit_by_uid_comm);
    let mut module_load_dedup: HashMap<u32, Instant> = HashMap::new();
    let mut pending_selinux_check: Option<tokio::time::Instant> = None;
    let mut sigterm = signal(SignalKind::terminate()).context("failed to bind SIGTERM handler")?;

    let effective_selinux_poll = config.effective_selinux_poll_secs(selinux_kprobe_attached);
    let mut selinux_enabled = effective_selinux_poll > 0;
    let mut selinux_tick = skipping_interval(effective_selinux_poll);

    let mut integrity_enabled =
        config.integrity_poll_secs > 0 && (integrity.len() > 0 || !sysctl_mon.is_empty());
    let mut integrity_tick = skipping_interval(config.integrity_poll_secs);

    info!(
        "CredGuard v{} {} daemon started (uid={}..{}, target<= {}, shell={}, system={}, isolated={}, cap_seccomp={}, adb_watch={}, enhanced={}, raw_sys_exit={}, selinux_poll={}s, auto_mgr={}, auto_root_apps={}), logging to {}",
        env!("CARGO_PKG_VERSION"),
        RELEASE_CHANNEL_BADGE,
        config.uid_min,
        config.uid_max,
        config.target_uid_max,
        config.watch_shell_uid,
        config.watch_system_uid,
        config.watch_isolated_uid,
        config.watch_cap_and_seccomp,
        adb_watcher.is_some(),
        config.enhanced_mode,
        config.effective_watch_raw_sys_exit(),
        effective_selinux_poll,
        config.auto_allow_self_and_managers,
        config.auto_allow_root_granted_apps,
        args.log.display()
    );

    let mut sighup = signal(SignalKind::hangup()).context("failed to bind SIGHUP")?;
    let mut runtime = status::Runtime {
        hooks,
        mode,
        generation: 1,
    };
    let managed =
        args.config == Path::new(DEFAULT_CONFIG_PATH) && args.bpf == Path::new(DEFAULT_BPF_PATH);
    if managed {
        runtime.publish(Some(&config));
    }
    loop {
        tokio::select! {
            _ = sighup.recv() => {
                let next = match Config::load(&args.config) {
                    Ok(cfg) if cfg.kernel_key() == config.kernel_key() => cfg,
                    Ok(_) => { warn!("SIGHUP requires probe reattachment; keeping current configuration"); continue; }
                    Err(err) => { warn!("Invalid SIGHUP config; keeping current policy: {err}"); continue; }
                };
                if next.watch_adb_persistence && adb_watcher.is_none() {
                    match AdbWatcher::android_default() {
                        Ok(w) => adb_watcher = Some(w),
                        Err(e) => { warn!("Cannot activate inotify; reload rejected: {e}"); continue; }
                    }
                } else if !next.watch_adb_persistence {
                    adb_watcher = None;
                }
                if next.integrity_files != config.integrity_files {
                    integrity = IntegrityMonitor::new_with_cache(&next.integrity_files, &baseline_path);
                }
                if (next.rate_limit_secs, next.rate_limit_by_uid_comm) != (config.rate_limit_secs, config.rate_limit_by_uid_comm) {
                    rate_limiter = RateLimiter::new(next.rate_limit_secs, next.rate_limit_by_uid_comm);
                }
                if next.allowed_escalation_uids != config.allowed_escalation_uids ||
                    next.allowed_escalation_exes != config.allowed_escalation_exes ||
                    next.allowed_escalation_comms != config.allowed_escalation_comms ||
                    next.notify_app_package != config.notify_app_package ||
                    next.auto_allow_self_and_managers != config.auto_allow_self_and_managers ||
                    next.auto_allow_root_granted_apps != config.auto_allow_root_granted_apps {
                    trusted = TrustedRegistry::from_config(&next);
                    sessions = AllowedSessionTracker::new();
                }
                notifier = Notifier::spawn(&next);
                logger.set_max_bytes(next.max_log_bytes);
                locale = LocaleKind::resolve(&next.language);
                let poll = next.effective_selinux_poll_secs(selinux_kprobe_attached);
                selinux_enabled = poll > 0;
                selinux_tick = skipping_interval(poll);
                integrity_enabled = next.integrity_poll_secs > 0 && (integrity.len() > 0 || !sysctl_mon.is_empty());
                integrity_tick = skipping_interval(next.integrity_poll_secs);
                config = next;
                runtime.generation += 1;
                if managed { runtime.publish(Some(&config)); }
                info!("Applied SIGHUP generation {} without reattaching probes",runtime.generation);
            }
            readable = async_ring.readable_mut() => {
                let mut guard = readable.context("RingBuf AsyncFd poll failed")?;
                let mut ctx = RuntimeContext {
                    config: &config,
                    locale,
                    trusted: &mut trusted,
                    sessions: &mut sessions,
                    rate_limiter: &mut rate_limiter,
                    module_load_dedup: &mut module_load_dedup,
                    integrity: &mut integrity,
                    notifier: &mut notifier,
                    logger: &mut logger,
                    pending_selinux_check: &mut pending_selinux_check,
                };
                drain_ringbuf(&mut guard, &mut ctx);
            }
            adb_events = adb_watch::wait_optional_events(&mut adb_watcher) => {
                for ev in adb_events {
                    match ev {
                        AdbWatchEvent::PersistenceTamper { path, action } => {
                            log_root_persistence_tamper(&mut logger, &mut notifier, locale, path, action);
                        }
                        AdbWatchEvent::ModuleConfigChanged { path, action } => {
                            log_module_config_changed(&mut logger, path, action);
                        }
                        AdbWatchEvent::TrustDbChanged { path, action: _ } => {
                            let diffs = trusted.reload_and_diff();
                            for diff in diffs {
                                log_root_grant_changed(&mut logger, &mut notifier, locale, diff, Some(&path));
                            }
                        }
                    }
                }
            }
            _ = wait_optional_tick(&mut selinux_tick, selinux_enabled) => {
                if let Some(transition) = selinux_mon.poll() {
                    log_selinux_transition(&mut logger, &mut notifier, locale, transition);
                }
            }
            _ = wait_until(pending_selinux_check) => {
                pending_selinux_check = None;
                if let Some(transition) = selinux_mon.poll() {
                    log_selinux_transition(&mut logger, &mut notifier, locale, transition);
                }
            }
            _ = wait_optional_tick(&mut integrity_tick, integrity_enabled) => {
                for violation in integrity.poll_all() {
                    log_integrity_violation(&mut logger, &mut notifier, locale, violation, None);
                }
                for violation in sysctl_mon.poll_all() {
                    log_umh_tamper(&mut logger, &mut notifier, locale, violation);
                }
            }
            _ = tokio::signal::ctrl_c() => {
                info!("Received SIGINT, shutting down");
                break;
            }
            _ = sigterm.recv() => {
                info!("Received SIGTERM, shutting down");
                break;
            }
        }
    }

    if managed {
        runtime.publish(None);
    }
    Ok(())
}

fn skipping_interval(secs: u64) -> tokio::time::Interval {
    let mut tick = tokio::time::interval(Duration::from_secs(secs.max(1)));
    tick.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
    tick
}

fn configure_bpf_flags(
    bpf: &mut Ebpf,
    config: &Config,
    offsets: Option<&KernelOffsets>,
) -> anyhow::Result<()> {
    let mut flags = 0u32;
    if config.watch_shell_uid {
        flags |= CFG_FLAG_WATCH_SHELL;
    }
    if config.watch_system_uid {
        flags |= CFG_FLAG_WATCH_SYSTEM;
    }
    if config.watch_isolated_uid {
        flags |= CFG_FLAG_WATCH_ISOLATED;
    }
    if config.emit_uid_restoration {
        flags |= CFG_FLAG_EMIT_RESTORATION;
    }
    if config.watch_cap_and_seccomp {
        flags |= CFG_FLAG_WATCH_CAP_SECCOMP;
    }
    if let Some(off) = offsets {
        flags |= CFG_FLAG_OFFSETS_VALID;
        if off.cred_cap_permitted.is_some() {
            flags |= CFG_FLAG_CAP_OFF_VALID;
        }
        if off.cred_cap_effective.is_some() {
            flags |= CFG_FLAG_CAP_EFF_OFF_VALID;
        }
        if off.task_seccomp.is_some() {
            flags |= CFG_FLAG_SECCOMP_OFF_VALID;
        }
        if off.cred_user_ns.is_some() {
            flags |= CFG_FLAG_USER_NS_OFF_VALID;
        }
    }

    let mut cfg_map: Array<_, u32> = Array::try_from(
        bpf.map_mut("CONFIG")
            .context("eBPF object missing CONFIG map")?,
    )
    .context("CONFIG map is not an Array<u32>")?;
    cfg_map
        .set(CFG_IDX_FLAGS, &flags, 0)
        .context("failed to write CONFIG[flags]")?;
    cfg_map
        .set(CFG_IDX_UID_MIN, &config.uid_min, 0)
        .context("failed to write CONFIG[uid_min]")?;
    cfg_map
        .set(CFG_IDX_UID_MAX, &config.uid_max, 0)
        .context("failed to write CONFIG[uid_max]")?;
    cfg_map
        .set(CFG_IDX_TARGET_UID_MAX, &config.target_uid_max, 0)
        .context("failed to write CONFIG[target_uid_max]")?;
    cfg_map
        .set(CFG_IDX_DAEMON_TGID, &std::process::id(), 0)
        .context("failed to write CONFIG[daemon_tgid]")?;

    if let Some(off) = offsets {
        cfg_map
            .set(CFG_IDX_CRED_UID_OFF, &off.cred_uid, 0)
            .context("failed to write CONFIG[cred_uid_off]")?;
        cfg_map
            .set(CFG_IDX_CRED_GID_OFF, &off.cred_gid, 0)
            .context("failed to write CONFIG[cred_gid_off]")?;
        cfg_map
            .set(CFG_IDX_CRED_SUID_OFF, &off.cred_suid, 0)
            .context("failed to write CONFIG[cred_suid_off]")?;
        cfg_map
            .set(CFG_IDX_CRED_EUID_OFF, &off.cred_euid, 0)
            .context("failed to write CONFIG[cred_euid_off]")?;
        cfg_map
            .set(CFG_IDX_CRED_FSUID_OFF, &off.cred_fsuid, 0)
            .context("failed to write CONFIG[cred_fsuid_off]")?;
        cfg_map
            .set(
                CFG_IDX_CRED_CAP_PERM_OFF,
                &off.cred_cap_permitted.unwrap_or(0),
                0,
            )
            .context("failed to write CONFIG[cred_cap_perm_off]")?;
        cfg_map
            .set(CFG_IDX_TASK_REAL_CRED_OFF, &off.task_real_cred, 0)
            .context("failed to write CONFIG[task_real_cred_off]")?;
        cfg_map
            .set(CFG_IDX_TASK_CRED_OFF, &off.task_cred, 0)
            .context("failed to write CONFIG[task_cred_off]")?;
        cfg_map
            .set(CFG_IDX_CRED_USAGE_OFF, &off.cred_usage, 0)
            .context("failed to write CONFIG[cred_usage_off]")?;
        cfg_map
            .set(CFG_IDX_CRED_USER_NS_OFF, &off.cred_user_ns.unwrap_or(0), 0)
            .context("failed to write CONFIG[cred_user_ns_off]")?;
        cfg_map
            .set(
                CFG_IDX_CRED_CAP_EFF_OFF,
                &off.cred_cap_effective.unwrap_or(0),
                0,
            )
            .context("failed to write CONFIG[cred_cap_eff_off]")?;
        cfg_map
            .set(CFG_IDX_TASK_SECCOMP_OFF, &off.task_seccomp.unwrap_or(0), 0)
            .context("failed to write CONFIG[task_seccomp_off]")?;
    }
    Ok(())
}

async fn wait_optional_tick(interval: &mut tokio::time::Interval, enabled: bool) {
    if enabled {
        interval.tick().await;
    } else {
        std::future::pending::<()>().await;
    }
}

async fn wait_until(deadline: Option<tokio::time::Instant>) {
    match deadline {
        Some(ts) => tokio::time::sleep_until(ts).await,
        None => std::future::pending::<()>().await,
    }
}

fn drain_ringbuf(
    guard: &mut tokio::io::unix::AsyncFdReadyMutGuard<'_, RingBuf<MapData>>,
    ctx: &mut RuntimeContext<'_>,
) {
    loop {
        while let Some(item) = guard.get_inner_mut().next() {
            if let Some(event) = decode_event(&item) {
                drop(item);
                handle_event(event, ctx);
            }
        }
        guard.clear_ready();
        if let Some(item) = guard.get_inner_mut().next() {
            if let Some(event) = decode_event(&item) {
                drop(item);
                handle_event(event, ctx);
            }
            continue;
        }
        break;
    }
}

fn decode_event(bytes: &[u8]) -> Option<Event> {
    if bytes.len() < size_of::<Event>() {
        warn!(
            "Dropping truncated ringbuf item ({} < {})",
            bytes.len(),
            size_of::<Event>()
        );
        return None;
    }
    // SAFETY: length >= size_of::<Event>() is checked above and `read_unaligned` handles any alignment.
    Some(unsafe { ptr::read_unaligned(bytes.as_ptr().cast::<Event>()) })
}

fn handle_event(event: Event, ctx: &mut RuntimeContext<'_>) {
    let Some(kind) = EventKind::from_u32(event.kind) else {
        warn!("Ignoring unknown eBPF event kind {}", event.kind);
        return;
    };

    if !ctx.config.watch_uid_escalation
        && matches!(kind, EventKind::UidEscalation | EventKind::CommitCreds)
    {
        return;
    }
    if kind == EventKind::PrivilegedExec && !ctx.config.watch_privileged_exec {
        return;
    }

    let now = Instant::now();
    if kind == EventKind::ModuleLoad {
        if let Some(&prev) = ctx.module_load_dedup.get(&event.pid) {
            if now.duration_since(prev) < Duration::from_secs(MODULE_LOAD_DEDUP_SECS) {
                return;
            }
        }
        if ctx.module_load_dedup.len() > 64 {
            ctx.module_load_dedup
                .retain(|_, ts| now.duration_since(*ts) <= Duration::from_secs(60));
        }
        ctx.module_load_dedup.insert(event.pid, now);
    }

    let mut skipped = match ctx
        .rate_limiter
        .check(kind, event.pid, event.old_uid, event.comm, now)
    {
        RateLimitOutcome::Drop => return,
        RateLimitOutcome::Emit { skipped_since_last } => skipped_since_last,
    };

    let comm = comm_to_string(&event.comm);
    let include_parent = matches!(
        kind,
        EventKind::UidEscalation
            | EventKind::CommitCreds
            | EventKind::CapEscalation
            | EventKind::SeccompBypass
            | EventKind::UidRestoration
            | EventKind::InvalidCredRead
            | EventKind::ModuleLoad
            | EventKind::SelinuxWriteEnforce
            | EventKind::PrivilegedExec
            | EventKind::KtlsAttach
    );
    let include_fds = kind == EventKind::ModuleLoad;
    let include_selinux = kind.is_critical()
        || kind == EventKind::UidRestoration
        || kind == EventKind::InvalidCredRead
        || ctx.config.enhanced_mode;
    let snapshot = ProcSnapshot::capture_with(
        event.pid,
        event.tid,
        include_parent,
        include_fds,
        include_selinux,
    );

    if ctx.sessions.is_daemon_or_child(event.pid, snapshot.ppid) {
        return;
    }

    if ctx.config.is_art_startup_noise(kind, &snapshot) {
        return;
    }

    if kind == EventKind::InvalidCredRead {
        let diag_rec = CredDiagRecord::from_diag(&event.diag);
        warn!(
            "DIAG [invalid_cred_read] reasons={:?} pid={} tid={} comm={} exe={:?} old_cred_ptr={} new_cred_ptr={} new_usage={} old_user_ns={} new_user_ns={} regs={:?} read_err={}",
            diag_rec.reasons,
            event.pid,
            event.tid,
            comm,
            snapshot.exe,
            diag_rec.old_cred_ptr,
            diag_rec.new_cred_ptr,
            diag_rec.new_usage,
            diag_rec.old_user_ns,
            diag_rec.new_user_ns,
            diag_rec.regs,
            diag_rec.read_err
        );
        let has_full_quad = (event.cred_flags & CRED_FLAG_FULL_QUAD_VALID) != 0;
        let record = LogRecord {
            event_id: Some(ctx.logger.next_event_id()),
            unix_ts_ms: unix_ts_ms(),
            ktime_ns: Some(event.ts_ns),
            severity: "warn",
            event: kind.as_str(),
            reason: None,
            pid: Some(event.pid),
            tid: Some(event.tid),
            old_uid: Some(event.old_uid),
            new_uid: Some(event.new_uid),
            old_cred: has_full_quad.then(|| event.old_cred.into()),
            new_cred: has_full_quad.then(|| event.new_cred.into()),
            real_cred_uid: has_full_quad.then_some(event.real_cred_uid),
            cred_overridden: None,
            tid_root_origin: None,
            gid: Some(event.gid),
            comm: Some(comm),
            suppressed: false,
            allow_source: None,
            matched_rule: None,
            suppressed_repeats: (skipped > 0).then_some(skipped),
            selinux_enforce: None,
            cap_old: None,
            cap_new: None,
            target_pid: None,
            aux_path: None,
            integrity: None,
            sysctl: None,
            diag: Some(diag_rec),
            proc: Some(snapshot),
        };
        if let Err(err) = ctx.logger.write_record(&record) {
            error!("Failed to write diagnostic event record: {err}");
        }
        return;
    }

    let mut reason = None;
    let mut selinux_enforce = None;
    let mut cap_old = None;
    let mut cap_new = None;
    let mut allow_source: Option<&'static str> = None;
    let mut matched_rule: Option<String> = None;

    match kind {
        EventKind::PrivilegedExec => {
            if let Some(exe) = snapshot.exe.as_deref() {
                if let Some(violation) = ctx.integrity.check_path(Path::new(exe)) {
                    log_integrity_violation(
                        ctx.logger,
                        ctx.notifier,
                        ctx.locale,
                        violation,
                        Some(event.pid),
                    );
                }
            }
            reason = ctx.config.suspicious_exec_reason(&snapshot);
            if let Some(session_src) = ctx.sessions.check_and_propagate_exec(
                event.pid,
                snapshot.ppid,
                snapshot.exe.as_deref(),
                snapshot.parent_exe.as_deref(),
                &ctx.config.allowed_escalation_exes,
                now,
            ) {
                if reason == Some("unexpected_su_domain") {
                    if !ctx.config.log_all_privileged_exec {
                        return;
                    }
                    allow_source = Some(session_src);
                }
            }
            if reason.is_none() && !ctx.config.log_all_privileged_exec {
                return;
            }
        }
        EventKind::SelinuxWriteEnforce => {
            selinux_enforce = read_enforce_file(Path::new(SELINUX_ENFORCE_PATH));
        }
        EventKind::ModuleLoad => {
            *ctx.pending_selinux_check =
                Some(tokio::time::Instant::now() + Duration::from_millis(250));
        }
        EventKind::CapEscalation => {
            reason = Some("dangerous_cap_gained");
            cap_old = Some(format!("0x{:016x}", event.diag.regs[0]));
            cap_new = Some(format!("0x{:016x}", event.diag.regs[1]));
        }
        EventKind::SeccompBypass => {
            reason = Some("seccomp_filter_disabled");
        }
        _ => {}
    }

    let trusted_src = ctx.trusted.check_uid(event.old_uid).or_else(|| {
        if matches!(kind, EventKind::UidEscalation | EventKind::CommitCreds) {
            ctx.trusted.observe_kernel_verified_manager(
                event.old_uid,
                snapshot.exe.as_deref(),
                snapshot.cmdline.as_deref(),
                snapshot.selinux.as_deref(),
            )
        } else {
            None
        }
    });
    for diff in ctx.trusted.take_root_grant_diffs() {
        log_root_grant_changed(ctx.logger, ctx.notifier, ctx.locale, diff, None);
    }

    // Silently ignore CredGuard control app's own routine polling & su commands so opening or
    // refreshing the UI never floods `events.jsonl`.
    if trusted_src == Some("self_app") {
        if matches!(kind, EventKind::UidEscalation | EventKind::CommitCreds) {
            ctx.sessions.mark_allowed(event.pid, "self_app", now);
        }
        return;
    }

    if allow_source.is_none() {
        if let Some(rule) = ctx.config.match_suppression_rule(kind, &snapshot) {
            if rule.drop_silently {
                return;
            }
            allow_source = Some("cred_restoration_policy");
            matched_rule = Some(rule.name.clone());
        } else if matches!(
            kind,
            EventKind::UidEscalation
                | EventKind::CommitCreds
                | EventKind::CapEscalation
                | EventKind::SeccompBypass
        ) {
            allow_source = trusted_src.or_else(|| {
                ctx.config
                    .is_allowed(kind, event.old_uid, &comm, snapshot.exe.as_deref())
                    .then_some("manual_whitelist")
            });
        } else if kind.syscall_name().is_some()
            && matches!(trusted_src, Some("root_manager" | "dynamic_manager"))
        {
            allow_source = trusted_src;
        } else if ctx
            .config
            .is_allowed(kind, event.old_uid, &comm, snapshot.exe.as_deref())
        {
            allow_source = Some("manual_whitelist");
        }
    }

    let suppressed = allow_source.is_some();
    if suppressed && matches!(kind, EventKind::UidEscalation | EventKind::CommitCreds) {
        if let Some(src) = allow_source {
            ctx.sessions.mark_allowed(event.pid, src, now);
        }
    }

    // Rate-limit bursts of already-suppressed allowlisted escalations (e.g. Root Manager spawning
    // 10+ libksud.so helpers on open), while unsuppressed escalations still bypass rate limiting.
    if suppressed && kind.bypass_rate_limit() {
        match ctx
            .rate_limiter
            .check_forced_window(kind, event.pid, event.old_uid, event.comm, now)
        {
            RateLimitOutcome::Drop => return,
            RateLimitOutcome::Emit { skipped_since_last } => {
                skipped = skipped.saturating_add(skipped_since_last);
            }
        }
    }

    let is_alert = match kind {
        EventKind::PrivilegedExec => reason.is_some() && !suppressed,
        _ => kind.is_critical() && !suppressed,
    };
    let severity = if is_alert { "critical" } else { "info" };

    if severity == "critical" {
        warn!(
            "ALERT [{}] reason={:?} pid={} tid={} uid={}->{} comm={} exe={:?} ppid={:?} pcomm={:?}",
            kind.as_str(),
            reason,
            event.pid,
            event.tid,
            event.old_uid,
            event.new_uid,
            comm,
            snapshot.exe,
            snapshot.ppid,
            snapshot.parent_comm
        );
    }

    let event_id = ctx.logger.next_event_id();
    if !suppressed {
        let (title, body, mut meta) = format_event_notification(
            ctx.locale,
            kind,
            reason,
            &event,
            &comm,
            &snapshot,
            cap_old.as_deref(),
            cap_new.as_deref(),
        );
        meta.event_id = Some(event_id.clone());
        ctx.notifier
            .notify(kind.as_str(), severity, title, body, meta);
    }

    let has_full_quad = (event.cred_flags & CRED_FLAG_FULL_QUAD_VALID) != 0;
    let cred_overridden = (event.cred_flags & CRED_FLAG_REAL_CRED_DIFFERED) != 0;
    let tid_root_origin = (event.cred_flags & CRED_FLAG_TID_ROOT_ORIGIN) != 0;

    let record = LogRecord {
        event_id: Some(event_id),
        unix_ts_ms: unix_ts_ms(),
        ktime_ns: Some(event.ts_ns),
        severity,
        event: kind.as_str(),
        reason,
        pid: Some(event.pid),
        tid: Some(event.tid),
        old_uid: Some(event.old_uid),
        new_uid: Some(event.new_uid),
        old_cred: has_full_quad.then(|| event.old_cred.into()),
        new_cred: has_full_quad.then(|| event.new_cred.into()),
        real_cred_uid: has_full_quad.then_some(event.real_cred_uid),
        cred_overridden: cred_overridden.then_some(true),
        tid_root_origin: tid_root_origin.then_some(true),
        gid: Some(event.gid),
        comm: Some(comm),
        suppressed,
        allow_source,
        matched_rule,
        suppressed_repeats: (skipped > 0).then_some(skipped),
        selinux_enforce,
        cap_old,
        cap_new,
        target_pid: None,
        aux_path: None,
        integrity: None,
        sysctl: None,
        diag: None,
        proc: Some(snapshot),
    };

    if let Err(err) = ctx.logger.write_record(&record) {
        error!("Failed to write event record: {err}");
    }
}

fn test_notification_text(locale: LocaleKind) -> (&'static str, &'static str) {
    match locale {
        LocaleKind::ZhCn => (
            "CredGuard 测试通知",
            "CredGuard 高危事件实时通知功能工作正常。",
        ),
        LocaleKind::ZhTw => (
            "CredGuard 測試通知",
            "CredGuard 高危事件即時通知功能運作正常。",
        ),
        LocaleKind::En => (
            "CredGuard Test Alert",
            "Real-time critical alert notifications are working properly.",
        ),
    }
}

#[allow(clippy::too_many_arguments)]
fn format_event_notification(
    locale: LocaleKind,
    kind: EventKind,
    reason: Option<&'static str>,
    event: &Event,
    comm: &str,
    snapshot: &ProcSnapshot,
    cap_old: Option<&str>,
    cap_new: Option<&str>,
) -> (String, String, NotifyMeta) {
    let exe = snapshot.exe.as_deref().unwrap_or(comm);
    let title = match (locale, kind) {
        (LocaleKind::ZhCn, EventKind::UidEscalation | EventKind::CommitCreds) => {
            format!(
                "CredGuard 高危告警: 检测到提权 ({} -> {})",
                event.old_uid, event.new_uid
            )
        }
        (LocaleKind::ZhTw, EventKind::UidEscalation | EventKind::CommitCreds) => {
            format!(
                "CredGuard 高危告警: 偵測到權限提升 ({} -> {})",
                event.old_uid, event.new_uid
            )
        }
        (LocaleKind::En, EventKind::UidEscalation | EventKind::CommitCreds) => {
            format!(
                "CredGuard Critical: Privilege escalation ({} -> {})",
                event.old_uid, event.new_uid
            )
        }
        (LocaleKind::ZhCn, EventKind::CapEscalation) => {
            format!(
                "CredGuard 高危告警: 非 UID 能力提权 (UID {})",
                event.old_uid
            )
        }
        (LocaleKind::ZhTw, EventKind::CapEscalation) => {
            format!(
                "CredGuard 高危告警: 非 UID 能力權限提升 (UID {})",
                event.old_uid
            )
        }
        (LocaleKind::En, EventKind::CapEscalation) => {
            format!(
                "CredGuard Critical: Capability escalation (UID {})",
                event.old_uid
            )
        }
        (LocaleKind::ZhCn, EventKind::SeccompBypass) => {
            format!(
                "CredGuard 高危告警: Seccomp 过滤被绕过 (UID {})",
                event.old_uid
            )
        }
        (LocaleKind::ZhTw, EventKind::SeccompBypass) => {
            format!(
                "CredGuard 高危告警: Seccomp 過濾遭繞過 (UID {})",
                event.old_uid
            )
        }
        (LocaleKind::En, EventKind::SeccompBypass) => {
            format!(
                "CredGuard Critical: Seccomp filter bypassed (UID {})",
                event.old_uid
            )
        }
        (LocaleKind::ZhCn, EventKind::ModuleLoad) => "CredGuard 高危告警: 内核模块加载".to_string(),
        (LocaleKind::ZhTw, EventKind::ModuleLoad) => "CredGuard 高危告警: 核心模組載入".to_string(),
        (LocaleKind::En, EventKind::ModuleLoad) => {
            "CredGuard Critical: Kernel module load".to_string()
        }
        (LocaleKind::ZhCn, EventKind::SelinuxWriteEnforce) => {
            "CredGuard 高危告警: SELinux 状态被修改".to_string()
        }
        (LocaleKind::ZhTw, EventKind::SelinuxWriteEnforce) => {
            "CredGuard 高危告警: SELinux 狀態被修改".to_string()
        }
        (LocaleKind::En, EventKind::SelinuxWriteEnforce) => {
            "CredGuard Critical: SELinux enforce modified".to_string()
        }
        (LocaleKind::ZhCn, EventKind::PrivilegedExec) => {
            format!(
                "CredGuard 高危告警: 异常特权执行 ({})",
                reason.unwrap_or("suspicious")
            )
        }
        (LocaleKind::ZhTw, EventKind::PrivilegedExec) => {
            format!(
                "CredGuard 高危告警: 異常特權執行 ({})",
                reason.unwrap_or("suspicious")
            )
        }
        (LocaleKind::En, EventKind::PrivilegedExec) => {
            format!(
                "CredGuard Critical: Suspicious privileged exec ({})",
                reason.unwrap_or("suspicious")
            )
        }
        (LocaleKind::ZhCn, EventKind::KtlsAttach) => {
            "CredGuard 高危告警: 检测到 kTLS 挂载".to_string()
        }
        (LocaleKind::ZhTw, EventKind::KtlsAttach) => {
            "CredGuard 高危告警: 偵測到 kTLS 掛載".to_string()
        }
        (LocaleKind::En, EventKind::KtlsAttach) => {
            "CredGuard Critical: kTLS socket attach detected".to_string()
        }
        (LocaleKind::ZhCn, _) => format!("CredGuard 事件: {}", kind.as_str()),
        (LocaleKind::ZhTw, _) => format!("CredGuard 事件: {}", kind.as_str()),
        (LocaleKind::En, _) => format!("CredGuard Event: {}", kind.as_str()),
    };
    let first_fd = snapshot
        .notable_fds
        .as_ref()
        .and_then(|fds| fds.first())
        .cloned();
    let fd_hint = first_fd
        .as_ref()
        .map(|f| format!(" | fd={f}"))
        .unwrap_or_default();
    let cap_hint = match (cap_old, cap_new) {
        (Some(old), Some(new)) => format!(" | cap={old}->{new}"),
        _ => String::new(),
    };
    let body = format!(
        "PID {} ({comm}) UID {}->{} | exe={exe}{cap_hint}{fd_hint}",
        event.pid, event.old_uid, event.new_uid
    );
    let meta = NotifyMeta {
        reason: reason.map(String::from),
        pid: Some(event.pid),
        old_uid: Some(event.old_uid),
        new_uid: Some(event.new_uid),
        comm: Some(comm.to_string()),
        exe: snapshot.exe.clone(),
        extra_path: first_fd,
        event_id: None,
    };
    (title, body, meta)
}

fn log_selinux_transition(
    logger: &mut JsonlLogger,
    notifier: &mut Notifier,
    locale: LocaleKind,
    transition: SelinuxTransition,
) {
    warn!("SELinux state event: {}", transition.as_event_str());
    let severity = transition.severity();
    let event_id = logger.next_event_id();
    if severity == "critical" {
        let (title, body) = match locale {
            LocaleKind::ZhCn => (
                "CredGuard 高危告警: SELinux 已降级为 Permissive".to_string(),
                format!(
                    "检测到事件 {}，内核强访问控制已失效。",
                    transition.as_event_str()
                ),
            ),
            LocaleKind::ZhTw => (
                "CredGuard 高危告警: SELinux 已降級為 Permissive".to_string(),
                format!(
                    "偵測到事件 {}，核心強制存取控制已失效。",
                    transition.as_event_str()
                ),
            ),
            LocaleKind::En => (
                "CredGuard Critical: SELinux dropped to Permissive".to_string(),
                format!(
                    "Detected event {}; mandatory access control is no longer enforcing.",
                    transition.as_event_str()
                ),
            ),
        };
        notifier.notify(
            transition.as_event_str(),
            severity,
            title,
            body,
            NotifyMeta {
                event_id: Some(event_id.clone()),
                ..Default::default()
            },
        );
    }
    let record = LogRecord {
        event_id: Some(event_id),
        unix_ts_ms: unix_ts_ms(),
        ktime_ns: None,
        severity,
        event: transition.as_event_str(),
        reason: None,
        pid: None,
        tid: None,
        old_uid: None,
        new_uid: None,
        old_cred: None,
        new_cred: None,
        real_cred_uid: None,
        cred_overridden: None,
        tid_root_origin: None,
        gid: None,
        comm: None,
        suppressed: false,
        allow_source: None,
        matched_rule: None,
        suppressed_repeats: None,
        selinux_enforce: None,
        cap_old: None,
        cap_new: None,
        target_pid: None,
        aux_path: None,
        integrity: None,
        sysctl: None,
        diag: None,
        proc: None,
    };
    if let Err(err) = logger.write_record(&record) {
        error!("Failed to write SELinux transition record: {err}");
    }
}

fn log_umh_tamper(
    logger: &mut JsonlLogger,
    notifier: &mut Notifier,
    locale: LocaleKind,
    violation: SysctlViolation,
) {
    warn!(
        "ALERT [usermodehelper_tamper] path={} expected={:?} actual={:?}",
        violation.path, violation.expected_value, violation.actual_value
    );
    let event_id = logger.next_event_id();
    let (title, body) = match locale {
        LocaleKind::ZhCn => (
            format!(
                "CredGuard 高危告警: UMH 内核参数被篡改 ({})",
                violation.path
            ),
            format!(
                "偏离基线: {} -> {}",
                violation.expected_value, violation.actual_value
            ),
        ),
        LocaleKind::ZhTw => (
            format!(
                "CredGuard 高危告警: UMH 核心參數遭竄改 ({})",
                violation.path
            ),
            format!(
                "偏離基線: {} -> {}",
                violation.expected_value, violation.actual_value
            ),
        ),
        LocaleKind::En => (
            format!(
                "CredGuard Critical: Usermodehelper sysctl tampered ({})",
                violation.path
            ),
            format!(
                "Baseline mismatch: {} -> {}",
                violation.expected_value, violation.actual_value
            ),
        ),
    };
    notifier.notify(
        "usermodehelper_tamper",
        "critical",
        title,
        body,
        NotifyMeta {
            reason: Some("sysctl_umh_changed".to_string()),
            extra_path: Some(violation.path.clone()),
            event_id: Some(event_id.clone()),
            ..Default::default()
        },
    );
    let record = LogRecord {
        event_id: Some(event_id),
        unix_ts_ms: unix_ts_ms(),
        ktime_ns: None,
        severity: "critical",
        event: "usermodehelper_tamper",
        reason: Some("sysctl_umh_changed"),
        pid: None,
        tid: None,
        old_uid: None,
        new_uid: None,
        old_cred: None,
        new_cred: None,
        real_cred_uid: None,
        cred_overridden: None,
        tid_root_origin: None,
        gid: None,
        comm: None,
        suppressed: false,
        allow_source: None,
        matched_rule: None,
        suppressed_repeats: None,
        selinux_enforce: None,
        cap_old: None,
        cap_new: None,
        target_pid: None,
        aux_path: Some(violation.path.clone()),
        integrity: None,
        sysctl: Some(violation),
        diag: None,
        proc: None,
    };
    if let Err(err) = logger.write_record(&record) {
        error!("Failed to write UMH tamper record: {err}");
    }
}

fn log_root_persistence_tamper(
    logger: &mut JsonlLogger,
    notifier: &mut Notifier,
    locale: LocaleKind,
    path: String,
    action: &'static str,
) {
    warn!("ALERT [root_persistence_tamper] action={action} path={path}");
    let event_id = logger.next_event_id();
    let (title, body) = match locale {
        LocaleKind::ZhCn => (
            "CredGuard 高危告警: /data/adb Root 持久化配置被修改".to_string(),
            format!("操作={action} | 路径={path}"),
        ),
        LocaleKind::ZhTw => (
            "CredGuard 高危告警: /data/adb Root 持久化設定遭修改".to_string(),
            format!("操作={action} | 路徑={path}"),
        ),
        LocaleKind::En => (
            "CredGuard Critical: /data/adb Root persistence tampered".to_string(),
            format!("action={action} | path={path}"),
        ),
    };
    notifier.notify(
        "root_persistence_tamper",
        "critical",
        title,
        body,
        NotifyMeta {
            reason: Some(action.to_string()),
            extra_path: Some(path.clone()),
            event_id: Some(event_id.clone()),
            ..Default::default()
        },
    );
    let record = LogRecord {
        event_id: Some(event_id),
        unix_ts_ms: unix_ts_ms(),
        ktime_ns: None,
        severity: "critical",
        event: "root_persistence_tamper",
        reason: Some(action),
        pid: None,
        tid: None,
        old_uid: None,
        new_uid: None,
        old_cred: None,
        new_cred: None,
        real_cred_uid: None,
        cred_overridden: None,
        tid_root_origin: None,
        gid: None,
        comm: None,
        suppressed: false,
        allow_source: None,
        matched_rule: None,
        suppressed_repeats: None,
        selinux_enforce: None,
        cap_old: None,
        cap_new: None,
        target_pid: None,
        aux_path: Some(path),
        integrity: None,
        sysctl: None,
        diag: None,
        proc: None,
    };
    if let Err(err) = logger.write_record(&record) {
        error!("Failed to write root persistence tamper record: {err}");
    }
}

fn log_module_config_changed(logger: &mut JsonlLogger, path: String, action: &'static str) {
    info!("AUDIT [module_config_changed] action={action} path={path}");
    let record = LogRecord {
        event_id: Some(logger.next_event_id()),
        unix_ts_ms: unix_ts_ms(),
        ktime_ns: None,
        severity: "info",
        event: "module_config_changed",
        reason: Some(action),
        pid: None,
        tid: None,
        old_uid: None,
        new_uid: None,
        old_cred: None,
        new_cred: None,
        real_cred_uid: None,
        cred_overridden: None,
        tid_root_origin: None,
        gid: None,
        comm: None,
        suppressed: false,
        allow_source: None,
        matched_rule: None,
        suppressed_repeats: None,
        selinux_enforce: None,
        cap_old: None,
        cap_new: None,
        target_pid: None,
        aux_path: Some(path),
        integrity: None,
        sysctl: None,
        diag: None,
        proc: None,
    };
    if let Err(err) = logger.write_record(&record) {
        error!("Failed to write module config change record: {err}");
    }
}

fn log_root_grant_changed(
    logger: &mut JsonlLogger,
    notifier: &mut Notifier,
    locale: LocaleKind,
    diff: RootGrantDiff,
    trigger_path: Option<&str>,
) {
    warn!(
        "WARN [root_grant_changed] app_id={} pkg={} source={} trigger={:?}",
        diff.app_id, diff.package, diff.source, trigger_path
    );
    let event_id = logger.next_event_id();
    let (title, body) = match locale {
        LocaleKind::ZhCn => (
            format!("CredGuard 审计告警: 新增 Root 授权 ({})", diff.package),
            format!(
                "UID {} 新增至白名单 ({}){}",
                diff.app_id,
                diff.source,
                trigger_path
                    .map(|p| format!(" | path={p}"))
                    .unwrap_or_default()
            ),
        ),
        LocaleKind::ZhTw => (
            format!("CredGuard 稽核告警: 新增 Root 授權 ({})", diff.package),
            format!(
                "UID {} 新增至白名單 ({}){}",
                diff.app_id,
                diff.source,
                trigger_path
                    .map(|p| format!(" | path={p}"))
                    .unwrap_or_default()
            ),
        ),
        LocaleKind::En => (
            format!("CredGuard Audit: New Root grant ({})", diff.package),
            format!(
                "UID {} added via {}{}",
                diff.app_id,
                diff.source,
                trigger_path
                    .map(|p| format!(" | path={p}"))
                    .unwrap_or_default()
            ),
        ),
    };
    notifier.notify(
        "root_grant_changed",
        "warn",
        title,
        body,
        NotifyMeta {
            reason: Some(diff.source.to_string()),
            old_uid: Some(diff.app_id),
            new_uid: Some(0),
            comm: Some(diff.package.clone()),
            extra_path: trigger_path.map(String::from),
            event_id: Some(event_id.clone()),
            ..Default::default()
        },
    );
    let record = LogRecord {
        event_id: Some(event_id),
        unix_ts_ms: unix_ts_ms(),
        ktime_ns: None,
        severity: "warn",
        event: "root_grant_changed",
        reason: Some(diff.source),
        pid: None,
        tid: None,
        old_uid: Some(diff.app_id),
        new_uid: Some(0),
        old_cred: None,
        new_cred: None,
        real_cred_uid: None,
        cred_overridden: None,
        tid_root_origin: None,
        gid: None,
        comm: Some(diff.package),
        suppressed: false,
        allow_source: None,
        matched_rule: None,
        suppressed_repeats: None,
        selinux_enforce: None,
        cap_old: None,
        cap_new: None,
        target_pid: None,
        aux_path: trigger_path.map(String::from),
        integrity: None,
        sysctl: None,
        diag: None,
        proc: None,
    };
    if let Err(err) = logger.write_record(&record) {
        error!("Failed to write root grant diff record: {err}");
    }
}

fn log_integrity_violation(
    logger: &mut JsonlLogger,
    notifier: &mut Notifier,
    locale: LocaleKind,
    violation: IntegrityViolation,
    pid: Option<u32>,
) {
    warn!(
        "ALERT [file_integrity_mismatch] path={} expected={} actual={} pid={:?}",
        violation.path, violation.expected_sha256, violation.actual_sha256, pid
    );
    let exp_short = &violation.expected_sha256[..12.min(violation.expected_sha256.len())];
    let act_short = &violation.actual_sha256[..12.min(violation.actual_sha256.len())];
    let event_id = logger.next_event_id();
    let (title, body) = match locale {
        LocaleKind::ZhCn => (
            format!("CredGuard 高危告警: 系统文件被篡改 ({})", violation.path),
            format!("SHA-256 偏离基线: {exp_short} -> {act_short}"),
        ),
        LocaleKind::ZhTw => (
            format!("CredGuard 高危告警: 系統檔案遭竄改 ({})", violation.path),
            format!("SHA-256 偏離基線: {exp_short} -> {act_short}"),
        ),
        LocaleKind::En => (
            format!(
                "CredGuard Critical: System file tampered ({})",
                violation.path
            ),
            format!("SHA-256 baseline mismatch: {exp_short} -> {act_short}"),
        ),
    };
    notifier.notify(
        "file_integrity_mismatch",
        "critical",
        title,
        body,
        NotifyMeta {
            reason: Some("sha256_baseline_changed".to_string()),
            pid,
            extra_path: Some(violation.path.clone()),
            event_id: Some(event_id.clone()),
            ..Default::default()
        },
    );
    let record = LogRecord {
        event_id: Some(event_id),
        unix_ts_ms: unix_ts_ms(),
        ktime_ns: None,
        severity: "critical",
        event: "file_integrity_mismatch",
        reason: Some("sha256_baseline_changed"),
        pid,
        tid: None,
        old_uid: None,
        new_uid: None,
        old_cred: None,
        new_cred: None,
        real_cred_uid: None,
        cred_overridden: None,
        tid_root_origin: None,
        gid: None,
        comm: None,
        suppressed: false,
        allow_source: None,
        matched_rule: None,
        suppressed_repeats: None,
        selinux_enforce: None,
        cap_old: None,
        cap_new: None,
        target_pid: None,
        aux_path: None,
        integrity: Some(violation),
        sysctl: None,
        diag: None,
        proc: None,
    };
    if let Err(err) = logger.write_record(&record) {
        error!("Failed to write integrity violation record: {err}");
    }
}

fn attach_probes(bpf: &mut Ebpf, config: &Config) -> anyhow::Result<(bool, usize)> {
    attach_tracepoint(bpf, "sched_process_fork", "sched", "sched_process_fork")?;
    attach_tracepoint(bpf, "sched_process_exec", "sched", "sched_process_exec")?;
    attach_tracepoint(bpf, "sched_process_exit", "sched", "sched_process_exit")?;

    let mut hooks = 3;
    hooks += usize::from(try_attach_kprobe(
        bpf,
        "kp_commit_creds",
        "commit_creds",
        "kprobe",
    ));

    if config.effective_watch_raw_sys_exit() {
        if let Err(err) = attach_tracepoint(bpf, "sys_exit_all", "raw_syscalls", "sys_exit") {
            warn!("Failed to attach raw_syscalls/sys_exit (continuing): {err:#}");
        } else {
            hooks += 1;
        }
    }

    if config.watch_module_load {
        hooks += usize::from(try_attach_kprobe(
            bpf,
            "kp_init_module",
            "__arm64_sys_init_module",
            "kprobe",
        ));
        hooks += usize::from(try_attach_kprobe(
            bpf,
            "kp_finit_module",
            "__arm64_sys_finit_module",
            "kprobe",
        ));
        if let Err(err) = attach_tracepoint(bpf, "tp_module_load", "module", "module_load") {
            warn!("Failed to attach module/module_load (continuing): {err:#}");
        } else {
            hooks += 1;
        }
    }

    let mut selinux_kprobe_attached = false;
    if config.watch_selinux_write {
        if try_attach_kprobe(bpf, "kp_sel_write_enforce", "sel_write_enforce", "kprobe") {
            selinux_kprobe_attached = true;
            hooks += 1;
        }
        if try_attach_kprobe(
            bpf,
            "kp_selinux_setenforce",
            "selinux_status_update_setenforce",
            "kprobe",
        ) {
            selinux_kprobe_attached = true;
            hooks += 1;
        }
    }

    if config.watch_ktls {
        hooks += usize::from(try_attach_kprobe(bpf, "kp_tls_init", "tls_init", "kprobe"));
        hooks += usize::from(try_attach_kprobe(
            bpf,
            "kp_tcp_set_ulp",
            "tcp_set_ulp",
            "kprobe",
        ));
    }

    for syscall in &config.watched_syscalls {
        let Some((prog_name, sym_name)) = syscall_kprobe_spec(syscall) else {
            warn!("Unknown watched_syscalls entry '{syscall}', skipping");
            continue;
        };
        hooks += usize::from(try_attach_kprobe(bpf, prog_name, sym_name, "kprobe"));
    }

    Ok((selinux_kprobe_attached, hooks))
}

fn try_attach_kprobe(bpf: &mut Ebpf, prog_name: &str, fn_name: &str, kind_label: &str) -> bool {
    match attach_kprobe(bpf, prog_name, fn_name, kind_label) {
        Ok(()) => true,
        Err(err) => {
            warn!("Failed to attach {kind_label}/{fn_name} (continuing): {err:#}");
            false
        }
    }
}

fn attach_tracepoint(
    bpf: &mut Ebpf,
    prog_name: &str,
    category: &str,
    tp_name: &str,
) -> anyhow::Result<()> {
    let prog: &mut TracePoint = bpf
        .program_mut(prog_name)
        .with_context(|| format!("missing tracepoint program '{prog_name}'"))?
        .try_into()
        .with_context(|| format!("program '{prog_name}' is not a TracePoint"))?;
    prog.load()
        .with_context(|| format!("failed to load tracepoint '{prog_name}'"))?;
    prog.attach(category, tp_name)
        .with_context(|| format!("failed to attach {category}/{tp_name}"))?;
    info!("Attached tracepoint {category}/{tp_name}");
    Ok(())
}

fn attach_kprobe(
    bpf: &mut Ebpf,
    prog_name: &str,
    fn_name: &str,
    kind_label: &str,
) -> anyhow::Result<()> {
    let prog: &mut KProbe = bpf
        .program_mut(prog_name)
        .with_context(|| format!("missing {kind_label} program '{prog_name}'"))?
        .try_into()
        .with_context(|| format!("program '{prog_name}' is not a KProbe"))?;
    prog.load()
        .with_context(|| format!("failed to load {kind_label} '{prog_name}'"))?;
    prog.attach(fn_name, 0)
        .with_context(|| format!("failed to attach {kind_label}/{fn_name}"))?;
    info!("Attached {kind_label}/{fn_name}");
    Ok(())
}

fn syscall_kprobe_spec(syscall: &str) -> Option<(&'static str, &'static str)> {
    match syscall {
        "io_uring_setup" => Some(("kp_io_uring_setup", "__arm64_sys_io_uring_setup")),
        "userfaultfd" => Some(("kp_userfaultfd", "__arm64_sys_userfaultfd")),
        "bpf" => Some(("kp_bpf", "__arm64_sys_bpf")),
        "ptrace" => Some(("kp_ptrace", "__arm64_sys_ptrace")),
        "memfd_create" => Some(("kp_memfd_create", "__arm64_sys_memfd_create")),
        "perf_event_open" => Some(("kp_perf_event_open", "__arm64_sys_perf_event_open")),
        "unshare" => Some(("kp_unshare", "__arm64_sys_unshare")),
        "splice" => Some(("kp_splice", "__arm64_sys_splice")),
        _ => None,
    }
}

fn comm_to_string(comm: &[u8]) -> String {
    let len = comm.iter().position(|&b| b == 0).unwrap_or(comm.len());
    String::from_utf8_lossy(&comm[..len]).into_owned()
}

fn unix_ts_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn bump_memlock_rlimit() {
    let rlim = libc::rlimit {
        rlim_cur: libc::RLIM_INFINITY,
        rlim_max: libc::RLIM_INFINITY,
    };
    // SAFETY: valid `rlimit` struct pointer passed to `setrlimit`.
    let rc = unsafe { libc::setrlimit(libc::RLIMIT_MEMLOCK, &rlim) };
    if rc != 0 {
        warn!(
            "Failed to raise RLIMIT_MEMLOCK (continuing): {}",
            std::io::Error::last_os_error()
        );
    }
}

fn parse_args() -> anyhow::Result<Option<CliArgs>> {
    let mut config = PathBuf::from(DEFAULT_CONFIG_PATH);
    let mut bpf = PathBuf::from(DEFAULT_BPF_PATH);
    let mut log = PathBuf::from(DEFAULT_LOG_PATH);
    let mut check_env = false;
    let mut env_info_json = false;
    let mut validate_config = false;
    let mut dump_config_json = false;
    let mut list_auto_allow_json = false;
    let mut write_config_json = None;
    let mut test_notify = false;
    let mut reset_baseline = false;

    let mut args = std::env::args().skip(1);
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--config" => {
                let val = args.next().context("--config requires a path")?;
                config = PathBuf::from(val);
            }
            "--bpf" => {
                let val = args.next().context("--bpf requires a path")?;
                bpf = PathBuf::from(val);
            }
            "--log" => {
                let val = args.next().context("--log requires a path")?;
                log = PathBuf::from(val);
            }
            "--lock-events-fd9" => {
                logger::lock_inherited_fd9(&log)?;
                return Ok(None);
            }
            "--env-info-json" => env_info_json = true,
            "--validate-config-json" => validate_config = true,
            "--check-env" => check_env = true,
            "--dump-config-json" => dump_config_json = true,
            "--list-auto-allow-json" => list_auto_allow_json = true,
            "--write-config-json" => {
                let val = args.next().context("--write-config-json requires a path")?;
                write_config_json = Some(PathBuf::from(val));
            }
            "--test-notify" => test_notify = true,
            "--reset-baseline" => reset_baseline = true,
            "--version" | "-V" => {
                println!(
                    "credguard v{} {RELEASE_CHANNEL_BADGE}",
                    env!("CARGO_PKG_VERSION")
                );
                return Ok(None);
            }
            "--help" | "-h" => {
                print_help();
                return Ok(None);
            }
            other => bail!("unknown argument '{other}' (use --help for usage)"),
        }
    }

    Ok(Some(CliArgs {
        config,
        bpf,
        log,
        check_env,
        env_info_json,
        validate_config,
        dump_config_json,
        list_auto_allow_json,
        write_config_json,
        test_notify,
        reset_baseline,
    }))
}

fn print_help() {
    println!(
        "credguard v{} {RELEASE_CHANNEL_BADGE} - observe-only eBPF privilege escalation monitor\n\
         \n\
         USAGE:\n\
           credguard [--config <path>] [--bpf <path>] [--log <path>]\n\
                     [--check-env | --env-info-json | --validate-config-json | --dump-config-json | --list-auto-allow-json | --write-config-json <json> | --test-notify | --reset-baseline]\n\
         \n\
         DEFAULTS:\n\
           --config {DEFAULT_CONFIG_PATH}\n\
           --bpf    {DEFAULT_BPF_PATH}\n\
           --log    {DEFAULT_LOG_PATH}",
        env!("CARGO_PKG_VERSION")
    );
}

fn print_env_report() {
    let tracefs = Path::new("/sys/kernel/tracing").exists()
        || Path::new("/sys/kernel/debug/tracing").exists();
    println!("bpffs (/sys/fs/bpf): {}", Path::new("/sys/fs/bpf").exists());
    println!("tracefs: {tracefs}");
    println!(
        "btf (/sys/kernel/btf/vmlinux): {}",
        Path::new(VMLINUX_BTF_PATH).exists()
    );
    match KernelOffsets::from_btf_path(Path::new(VMLINUX_BTF_PATH)) {
        Ok(off) => println!(
            "btf_offsets: ok (cred.usage=+{0}, cred.uid=+{1}, cred.suid=+{2}, cred.euid=+{3}, cred.fsuid=+{4}, cred.cap_eff={5:?}, cred.user_ns={6:?}, task.real_cred=+{7}, task.cred=+{8}, task.seccomp={9:?})",
            off.cred_usage,
            off.cred_uid,
            off.cred_suid,
            off.cred_euid,
            off.cred_fsuid,
            off.cred_cap_effective,
            off.cred_user_ns,
            off.task_real_cred,
            off.task_cred,
            off.task_seccomp
        ),
        Err(err) => println!("btf_offsets: unavailable ({err})"),
    }
    let lsm = fs::read_to_string("/sys/kernel/security/lsm")
        .map(|s| s.trim().to_string())
        .unwrap_or_else(|e| format!("unreadable ({e})"));
    println!("lsm (/sys/kernel/security/lsm): {lsm}");
    let enforce = read_enforce_file(Path::new(SELINUX_ENFORCE_PATH))
        .map(|v| v.to_string())
        .unwrap_or_else(|| "unreadable".to_string());
    println!("selinux enforce ({SELINUX_ENFORCE_PATH}): {enforce}");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rate_limiter_suppresses_non_bypassed_events_only() {
        let mut limiter = RateLimiter::new(10, true);
        let t0 = Instant::now();
        let mut comm = [0u8; MAX_COMM_LEN];
        comm[..7].copy_from_slice(b"exploit");

        for i in 0..5 {
            for kind in [
                EventKind::ModuleLoad,
                EventKind::CapEscalation,
                EventKind::SeccompBypass,
            ] {
                assert!(matches!(
                    limiter.check(kind, 1234, 10_000, comm, t0 + Duration::from_secs(i)),
                    RateLimitOutcome::Emit {
                        skipped_since_last: 0
                    }
                ));
            }
        }

        for kind in [EventKind::SyscallPtrace, EventKind::KtlsAttach] {
            assert!(matches!(
                limiter.check(kind, 1234, 10_000, comm, t0),
                RateLimitOutcome::Emit {
                    skipped_since_last: 0
                }
            ));
            assert!(matches!(
                limiter.check(kind, 5678, 10_000, comm, t0 + Duration::from_secs(2)),
                RateLimitOutcome::Drop
            ));
            assert!(matches!(
                limiter.check(kind, 9999, 10_000, comm, t0 + Duration::from_secs(11)),
                RateLimitOutcome::Emit {
                    skipped_since_last: 1
                }
            ));
        }
    }

    #[test]
    fn comm_decodes_nul_terminated_bytes() {
        let mut buf = [0u8; 16];
        buf[..7].copy_from_slice(b"exploit");
        assert_eq!(comm_to_string(&buf), "exploit");

        let full = *b"0123456789abcdef";
        assert_eq!(comm_to_string(&full), "0123456789abcdef");
    }

    #[test]
    fn release_channel_badge_is_valid_neuro_channel() {
        assert!(
            matches!(
                RELEASE_CHANNEL_BADGE,
                "[A]" | "[C]" | "[M]" | "[D]" | "[E]" | "[S]"
            ),
            "unexpected Neuro-Channel badge: {RELEASE_CHANNEL_BADGE}"
        );
    }

    #[test]
    fn cred_diag_record_decodes_reasons_and_hex_ptrs() {
        let diag = CredDiag {
            old_cred_ptr: 0xffff_0001_2345_6780,
            new_cred_ptr: 0xffff_0001_2345_6800,
            old_user_ns: 0xffff_8000_0000_1000,
            new_user_ns: 0x0000_0000_0000_0001,
            new_usage: 0x100_0000,
            regs: [1, 2, 3, 4],
            diag_reason: DIAG_REASON_BAD_PTR
                | DIAG_REASON_READ_FAIL
                | DIAG_REASON_BAD_USAGE
                | DIAG_REASON_BAD_USER_NS
                | DIAG_REASON_BAD_UID,
            read_err: -14,
        };
        let rec = CredDiagRecord::from_diag(&diag);
        assert_eq!(
            rec.reasons,
            vec![
                "bad_ptr",
                "read_fail",
                "bad_usage",
                "bad_user_ns",
                "bad_uid"
            ]
        );
        assert_eq!(rec.old_cred_ptr, "0xffff000123456780");
        assert_eq!(rec.new_cred_ptr, "0xffff000123456800");
        assert_eq!(rec.old_user_ns, "0xffff800000001000");
        assert_eq!(rec.new_user_ns, "0x0000000000000001");
        assert_eq!(rec.new_usage, 0x100_0000);
        assert_eq!(
            rec.regs,
            [
                "0x0000000000000001".to_string(),
                "0x0000000000000002".to_string(),
                "0x0000000000000003".to_string(),
                "0x0000000000000004".to_string(),
            ]
        );
        assert_eq!(rec.read_err, -14);
    }

    #[test]
    fn log_record_serializes_p0_aux_fields_when_present() {
        let rec = LogRecord {
            event_id: Some("1a-1".to_string()),
            unix_ts_ms: 1_700_000_000_000,
            ktime_ns: Some(1234),
            severity: "critical",
            event: EventKind::CapEscalation.as_str(),
            reason: Some("dangerous_cap_gained"),
            pid: Some(4242),
            tid: Some(4242),
            old_uid: Some(10_450),
            new_uid: Some(10_450),
            old_cred: None,
            new_cred: None,
            real_cred_uid: None,
            cred_overridden: None,
            tid_root_origin: None,
            gid: Some(10_450),
            comm: Some("exploit".to_string()),
            suppressed: false,
            allow_source: None,
            matched_rule: None,
            suppressed_repeats: None,
            selinux_enforce: None,
            cap_old: Some("0x0000000000000000".to_string()),
            cap_new: Some("0x0000008000200000".to_string()),
            target_pid: None,
            aux_path: Some("/data/adb/service.d/evil.sh".to_string()),
            integrity: None,
            sysctl: None,
            diag: None,
            proc: None,
        };
        let encoded = serde_json::to_value(&rec).unwrap();
        assert_eq!(encoded["event"], "cap_escalation");
        assert_eq!(encoded["cap_old"], "0x0000000000000000");
        assert_eq!(encoded["cap_new"], "0x0000008000200000");
        assert_eq!(encoded["aux_path"], "/data/adb/service.d/evil.sh");
        assert!(encoded.get("target_pid").is_none());

        let cfg_rec = LogRecord {
            event_id: Some("1a-2".to_string()),
            unix_ts_ms: 1_700_000_000_001,
            ktime_ns: None,
            severity: "info",
            event: "module_config_changed",
            reason: Some("modified"),
            pid: None,
            tid: None,
            old_uid: None,
            new_uid: None,
            old_cred: None,
            new_cred: None,
            real_cred_uid: None,
            cred_overridden: None,
            tid_root_origin: None,
            gid: None,
            comm: None,
            suppressed: false,
            allow_source: None,
            matched_rule: None,
            suppressed_repeats: None,
            selinux_enforce: None,
            cap_old: None,
            cap_new: None,
            target_pid: None,
            aux_path: Some("/data/adb/modules/zygisksu/module.prop".to_string()),
            integrity: None,
            sysctl: None,
            diag: None,
            proc: None,
        };
        let cfg_encoded = serde_json::to_value(&cfg_rec).unwrap();
        assert_eq!(cfg_encoded["severity"], "info");
        assert_eq!(cfg_encoded["event"], "module_config_changed");
        assert_eq!(cfg_encoded["reason"], "modified");
        assert_eq!(
            cfg_encoded["aux_path"],
            "/data/adb/modules/zygisksu/module.prop"
        );
    }
}
