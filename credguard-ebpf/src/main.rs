#![no_std]
#![no_main]

use aya_ebpf::{
    helpers::{
        bpf_get_current_comm, bpf_get_current_pid_tgid, bpf_get_current_uid_gid, bpf_ktime_get_ns,
    },
    macros::{kprobe, kretprobe, map, tracepoint},
    maps::{Array, LruHashMap, RingBuf},
    programs::{ProbeContext, RetProbeContext, TracePointContext},
};
use credguard_common::{
    UidFilter, CFG_IDX_FLAGS, CFG_IDX_TARGET_UID_MAX, CFG_IDX_UID_MAX, CFG_IDX_UID_MIN,
    CFG_LEN, Event, EventKind, MAX_COMM_LEN,
};

#[link_section = "license"]
#[no_mangle]
static LICENSE: [u8; 4] = *b"GPL\0";

#[map]
static EVENTS: RingBuf = RingBuf::with_byte_size(256 * 1024, 0);

/// Tracks the last observed UID for tracked threads (`tid -> uid`).
#[map]
static PID_UID: LruHashMap<u32, u32> = LruHashMap::with_max_entries(65_536, 0);

/// Runtime UID filter configuration written by userspace (`[flags, uid_min, uid_max, target_uid_max]`).
#[map]
static CONFIG: Array<u32> = Array::with_max_entries(CFG_LEN as u32, 0);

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
fn emit_event(kind: EventKind, old_uid: u32, new_uid: u32, gid: u32, pid_tgid: u64) {
    let Some(mut entry) = EVENTS.reserve::<Event>(0) else {
        return;
    };

    let comm = bpf_get_current_comm().unwrap_or([0u8; MAX_COMM_LEN]);
    let ts_ns = unsafe { bpf_ktime_get_ns() };

    entry.write(Event {
        ts_ns,
        kind: kind as u32,
        pid: (pid_tgid >> 32) as u32,
        tid: pid_tgid as u32,
        old_uid,
        new_uid,
        gid,
        comm,
    });
    entry.submit(0);
}

#[inline(always)]
fn emit_current(kind: EventKind) {
    let pid_tgid = bpf_get_current_pid_tgid();
    let uid_gid = bpf_get_current_uid_gid();
    let uid = uid_gid as u32;
    let gid = (uid_gid >> 32) as u32;
    emit_event(kind, uid, uid, gid, pid_tgid);
}

#[inline(always)]
fn check_and_update_uid(kind: EventKind) {
    let filter = load_uid_filter();
    let pid_tgid = bpf_get_current_pid_tgid();
    let tid = pid_tgid as u32;
    let tgid = (pid_tgid >> 32) as u32;

    let uid_gid = bpf_get_current_uid_gid();
    let uid = uid_gid as u32;
    let gid = (uid_gid >> 32) as u32;

    let prev_uid = unsafe { PID_UID.get(&tid).copied() }
        .or_else(|| unsafe { PID_UID.get(&tgid).copied() });

    match prev_uid {
        Some(old_uid) => {
            if old_uid != uid {
                let _ = PID_UID.insert(&tid, &uid, 0);
                if filter.is_escalation(old_uid, uid) {
                    emit_event(kind, old_uid, uid, gid, pid_tgid);
                }
            } else if tid != tgid
                && unsafe { PID_UID.get(&tid) }.is_none()
                && filter.is_tracked(uid)
            {
                let _ = PID_UID.insert(&tid, &uid, 0);
            }
        }
        None => {
            if filter.is_tracked(uid) {
                let _ = PID_UID.insert(&tid, &uid, 0);
            }
        }
    }
}

#[inline(always)]
fn emit_if_tracked(kind: EventKind) {
    let filter = load_uid_filter();
    let uid_gid = bpf_get_current_uid_gid();
    let uid = uid_gid as u32;
    if !filter.is_tracked(uid) {
        return;
    }

    let pid_tgid = bpf_get_current_pid_tgid();
    let gid = (uid_gid >> 32) as u32;
    emit_event(kind, uid, uid, gid, pid_tgid);
}

#[tracepoint]
pub fn sched_process_fork(_ctx: TracePointContext) -> u32 {
    check_and_update_uid(EventKind::UidEscalation);
    0
}

#[tracepoint]
pub fn sched_process_exec(_ctx: TracePointContext) -> u32 {
    check_and_update_uid(EventKind::UidEscalation);
    let uid_gid = bpf_get_current_uid_gid();
    if (uid_gid as u32) == 0 {
        let pid_tgid = bpf_get_current_pid_tgid();
        let gid = (uid_gid >> 32) as u32;
        emit_event(EventKind::PrivilegedExec, 0, 0, gid, pid_tgid);
    }
    0
}

#[tracepoint]
pub fn sched_process_exit(_ctx: TracePointContext) -> u32 {
    let tid = bpf_get_current_pid_tgid() as u32;
    let _ = PID_UID.remove(&tid);
    0
}

#[kretprobe]
pub fn kret_commit_creds(_ctx: RetProbeContext) -> u32 {
    check_and_update_uid(EventKind::CommitCreds);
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
