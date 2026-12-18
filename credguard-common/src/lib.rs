#![cfg_attr(not(test), no_std)]

use core::mem::{align_of, size_of};

/// Maximum task comm length matching Linux `TASK_COMM_LEN`.
pub const MAX_COMM_LEN: usize = 16;

/// Android multi-user UID offset (`AID_USER_OFFSET`).
pub const AID_USER_OFFSET: u32 = 100_000;

/// Android system UID (`AID_SYSTEM`).
pub const AID_SYSTEM: u32 = 1_000;

/// Android ADB shell UID (`AID_SHELL`).
pub const AID_SHELL: u32 = 2_000;

/// Start of regular Android application UIDs (`AID_APP_START`).
pub const AID_APP_START: u32 = 10_000;

/// Isolated app sandbox range (`AID_ISOLATED_START..=AID_ISOLATED_END`).
pub const AID_ISOLATED_START: u32 = 90_000;
pub const AID_ISOLATED_END: u32 = 99_999;

/// Number of `u32` slots in the eBPF `CONFIG` array map.
pub const CFG_LEN: usize = 4;
pub const CFG_IDX_FLAGS: u32 = 0;
pub const CFG_IDX_UID_MIN: u32 = 1;
pub const CFG_IDX_UID_MAX: u32 = 2;
pub const CFG_IDX_TARGET_UID_MAX: u32 = 3;

/// Runtime bitflags stored in eBPF `CONFIG[0]`.
pub const CFG_FLAG_WATCH_SHELL: u32 = 1 << 0;
pub const CFG_FLAG_WATCH_SYSTEM: u32 = 1 << 1;
pub const CFG_FLAG_WATCH_ISOLATED: u32 = 1 << 2;

/// Configurable UID range and privilege-escalation boundary evaluated inside eBPF probes.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct UidFilter {
    pub flags: u32,
    pub uid_min: u32,
    pub uid_max: u32,
    pub target_uid_max: u32,
}

impl UidFilter {
    #[inline]
    pub const fn default_filter() -> Self {
        Self {
            flags: CFG_FLAG_WATCH_SHELL | CFG_FLAG_WATCH_ISOLATED,
            uid_min: AID_APP_START,
            uid_max: AID_ISOLATED_END,
            target_uid_max: AID_APP_START - 1,
        }
    }

    #[inline]
    pub const fn watch_shell(&self) -> bool {
        (self.flags & CFG_FLAG_WATCH_SHELL) != 0
    }

    #[inline]
    pub const fn watch_system(&self) -> bool {
        (self.flags & CFG_FLAG_WATCH_SYSTEM) != 0
    }

    #[inline]
    pub const fn watch_isolated(&self) -> bool {
        (self.flags & CFG_FLAG_WATCH_ISOLATED) != 0
    }

    /// Returns `true` if `uid` falls within the configured monitored source scope.
    #[inline]
    pub const fn is_tracked(&self, uid: u32) -> bool {
        let app_id = uid % AID_USER_OFFSET;
        if app_id == AID_SHELL {
            return self.watch_shell();
        }
        if app_id == AID_SYSTEM {
            return self.watch_system();
        }
        if app_id >= AID_ISOLATED_START && app_id <= AID_ISOLATED_END {
            return self.watch_isolated() && app_id >= self.uid_min && app_id <= self.uid_max;
        }
        app_id >= self.uid_min && app_id <= self.uid_max
    }

    /// Returns `true` when a tracked source UID drops into a higher-privilege target UID
    /// (`new_app <= target_uid_max && new_app < old_app`).
    #[inline]
    pub const fn is_escalation(&self, old_uid: u32, new_uid: u32) -> bool {
        if !self.is_tracked(old_uid) {
            return false;
        }
        let old_app = old_uid % AID_USER_OFFSET;
        let new_app = new_uid % AID_USER_OFFSET;
        new_app <= self.target_uid_max && new_app < old_app
    }
}

/// Returns `true` if `uid` belongs to an untrusted Android app/isolated sandbox
/// in any Android user profile (`uid % 100_000 >= 10_000`).
#[inline]
pub const fn is_app_uid(uid: u32) -> bool {
    (uid % AID_USER_OFFSET) >= AID_APP_START
}

/// Returns `true` when an app UID transitions to a non-app privileged/system UID
/// (e.g., `root` = 0, `system` = 1000, `shell` = 2000).
#[inline]
pub const fn is_escalation(old_uid: u32, new_uid: u32) -> bool {
    is_app_uid(old_uid) && !is_app_uid(new_uid)
}

/// Event kinds emitted from eBPF probes to the userspace daemon.
#[repr(u32)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum EventKind {
    /// UID dropped from a tracked UID to a privileged UID observed on fork/exec/sys_exit.
    UidEscalation = 1,
    /// Tracked UID escalated immediately across `commit_creds()`.
    CommitCreds = 2,
    /// Kernel module load attempted (`init_module` / `finit_module` / `module_load`).
    ModuleLoad = 3,
    /// SELinux enforcing mode changed in kernel (`sel_write_enforce` / `setenforce`).
    SelinuxWriteEnforce = 4,
    /// Process with `uid == 0` executed a new binary (`sched_process_exec`).
    PrivilegedExec = 5,
    /// Kernel TLS (`kTLS`) initialized on a socket (`tls_init` / `tcp_set_ulp`).
    KtlsAttach = 6,
    /// Tracked UID invoked `io_uring_setup`.
    SyscallIoUringSetup = 10,
    /// Tracked UID invoked `userfaultfd`.
    SyscallUserfaultfd = 11,
    /// Tracked UID invoked `bpf`.
    SyscallBpf = 12,
    /// Tracked UID invoked `ptrace`.
    SyscallPtrace = 13,
    /// Tracked UID invoked `memfd_create`.
    SyscallMemfdCreate = 14,
    /// Tracked UID invoked `perf_event_open`.
    SyscallPerfEventOpen = 15,
    /// Tracked UID invoked `unshare`.
    SyscallUnshare = 16,
    /// Tracked UID invoked `splice`.
    SyscallSplice = 17,
}

impl EventKind {
    /// Converts a raw `u32` discriminant into [`EventKind`].
    #[inline]
    pub const fn from_u32(value: u32) -> Option<Self> {
        match value {
            1 => Some(Self::UidEscalation),
            2 => Some(Self::CommitCreds),
            3 => Some(Self::ModuleLoad),
            4 => Some(Self::SelinuxWriteEnforce),
            5 => Some(Self::PrivilegedExec),
            6 => Some(Self::KtlsAttach),
            10 => Some(Self::SyscallIoUringSetup),
            11 => Some(Self::SyscallUserfaultfd),
            12 => Some(Self::SyscallBpf),
            13 => Some(Self::SyscallPtrace),
            14 => Some(Self::SyscallMemfdCreate),
            15 => Some(Self::SyscallPerfEventOpen),
            16 => Some(Self::SyscallUnshare),
            17 => Some(Self::SyscallSplice),
            _ => None,
        }
    }

    /// Stable snake_case name used in JSONL logs and config allowlists.
    #[inline]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::UidEscalation => "uid_escalation",
            Self::CommitCreds => "commit_creds_escalation",
            Self::ModuleLoad => "module_load",
            Self::SelinuxWriteEnforce => "selinux_write_enforce",
            Self::PrivilegedExec => "privileged_exec",
            Self::KtlsAttach => "ktls_attach",
            Self::SyscallIoUringSetup => "io_uring_setup",
            Self::SyscallUserfaultfd => "userfaultfd",
            Self::SyscallBpf => "bpf",
            Self::SyscallPtrace => "ptrace",
            Self::SyscallMemfdCreate => "memfd_create",
            Self::SyscallPerfEventOpen => "perf_event_open",
            Self::SyscallUnshare => "unshare",
            Self::SyscallSplice => "splice",
        }
    }

    /// Security-critical event kinds (userspace decides whether `PrivilegedExec` is suspicious).
    #[inline]
    pub const fn is_critical(self) -> bool {
        matches!(
            self,
            Self::UidEscalation
                | Self::CommitCreds
                | Self::ModuleLoad
                | Self::SelinuxWriteEnforce
                | Self::KtlsAttach
                | Self::PrivilegedExec
        )
    }

    /// Events that must never be dropped by per-(kind, pid) rate limiting.
    #[inline]
    pub const fn bypass_rate_limit(self) -> bool {
        matches!(
            self,
            Self::UidEscalation
                | Self::CommitCreds
                | Self::ModuleLoad
                | Self::SelinuxWriteEnforce
                | Self::PrivilegedExec
        )
    }

    /// Syscall name matching `kprobe/__arm64_sys_<name>` / `sys_enter_<name>`.
    #[inline]
    pub const fn syscall_name(self) -> Option<&'static str> {
        match self {
            Self::SyscallIoUringSetup => Some("io_uring_setup"),
            Self::SyscallUserfaultfd => Some("userfaultfd"),
            Self::SyscallBpf => Some("bpf"),
            Self::SyscallPtrace => Some("ptrace"),
            Self::SyscallMemfdCreate => Some("memfd_create"),
            Self::SyscallPerfEventOpen => Some("perf_event_open"),
            Self::SyscallUnshare => Some("unshare"),
            Self::SyscallSplice => Some("splice"),
            Self::UidEscalation
            | Self::CommitCreds
            | Self::ModuleLoad
            | Self::SelinuxWriteEnforce
            | Self::PrivilegedExec
            | Self::KtlsAttach => None,
        }
    }
}

/// Fixed-size ring buffer record shared between kernel eBPF probes and userspace.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Event {
    /// Monotonic kernel timestamp from `bpf_ktime_get_ns()`.
    pub ts_ns: u64,
    /// Discriminant of [`EventKind`].
    pub kind: u32,
    /// Thread group ID (`tgid`, userspace PID).
    pub pid: u32,
    /// Kernel thread ID (`pid`, userspace TID).
    pub tid: u32,
    /// Previously observed UID (or current UID for non-UID-change events).
    pub old_uid: u32,
    /// Newly observed UID.
    pub new_uid: u32,
    /// Current GID.
    pub gid: u32,
    /// Task `comm` truncated to 16 bytes.
    pub comm: [u8; MAX_COMM_LEN],
}

const _: () = assert!(size_of::<Event>() == 48);
const _: () = assert!(align_of::<Event>() == 8);

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn event_layout_matches_contract() {
        assert_eq!(size_of::<Event>(), 48);
        assert_eq!(align_of::<Event>(), 8);
    }

    #[test]
    fn app_uid_and_escalation_logic() {
        assert!(!is_app_uid(0));
        assert!(!is_app_uid(1000));
        assert!(!is_app_uid(2000));
        assert!(is_app_uid(10_000));
        assert!(is_app_uid(1_010_234));
        assert!(!is_escalation(0, 10_234));
        assert!(is_escalation(10_234, 0));
    }

    #[test]
    fn uid_filter_respects_ranges_and_flags() {
        let def = UidFilter::default_filter();
        assert!(def.is_tracked(10_234));
        assert!(def.is_tracked(90_001));
        assert!(def.is_tracked(AID_SHELL));
        assert!(!def.is_tracked(AID_SYSTEM));
        assert!(!def.is_tracked(0));

        assert!(!def.is_escalation(0, 10_234));
        assert!(def.is_escalation(10_234, 0));
        assert!(def.is_escalation(10_234, 1000));
        assert!(def.is_escalation(AID_SHELL, 0));

        let custom = UidFilter {
            flags: CFG_FLAG_WATCH_SYSTEM,
            uid_min: 10_200,
            uid_max: 10_500,
            target_uid_max: 0,
        };
        assert!(!custom.is_tracked(10_100));
        assert!(custom.is_tracked(10_300));
        assert!(!custom.is_tracked(90_005));
        assert!(!custom.is_tracked(AID_SHELL));
        assert!(custom.is_tracked(AID_SYSTEM));
        assert!(!custom.is_escalation(10_300, 1000));
        assert!(custom.is_escalation(10_300, 0));
        assert!(custom.is_escalation(AID_SYSTEM, 0));
    }

    #[test]
    fn event_kind_roundtrip() {
        let kinds = [
            EventKind::UidEscalation,
            EventKind::CommitCreds,
            EventKind::ModuleLoad,
            EventKind::SelinuxWriteEnforce,
            EventKind::PrivilegedExec,
            EventKind::KtlsAttach,
            EventKind::SyscallIoUringSetup,
            EventKind::SyscallUserfaultfd,
            EventKind::SyscallBpf,
            EventKind::SyscallPtrace,
            EventKind::SyscallMemfdCreate,
            EventKind::SyscallPerfEventOpen,
            EventKind::SyscallUnshare,
            EventKind::SyscallSplice,
        ];

        for kind in kinds {
            assert_eq!(EventKind::from_u32(kind as u32), Some(kind));
            assert!(!kind.as_str().is_empty());
        }
        assert_eq!(EventKind::from_u32(999), None);
        assert!(EventKind::ModuleLoad.is_critical());
        assert!(EventKind::ModuleLoad.bypass_rate_limit());
        assert!(EventKind::KtlsAttach.is_critical());
        assert!(!EventKind::KtlsAttach.bypass_rate_limit());
        assert!(!EventKind::SyscallSplice.is_critical());
        assert!(!EventKind::SyscallSplice.bypass_rate_limit());
    }
}
