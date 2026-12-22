#![no_std]
#![no_main]

#[cfg(all(target_arch = "bpf", not(bpf_target_arch = "aarch64")))]
compile_error!(
    "credguard-ebpf must be built with --cfg=bpf_target_arch=\"aarch64\" (ARM64 pt_regs layout)"
);

use core::ptr::{addr_of_mut, write_volatile};

use aya_ebpf::{
    helpers::{
        bpf_get_current_pid_tgid, bpf_get_current_task, bpf_get_current_uid_gid, bpf_ktime_get_ns,
        bpf_probe_read_kernel, generated,
    },
    macros::{kprobe, map, tracepoint},
    maps::{Array, LruHashMap, RingBuf},
    programs::{ProbeContext, TracePointContext},
};
use credguard_common::{
    classify_cap_escalation, classify_cred_transition, classify_seccomp_bypass, CapEscalationInput,
    CredTransitionDecision, CredTransitionInput, CredUidQuad, Event, EventKind, SeccompBypassInput,
    UidFilter, AID_USER_OFFSET, CAP_SETUID_BIT, CFG_FLAG_CAP_EFF_OFF_VALID, CFG_FLAG_CAP_OFF_VALID,
    CFG_FLAG_OFFSETS_VALID, CFG_FLAG_SECCOMP_OFF_VALID, CFG_FLAG_USER_NS_OFF_VALID,
    CFG_IDX_CRED_CAP_EFF_OFF, CFG_IDX_CRED_CAP_PERM_OFF, CFG_IDX_CRED_EUID_OFF,
    CFG_IDX_CRED_FSUID_OFF, CFG_IDX_CRED_GID_OFF, CFG_IDX_CRED_SUID_OFF, CFG_IDX_CRED_UID_OFF,
    CFG_IDX_CRED_USAGE_OFF, CFG_IDX_CRED_USER_NS_OFF, CFG_IDX_DAEMON_TGID, CFG_IDX_FLAGS,
    CFG_IDX_TARGET_UID_MAX, CFG_IDX_TASK_CRED_OFF, CFG_IDX_TASK_REAL_CRED_OFF,
    CFG_IDX_TASK_SECCOMP_OFF, CFG_IDX_UID_MAX, CFG_IDX_UID_MIN, CFG_LEN, CRED_FLAG_FULL_QUAD_VALID,
    CRED_FLAG_REAL_CRED_DIFFERED, CRED_FLAG_TID_ROOT_ORIGIN, DIAG_REASON_BAD_PTR,
    DIAG_REASON_BAD_UID, DIAG_REASON_BAD_USAGE, DIAG_REASON_BAD_USER_NS, DIAG_REASON_READ_FAIL,
    MAX_COMM_LEN, MAX_SANE_CRED_USAGE, SECCOMP_MODE_DISABLED, SECCOMP_MODE_FILTER,
};

#[link_section = "license"]
#[no_mangle]
static LICENSE: [u8; 4] = *b"GPL\0";

/// Minimum interval (5s) between `UidRestoration` ringbuf emissions for the same TID.
const RESTORATION_KERNEL_DEDUP_NS: u64 = 5_000_000_000;
/// Minimum interval (5s) between global `InvalidCredRead` diagnostic emissions.
const INVALID_CRED_DIAG_DEDUP_NS: u64 = 5_000_000_000;
/// Maximum lifetime (1h) for a recorded per-TID root-drop origin marker.
const ROOT_ORIGIN_TTL_NS: u64 = 3_600_000_000_000;

#[repr(C)]
#[derive(Clone, Copy)]
struct TidCredState {
    last_quad: CredUidQuad,
    real_uid: u32,
    had_root_origin: u32,
    drop_ts_ns: u64,
    last_restoration_emit_ns: u64,
    last_cap_eff: u64,
    seccomp_armed: u32,
    cap_seeded: u32,
}

impl TidCredState {
    #[inline(always)]
    const fn seeded(
        last_quad: CredUidQuad,
        real_uid: u32,
        last_cap_eff: u64,
        cap_seeded: u32,
        seccomp_armed: u32,
    ) -> Self {
        Self {
            last_quad,
            real_uid,
            had_root_origin: 0,
            drop_ts_ns: 0,
            last_restoration_emit_ns: 0,
            last_cap_eff,
            seccomp_armed,
            cap_seeded,
        }
    }

    #[inline(always)]
    const fn seeded_basic(last_quad: CredUidQuad, real_uid: u32) -> Self {
        Self::seeded(last_quad, real_uid, 0, 0, 0)
    }
}

#[derive(Clone, Copy)]
struct KernelCredOffsets {
    valid: bool,
    cap_valid: bool,
    cap_eff_valid: bool,
    seccomp_valid: bool,
    user_ns_valid: bool,
    cred_usage: u64,
    cred_uid: u64,
    cred_gid: u64,
    cred_suid: u64,
    cred_euid: u64,
    cred_fsuid: u64,
    cred_cap_perm: u64,
    cred_cap_eff: u64,
    cred_user_ns: u64,
    task_real_cred: u64,
    task_cred: u64,
    task_seccomp: u64,
}

struct EmitArgs {
    kind: EventKind,
    old_uid: u32,
    new_uid: u32,
    gid: u32,
    pid_tgid: u64,
    old_cred: CredUidQuad,
    new_cred: CredUidQuad,
    real_cred_uid: u32,
    cred_flags: u32,
    aux_regs: [u64; 4],
}

#[map]
static EVENTS: RingBuf = RingBuf::with_byte_size(256 * 1024, 0);

/// Per-TID credential state machine (`tid -> TidCredState`).
#[map]
static TID_STATE: LruHashMap<u32, TidCredState> = LruHashMap::with_max_entries(65_536, 0);

/// Runtime filter & kernel struct offset table written by userspace.
#[map]
static CONFIG: Array<u32> = Array::with_max_entries(CFG_LEN as u32, 0);

/// Startup Zero-BTF self-calibration scratchpad:
/// `[0]=target_tid, [1]=prev_cred_ptr, [2]=cred_uid_off, [3]=task_real_cred_off, [4]=task_cred_off, [5]=status`.
#[map]
static CALIB: Array<u64> = Array::with_max_entries(8, 0);

/// Single-slot timestamp rate limiter for `InvalidCredRead` diagnostic events.
#[map]
static DIAG_LAST_NS: Array<u64> = Array::with_max_entries(1, 0);

#[inline(always)]
fn is_daemon_process(pid_tgid: u64) -> bool {
    let tgid = (pid_tgid >> 32) as u32;
    let daemon_tgid = CONFIG.get(CFG_IDX_DAEMON_TGID).copied().unwrap_or(0);
    daemon_tgid != 0 && tgid == daemon_tgid
}

#[inline(always)]
fn load_uid_filter() -> UidFilter {
    let def = UidFilter::default_filter();
    let Some(&flags) = CONFIG.get(CFG_IDX_FLAGS) else {
        return def;
    };
    UidFilter {
        flags,
        uid_min: CONFIG.get(CFG_IDX_UID_MIN).copied().unwrap_or(def.uid_min),
        uid_max: CONFIG.get(CFG_IDX_UID_MAX).copied().unwrap_or(def.uid_max),
        target_uid_max: CONFIG
            .get(CFG_IDX_TARGET_UID_MAX)
            .copied()
            .unwrap_or(def.target_uid_max),
    }
}

#[inline(always)]
fn load_offsets(flags: u32) -> KernelCredOffsets {
    let valid = (flags & CFG_FLAG_OFFSETS_VALID) != 0;
    let cap_valid = valid && (flags & CFG_FLAG_CAP_OFF_VALID) != 0;
    let cap_eff_valid = valid && (flags & CFG_FLAG_CAP_EFF_OFF_VALID) != 0;
    let seccomp_valid = valid && (flags & CFG_FLAG_SECCOMP_OFF_VALID) != 0;
    let user_ns_valid = valid && (flags & CFG_FLAG_USER_NS_OFF_VALID) != 0;
    KernelCredOffsets {
        valid,
        cap_valid,
        cap_eff_valid,
        seccomp_valid,
        user_ns_valid,
        cred_usage: CONFIG.get(CFG_IDX_CRED_USAGE_OFF).copied().unwrap_or(0) as u64,
        cred_uid: CONFIG.get(CFG_IDX_CRED_UID_OFF).copied().unwrap_or(0) as u64,
        cred_gid: CONFIG.get(CFG_IDX_CRED_GID_OFF).copied().unwrap_or(0) as u64,
        cred_suid: CONFIG.get(CFG_IDX_CRED_SUID_OFF).copied().unwrap_or(0) as u64,
        cred_euid: CONFIG.get(CFG_IDX_CRED_EUID_OFF).copied().unwrap_or(0) as u64,
        cred_fsuid: CONFIG.get(CFG_IDX_CRED_FSUID_OFF).copied().unwrap_or(0) as u64,
        cred_cap_perm: CONFIG.get(CFG_IDX_CRED_CAP_PERM_OFF).copied().unwrap_or(0) as u64,
        cred_cap_eff: CONFIG.get(CFG_IDX_CRED_CAP_EFF_OFF).copied().unwrap_or(0) as u64,
        cred_user_ns: CONFIG.get(CFG_IDX_CRED_USER_NS_OFF).copied().unwrap_or(0) as u64,
        task_real_cred: CONFIG.get(CFG_IDX_TASK_REAL_CRED_OFF).copied().unwrap_or(0) as u64,
        task_cred: CONFIG.get(CFG_IDX_TASK_CRED_OFF).copied().unwrap_or(0) as u64,
        task_seccomp: CONFIG.get(CFG_IDX_TASK_SECCOMP_OFF).copied().unwrap_or(0) as u64,
    }
}

#[inline(always)]
fn is_valid_kernel_ptr(ptr: u64) -> bool {
    // ARM64 TTBR1 kernel virtual addresses always have bit 55 set (even under TBI/KASAN/MTE),
    // and both `struct cred` and `struct user_namespace` are 8-byte aligned.
    ptr != 0 && (ptr & 0x7) == 0 && (ptr & (1u64 << 55)) != 0
}

#[inline(always)]
fn read_cred_usage(cred_ptr: u64, off: &KernelCredOffsets) -> Result<u64, i32> {
    if off.cred_uid >= 8 {
        // Linux >= 6.8 (e.g. GKI 6.12): `atomic_long_t usage` (8 bytes).
        unsafe { bpf_probe_read_kernel::<u64>((cred_ptr + off.cred_usage) as *const u64) }
    } else {
        // Linux <= 6.6: `atomic_t usage` (4 bytes).
        unsafe { bpf_probe_read_kernel::<u32>((cred_ptr + off.cred_usage) as *const u32) }
            .map(|v| v as u64)
    }
}

#[inline(always)]
fn read_cred_fields_res(
    cred_ptr: u64,
    off: &KernelCredOffsets,
) -> Result<(CredUidQuad, u32, Option<bool>), i32> {
    if cred_ptr == 0 {
        return Err(-14);
    }
    let uid = unsafe { bpf_probe_read_kernel::<u32>((cred_ptr + off.cred_uid) as *const u32) }?;
    let gid = unsafe { bpf_probe_read_kernel::<u32>((cred_ptr + off.cred_gid) as *const u32) }?;
    let suid = unsafe { bpf_probe_read_kernel::<u32>((cred_ptr + off.cred_suid) as *const u32) }?;
    let euid = unsafe { bpf_probe_read_kernel::<u32>((cred_ptr + off.cred_euid) as *const u32) }?;
    let fsuid = unsafe { bpf_probe_read_kernel::<u32>((cred_ptr + off.cred_fsuid) as *const u32) }?;
    let has_cap_setuid = if off.cap_valid {
        unsafe { bpf_probe_read_kernel::<u32>((cred_ptr + off.cred_cap_perm) as *const u32) }
            .ok()
            .map(|bits| (bits & CAP_SETUID_BIT) != 0)
    } else {
        None
    };
    Ok((
        CredUidQuad {
            uid,
            euid,
            suid,
            fsuid,
        },
        gid,
        has_cap_setuid,
    ))
}

#[inline(always)]
fn read_cred_fields(
    cred_ptr: u64,
    off: &KernelCredOffsets,
) -> Option<(CredUidQuad, u32, Option<bool>)> {
    read_cred_fields_res(cred_ptr, off).ok()
}

#[inline(always)]
fn read_cap_effective(cred_ptr: u64, off: &KernelCredOffsets) -> Option<u64> {
    if !off.cap_eff_valid || cred_ptr == 0 {
        return None;
    }
    unsafe { bpf_probe_read_kernel::<u64>((cred_ptr + off.cred_cap_eff) as *const u64) }.ok()
}

#[inline(always)]
fn read_task_seccomp_mode(off: &KernelCredOffsets) -> Option<u32> {
    if !off.seccomp_valid {
        return None;
    }
    let task = unsafe { bpf_get_current_task() };
    if task == 0 {
        return None;
    }
    unsafe { bpf_probe_read_kernel::<u32>((task + off.task_seccomp) as *const u32) }.ok()
}

#[inline(always)]
fn read_task_cred_ptrs(off: &KernelCredOffsets) -> Option<(u64, u64)> {
    let task = unsafe { bpf_get_current_task() };
    if task == 0 {
        return None;
    }
    let real_cred =
        unsafe { bpf_probe_read_kernel::<u64>((task + off.task_real_cred) as *const u64) }.ok()?;
    let cred =
        unsafe { bpf_probe_read_kernel::<u64>((task + off.task_cred) as *const u64) }.ok()?;
    if real_cred == 0 || cred == 0 {
        return None;
    }
    Some((real_cred, cred))
}

/// Writes an [`Event`] directly into the reserved RingBuf memory without an 88-byte stack copy
/// or `memcpy`/`memset` subprogram calls.
#[inline(always)]
fn emit_event_with_creds(args: &EmitArgs) {
    let Some(mut entry) = EVENTS.reserve::<Event>(0) else {
        return;
    };

    let ts_ns = unsafe { bpf_ktime_get_ns() };
    let ptr = entry.as_mut_ptr();
    unsafe {
        write_volatile(addr_of_mut!((*ptr).ts_ns), ts_ns);
        write_volatile(addr_of_mut!((*ptr).kind), args.kind as u32);
        write_volatile(addr_of_mut!((*ptr).pid), (args.pid_tgid >> 32) as u32);
        write_volatile(addr_of_mut!((*ptr).tid), args.pid_tgid as u32);
        write_volatile(addr_of_mut!((*ptr).gid), args.gid);
        write_volatile(addr_of_mut!((*ptr).old_uid), args.old_uid);
        write_volatile(addr_of_mut!((*ptr).new_uid), args.new_uid);
        write_volatile(addr_of_mut!((*ptr).old_cred.uid), args.old_cred.uid);
        write_volatile(addr_of_mut!((*ptr).old_cred.euid), args.old_cred.euid);
        write_volatile(addr_of_mut!((*ptr).old_cred.suid), args.old_cred.suid);
        write_volatile(addr_of_mut!((*ptr).old_cred.fsuid), args.old_cred.fsuid);
        write_volatile(addr_of_mut!((*ptr).new_cred.uid), args.new_cred.uid);
        write_volatile(addr_of_mut!((*ptr).new_cred.euid), args.new_cred.euid);
        write_volatile(addr_of_mut!((*ptr).new_cred.suid), args.new_cred.suid);
        write_volatile(addr_of_mut!((*ptr).new_cred.fsuid), args.new_cred.fsuid);
        write_volatile(addr_of_mut!((*ptr).real_cred_uid), args.real_cred_uid);
        write_volatile(addr_of_mut!((*ptr).cred_flags), args.cred_flags);

        let comm_ptr = addr_of_mut!((*ptr).comm);
        if generated::bpf_get_current_comm(comm_ptr.cast(), MAX_COMM_LEN as u32) < 0 {
            let comm_u64 = comm_ptr.cast::<u64>();
            write_volatile(comm_u64, 0);
            write_volatile(comm_u64.add(1), 0);
        }

        write_volatile(addr_of_mut!((*ptr).diag.old_cred_ptr), 0);
        write_volatile(addr_of_mut!((*ptr).diag.new_cred_ptr), 0);
        write_volatile(addr_of_mut!((*ptr).diag.old_user_ns), 0);
        write_volatile(addr_of_mut!((*ptr).diag.new_user_ns), 0);
        write_volatile(addr_of_mut!((*ptr).diag.new_usage), 0);
        write_volatile(addr_of_mut!((*ptr).diag.regs[0]), args.aux_regs[0]);
        write_volatile(addr_of_mut!((*ptr).diag.regs[1]), args.aux_regs[1]);
        write_volatile(addr_of_mut!((*ptr).diag.regs[2]), args.aux_regs[2]);
        write_volatile(addr_of_mut!((*ptr).diag.regs[3]), args.aux_regs[3]);
        write_volatile(addr_of_mut!((*ptr).diag.diag_reason), 0);
        write_volatile(addr_of_mut!((*ptr).diag.read_err), 0);
    }
    entry.submit(0);
}

struct InvalidCredDiagArgs {
    pid_tgid: u64,
    ts_ns: u64,
    old_cred_ptr: u64,
    new_cred_ptr: u64,
    old_quad: CredUidQuad,
    new_quad: CredUidQuad,
    new_gid: u32,
    old_user_ns: u64,
    new_user_ns: u64,
    new_usage: u64,
    diag_reason: u32,
    read_err: i32,
}

#[inline(always)]
fn emit_invalid_cred_diag(ctx: &ProbeContext, args: &InvalidCredDiagArgs) {
    let last_ns = DIAG_LAST_NS.get(0).copied().unwrap_or(0);
    if last_ns != 0 && args.ts_ns.saturating_sub(last_ns) < INVALID_CRED_DIAG_DEDUP_NS {
        return;
    }
    if let Some(slot) = DIAG_LAST_NS.get_ptr_mut(0) {
        unsafe {
            *slot = args.ts_ns;
        }
    }

    let Some(mut entry) = EVENTS.reserve::<Event>(0) else {
        return;
    };

    let reg0 = ctx.arg::<u64>(0).unwrap_or(0);
    let reg1 = ctx.arg::<u64>(1).unwrap_or(0);
    let reg2 = ctx.arg::<u64>(2).unwrap_or(0);
    let reg3 = ctx.arg::<u64>(3).unwrap_or(0);

    let ptr = entry.as_mut_ptr();
    unsafe {
        write_volatile(addr_of_mut!((*ptr).ts_ns), args.ts_ns);
        write_volatile(addr_of_mut!((*ptr).kind), EventKind::InvalidCredRead as u32);
        write_volatile(addr_of_mut!((*ptr).pid), (args.pid_tgid >> 32) as u32);
        write_volatile(addr_of_mut!((*ptr).tid), args.pid_tgid as u32);
        write_volatile(addr_of_mut!((*ptr).gid), args.new_gid);
        write_volatile(addr_of_mut!((*ptr).old_uid), args.old_quad.uid);
        write_volatile(addr_of_mut!((*ptr).new_uid), args.new_quad.uid);
        write_volatile(addr_of_mut!((*ptr).old_cred.uid), args.old_quad.uid);
        write_volatile(addr_of_mut!((*ptr).old_cred.euid), args.old_quad.euid);
        write_volatile(addr_of_mut!((*ptr).old_cred.suid), args.old_quad.suid);
        write_volatile(addr_of_mut!((*ptr).old_cred.fsuid), args.old_quad.fsuid);
        write_volatile(addr_of_mut!((*ptr).new_cred.uid), args.new_quad.uid);
        write_volatile(addr_of_mut!((*ptr).new_cred.euid), args.new_quad.euid);
        write_volatile(addr_of_mut!((*ptr).new_cred.suid), args.new_quad.suid);
        write_volatile(addr_of_mut!((*ptr).new_cred.fsuid), args.new_quad.fsuid);
        write_volatile(addr_of_mut!((*ptr).real_cred_uid), args.old_quad.uid);
        write_volatile(addr_of_mut!((*ptr).cred_flags), CRED_FLAG_FULL_QUAD_VALID);

        let comm_ptr = addr_of_mut!((*ptr).comm);
        if generated::bpf_get_current_comm(comm_ptr.cast(), MAX_COMM_LEN as u32) < 0 {
            let comm_u64 = comm_ptr.cast::<u64>();
            write_volatile(comm_u64, 0);
            write_volatile(comm_u64.add(1), 0);
        }

        write_volatile(addr_of_mut!((*ptr).diag.old_cred_ptr), args.old_cred_ptr);
        write_volatile(addr_of_mut!((*ptr).diag.new_cred_ptr), args.new_cred_ptr);
        write_volatile(addr_of_mut!((*ptr).diag.old_user_ns), args.old_user_ns);
        write_volatile(addr_of_mut!((*ptr).diag.new_user_ns), args.new_user_ns);
        write_volatile(addr_of_mut!((*ptr).diag.new_usage), args.new_usage);
        write_volatile(addr_of_mut!((*ptr).diag.regs[0]), reg0);
        write_volatile(addr_of_mut!((*ptr).diag.regs[1]), reg1);
        write_volatile(addr_of_mut!((*ptr).diag.regs[2]), reg2);
        write_volatile(addr_of_mut!((*ptr).diag.regs[3]), reg3);
        write_volatile(addr_of_mut!((*ptr).diag.diag_reason), args.diag_reason);
        write_volatile(addr_of_mut!((*ptr).diag.read_err), args.read_err);
    }
    entry.submit(0);
}

#[inline(always)]
fn emit_current(kind: EventKind) {
    let pid_tgid = bpf_get_current_pid_tgid();
    if is_daemon_process(pid_tgid) {
        return;
    }
    let uid_gid = bpf_get_current_uid_gid();
    let uid = uid_gid as u32;
    let gid = (uid_gid >> 32) as u32;
    let quad = CredUidQuad::uniform(uid);
    emit_event_with_creds(&EmitArgs {
        kind,
        old_uid: uid,
        new_uid: uid,
        gid,
        pid_tgid,
        old_cred: quad,
        new_cred: quad,
        real_cred_uid: uid,
        cred_flags: 0,
        aux_regs: [0; 4],
    });
}

#[inline(always)]
fn check_seccomp_bypass_on_syscall(
    filter: &UidFilter,
    pid_tgid: u64,
    uid: u32,
    gid: u32,
    quad: CredUidQuad,
) {
    if !filter.watch_cap_seccomp() || (uid % AID_USER_OFFSET) <= filter.target_uid_max {
        return;
    }
    let off = load_offsets(filter.flags);
    let Some(mode) = read_task_seccomp_mode(&off) else {
        return;
    };
    let tid = pid_tgid as u32;
    let prev = unsafe { TID_STATE.get(&tid).copied() };
    match prev {
        Some(mut st) => {
            if st.seccomp_armed != 0 && mode == SECCOMP_MODE_DISABLED {
                let ts_ns = unsafe { bpf_ktime_get_ns() };
                let tid_origin = st.had_root_origin != 0
                    && ts_ns.saturating_sub(st.drop_ts_ns) <= ROOT_ORIGIN_TTL_NS;
                if let Some(source_uid) = classify_seccomp_bypass(
                    filter,
                    &SeccompBypassInput {
                        quad,
                        real_cred_uid: uid,
                        tid_had_root_origin: tid_origin,
                        was_seccomp_armed: true,
                        cur_seccomp_mode: mode,
                    },
                ) {
                    emit_event_with_creds(&EmitArgs {
                        kind: EventKind::SeccompBypass,
                        old_uid: source_uid,
                        new_uid: source_uid,
                        gid,
                        pid_tgid,
                        old_cred: quad,
                        new_cred: quad,
                        real_cred_uid: uid,
                        cred_flags: 0,
                        aux_regs: [
                            SECCOMP_MODE_FILTER as u64,
                            SECCOMP_MODE_DISABLED as u64,
                            0,
                            0,
                        ],
                    });
                }
                st.seccomp_armed = 0;
                let _ = TID_STATE.insert(&tid, &st, 0);
            } else if st.seccomp_armed == 0 && mode == SECCOMP_MODE_FILTER && !quad.has_uid_zero() {
                st.seccomp_armed = 1;
                let _ = TID_STATE.insert(&tid, &st, 0);
            }
        }
        None => {
            if mode == SECCOMP_MODE_FILTER && !quad.has_uid_zero() {
                let seed = TidCredState::seeded(quad, uid, 0, 0, 1);
                let _ = TID_STATE.insert(&tid, &seed, 0);
            }
        }
    }
}

#[inline(always)]
fn emit_if_tracked(kind: EventKind) {
    let pid_tgid = bpf_get_current_pid_tgid();
    if is_daemon_process(pid_tgid) {
        return;
    }
    let filter = load_uid_filter();
    let uid_gid = bpf_get_current_uid_gid();
    let uid = uid_gid as u32;
    if !filter.is_tracked(uid) {
        return;
    }

    let gid = (uid_gid >> 32) as u32;
    let quad = CredUidQuad::uniform(uid);
    check_seccomp_bypass_on_syscall(&filter, pid_tgid, uid, gid, quad);
    emit_event_with_creds(&EmitArgs {
        kind,
        old_uid: uid,
        new_uid: uid,
        gid,
        pid_tgid,
        old_cred: quad,
        new_cred: quad,
        real_cred_uid: uid,
        cred_flags: 0,
        aux_regs: [0; 4],
    });
}

#[inline(always)]
fn check_and_update_uid_fallback(kind: EventKind, filter: &UidFilter, pid_tgid: u64) {
    let tid = pid_tgid as u32;
    let tgid = (pid_tgid >> 32) as u32;
    let uid_gid = bpf_get_current_uid_gid();
    let uid = uid_gid as u32;
    let gid = (uid_gid >> 32) as u32;
    let cur_quad = CredUidQuad::uniform(uid);
    let ts_ns = unsafe { bpf_ktime_get_ns() };

    let prev = unsafe { TID_STATE.get(&tid).copied() }
        .or_else(|| unsafe { TID_STATE.get(&tgid).copied() });

    match prev {
        Some(mut st) => {
            let old_uid = st.last_quad.uid;
            if old_uid != uid {
                let tid_origin = st.had_root_origin != 0
                    && ts_ns.saturating_sub(st.drop_ts_ns) <= ROOT_ORIGIN_TTL_NS;
                let decision = classify_cred_transition(
                    filter,
                    &CredTransitionInput {
                        old: st.last_quad,
                        new: cur_quad,
                        real_cred_uid: uid,
                        real_cred_differed: false,
                        tid_had_root_origin: tid_origin,
                        new_has_cap_setuid: None,
                    },
                );
                st.last_quad = cur_quad;
                st.real_uid = uid;
                match decision {
                    CredTransitionDecision::Ignore {
                        record_root_drop,
                        clear_root_origin,
                    } => {
                        if record_root_drop {
                            st.had_root_origin = 1;
                            st.drop_ts_ns = ts_ns;
                        } else if clear_root_origin {
                            st.had_root_origin = 0;
                            st.drop_ts_ns = 0;
                        }
                    }
                    CredTransitionDecision::Restoration {
                        source_uid,
                        target_uid,
                    } => {
                        if filter.emit_restoration()
                            && ts_ns.saturating_sub(st.last_restoration_emit_ns)
                                >= RESTORATION_KERNEL_DEDUP_NS
                        {
                            st.last_restoration_emit_ns = ts_ns;
                            let cflags = if tid_origin {
                                CRED_FLAG_TID_ROOT_ORIGIN
                            } else {
                                0
                            };
                            emit_event_with_creds(&EmitArgs {
                                kind: EventKind::UidRestoration,
                                old_uid: source_uid,
                                new_uid: target_uid,
                                gid,
                                pid_tgid,
                                old_cred: CredUidQuad::uniform(old_uid),
                                new_cred: cur_quad,
                                real_cred_uid: uid,
                                cred_flags: cflags,
                                aux_regs: [0; 4],
                            });
                        }
                    }
                    CredTransitionDecision::Escalation {
                        source_uid,
                        target_uid,
                    } => {
                        emit_event_with_creds(&EmitArgs {
                            kind,
                            old_uid: source_uid,
                            new_uid: target_uid,
                            gid,
                            pid_tgid,
                            old_cred: CredUidQuad::uniform(old_uid),
                            new_cred: cur_quad,
                            real_cred_uid: uid,
                            cred_flags: 0,
                            aux_regs: [0; 4],
                        });
                    }
                }
                let _ = TID_STATE.insert(&tid, &st, 0);
            } else if tid != tgid
                && unsafe { TID_STATE.get(&tid) }.is_none()
                && filter.is_tracked(uid)
            {
                let seed = TidCredState::seeded_basic(cur_quad, uid);
                let _ = TID_STATE.insert(&tid, &seed, 0);
            }
        }
        None => {
            if filter.is_tracked(uid) {
                let seed = TidCredState::seeded_basic(cur_quad, uid);
                let _ = TID_STATE.insert(&tid, &seed, 0);
            }
        }
    }
}

#[inline(always)]
fn check_and_update_uid(kind: EventKind) {
    let pid_tgid = bpf_get_current_pid_tgid();
    if is_daemon_process(pid_tgid) {
        return;
    }
    let filter = load_uid_filter();
    let off = load_offsets(filter.flags);
    if !off.valid {
        check_and_update_uid_fallback(kind, &filter, pid_tgid);
        return;
    }

    let Some((real_cred_ptr, cred_ptr)) = read_task_cred_ptrs(&off) else {
        return;
    };
    let Some((cur_quad, gid, cur_cap_setuid)) = read_cred_fields(cred_ptr, &off) else {
        return;
    };
    let real_differed = real_cred_ptr != cred_ptr;
    let real_uid = if real_differed {
        unsafe { bpf_probe_read_kernel::<u32>((real_cred_ptr + off.cred_uid) as *const u32) }
            .unwrap_or(cur_quad.uid)
    } else {
        cur_quad.uid
    };

    // Never poison TID_STATE during temporary kernel `override_creds()` on a privileged task.
    if real_differed && (real_uid % AID_USER_OFFSET) <= filter.target_uid_max {
        return;
    }

    let tid = pid_tgid as u32;
    let tgid = (pid_tgid >> 32) as u32;
    let ts_ns = unsafe { bpf_ktime_get_ns() };

    let direct_prev = unsafe { TID_STATE.get(&tid).copied() };
    let prev = direct_prev.or_else(|| {
        if tid != tgid {
            unsafe { TID_STATE.get(&tgid).copied() }.map(|mut s| {
                s.had_root_origin = 0;
                s.drop_ts_ns = 0;
                s.last_cap_eff = 0;
                s.cap_seeded = 0;
                s.seccomp_armed = 0;
                s
            })
        } else {
            None
        }
    });

    let watch_cap_seccomp = filter.watch_cap_seccomp();
    let cur_cap_eff = if watch_cap_seccomp {
        read_cap_effective(cred_ptr, &off)
    } else {
        None
    };
    let cur_seccomp = if watch_cap_seccomp {
        read_task_seccomp_mode(&off)
    } else {
        None
    };

    match prev {
        Some(mut st) => {
            if !st.last_quad.eq_quad(&cur_quad) {
                let old_quad = st.last_quad;
                let tid_origin = st.had_root_origin != 0
                    && ts_ns.saturating_sub(st.drop_ts_ns) <= ROOT_ORIGIN_TTL_NS;
                let decision = classify_cred_transition(
                    &filter,
                    &CredTransitionInput {
                        old: old_quad,
                        new: cur_quad,
                        real_cred_uid: real_uid,
                        real_cred_differed: real_differed,
                        tid_had_root_origin: tid_origin,
                        new_has_cap_setuid: cur_cap_setuid,
                    },
                );
                st.last_quad = cur_quad;
                st.real_uid = real_uid;
                if let Some(cap) = cur_cap_eff {
                    st.last_cap_eff = cap;
                    st.cap_seeded = 1;
                }
                if cur_quad.has_uid_zero() {
                    st.seccomp_armed = 0;
                } else if cur_seccomp == Some(SECCOMP_MODE_FILTER) {
                    st.seccomp_armed = 1;
                } else if cur_seccomp == Some(SECCOMP_MODE_DISABLED) {
                    st.seccomp_armed = 0;
                }

                let mut cflags = CRED_FLAG_FULL_QUAD_VALID;
                if real_differed {
                    cflags |= CRED_FLAG_REAL_CRED_DIFFERED;
                }
                if tid_origin {
                    cflags |= CRED_FLAG_TID_ROOT_ORIGIN;
                }
                match decision {
                    CredTransitionDecision::Ignore {
                        record_root_drop,
                        clear_root_origin,
                    } => {
                        if record_root_drop {
                            st.had_root_origin = 1;
                            st.drop_ts_ns = ts_ns;
                        } else if clear_root_origin {
                            st.had_root_origin = 0;
                            st.drop_ts_ns = 0;
                        }
                    }
                    CredTransitionDecision::Restoration {
                        source_uid,
                        target_uid,
                    } => {
                        if filter.emit_restoration()
                            && ts_ns.saturating_sub(st.last_restoration_emit_ns)
                                >= RESTORATION_KERNEL_DEDUP_NS
                        {
                            st.last_restoration_emit_ns = ts_ns;
                            emit_event_with_creds(&EmitArgs {
                                kind: EventKind::UidRestoration,
                                old_uid: source_uid,
                                new_uid: target_uid,
                                gid,
                                pid_tgid,
                                old_cred: old_quad,
                                new_cred: cur_quad,
                                real_cred_uid: real_uid,
                                cred_flags: cflags,
                                aux_regs: [0; 4],
                            });
                        }
                    }
                    CredTransitionDecision::Escalation {
                        source_uid,
                        target_uid,
                    } => {
                        emit_event_with_creds(&EmitArgs {
                            kind,
                            old_uid: source_uid,
                            new_uid: target_uid,
                            gid,
                            pid_tgid,
                            old_cred: old_quad,
                            new_cred: cur_quad,
                            real_cred_uid: real_uid,
                            cred_flags: cflags,
                            aux_regs: [0; 4],
                        });
                    }
                }
                let _ = TID_STATE.insert(&tid, &st, 0);
            } else {
                let tid_origin = st.had_root_origin != 0
                    && ts_ns.saturating_sub(st.drop_ts_ns) <= ROOT_ORIGIN_TTL_NS;
                let mut cflags = CRED_FLAG_FULL_QUAD_VALID;
                if real_differed {
                    cflags |= CRED_FLAG_REAL_CRED_DIFFERED;
                }
                if tid_origin {
                    cflags |= CRED_FLAG_TID_ROOT_ORIGIN;
                }
                let mut dirty = direct_prev.is_none()
                    && (filter.is_tracked(cur_quad.uid) || filter.is_tracked(cur_quad.euid));

                if watch_cap_seccomp {
                    if let Some(cur_cap) = cur_cap_eff {
                        if st.cap_seeded != 0 && cur_cap != st.last_cap_eff {
                            if let Some(source_uid) = classify_cap_escalation(
                                &filter,
                                &CapEscalationInput {
                                    old_quad: st.last_quad,
                                    new_quad: cur_quad,
                                    real_cred_uid: real_uid,
                                    tid_had_root_origin: tid_origin,
                                    old_cap_eff: st.last_cap_eff,
                                    new_cap_eff: cur_cap,
                                },
                            ) {
                                emit_event_with_creds(&EmitArgs {
                                    kind: EventKind::CapEscalation,
                                    old_uid: source_uid,
                                    new_uid: source_uid,
                                    gid,
                                    pid_tgid,
                                    old_cred: st.last_quad,
                                    new_cred: cur_quad,
                                    real_cred_uid: real_uid,
                                    cred_flags: cflags,
                                    aux_regs: [st.last_cap_eff, cur_cap, 0, 0],
                                });
                            }
                            st.last_cap_eff = cur_cap;
                            dirty = true;
                        } else if st.cap_seeded == 0 {
                            st.last_cap_eff = cur_cap;
                            st.cap_seeded = 1;
                            dirty = true;
                        }
                    }

                    if let Some(mode) = cur_seccomp {
                        if st.seccomp_armed != 0 && mode == SECCOMP_MODE_DISABLED {
                            if let Some(source_uid) = classify_seccomp_bypass(
                                &filter,
                                &SeccompBypassInput {
                                    quad: cur_quad,
                                    real_cred_uid: real_uid,
                                    tid_had_root_origin: tid_origin,
                                    was_seccomp_armed: true,
                                    cur_seccomp_mode: mode,
                                },
                            ) {
                                emit_event_with_creds(&EmitArgs {
                                    kind: EventKind::SeccompBypass,
                                    old_uid: source_uid,
                                    new_uid: source_uid,
                                    gid,
                                    pid_tgid,
                                    old_cred: st.last_quad,
                                    new_cred: cur_quad,
                                    real_cred_uid: real_uid,
                                    cred_flags: cflags,
                                    aux_regs: [
                                        SECCOMP_MODE_FILTER as u64,
                                        SECCOMP_MODE_DISABLED as u64,
                                        0,
                                        0,
                                    ],
                                });
                            }
                            st.seccomp_armed = 0;
                            dirty = true;
                        } else if st.seccomp_armed == 0
                            && mode == SECCOMP_MODE_FILTER
                            && !cur_quad.has_uid_zero()
                        {
                            st.seccomp_armed = 1;
                            dirty = true;
                        }
                    }
                }

                if dirty {
                    let _ = TID_STATE.insert(&tid, &st, 0);
                }
            }
        }
        None => {
            if filter.is_tracked(cur_quad.uid) || filter.is_tracked(cur_quad.euid) {
                let (cap_val, cap_ok, sec_armed) = if watch_cap_seccomp {
                    (
                        cur_cap_eff.unwrap_or(0),
                        u32::from(cur_cap_eff.is_some()),
                        u32::from(
                            !cur_quad.has_uid_zero() && cur_seccomp == Some(SECCOMP_MODE_FILTER),
                        ),
                    )
                } else {
                    (0, 0, 0)
                };
                let seed = TidCredState::seeded(cur_quad, real_uid, cap_val, cap_ok, sec_armed);
                let _ = TID_STATE.insert(&tid, &seed, 0);
            }
        }
    }
}

/// Primary credential transition hook at `commit_creds(struct cred *new)` entry.
/// Captures `old_cred`, `real_cred`, and `new_cred` atomically before `commit_creds` swaps them.
#[kprobe]
pub fn kp_commit_creds(ctx: ProbeContext) -> u32 {
    let pid_tgid = bpf_get_current_pid_tgid();
    if is_daemon_process(pid_tgid) {
        return 0;
    }
    let filter = load_uid_filter();
    let off = load_offsets(filter.flags);
    if !off.valid {
        check_and_update_uid_fallback(EventKind::CommitCreds, &filter, pid_tgid);
        return 0;
    }

    let Some(new_cred_ptr) = ctx.arg::<u64>(0) else {
        return 0;
    };
    if new_cred_ptr == 0 {
        return 0;
    }
    let Some((real_cred_ptr, old_cred_ptr)) = read_task_cred_ptrs(&off) else {
        return 0;
    };
    let Some((old_quad, _, _)) = read_cred_fields(old_cred_ptr, &off) else {
        return 0;
    };

    let ts_ns = unsafe { bpf_ktime_get_ns() };

    if !is_valid_kernel_ptr(new_cred_ptr) {
        emit_invalid_cred_diag(
            &ctx,
            &InvalidCredDiagArgs {
                pid_tgid,
                ts_ns,
                old_cred_ptr,
                new_cred_ptr,
                old_quad,
                new_quad: CredUidQuad::uniform(0),
                new_gid: 0,
                old_user_ns: 0,
                new_user_ns: 0,
                new_usage: 0,
                diag_reason: DIAG_REASON_BAD_PTR,
                read_err: 0,
            },
        );
        return 0;
    }

    let new_usage = match read_cred_usage(new_cred_ptr, &off) {
        Ok(u) => u,
        Err(rc) => {
            emit_invalid_cred_diag(
                &ctx,
                &InvalidCredDiagArgs {
                    pid_tgid,
                    ts_ns,
                    old_cred_ptr,
                    new_cred_ptr,
                    old_quad,
                    new_quad: CredUidQuad::uniform(0),
                    new_gid: 0,
                    old_user_ns: 0,
                    new_user_ns: 0,
                    new_usage: 0,
                    diag_reason: DIAG_REASON_READ_FAIL,
                    read_err: rc,
                },
            );
            return 0;
        }
    };

    let (new_quad, new_gid, new_has_cap_setuid) = match read_cred_fields_res(new_cred_ptr, &off) {
        Ok(v) => v,
        Err(rc) => {
            emit_invalid_cred_diag(
                &ctx,
                &InvalidCredDiagArgs {
                    pid_tgid,
                    ts_ns,
                    old_cred_ptr,
                    new_cred_ptr,
                    old_quad,
                    new_quad: CredUidQuad::uniform(0),
                    new_gid: 0,
                    old_user_ns: 0,
                    new_user_ns: 0,
                    new_usage,
                    diag_reason: DIAG_REASON_READ_FAIL,
                    read_err: rc,
                },
            );
            return 0;
        }
    };

    let mut diag_reason = 0u32;
    let mut read_err = 0i32;
    let mut old_user_ns = 0u64;
    let mut new_user_ns = 0u64;

    if new_usage == 0 || new_usage > MAX_SANE_CRED_USAGE {
        diag_reason |= DIAG_REASON_BAD_USAGE;
    }
    if !new_quad.is_sane_uids(new_gid) {
        diag_reason |= DIAG_REASON_BAD_UID;
    }
    if off.user_ns_valid {
        old_user_ns = unsafe {
            bpf_probe_read_kernel::<u64>((old_cred_ptr + off.cred_user_ns) as *const u64)
        }
        .unwrap_or(0);
        match unsafe {
            bpf_probe_read_kernel::<u64>((new_cred_ptr + off.cred_user_ns) as *const u64)
        } {
            Ok(ns) => {
                new_user_ns = ns;
                if !is_valid_kernel_ptr(ns)
                    || (!old_quad.eq_quad(&new_quad) && old_user_ns != 0 && ns != old_user_ns)
                {
                    diag_reason |= DIAG_REASON_BAD_USER_NS;
                }
            }
            Err(rc) => {
                diag_reason |= DIAG_REASON_READ_FAIL;
                read_err = rc;
            }
        }
    }

    if diag_reason != 0 {
        emit_invalid_cred_diag(
            &ctx,
            &InvalidCredDiagArgs {
                pid_tgid,
                ts_ns,
                old_cred_ptr,
                new_cred_ptr,
                old_quad,
                new_quad,
                new_gid,
                old_user_ns,
                new_user_ns,
                new_usage,
                diag_reason,
                read_err,
            },
        );
        return 0;
    }

    let tid = pid_tgid as u32;
    let prev = unsafe { TID_STATE.get(&tid).copied() };
    let tid_origin = prev.is_some_and(|s| {
        s.had_root_origin != 0 && ts_ns.saturating_sub(s.drop_ts_ns) <= ROOT_ORIGIN_TTL_NS
    });

    let real_differed = real_cred_ptr != old_cred_ptr;
    let real_uid = if real_differed {
        unsafe { bpf_probe_read_kernel::<u32>((real_cred_ptr + off.cred_uid) as *const u32) }
            .unwrap_or(old_quad.uid)
    } else {
        old_quad.uid
    };

    let watch_cap_seccomp = filter.watch_cap_seccomp();
    let new_cap_eff = if watch_cap_seccomp {
        read_cap_effective(new_cred_ptr, &off)
    } else {
        None
    };
    let cur_seccomp = if watch_cap_seccomp {
        read_task_seccomp_mode(&off)
    } else {
        None
    };

    let mut cflags = CRED_FLAG_FULL_QUAD_VALID;
    if real_differed {
        cflags |= CRED_FLAG_REAL_CRED_DIFFERED;
    }
    if tid_origin {
        cflags |= CRED_FLAG_TID_ROOT_ORIGIN;
    }

    if old_quad.eq_quad(&new_quad) {
        let mut seccomp_bypassed = false;
        if watch_cap_seccomp {
            if let Some(new_cap) = new_cap_eff {
                if let Some(old_cap) = read_cap_effective(old_cred_ptr, &off) {
                    if let Some(source_uid) = classify_cap_escalation(
                        &filter,
                        &CapEscalationInput {
                            old_quad,
                            new_quad,
                            real_cred_uid: real_uid,
                            tid_had_root_origin: tid_origin,
                            old_cap_eff: old_cap,
                            new_cap_eff: new_cap,
                        },
                    ) {
                        emit_event_with_creds(&EmitArgs {
                            kind: EventKind::CapEscalation,
                            old_uid: source_uid,
                            new_uid: source_uid,
                            gid: new_gid,
                            pid_tgid,
                            old_cred: old_quad,
                            new_cred: new_quad,
                            real_cred_uid: real_uid,
                            cred_flags: cflags,
                            aux_regs: [old_cap, new_cap, 0, 0],
                        });
                    }
                }
            }
            if let (Some(st), Some(mode)) = (prev, cur_seccomp) {
                if st.seccomp_armed != 0 && mode == SECCOMP_MODE_DISABLED {
                    if let Some(source_uid) = classify_seccomp_bypass(
                        &filter,
                        &SeccompBypassInput {
                            quad: new_quad,
                            real_cred_uid: real_uid,
                            tid_had_root_origin: tid_origin,
                            was_seccomp_armed: true,
                            cur_seccomp_mode: mode,
                        },
                    ) {
                        seccomp_bypassed = true;
                        emit_event_with_creds(&EmitArgs {
                            kind: EventKind::SeccompBypass,
                            old_uid: source_uid,
                            new_uid: source_uid,
                            gid: new_gid,
                            pid_tgid,
                            old_cred: old_quad,
                            new_cred: new_quad,
                            real_cred_uid: real_uid,
                            cred_flags: cflags,
                            aux_regs: [
                                SECCOMP_MODE_FILTER as u64,
                                SECCOMP_MODE_DISABLED as u64,
                                0,
                                0,
                            ],
                        });
                    }
                }
            }
        }

        let is_priv_override =
            real_differed && (real_uid % AID_USER_OFFSET) <= filter.target_uid_max;
        if let Some(mut st) = prev {
            let mut dirty = false;
            // If an existing non-root thread explicitly drops CAP_SETUID, revoke root-origin marker.
            if tid_origin && new_quad.all_nonzero() && new_has_cap_setuid == Some(false) {
                st.had_root_origin = 0;
                st.drop_ts_ns = 0;
                dirty = true;
            }
            if watch_cap_seccomp && !is_priv_override {
                if let Some(cap) = new_cap_eff {
                    if st.cap_seeded == 0 || st.last_cap_eff != cap {
                        st.last_cap_eff = cap;
                        st.cap_seeded = 1;
                        dirty = true;
                    }
                }
                if seccomp_bypassed {
                    st.seccomp_armed = 0;
                    dirty = true;
                } else if let Some(mode) = cur_seccomp {
                    if mode == SECCOMP_MODE_FILTER
                        && st.seccomp_armed == 0
                        && !new_quad.has_uid_zero()
                    {
                        st.seccomp_armed = 1;
                        dirty = true;
                    } else if mode == SECCOMP_MODE_DISABLED && st.seccomp_armed != 0 {
                        st.seccomp_armed = 0;
                        dirty = true;
                    }
                }
            }
            if dirty {
                let _ = TID_STATE.insert(&tid, &st, 0);
            }
        } else if !is_priv_override
            && (filter.is_tracked(new_quad.uid) || filter.is_tracked(new_quad.euid))
        {
            let (cap_val, cap_ok, sec_armed) = if watch_cap_seccomp {
                (
                    new_cap_eff.unwrap_or(0),
                    u32::from(new_cap_eff.is_some()),
                    u32::from(!new_quad.has_uid_zero() && cur_seccomp == Some(SECCOMP_MODE_FILTER)),
                )
            } else {
                (0, 0, 0)
            };
            let seed = TidCredState::seeded(new_quad, real_uid, cap_val, cap_ok, sec_armed);
            let _ = TID_STATE.insert(&tid, &seed, 0);
        }
        return 0;
    }

    let decision = classify_cred_transition(
        &filter,
        &CredTransitionInput {
            old: old_quad,
            new: new_quad,
            real_cred_uid: real_uid,
            real_cred_differed: real_differed,
            tid_had_root_origin: tid_origin,
            new_has_cap_setuid,
        },
    );

    let mut next_state = prev.unwrap_or_else(|| TidCredState::seeded_basic(new_quad, new_quad.uid));
    next_state.last_quad = new_quad;
    next_state.real_uid = new_quad.uid;
    if let Some(cap) = new_cap_eff {
        next_state.last_cap_eff = cap;
        next_state.cap_seeded = 1;
    }
    if new_quad.has_uid_zero() {
        next_state.seccomp_armed = 0;
    } else if cur_seccomp == Some(SECCOMP_MODE_FILTER) {
        next_state.seccomp_armed = 1;
    } else if cur_seccomp == Some(SECCOMP_MODE_DISABLED) {
        next_state.seccomp_armed = 0;
    }

    match decision {
        CredTransitionDecision::Ignore {
            record_root_drop,
            clear_root_origin,
        } => {
            if record_root_drop {
                next_state.had_root_origin = 1;
                next_state.drop_ts_ns = ts_ns;
            } else if clear_root_origin {
                next_state.had_root_origin = 0;
                next_state.drop_ts_ns = 0;
            }
        }
        CredTransitionDecision::Restoration {
            source_uid,
            target_uid,
        } => {
            if filter.emit_restoration()
                && ts_ns.saturating_sub(next_state.last_restoration_emit_ns)
                    >= RESTORATION_KERNEL_DEDUP_NS
            {
                next_state.last_restoration_emit_ns = ts_ns;
                emit_event_with_creds(&EmitArgs {
                    kind: EventKind::UidRestoration,
                    old_uid: source_uid,
                    new_uid: target_uid,
                    gid: new_gid,
                    pid_tgid,
                    old_cred: old_quad,
                    new_cred: new_quad,
                    real_cred_uid: real_uid,
                    cred_flags: cflags,
                    aux_regs: [0; 4],
                });
            }
        }
        CredTransitionDecision::Escalation {
            source_uid,
            target_uid,
        } => {
            emit_event_with_creds(&EmitArgs {
                kind: EventKind::CommitCreds,
                old_uid: source_uid,
                new_uid: target_uid,
                gid: new_gid,
                pid_tgid,
                old_cred: old_quad,
                new_cred: new_quad,
                real_cred_uid: real_uid,
                cred_flags: cflags,
                aux_regs: [0; 4],
            });
        }
    }

    let should_store = next_state.had_root_origin != 0
        || prev.is_some()
        || filter.is_tracked(new_quad.uid)
        || filter.is_tracked(new_quad.euid);
    if should_store {
        let _ = TID_STATE.insert(&tid, &next_state, 0);
    }

    0
}

#[inline(always)]
fn write_calib(idx: u32, val: u64) {
    if let Some(slot) = CALIB.get_ptr_mut(idx) {
        unsafe {
            *slot = val;
        }
    }
}

/// Temporary startup-only calibration probe used solely when `/sys/kernel/btf/vmlinux` is absent.
/// Userspace attaches this probe for ~5ms, runs a short-lived calibration thread, and detaches it.
#[kprobe]
pub fn kp_calib_commit_creds(ctx: ProbeContext) -> u32 {
    let tid = bpf_get_current_pid_tgid() as u32;
    let target_tid = CALIB.get(0).copied().unwrap_or(0);
    if target_tid == 0 || (tid as u64) != target_tid {
        return 0;
    }
    let Some(new_cred) = ctx.arg::<u64>(0) else {
        return 0;
    };
    if new_cred == 0 {
        return 0;
    }

    let status = CALIB.get(5).copied().unwrap_or(0);
    if status == 0 {
        let mut idx = 0u64;
        while idx < 8 {
            let off = 4u64 + idx * 4;
            if let Ok(vals) =
                unsafe { bpf_probe_read_kernel::<[u32; 6]>((new_cred + off) as *const [u32; 6]) }
            {
                if vals[0] == 42411
                    && vals[1] == 42412
                    && vals[2] == 42413
                    && vals[3] == 42414
                    && vals[4] == 42415
                    && vals[5] == 42416
                {
                    write_calib(1, new_cred);
                    write_calib(2, off);
                    write_calib(5, 1);
                    return 0;
                }
            }
            idx += 1;
        }
        return 0;
    }

    if status == 1 {
        let prev_cred = CALIB.get(1).copied().unwrap_or(0);
        if prev_cred == 0 {
            return 0;
        }
        let task = unsafe { bpf_get_current_task() };
        if task == 0 {
            return 0;
        }
        let mut i = 0u64;
        while i < 512 {
            let off = 0x300u64 + i * 8;
            if let Ok(ptrs) =
                unsafe { bpf_probe_read_kernel::<[u64; 2]>((task + off) as *const [u64; 2]) }
            {
                if ptrs[0] == prev_cred && ptrs[1] == prev_cred {
                    write_calib(3, off);
                    write_calib(4, off + 8);
                    write_calib(5, 2);
                    write_calib(0, 0);
                    return 0;
                }
            }
            i += 1;
        }
    }

    0
}

#[tracepoint]
pub fn sched_process_fork(_ctx: TracePointContext) -> u32 {
    check_and_update_uid(EventKind::UidEscalation);
    0
}

#[tracepoint]
pub fn sched_process_exec(_ctx: TracePointContext) -> u32 {
    let pid_tgid = bpf_get_current_pid_tgid();
    if is_daemon_process(pid_tgid) {
        return 0;
    }

    check_and_update_uid(EventKind::UidEscalation);

    // Clear per-TID root-origin state on execve image replacement to prevent bypasses.
    let tid = pid_tgid as u32;
    let tgid = (pid_tgid >> 32) as u32;
    let _ = TID_STATE.remove(&tid);
    if tid != tgid {
        let _ = TID_STATE.remove(&tgid);
    }

    let filter = load_uid_filter();
    let off = load_offsets(filter.flags);
    if off.valid {
        if let Some((real_cred_ptr, cred_ptr)) = read_task_cred_ptrs(&off) {
            if let Some((cur_quad, gid, _)) = read_cred_fields(cred_ptr, &off) {
                let real_differed = real_cred_ptr != cred_ptr;
                let real_uid = if real_differed {
                    unsafe {
                        bpf_probe_read_kernel::<u32>((real_cred_ptr + off.cred_uid) as *const u32)
                    }
                    .unwrap_or(cur_quad.uid)
                } else {
                    cur_quad.uid
                };
                if filter.is_tracked(cur_quad.uid) || filter.is_tracked(cur_quad.euid) {
                    let (cap_val, cap_ok, sec_armed) = if filter.watch_cap_seccomp() {
                        let cap = read_cap_effective(cred_ptr, &off);
                        let sec = read_task_seccomp_mode(&off);
                        (
                            cap.unwrap_or(0),
                            u32::from(cap.is_some()),
                            u32::from(!cur_quad.has_uid_zero() && sec == Some(SECCOMP_MODE_FILTER)),
                        )
                    } else {
                        (0, 0, 0)
                    };
                    let seed = TidCredState::seeded(cur_quad, real_uid, cap_val, cap_ok, sec_armed);
                    let _ = TID_STATE.insert(&tid, &seed, 0);
                }
                if cur_quad.uid == 0 || cur_quad.euid == 0 {
                    let mut cflags = CRED_FLAG_FULL_QUAD_VALID;
                    if real_differed {
                        cflags |= CRED_FLAG_REAL_CRED_DIFFERED;
                    }
                    emit_event_with_creds(&EmitArgs {
                        kind: EventKind::PrivilegedExec,
                        old_uid: cur_quad.uid,
                        new_uid: cur_quad.euid,
                        gid,
                        pid_tgid,
                        old_cred: cur_quad,
                        new_cred: cur_quad,
                        real_cred_uid: real_uid,
                        cred_flags: cflags,
                        aux_regs: [0; 4],
                    });
                }
                return 0;
            }
        }
    }

    let uid_gid = bpf_get_current_uid_gid();
    let uid = uid_gid as u32;
    let gid = (uid_gid >> 32) as u32;
    if filter.is_tracked(uid) {
        let seed = TidCredState::seeded_basic(CredUidQuad::uniform(uid), uid);
        let _ = TID_STATE.insert(&tid, &seed, 0);
    }
    if uid == 0 {
        let quad = CredUidQuad::uniform(0);
        emit_event_with_creds(&EmitArgs {
            kind: EventKind::PrivilegedExec,
            old_uid: 0,
            new_uid: 0,
            gid,
            pid_tgid,
            old_cred: quad,
            new_cred: quad,
            real_cred_uid: 0,
            cred_flags: 0,
            aux_regs: [0; 4],
        });
    }
    0
}

#[tracepoint]
pub fn sched_process_exit(_ctx: TracePointContext) -> u32 {
    let tid = bpf_get_current_pid_tgid() as u32;
    let _ = TID_STATE.remove(&tid);
    0
}

/// Catches DKOM privilege escalation that bypasses `commit_creds()`.
#[tracepoint]
pub fn sys_exit_all(_ctx: TracePointContext) -> u32 {
    check_and_update_uid(EventKind::UidEscalation);
    0
}

#[kprobe]
pub fn kp_init_module(_ctx: ProbeContext) -> u32 {
    emit_current(EventKind::ModuleLoad);
    0
}

#[kprobe]
pub fn kp_finit_module(_ctx: ProbeContext) -> u32 {
    emit_current(EventKind::ModuleLoad);
    0
}

#[tracepoint]
pub fn tp_module_load(_ctx: TracePointContext) -> u32 {
    emit_current(EventKind::ModuleLoad);
    0
}

#[kprobe]
pub fn kp_sel_write_enforce(_ctx: ProbeContext) -> u32 {
    emit_current(EventKind::SelinuxWriteEnforce);
    0
}

#[kprobe]
pub fn kp_selinux_setenforce(_ctx: ProbeContext) -> u32 {
    emit_current(EventKind::SelinuxWriteEnforce);
    0
}

#[kprobe]
pub fn kp_tls_init(_ctx: ProbeContext) -> u32 {
    emit_current(EventKind::KtlsAttach);
    0
}

#[kprobe]
pub fn kp_tcp_set_ulp(_ctx: ProbeContext) -> u32 {
    emit_current(EventKind::KtlsAttach);
    0
}

#[kprobe]
pub fn kp_io_uring_setup(_ctx: ProbeContext) -> u32 {
    emit_if_tracked(EventKind::SyscallIoUringSetup);
    0
}

#[kprobe]
pub fn kp_userfaultfd(_ctx: ProbeContext) -> u32 {
    emit_if_tracked(EventKind::SyscallUserfaultfd);
    0
}

#[kprobe]
pub fn kp_bpf(_ctx: ProbeContext) -> u32 {
    emit_if_tracked(EventKind::SyscallBpf);
    0
}

#[kprobe]
pub fn kp_ptrace(_ctx: ProbeContext) -> u32 {
    emit_if_tracked(EventKind::SyscallPtrace);
    0
}

#[kprobe]
pub fn kp_memfd_create(_ctx: ProbeContext) -> u32 {
    emit_if_tracked(EventKind::SyscallMemfdCreate);
    0
}

#[kprobe]
pub fn kp_perf_event_open(_ctx: ProbeContext) -> u32 {
    emit_if_tracked(EventKind::SyscallPerfEventOpen);
    0
}

#[kprobe]
pub fn kp_unshare(_ctx: ProbeContext) -> u32 {
    emit_if_tracked(EventKind::SyscallUnshare);
    0
}

#[kprobe]
pub fn kp_splice(_ctx: ProbeContext) -> u32 {
    emit_if_tracked(EventKind::SyscallSplice);
    0
}

#[cfg(not(test))]
#[panic_handler]
fn panic(_info: &core::panic::PanicInfo) -> ! {
    loop {}
}
