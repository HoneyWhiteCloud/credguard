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

/// Maximum plausible standard Android multi-user profile ID (covers AOSP users, Work
/// Profile, Samsung Dual Messenger 95, Huawei App Twin 128, and Samsung Secure Folder 150).
pub const MAX_SANE_STANDARD_USER_ID: u32 = 150;

/// Maximum plausible standard Android multi-user UID/GID (`0..=15_099_999`, users `0..=150`).
/// Corrupt/misaligned `struct cred` reads (e.g., `0x01010100 = 16_843_008`) fall above this bound.
pub const MAX_SANE_UID: u32 = (MAX_SANE_STANDARD_USER_ID + 1) * AID_USER_OFFSET - 1;

/// OEM App Cloner / Dual Apps Android user profile ID (ColorOS / OxygenOS / MIUI / HyperOS).
pub const OEM_CLONE_USER_ID: u32 = 999;

/// Start of OEM App Cloner UID/GID range (`99_900_000`, user `999`).
pub const OEM_CLONE_UID_MIN: u32 = OEM_CLONE_USER_ID * AID_USER_OFFSET;

/// End of OEM App Cloner UID/GID range (`99_999_999`, user `999`).
pub const OEM_CLONE_UID_MAX: u32 = (OEM_CLONE_USER_ID + 1) * AID_USER_OFFSET - 1;

/// Returns `true` when `id` belongs to a valid standard Android user (`0..=150`) or OEM App Cloner (`999`).
#[inline(always)]
pub const fn is_sane_uid(id: u32) -> bool {
    id <= MAX_SANE_UID || (id >= OEM_CLONE_UID_MIN && id <= OEM_CLONE_UID_MAX)
}

/// Maximum plausible `cred->usage` refcount at `commit_creds()` entry.
pub const MAX_SANE_CRED_USAGE: u64 = 0x00ff_ffff;

/// Start of regular Android application UIDs (`AID_APP_START`).
pub const AID_APP_START: u32 = 10_000;

/// Isolated app sandbox range (`AID_ISOLATED_START..=AID_ISOLATED_END`).
pub const AID_ISOLATED_START: u32 = 90_000;
pub const AID_ISOLATED_END: u32 = 99_999;

/// Linux `CAP_SETUID` capability bit index (`1 << 7`) inside `cap_permitted`.
pub const CAP_SETUID_BIT: u32 = 1 << 7;

/// Number of `u32` slots in the eBPF `CONFIG` array map.
pub const CFG_LEN: usize = 17;
pub const CFG_IDX_FLAGS: u32 = 0;
pub const CFG_IDX_UID_MIN: u32 = 1;
pub const CFG_IDX_UID_MAX: u32 = 2;
pub const CFG_IDX_TARGET_UID_MAX: u32 = 3;
pub const CFG_IDX_CRED_UID_OFF: u32 = 4;
pub const CFG_IDX_CRED_GID_OFF: u32 = 5;
pub const CFG_IDX_CRED_SUID_OFF: u32 = 6;
pub const CFG_IDX_CRED_EUID_OFF: u32 = 7;
pub const CFG_IDX_CRED_FSUID_OFF: u32 = 8;
pub const CFG_IDX_CRED_CAP_PERM_OFF: u32 = 9;
pub const CFG_IDX_TASK_REAL_CRED_OFF: u32 = 10;
pub const CFG_IDX_TASK_CRED_OFF: u32 = 11;
pub const CFG_IDX_DAEMON_TGID: u32 = 12;
pub const CFG_IDX_CRED_USAGE_OFF: u32 = 13;
pub const CFG_IDX_CRED_USER_NS_OFF: u32 = 14;
pub const CFG_IDX_CRED_CAP_EFF_OFF: u32 = 15;
pub const CFG_IDX_TASK_SECCOMP_OFF: u32 = 16;

/// Runtime bitflags stored in eBPF `CONFIG[0]`.
pub const CFG_FLAG_WATCH_SHELL: u32 = 1 << 0;
pub const CFG_FLAG_WATCH_SYSTEM: u32 = 1 << 1;
pub const CFG_FLAG_WATCH_ISOLATED: u32 = 1 << 2;
/// `cred` + `task_struct` kernel offsets in `CONFIG[4..=11]` are calibrated and valid.
pub const CFG_FLAG_OFFSETS_VALID: u32 = 1 << 3;
/// `cred.cap_permitted` offset in `CONFIG[9]` is calibrated and valid.
pub const CFG_FLAG_CAP_OFF_VALID: u32 = 1 << 4;
/// Emit `EventKind::UidRestoration` records to userspace (rate-limited per TID in kernel).
pub const CFG_FLAG_EMIT_RESTORATION: u32 = 1 << 5;
/// `cred.user_ns` offset in `CONFIG[14]` is resolved and valid.
pub const CFG_FLAG_USER_NS_OFF_VALID: u32 = 1 << 6;
/// `cred.cap_effective` offset in `CONFIG[15]` is resolved and valid.
pub const CFG_FLAG_CAP_EFF_OFF_VALID: u32 = 1 << 7;
/// `task_struct.seccomp` offset in `CONFIG[16]` is resolved and valid.
pub const CFG_FLAG_SECCOMP_OFF_VALID: u32 = 1 << 8;
/// Enable non-UID capability escalation and seccomp bypass detection in eBPF.
pub const CFG_FLAG_WATCH_CAP_SECCOMP: u32 = 1 << 9;

/// Linux `seccomp.mode` constants.
pub const SECCOMP_MODE_DISABLED: u32 = 0;
pub const SECCOMP_MODE_STRICT: u32 = 1;
pub const SECCOMP_MODE_FILTER: u32 = 2;

/// High-risk Linux capability mask indicating non-UID privilege escape when newly gained
/// (`CAP_DAC_OVERRIDE`, `CAP_DAC_READ_SEARCH`, `CAP_SETUID`, `CAP_SETPCAP`, `CAP_NET_ADMIN`,
/// `CAP_NET_RAW`, `CAP_SYS_MODULE`, `CAP_SYS_RAWIO`, `CAP_SYS_PTRACE`, `CAP_SYS_ADMIN`,
/// `CAP_PERFMON`, `CAP_BPF`).
pub const DANGEROUS_CAP_MASK: u64 = (1u64 << 1)
    | (1u64 << 2)
    | (1u64 << 7)
    | (1u64 << 8)
    | (1u64 << 12)
    | (1u64 << 13)
    | (1u64 << 16)
    | (1u64 << 17)
    | (1u64 << 19)
    | (1u64 << 21)
    | (1u64 << 38)
    | (1u64 << 39);

/// Bitflags describing kernel-captured credential metadata in [`Event::cred_flags`].
pub const CRED_FLAG_FULL_QUAD_VALID: u32 = 1 << 0;
pub const CRED_FLAG_REAL_CRED_DIFFERED: u32 = 1 << 1;
pub const CRED_FLAG_TID_ROOT_ORIGIN: u32 = 1 << 2;

/// Bitmask reasons recorded in [`CredDiag::diag_reason`] for `EventKind::InvalidCredRead`.
pub const DIAG_REASON_BAD_PTR: u32 = 1 << 0;
pub const DIAG_REASON_READ_FAIL: u32 = 1 << 1;
pub const DIAG_REASON_BAD_USAGE: u32 = 1 << 2;
pub const DIAG_REASON_BAD_USER_NS: u32 = 1 << 3;
pub const DIAG_REASON_BAD_UID: u32 = 1 << 4;

/// Full Linux UID credential 4-tuple captured atomically in kernel space.
#[repr(C)]
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct CredUidQuad {
    pub uid: u32,
    pub euid: u32,
    pub suid: u32,
    pub fsuid: u32,
}

impl CredUidQuad {
    #[inline(always)]
    pub const fn uniform(uid: u32) -> Self {
        Self {
            uid,
            euid: uid,
            suid: uid,
            fsuid: uid,
        }
    }

    #[inline(always)]
    pub const fn eq_quad(&self, other: &Self) -> bool {
        self.uid == other.uid
            && self.euid == other.euid
            && self.suid == other.suid
            && self.fsuid == other.fsuid
    }

    #[inline(always)]
    pub const fn is_sane_uids(&self, gid: u32) -> bool {
        is_sane_uid(self.uid)
            && is_sane_uid(self.euid)
            && is_sane_uid(self.suid)
            && is_sane_uid(self.fsuid)
            && is_sane_uid(gid)
    }

    #[inline(always)]
    pub const fn has_uid_zero(&self) -> bool {
        self.uid == 0 || self.euid == 0 || self.suid == 0 || self.fsuid == 0
    }

    #[inline(always)]
    pub const fn all_nonzero(&self) -> bool {
        self.uid != 0 && self.euid != 0 && self.suid != 0 && self.fsuid != 0
    }

    #[inline(always)]
    pub const fn min_uid(&self) -> u32 {
        let mut best = self.uid;
        let mut best_app = self.uid % AID_USER_OFFSET;
        let e_app = self.euid % AID_USER_OFFSET;
        if e_app < best_app {
            best = self.euid;
            best_app = e_app;
        }
        let s_app = self.suid % AID_USER_OFFSET;
        if s_app < best_app {
            best = self.suid;
            best_app = s_app;
        }
        let fs_app = self.fsuid % AID_USER_OFFSET;
        if fs_app < best_app {
            best = self.fsuid;
        }
        best
    }

    #[inline(always)]
    pub const fn min_app_id(&self) -> u32 {
        self.min_uid() % AID_USER_OFFSET
    }

    #[inline(always)]
    pub const fn all_above_target(&self, target_uid_max: u32) -> bool {
        (self.uid % AID_USER_OFFSET) > target_uid_max
            && (self.euid % AID_USER_OFFSET) > target_uid_max
            && (self.suid % AID_USER_OFFSET) > target_uid_max
            && (self.fsuid % AID_USER_OFFSET) > target_uid_max
    }

    #[inline(always)]
    pub const fn first_tracked_uid(&self, filter: &UidFilter) -> Option<u32> {
        if filter.is_tracked(self.uid) {
            return Some(self.uid);
        }
        if filter.is_tracked(self.euid) {
            return Some(self.euid);
        }
        if filter.is_tracked(self.suid) {
            return Some(self.suid);
        }
        if filter.is_tracked(self.fsuid) {
            return Some(self.fsuid);
        }
        None
    }
}

/// Configurable UID range and privilege-escalation boundary evaluated inside eBPF probes.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct UidFilter {
    pub flags: u32,
    pub uid_min: u32,
    pub uid_max: u32,
    pub target_uid_max: u32,
}

impl UidFilter {
    #[inline(always)]
    pub const fn default_filter() -> Self {
        Self {
            flags: CFG_FLAG_WATCH_SHELL
                | CFG_FLAG_WATCH_ISOLATED
                | CFG_FLAG_EMIT_RESTORATION
                | CFG_FLAG_WATCH_CAP_SECCOMP,
            uid_min: AID_APP_START,
            uid_max: AID_ISOLATED_END,
            target_uid_max: AID_APP_START - 1,
        }
    }

    #[inline(always)]
    pub const fn watch_shell(&self) -> bool {
        (self.flags & CFG_FLAG_WATCH_SHELL) != 0
    }

    #[inline(always)]
    pub const fn watch_system(&self) -> bool {
        (self.flags & CFG_FLAG_WATCH_SYSTEM) != 0
    }

    #[inline(always)]
    pub const fn watch_isolated(&self) -> bool {
        (self.flags & CFG_FLAG_WATCH_ISOLATED) != 0
    }

    #[inline(always)]
    pub const fn emit_restoration(&self) -> bool {
        (self.flags & CFG_FLAG_EMIT_RESTORATION) != 0
    }

    #[inline(always)]
    pub const fn watch_cap_seccomp(&self) -> bool {
        (self.flags & CFG_FLAG_WATCH_CAP_SECCOMP) != 0
    }

    /// Returns `true` if `uid` falls within the configured monitored source scope.
    #[inline(always)]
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
    #[inline(always)]
    pub const fn is_escalation(&self, old_uid: u32, new_uid: u32) -> bool {
        if !self.is_tracked(old_uid) {
            return false;
        }
        let old_app = old_uid % AID_USER_OFFSET;
        let new_app = new_uid % AID_USER_OFFSET;
        new_app <= self.target_uid_max && new_app < old_app
    }
}

/// Compact parameter bundle for [`classify_cred_transition`] keeping eBPF call ABI <= 2 registers.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct CredTransitionInput {
    pub old: CredUidQuad,
    pub new: CredUidQuad,
    pub real_cred_uid: u32,
    pub real_cred_differed: bool,
    pub tid_had_root_origin: bool,
    pub new_has_cap_setuid: Option<bool>,
}

/// Kernel classification of a credential 4-tuple transition (`old` -> `new`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CredTransitionDecision {
    /// Non-escalating or untracked transition; optionally records or clears per-TID root origin.
    Ignore {
        record_root_drop: bool,
        clear_root_origin: bool,
    },
    /// Thread legitimately held root (`old.uid == 0 || old.suid == 0 || real_cred == 0 || tid origin`)
    /// and restored root privileges (`non-0 -> 0`). Never classified as `critical`.
    Restoration { source_uid: u32, target_uid: u32 },
    /// True high-risk privilege escalation: `old` held no target privilege and `new` acquired it.
    Escalation { source_uid: u32, target_uid: u32 },
}

/// Classifies a Linux credential transition using the full `(uid, euid, suid, fsuid)` 4-tuple,
/// `task->real_cred` objective UID, and per-TID root-origin state.
#[inline(always)]
pub const fn classify_cred_transition(
    filter: &UidFilter,
    input: &CredTransitionInput,
) -> CredTransitionDecision {
    let old = input.old;
    let new = input.new;
    let real_cred_uid = input.real_cred_uid;
    let real_cred_differed = input.real_cred_differed;
    let tid_had_root_origin = input.tid_had_root_origin;
    let new_has_cap_setuid = input.new_has_cap_setuid;

    // 1. Kernel temporary credential borrow (`override_creds` / `revert_creds`) on a privileged task.
    if real_cred_differed && (real_cred_uid % AID_USER_OFFSET) <= filter.target_uid_max {
        return CredTransitionDecision::Ignore {
            record_root_drop: false,
            clear_root_origin: false,
        };
    }

    // 2. Privilege restoration (`non-0 -> 0`) when the thread already held legitimate root authority.
    let gained_root_field = (old.uid != 0 && new.uid == 0)
        || (old.euid != 0 && new.euid == 0)
        || (old.suid != 0 && new.suid == 0)
        || (old.fsuid != 0 && new.fsuid == 0);
    if gained_root_field {
        let had_legit_root =
            old.uid == 0 || old.suid == 0 || real_cred_uid == 0 || tid_had_root_origin;
        if had_legit_root {
            let source_uid = if old.euid != 0 {
                old.euid
            } else if old.uid != 0 {
                old.uid
            } else if old.fsuid != 0 {
                old.fsuid
            } else {
                old.suid
            };
            return CredTransitionDecision::Restoration {
                source_uid,
                target_uid: 0,
            };
        }
    }

    // 3. Privilege drop (`0 -> non-0`): record root origin only if the thread retains legal authority
    //    to restore root (`new.uid == 0`, `new.suid == 0`, `CAP_SETUID`, or overridden `real_cred`).
    //    Irrevocable drops (such as Android Zygote specializing an untrusted app without `execve`)
    //    explicitly clear `had_root_origin` so future exploits from that app are still caught.
    let dropped_active_root = (old.uid == 0 && new.uid != 0) || (old.euid == 0 && new.euid != 0);
    if dropped_active_root {
        let cap_allows = match new_has_cap_setuid {
            Some(v) => v,
            None => false,
        };
        let retains_root = new.uid == 0
            || new.suid == 0
            || (real_cred_differed && real_cred_uid == 0)
            || cap_allows;
        return CredTransitionDecision::Ignore {
            record_root_drop: retains_root,
            clear_root_origin: !retains_root,
        };
    }

    // 4. True high-risk escalation to root (`0`): old held NO root in uid/euid/suid/fsuid,
    //    objective `real_cred_uid != 0`, and no valid per-TID root origin, yet `new` acquired `0`.
    if old.all_nonzero() && real_cred_uid != 0 && !tid_had_root_origin && new.has_uid_zero() {
        if let Some(source_uid) = old.first_tracked_uid(filter) {
            return CredTransitionDecision::Escalation {
                source_uid,
                target_uid: 0,
            };
        }
    }

    // 5. True high-risk escalation to non-zero privileged target (`<= target_uid_max`, e.g. system/shell).
    if filter.target_uid_max > 0
        && !tid_had_root_origin
        && (real_cred_uid % AID_USER_OFFSET) > filter.target_uid_max
        && old.all_above_target(filter.target_uid_max)
    {
        if let Some(source_uid) = old.first_tracked_uid(filter) {
            let new_min_uid = new.min_uid();
            let new_min_app = new_min_uid % AID_USER_OFFSET;
            let src_app = source_uid % AID_USER_OFFSET;
            if new_min_app <= filter.target_uid_max && new_min_app < src_app {
                return CredTransitionDecision::Escalation {
                    source_uid,
                    target_uid: new_min_uid,
                };
            }
        }
    }

    CredTransitionDecision::Ignore {
        record_root_drop: false,
        clear_root_origin: false,
    }
}

/// Compact parameter bundle for [`classify_cap_escalation`] keeping eBPF call ABI <= 2 registers.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct CapEscalationInput {
    pub old_quad: CredUidQuad,
    pub new_quad: CredUidQuad,
    pub real_cred_uid: u32,
    pub tid_had_root_origin: bool,
    pub old_cap_eff: u64,
    pub new_cap_eff: u64,
}

/// Detects non-UID capability escalation where a tracked non-privileged thread retains the same
/// UID 4-tuple but unexpectedly acquires one or more high-risk bits in [`DANGEROUS_CAP_MASK`].
#[inline(always)]
pub const fn classify_cap_escalation(
    filter: &UidFilter,
    input: &CapEscalationInput,
) -> Option<u32> {
    if !input.old_quad.eq_quad(&input.new_quad) {
        return None;
    }
    if input.tid_had_root_origin {
        return None;
    }
    if (input.real_cred_uid % AID_USER_OFFSET) <= filter.target_uid_max {
        return None;
    }
    if !input.old_quad.all_above_target(filter.target_uid_max) {
        return None;
    }
    let gained_dangerous = (input.new_cap_eff & !input.old_cap_eff) & DANGEROUS_CAP_MASK;
    if gained_dangerous == 0 {
        return None;
    }
    input.old_quad.first_tracked_uid(filter)
}

/// Compact parameter bundle for [`classify_seccomp_bypass`] keeping eBPF call ABI <= 2 registers.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct SeccompBypassInput {
    pub quad: CredUidQuad,
    pub real_cred_uid: u32,
    pub tid_had_root_origin: bool,
    pub was_seccomp_armed: bool,
    pub cur_seccomp_mode: u32,
}

/// Detects seccomp filter disarming where a tracked non-privileged thread previously observed in
/// `SECCOMP_MODE_FILTER` (`2`) transitions to `SECCOMP_MODE_DISABLED` (`0`).
#[inline(always)]
pub const fn classify_seccomp_bypass(
    filter: &UidFilter,
    input: &SeccompBypassInput,
) -> Option<u32> {
    if !input.was_seccomp_armed || input.cur_seccomp_mode != SECCOMP_MODE_DISABLED {
        return None;
    }
    if input.tid_had_root_origin {
        return None;
    }
    if (input.real_cred_uid % AID_USER_OFFSET) <= filter.target_uid_max {
        return None;
    }
    if !input.quad.all_above_target(filter.target_uid_max) {
        return None;
    }
    input.quad.first_tracked_uid(filter)
}

/// Returns `true` if `uid` belongs to an untrusted Android app/isolated sandbox
/// in any Android user profile (`uid % 100_000 >= 10_000`).
#[inline(always)]
pub const fn is_app_uid(uid: u32) -> bool {
    (uid % AID_USER_OFFSET) >= AID_APP_START
}

/// Returns `true` when an app UID transitions to a non-app privileged/system UID
/// (e.g., `root` = 0, `system` = 1000, `shell` = 2000).
#[inline(always)]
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
    /// Legitimate root thread restored `uid/euid` back to `0` after temporary privilege drop.
    UidRestoration = 7,
    /// Diagnostic event emitted when `commit_creds()` observes a suspicious/corrupt `new_cred` pointer.
    InvalidCredRead = 8,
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
    /// Tracked non-privileged thread gained dangerous effective capabilities without UID change.
    CapEscalation = 18,
    /// Tracked non-privileged thread's `seccomp.mode` dropped from `SECCOMP_MODE_FILTER` (`2`) to `0`.
    SeccompBypass = 19,
}

impl EventKind {
    /// Converts a raw `u32` discriminant into [`EventKind`].
    #[inline(always)]
    pub const fn from_u32(value: u32) -> Option<Self> {
        match value {
            1 => Some(Self::UidEscalation),
            2 => Some(Self::CommitCreds),
            3 => Some(Self::ModuleLoad),
            4 => Some(Self::SelinuxWriteEnforce),
            5 => Some(Self::PrivilegedExec),
            6 => Some(Self::KtlsAttach),
            7 => Some(Self::UidRestoration),
            8 => Some(Self::InvalidCredRead),
            10 => Some(Self::SyscallIoUringSetup),
            11 => Some(Self::SyscallUserfaultfd),
            12 => Some(Self::SyscallBpf),
            13 => Some(Self::SyscallPtrace),
            14 => Some(Self::SyscallMemfdCreate),
            15 => Some(Self::SyscallPerfEventOpen),
            16 => Some(Self::SyscallUnshare),
            17 => Some(Self::SyscallSplice),
            18 => Some(Self::CapEscalation),
            19 => Some(Self::SeccompBypass),
            _ => None,
        }
    }

    /// Stable snake_case name used in JSONL logs and config allowlists.
    #[inline(always)]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::UidEscalation => "uid_escalation",
            Self::CommitCreds => "commit_creds_escalation",
            Self::ModuleLoad => "module_load",
            Self::SelinuxWriteEnforce => "selinux_write_enforce",
            Self::PrivilegedExec => "privileged_exec",
            Self::KtlsAttach => "ktls_attach",
            Self::UidRestoration => "uid_restoration",
            Self::InvalidCredRead => "invalid_cred_read",
            Self::SyscallIoUringSetup => "io_uring_setup",
            Self::SyscallUserfaultfd => "userfaultfd",
            Self::SyscallBpf => "bpf",
            Self::SyscallPtrace => "ptrace",
            Self::SyscallMemfdCreate => "memfd_create",
            Self::SyscallPerfEventOpen => "perf_event_open",
            Self::SyscallUnshare => "unshare",
            Self::SyscallSplice => "splice",
            Self::CapEscalation => "cap_escalation",
            Self::SeccompBypass => "seccomp_bypass",
        }
    }

    /// Security-critical event kinds (userspace decides whether `PrivilegedExec` is suspicious).
    #[inline(always)]
    pub const fn is_critical(self) -> bool {
        matches!(
            self,
            Self::UidEscalation
                | Self::CommitCreds
                | Self::ModuleLoad
                | Self::SelinuxWriteEnforce
                | Self::KtlsAttach
                | Self::PrivilegedExec
                | Self::CapEscalation
                | Self::SeccompBypass
        )
    }

    /// Events that must never be dropped by per-(kind, pid) rate limiting.
    #[inline(always)]
    pub const fn bypass_rate_limit(self) -> bool {
        matches!(
            self,
            Self::UidEscalation
                | Self::CommitCreds
                | Self::ModuleLoad
                | Self::SelinuxWriteEnforce
                | Self::PrivilegedExec
                | Self::CapEscalation
                | Self::SeccompBypass
        )
    }

    /// Syscall name matching `kprobe/__arm64_sys_<name>` / `sys_enter_<name>`.
    #[inline(always)]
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
            | Self::KtlsAttach
            | Self::UidRestoration
            | Self::InvalidCredRead
            | Self::CapEscalation
            | Self::SeccompBypass => None,
        }
    }
}

/// Diagnostic snapshot captured when `kp_commit_creds` rejects an invalid `new_cred` read.
#[repr(C)]
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct CredDiag {
    pub old_cred_ptr: u64,
    pub new_cred_ptr: u64,
    pub old_user_ns: u64,
    pub new_user_ns: u64,
    pub new_usage: u64,
    pub regs: [u64; 4],
    pub diag_reason: u32,
    pub read_err: i32,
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
    /// Current GID.
    pub gid: u32,
    /// Previously observed representative UID (or current UID for non-UID-change events).
    pub old_uid: u32,
    /// Newly observed representative UID.
    pub new_uid: u32,
    /// Full UID 4-tuple BEFORE the credential transition (valid when `CRED_FLAG_FULL_QUAD_VALID`).
    pub old_cred: CredUidQuad,
    /// Full UID 4-tuple AFTER the credential transition (valid when `CRED_FLAG_FULL_QUAD_VALID`).
    pub new_cred: CredUidQuad,
    /// Objective `task->real_cred->uid` captured atomically at hook time.
    pub real_cred_uid: u32,
    /// Bitmask of `CRED_FLAG_*` constants.
    pub cred_flags: u32,
    /// Task `comm` truncated to 16 bytes.
    pub comm: [u8; MAX_COMM_LEN],
    /// Diagnostic metadata for [`EventKind::InvalidCredRead`] and multiplexed auxiliary
    /// payload slot (`diag.regs[0..4]`) for `CapEscalation` / `SeccompBypass` events.
    pub diag: CredDiag,
}

const _: () = assert!(size_of::<CredUidQuad>() == 16);
const _: () = assert!(size_of::<CredDiag>() == 80);
const _: () = assert!(size_of::<Event>() == 168);
const _: () = assert!(align_of::<Event>() == 8);

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn event_layout_matches_contract() {
        assert_eq!(size_of::<CredUidQuad>(), 16);
        assert_eq!(size_of::<CredDiag>(), 80);
        assert_eq!(size_of::<Event>(), 168);
        assert_eq!(align_of::<Event>(), 8);
    }

    #[test]
    fn cred_quad_sane_uid_bounds() {
        let normal = CredUidQuad::uniform(10_448);
        assert!(normal.is_sane_uids(10_448));
        assert!(CredUidQuad::uniform(0).is_sane_uids(0));
        assert!(CredUidQuad::uniform(1_010_234).is_sane_uids(1_010_234));
        assert!(CredUidQuad::uniform(12_810_234).is_sane_uids(12_810_234)); // Huawei App Twin (128)
        assert!(CredUidQuad::uniform(15_010_234).is_sane_uids(15_010_234)); // Samsung Secure Folder (150)
        assert!(CredUidQuad::uniform(MAX_SANE_UID).is_sane_uids(MAX_SANE_UID));

        // OEM App Cloner / Dual Apps (ColorOS/OxygenOS/MIUI user 999)
        assert!(CredUidQuad::uniform(99_910_124).is_sane_uids(99_910_124));
        assert!(CredUidQuad::uniform(99_999_072).is_sane_uids(99_999_072));
        assert!(CredUidQuad::uniform(0).is_sane_uids(99_910_124));
        assert!(CredUidQuad::uniform(OEM_CLONE_UID_MIN).is_sane_uids(OEM_CLONE_UID_MAX));

        // Corrupt / misaligned struct cred reads and out-of-range UIDs MUST fail
        let sample1 = CredUidQuad {
            uid: 16_842_753,
            euid: 0,
            suid: 16_842_752,
            fsuid: 0,
        };
        assert!(!sample1.is_sane_uids(0));
        assert!(!CredUidQuad::uniform(15_100_000).is_sane_uids(0));
        assert!(!CredUidQuad::uniform(99_899_999).is_sane_uids(0));
        assert!(!CredUidQuad::uniform(100_000_000).is_sane_uids(0));
        assert!(!normal.is_sane_uids(u32::MAX));
        assert!(!CredUidQuad::uniform(u32::MAX).is_sane_uids(0));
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
    fn classifies_true_escalation_vs_legitimate_restoration() {
        let filter = UidFilter::default_filter();

        // 1. True full-quad escalation (untrusted app -> root)
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad::uniform(10_450),
                    new: CredUidQuad::uniform(0),
                    real_cred_uid: 10_450,
                    real_cred_differed: false,
                    tid_had_root_origin: false,
                    new_has_cap_setuid: Some(false),
                },
            ),
            CredTransitionDecision::Escalation {
                source_uid: 10_450,
                target_uid: 0,
            }
        );

        // 2. True euid/fsuid-only escalation (real uid stays 10450, euid/fsuid jump to 0)
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad::uniform(10_450),
                    new: CredUidQuad {
                        uid: 10_450,
                        euid: 0,
                        suid: 10_450,
                        fsuid: 0,
                    },
                    real_cred_uid: 10_450,
                    real_cred_differed: false,
                    tid_had_root_origin: false,
                    new_has_cap_setuid: Some(false),
                },
            ),
            CredTransitionDecision::Escalation {
                source_uid: 10_450,
                target_uid: 0,
            }
        );

        // 3. True escalation to non-zero privileged target (app -> system 1000)
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad::uniform(10_450),
                    new: CredUidQuad::uniform(1_000),
                    real_cred_uid: 10_450,
                    real_cred_differed: false,
                    tid_had_root_origin: false,
                    new_has_cap_setuid: Some(false),
                },
            ),
            CredTransitionDecision::Escalation {
                source_uid: 10_450,
                target_uid: 1_000,
            }
        );

        // 4. Legitimate saved-UID restoration: setresuid(10400, 10400, 0) -> setresuid(0, 0, 0)
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad {
                        uid: 10_400,
                        euid: 10_400,
                        suid: 0,
                        fsuid: 10_400,
                    },
                    new: CredUidQuad::uniform(0),
                    real_cred_uid: 10_400,
                    real_cred_differed: false,
                    tid_had_root_origin: false,
                    new_has_cap_setuid: Some(true),
                },
            ),
            CredTransitionDecision::Restoration {
                source_uid: 10_400,
                target_uid: 0,
            }
        );

        // 5. Legitimate real-UID restoration: seteuid(10400) -> seteuid(0)
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad {
                        uid: 0,
                        euid: 10_400,
                        suid: 0,
                        fsuid: 10_400,
                    },
                    new: CredUidQuad::uniform(0),
                    real_cred_uid: 0,
                    real_cred_differed: false,
                    tid_had_root_origin: false,
                    new_has_cap_setuid: Some(true),
                },
            ),
            CredTransitionDecision::Restoration {
                source_uid: 10_400,
                target_uid: 0,
            }
        );

        // 6. Kernel override_creds / revert_creds (real_cred != cred, real_cred->uid == 0)
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad::uniform(10_400),
                    new: CredUidQuad::uniform(0),
                    real_cred_uid: 0,
                    real_cred_differed: true,
                    tid_had_root_origin: false,
                    new_has_cap_setuid: None,
                },
            ),
            CredTransitionDecision::Ignore {
                record_root_drop: false,
                clear_root_origin: false,
            }
        );

        // 7. Root daemon temporary drop retaining suid=0 records root origin
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad::uniform(0),
                    new: CredUidQuad {
                        uid: 10_400,
                        euid: 10_400,
                        suid: 0,
                        fsuid: 10_400,
                    },
                    real_cred_uid: 0,
                    real_cred_differed: false,
                    tid_had_root_origin: false,
                    new_has_cap_setuid: Some(true),
                },
            ),
            CredTransitionDecision::Ignore {
                record_root_drop: true,
                clear_root_origin: false,
            }
        );

        // 8. Root daemon temporary drop with CAP_SETUID kept (PR_SET_KEEPCAPS) records root origin,
        //    and subsequent non-0 -> 0 via TID root origin is classified as Restoration
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad::uniform(0),
                    new: CredUidQuad::uniform(10_400),
                    real_cred_uid: 0,
                    real_cred_differed: false,
                    tid_had_root_origin: false,
                    new_has_cap_setuid: Some(true),
                },
            ),
            CredTransitionDecision::Ignore {
                record_root_drop: true,
                clear_root_origin: false,
            }
        );
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad::uniform(10_400),
                    new: CredUidQuad::uniform(0),
                    real_cred_uid: 10_400,
                    real_cred_differed: false,
                    tid_had_root_origin: true,
                    new_has_cap_setuid: Some(true),
                },
            ),
            CredTransitionDecision::Restoration {
                source_uid: 10_400,
                target_uid: 0,
            }
        );

        // 9. Android Zygote specialization (0 -> 10450 across all 4 fields, CAP_SETUID dropped):
        //    MUST clear root origin so later app exploit is caught as critical Escalation.
        assert_eq!(
            classify_cred_transition(
                &filter,
                &CredTransitionInput {
                    old: CredUidQuad::uniform(0),
                    new: CredUidQuad::uniform(10_450),
                    real_cred_uid: 0,
                    real_cred_differed: false,
                    tid_had_root_origin: true,
                    new_has_cap_setuid: Some(false),
                },
            ),
            CredTransitionDecision::Ignore {
                record_root_drop: false,
                clear_root_origin: true,
            }
        );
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
            EventKind::UidRestoration,
            EventKind::InvalidCredRead,
            EventKind::SyscallIoUringSetup,
            EventKind::SyscallUserfaultfd,
            EventKind::SyscallBpf,
            EventKind::SyscallPtrace,
            EventKind::SyscallMemfdCreate,
            EventKind::SyscallPerfEventOpen,
            EventKind::SyscallUnshare,
            EventKind::SyscallSplice,
            EventKind::CapEscalation,
            EventKind::SeccompBypass,
        ];

        for kind in kinds {
            assert_eq!(EventKind::from_u32(kind as u32), Some(kind));
            assert!(!kind.as_str().is_empty());
        }
        assert_eq!(EventKind::from_u32(999), None);
        assert!(EventKind::ModuleLoad.is_critical());
        assert!(EventKind::ModuleLoad.bypass_rate_limit());
        assert!(EventKind::CapEscalation.is_critical());
        assert!(EventKind::CapEscalation.bypass_rate_limit());
        assert!(EventKind::SeccompBypass.is_critical());
        assert!(EventKind::SeccompBypass.bypass_rate_limit());
        assert!(EventKind::KtlsAttach.is_critical());
        assert!(!EventKind::KtlsAttach.bypass_rate_limit());
        assert!(!EventKind::UidRestoration.is_critical());
        assert!(!EventKind::UidRestoration.bypass_rate_limit());
        assert!(!EventKind::InvalidCredRead.is_critical());
        assert!(!EventKind::InvalidCredRead.bypass_rate_limit());
        assert!(!EventKind::SyscallSplice.is_critical());
        assert!(!EventKind::SyscallSplice.bypass_rate_limit());
    }

    #[test]
    fn classifies_non_uid_cap_escalation() {
        let filter = UidFilter::default_filter();

        // 1. Untrusted app gaining CAP_SYS_ADMIN (bit 21) or CAP_BPF (bit 39) without UID change
        assert_eq!(
            classify_cap_escalation(
                &filter,
                &CapEscalationInput {
                    old_quad: CredUidQuad::uniform(10_450),
                    new_quad: CredUidQuad::uniform(10_450),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: false,
                    old_cap_eff: 0,
                    new_cap_eff: (1u64 << 21) | (1u64 << 39),
                },
            ),
            Some(10_450)
        );

        // 2. Multi-user app UID (user 10 -> 1010450) gaining CAP_SETUID
        assert_eq!(
            classify_cap_escalation(
                &filter,
                &CapEscalationInput {
                    old_quad: CredUidQuad::uniform(1_010_450),
                    new_quad: CredUidQuad::uniform(1_010_450),
                    real_cred_uid: 1_010_450,
                    tid_had_root_origin: false,
                    old_cap_eff: 0,
                    new_cap_eff: 1u64 << 7,
                },
            ),
            Some(1_010_450)
        );

        // 3. Benign non-dangerous capability (e.g. CAP_CHOWN = bit 0) is ignored
        assert_eq!(
            classify_cap_escalation(
                &filter,
                &CapEscalationInput {
                    old_quad: CredUidQuad::uniform(10_450),
                    new_quad: CredUidQuad::uniform(10_450),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: false,
                    old_cap_eff: 0,
                    new_cap_eff: 1u64 << 0,
                },
            ),
            None
        );

        // 4. Same or dropped capabilities produce None
        assert_eq!(
            classify_cap_escalation(
                &filter,
                &CapEscalationInput {
                    old_quad: CredUidQuad::uniform(10_450),
                    new_quad: CredUidQuad::uniform(10_450),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: false,
                    old_cap_eff: 1u64 << 21,
                    new_cap_eff: 1u64 << 21,
                },
            ),
            None
        );
        assert_eq!(
            classify_cap_escalation(
                &filter,
                &CapEscalationInput {
                    old_quad: CredUidQuad::uniform(10_450),
                    new_quad: CredUidQuad::uniform(10_450),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: false,
                    old_cap_eff: 1u64 << 21,
                    new_cap_eff: 0,
                },
            ),
            None
        );

        // 5. UID changed transitions are handled by classify_cred_transition, not CapEscalation
        assert_eq!(
            classify_cap_escalation(
                &filter,
                &CapEscalationInput {
                    old_quad: CredUidQuad::uniform(10_450),
                    new_quad: CredUidQuad::uniform(0),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: false,
                    old_cap_eff: 0,
                    new_cap_eff: 1u64 << 21,
                },
            ),
            None
        );

        // 6. Privileged real_cred_uid (0, 1000, 2000 with default target_uid_max=9999) or root origin ignored
        for priv_uid in [0, 1_000, 2_000] {
            assert_eq!(
                classify_cap_escalation(
                    &filter,
                    &CapEscalationInput {
                        old_quad: CredUidQuad::uniform(10_450),
                        new_quad: CredUidQuad::uniform(10_450),
                        real_cred_uid: priv_uid,
                        tid_had_root_origin: false,
                        old_cap_eff: 0,
                        new_cap_eff: 1u64 << 21,
                    },
                ),
                None
            );
        }
        assert_eq!(
            classify_cap_escalation(
                &filter,
                &CapEscalationInput {
                    old_quad: CredUidQuad::uniform(10_450),
                    new_quad: CredUidQuad::uniform(10_450),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: true,
                    old_cap_eff: 0,
                    new_cap_eff: 1u64 << 21,
                },
            ),
            None
        );

        // 7. Shell with target_uid_max=0 is tracked and caught
        let root_only_target = UidFilter {
            target_uid_max: 0,
            ..filter
        };
        assert_eq!(
            classify_cap_escalation(
                &root_only_target,
                &CapEscalationInput {
                    old_quad: CredUidQuad::uniform(AID_SHELL),
                    new_quad: CredUidQuad::uniform(AID_SHELL),
                    real_cred_uid: AID_SHELL,
                    tid_had_root_origin: false,
                    old_cap_eff: 0,
                    new_cap_eff: 1u64 << 21,
                },
            ),
            Some(AID_SHELL)
        );
    }

    #[test]
    fn classifies_seccomp_bypass() {
        let filter = UidFilter::default_filter();

        // 1. Armed SECCOMP_MODE_FILTER -> SECCOMP_MODE_DISABLED on tracked untrusted app
        assert_eq!(
            classify_seccomp_bypass(
                &filter,
                &SeccompBypassInput {
                    quad: CredUidQuad::uniform(10_450),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: false,
                    was_seccomp_armed: true,
                    cur_seccomp_mode: SECCOMP_MODE_DISABLED,
                },
            ),
            Some(10_450)
        );

        // 2. Still in SECCOMP_MODE_FILTER or never armed -> None
        assert_eq!(
            classify_seccomp_bypass(
                &filter,
                &SeccompBypassInput {
                    quad: CredUidQuad::uniform(10_450),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: false,
                    was_seccomp_armed: true,
                    cur_seccomp_mode: SECCOMP_MODE_FILTER,
                },
            ),
            None
        );
        assert_eq!(
            classify_seccomp_bypass(
                &filter,
                &SeccompBypassInput {
                    quad: CredUidQuad::uniform(10_450),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: false,
                    was_seccomp_armed: false,
                    cur_seccomp_mode: SECCOMP_MODE_DISABLED,
                },
            ),
            None
        );

        // 3. Root origin or privileged UID -> None
        assert_eq!(
            classify_seccomp_bypass(
                &filter,
                &SeccompBypassInput {
                    quad: CredUidQuad::uniform(10_450),
                    real_cred_uid: 10_450,
                    tid_had_root_origin: true,
                    was_seccomp_armed: true,
                    cur_seccomp_mode: SECCOMP_MODE_DISABLED,
                },
            ),
            None
        );
        assert_eq!(
            classify_seccomp_bypass(
                &filter,
                &SeccompBypassInput {
                    quad: CredUidQuad::uniform(0),
                    real_cred_uid: 0,
                    tid_had_root_origin: false,
                    was_seccomp_armed: true,
                    cur_seccomp_mode: SECCOMP_MODE_DISABLED,
                },
            ),
            None
        );
    }
}
