use std::{fs, path::Path, sync::mpsc, thread};

use anyhow::{bail, Context};
use aya::{maps::Array, programs::KProbe, Ebpf};
use log::{info, warn};

pub const VMLINUX_BTF_PATH: &str = "/sys/kernel/btf/vmlinux";

const BTF_MAGIC: u16 = 0xEB9F;
const BTF_KIND_INT: u32 = 1;
const BTF_KIND_PTR: u32 = 2;
const BTF_KIND_ARRAY: u32 = 3;
const BTF_KIND_STRUCT: u32 = 4;
const BTF_KIND_UNION: u32 = 5;
const BTF_KIND_ENUM: u32 = 6;
const BTF_KIND_FWD: u32 = 7;
const BTF_KIND_TYPEDEF: u32 = 8;
const BTF_KIND_VOLATILE: u32 = 9;
const BTF_KIND_CONST: u32 = 10;
const BTF_KIND_RESTRICT: u32 = 11;
const BTF_KIND_FUNC: u32 = 12;
const BTF_KIND_FUNC_PROTO: u32 = 13;
const BTF_KIND_VAR: u32 = 14;
const BTF_KIND_DATASEC: u32 = 15;
const BTF_KIND_FLOAT: u32 = 16;
const BTF_KIND_DECL_TAG: u32 = 17;
const BTF_KIND_TYPE_TAG: u32 = 18;
const BTF_KIND_ENUM64: u32 = 19;

/// Resolved byte offsets inside Linux `struct cred` and `struct task_struct`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct KernelOffsets {
    pub source: &'static str,
    pub cred_usage: u32,
    pub cred_uid: u32,
    pub cred_gid: u32,
    pub cred_suid: u32,
    pub cred_euid: u32,
    pub cred_fsuid: u32,
    pub cred_cap_permitted: Option<u32>,
    pub cred_cap_effective: Option<u32>,
    pub cred_user_ns: Option<u32>,
    pub task_real_cred: u32,
    pub task_cred: u32,
    pub task_seccomp: Option<u32>,
}

impl KernelOffsets {
    /// Resolves kernel offsets via `/sys/kernel/btf/vmlinux` first, falling back to
    /// Zero-BTF runtime self-calibration via `kp_calib_commit_creds`.
    pub fn resolve(bpf: &mut Ebpf) -> (Option<Self>, &'static str) {
        match Self::from_btf_path(Path::new(VMLINUX_BTF_PATH)) {
            Ok(offsets) => {
                info!(
                    "Resolved kernel struct offsets via BTF: cred(usage=+{0}, uid=+{1}, gid=+{2}, suid=+{3}, euid=+{4}, fsuid=+{5}, cap_perm={6:?}, cap_eff={7:?}, user_ns={8:?}), task(real_cred=+{9}, cred=+{10}, seccomp={11:?})",
                    offsets.cred_usage,
                    offsets.cred_uid,
                    offsets.cred_gid,
                    offsets.cred_suid,
                    offsets.cred_euid,
                    offsets.cred_fsuid,
                    offsets.cred_cap_permitted,
                    offsets.cred_cap_effective,
                    offsets.cred_user_ns,
                    offsets.task_real_cred,
                    offsets.task_cred,
                    offsets.task_seccomp
                );
                return (Some(offsets), "BTF");
            }
            Err(err) => {
                info!(
                    "BTF offset resolution unavailable ({err:#}); attempting Zero-BTF runtime self-calibration"
                );
            }
        }

        match Self::calibrate_runtime_offsets(bpf) {
            Ok(offsets) => {
                info!(
                    "Resolved kernel struct offsets via Zero-BTF runtime calibration: cred.uid=+{0}, task.real_cred=+{1}, task.cred=+{2}",
                    offsets.cred_uid, offsets.task_real_cred, offsets.task_cred
                );
                (Some(offsets), "Zero-BTF")
            }
            Err(err) => {
                warn!(
                    "Zero-BTF runtime offset calibration failed ({err:#}); falling back to bpf_get_current_uid_gid()"
                );
                (None, "UID-only")
            }
        }
    }

    pub fn from_btf_path(path: &Path) -> anyhow::Result<Self> {
        let bytes = fs::read(path)
            .with_context(|| format!("failed to read BTF file {}", path.display()))?;
        parse_vmlinux_btf(&bytes)
    }

    /// Zero-BTF startup calibration: attaches `kp_calib_commit_creds` temporarily, runs raw
    /// per-thread syscalls on a short-lived worker thread (never modifying main daemon creds),
    /// and detaches immediately.
    fn calibrate_runtime_offsets(bpf: &mut Ebpf) -> anyhow::Result<Self> {
        let (tid_tx, tid_rx) = mpsc::channel::<u64>();
        let (go_tx, go_rx) = mpsc::channel::<()>();

        let link_id = {
            let prog: &mut KProbe = bpf
                .program_mut("kp_calib_commit_creds")
                .context("eBPF object missing kp_calib_commit_creds")?
                .try_into()
                .context("kp_calib_commit_creds is not a KProbe")?;
            prog.load()
                .context("failed to load kp_calib_commit_creds")?;
            prog.attach("commit_creds", 0)
                .context("failed to attach kp_calib_commit_creds")?
        };

        let worker = thread::Builder::new()
            .name("cg-calib".to_string())
            .spawn(move || {
                // SAFETY: raw Linux syscalls on this isolated calibration thread only modify
                // this OS thread's kernel `task_struct->cred` without broadcasting to siblings.
                let tid = unsafe { libc::syscall(libc::SYS_gettid) } as u64;
                let _ = tid_tx.send(tid);
                if go_rx.recv().is_err() {
                    return;
                }
                unsafe {
                    let _ = libc::syscall(libc::SYS_setresgid, 42412u32, 42416u32, 42414u32);
                    let _ = libc::syscall(libc::SYS_setresuid, 42411u32, 42415u32, 42413u32);
                    let _ = libc::syscall(libc::SYS_setfsuid, 42417u32);
                }
            })
            .context("failed to spawn calibration thread")?;

        let calib_tid = tid_rx
            .recv()
            .context("calibration thread exited before reporting tid")?;

        {
            let mut calib: Array<_, u64> = Array::try_from(
                bpf.map_mut("CALIB")
                    .context("eBPF object missing CALIB map")?,
            )
            .context("CALIB map is not Array<u64>")?;
            for idx in 1..6u32 {
                let _ = calib.set(idx, &0, 0);
            }
            calib
                .set(0, &calib_tid, 0)
                .context("failed to write CALIB[0]")?;
        }

        let _ = go_tx.send(());
        let _ = worker.join();

        if let Ok(prog_any) = bpf
            .program_mut("kp_calib_commit_creds")
            .context("missing kp_calib_commit_creds on detach")
        {
            if let Ok(prog) = <&mut KProbe>::try_from(prog_any) {
                let _ = prog.detach(link_id);
            }
        }

        let calib: Array<_, u64> = Array::try_from(
            bpf.map_mut("CALIB")
                .context("eBPF object missing CALIB map")?,
        )
        .context("CALIB map is not Array<u64>")?;

        let status = calib.get(&5, 0).unwrap_or(0);
        let cred_uid = calib.get(&2, 0).unwrap_or(0) as u32;
        let task_real_cred = calib.get(&3, 0).unwrap_or(0) as u32;
        let task_cred = calib.get(&4, 0).unwrap_or(0) as u32;

        if status != 2
            || cred_uid == 0
            || cred_uid > 64
            || !(0x300..16_384).contains(&task_real_cred)
            || task_cred != task_real_cred + 8
        {
            bail!(
                "incomplete calibration (status={status}, cred_uid={cred_uid}, task_real_cred={task_real_cred}, task_cred={task_cred})"
            );
        }

        Ok(Self {
            source: "runtime_calib",
            cred_usage: 0,
            cred_uid,
            cred_gid: cred_uid + 4,
            cred_suid: cred_uid + 8,
            cred_euid: cred_uid + 16,
            cred_fsuid: cred_uid + 24,
            cred_cap_permitted: None,
            cred_cap_effective: None,
            cred_user_ns: None,
            task_real_cred,
            task_cred,
            task_seccomp: None,
        })
    }
}

/// Pure-Rust Linux BTF (`vmlinux`) parser extracting `struct cred` and `struct task_struct` offsets.
pub fn parse_vmlinux_btf(bytes: &[u8]) -> anyhow::Result<KernelOffsets> {
    if bytes.len() < 24 {
        bail!("BTF buffer too short ({} bytes)", bytes.len());
    }
    let magic = read_u16_le(bytes, 0)?;
    if magic != BTF_MAGIC {
        bail!("unexpected BTF magic 0x{magic:04x}");
    }
    let version = bytes[2];
    if version != 1 {
        bail!("unsupported BTF version {version}");
    }

    let hdr_len = read_u32_le(bytes, 4)? as usize;
    let type_off = read_u32_le(bytes, 8)? as usize;
    let type_len = read_u32_le(bytes, 12)? as usize;
    let str_off = read_u32_le(bytes, 16)? as usize;
    let str_len = read_u32_le(bytes, 20)? as usize;

    let type_start = hdr_len
        .checked_add(type_off)
        .context("BTF type_start overflow")?;
    let type_end = type_start
        .checked_add(type_len)
        .context("BTF type_end overflow")?;
    let str_start = hdr_len
        .checked_add(str_off)
        .context("BTF str_start overflow")?;
    let str_end = str_start
        .checked_add(str_len)
        .context("BTF str_end overflow")?;

    if type_end > bytes.len() || str_end > bytes.len() {
        bail!("BTF section bounds exceed file length");
    }

    let types = &bytes[type_start..type_end];
    let strings = &bytes[str_start..str_end];

    let mut cred_usage = None;
    let mut cred_uid = None;
    let mut cred_gid = None;
    let mut cred_suid = None;
    let mut cred_euid = None;
    let mut cred_fsuid = None;
    let mut cred_cap_permitted = None;
    let mut cred_cap_effective = None;
    let mut cred_user_ns = None;
    let mut task_real_cred = None;
    let mut task_cred = None;
    let mut task_seccomp = None;

    let mut pos = 0usize;
    while pos < types.len() {
        if pos + 12 > types.len() {
            bail!("truncated BTF type header at offset {pos}");
        }
        let name_off = read_u32_le(types, pos)? as usize;
        let info = read_u32_le(types, pos + 4)?;
        let vlen = (info & 0xffff) as usize;
        let kind = (info >> 24) & 0x1f;
        let kflag = (info >> 31) & 1;
        pos += 12;

        let extra_bytes = match kind {
            BTF_KIND_INT | BTF_KIND_VAR | BTF_KIND_DECL_TAG => 4usize,
            BTF_KIND_ARRAY => 12usize,
            BTF_KIND_STRUCT | BTF_KIND_UNION | BTF_KIND_DATASEC | BTF_KIND_ENUM64 => {
                vlen.checked_mul(12).context("BTF vlen overflow")?
            }
            BTF_KIND_ENUM | BTF_KIND_FUNC_PROTO => {
                vlen.checked_mul(8).context("BTF vlen overflow")?
            }
            BTF_KIND_PTR | BTF_KIND_FWD | BTF_KIND_TYPEDEF | BTF_KIND_VOLATILE | BTF_KIND_CONST
            | BTF_KIND_RESTRICT | BTF_KIND_FUNC | BTF_KIND_FLOAT | BTF_KIND_TYPE_TAG => 0usize,
            other => bail!("unsupported BTF kind {other} at offset {pos}"),
        };

        if pos + extra_bytes > types.len() {
            bail!("truncated BTF payload for kind {kind} at offset {pos}");
        }

        if kind == BTF_KIND_STRUCT {
            let struct_name = btf_str(strings, name_off);
            if struct_name == Some("cred") {
                for i in 0..vlen {
                    let m_off = pos + i * 12;
                    let m_name_off = read_u32_le(types, m_off)? as usize;
                    let raw_offset = read_u32_le(types, m_off + 8)?;
                    let bit_off = if kflag == 1 {
                        raw_offset & 0x00ff_ffff
                    } else {
                        raw_offset
                    };
                    if bit_off % 8 != 0 {
                        continue;
                    }
                    let byte_off = bit_off / 8;
                    match btf_str(strings, m_name_off) {
                        Some("usage") => cred_usage = Some(byte_off),
                        Some("uid") => cred_uid = Some(byte_off),
                        Some("gid") => cred_gid = Some(byte_off),
                        Some("suid") => cred_suid = Some(byte_off),
                        Some("euid") => cred_euid = Some(byte_off),
                        Some("fsuid") => cred_fsuid = Some(byte_off),
                        Some("cap_permitted") => cred_cap_permitted = Some(byte_off),
                        Some("cap_effective") => cred_cap_effective = Some(byte_off),
                        Some("user_ns") => cred_user_ns = Some(byte_off),
                        _ => {}
                    }
                }
            } else if struct_name == Some("task_struct") {
                for i in 0..vlen {
                    let m_off = pos + i * 12;
                    let m_name_off = read_u32_le(types, m_off)? as usize;
                    let raw_offset = read_u32_le(types, m_off + 8)?;
                    let bit_off = if kflag == 1 {
                        raw_offset & 0x00ff_ffff
                    } else {
                        raw_offset
                    };
                    if bit_off % 8 != 0 {
                        continue;
                    }
                    let byte_off = bit_off / 8;
                    match btf_str(strings, m_name_off) {
                        Some("real_cred") => task_real_cred = Some(byte_off),
                        Some("cred") => task_cred = Some(byte_off),
                        Some("seccomp") => task_seccomp = Some(byte_off),
                        _ => {}
                    }
                }
            }
        }

        pos += extra_bytes;

        if cred_uid.is_some()
            && cred_gid.is_some()
            && cred_suid.is_some()
            && cred_euid.is_some()
            && cred_fsuid.is_some()
            && task_real_cred.is_some()
            && task_cred.is_some()
        {
            break;
        }
    }

    let offsets = KernelOffsets {
        source: "btf",
        cred_usage: cred_usage.unwrap_or(0),
        cred_uid: cred_uid.context("BTF missing cred.uid")?,
        cred_gid: cred_gid.context("BTF missing cred.gid")?,
        cred_suid: cred_suid.context("BTF missing cred.suid")?,
        cred_euid: cred_euid.context("BTF missing cred.euid")?,
        cred_fsuid: cred_fsuid.context("BTF missing cred.fsuid")?,
        cred_cap_permitted,
        cred_cap_effective,
        cred_user_ns,
        task_real_cred: task_real_cred.context("BTF missing task_struct.real_cred")?,
        task_cred: task_cred.context("BTF missing task_struct.cred")?,
        task_seccomp,
    };

    validate_offsets(&offsets)?;
    Ok(offsets)
}

fn validate_offsets(o: &KernelOffsets) -> anyhow::Result<()> {
    if o.cred_usage >= 64
        || o.cred_uid >= 256
        || o.cred_gid >= 256
        || o.cred_suid >= 256
        || o.cred_euid >= 256
        || o.cred_fsuid >= 256
        || o.cred_cap_permitted.is_some_and(|c| c >= 256)
        || o.cred_cap_effective.is_some_and(|c| c >= 256)
        || o.cred_user_ns.is_some_and(|u| u >= 512)
    {
        bail!("cred field offset out of sane range: {o:?}");
    }
    if o.task_real_cred >= 16_384
        || o.task_cred >= 16_384
        || o.task_seccomp.is_some_and(|s| s >= 16_384)
        || o.task_real_cred == o.task_cred
    {
        bail!("task_struct cred offset out of sane range: {o:?}");
    }
    Ok(())
}

fn read_u16_le(buf: &[u8], off: usize) -> anyhow::Result<u16> {
    let slice: [u8; 2] = buf
        .get(off..off + 2)
        .context("unexpected EOF reading u16")?
        .try_into()?;
    Ok(u16::from_le_bytes(slice))
}

fn read_u32_le(buf: &[u8], off: usize) -> anyhow::Result<u32> {
    let slice: [u8; 4] = buf
        .get(off..off + 4)
        .context("unexpected EOF reading u32")?
        .try_into()?;
    Ok(u32::from_le_bytes(slice))
}

fn btf_str(strings: &[u8], off: usize) -> Option<&str> {
    let rest = strings.get(off..)?;
    let nul = rest.iter().position(|&b| b == 0)?;
    std::str::from_utf8(&rest[..nul]).ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn build_synthetic_btf(cred_uid_byte_off: u32, kflag: u32, task_real_cred_off: u32) -> Vec<u8> {
        let mut strings = vec![0u8];
        let mut add_str = |s: &str| -> u32 {
            let off = strings.len() as u32;
            strings.extend_from_slice(s.as_bytes());
            strings.push(0);
            off
        };

        let mut types = Vec::new();
        // Dummy INT type to ensure sequential walker handles non-struct kinds
        let int_name = add_str("u32");
        types.extend_from_slice(&int_name.to_le_bytes());
        types.extend_from_slice(&(BTF_KIND_INT << 24).to_le_bytes());
        types.extend_from_slice(&4u32.to_le_bytes());
        types.extend_from_slice(&32u32.to_le_bytes());

        // struct cred
        let cred_name = add_str("cred");
        let cred_fields = [
            ("usage", 0),
            ("uid", cred_uid_byte_off),
            ("gid", cred_uid_byte_off + 4),
            ("suid", cred_uid_byte_off + 8),
            ("euid", cred_uid_byte_off + 16),
            ("fsuid", cred_uid_byte_off + 24),
            ("cap_permitted", cred_uid_byte_off + 44),
            ("cap_effective", cred_uid_byte_off + 52),
            ("user_ns", cred_uid_byte_off + 128),
        ];
        types.extend_from_slice(&cred_name.to_le_bytes());
        let cred_info = (kflag << 31) | (BTF_KIND_STRUCT << 24) | (cred_fields.len() as u32);
        types.extend_from_slice(&cred_info.to_le_bytes());
        types.extend_from_slice(&176u32.to_le_bytes());
        for (fname, byte_off) in cred_fields {
            let fn_off = add_str(fname);
            let encoded_off = if kflag == 1 {
                (32u32 << 24) | (byte_off * 8)
            } else {
                byte_off * 8
            };
            types.extend_from_slice(&fn_off.to_le_bytes());
            types.extend_from_slice(&1u32.to_le_bytes());
            types.extend_from_slice(&encoded_off.to_le_bytes());
        }

        // struct task_struct
        let task_name = add_str("task_struct");
        let task_fields = [
            ("real_cred", task_real_cred_off),
            ("cred", task_real_cred_off + 8),
            ("seccomp", task_real_cred_off + 320),
        ];
        types.extend_from_slice(&task_name.to_le_bytes());
        let task_info = (kflag << 31) | (BTF_KIND_STRUCT << 24) | (task_fields.len() as u32);
        types.extend_from_slice(&task_info.to_le_bytes());
        types.extend_from_slice(&4096u32.to_le_bytes());
        for (fname, byte_off) in task_fields {
            let fn_off = add_str(fname);
            let encoded_off = if kflag == 1 {
                (64u32 << 24) | (byte_off * 8)
            } else {
                byte_off * 8
            };
            types.extend_from_slice(&fn_off.to_le_bytes());
            types.extend_from_slice(&2u32.to_le_bytes());
            types.extend_from_slice(&encoded_off.to_le_bytes());
        }

        let mut out = Vec::new();
        out.extend_from_slice(&BTF_MAGIC.to_le_bytes());
        out.push(1); // version
        out.push(0); // flags
        out.extend_from_slice(&24u32.to_le_bytes()); // hdr_len
        out.extend_from_slice(&0u32.to_le_bytes()); // type_off
        out.extend_from_slice(&(types.len() as u32).to_le_bytes()); // type_len
        out.extend_from_slice(&(types.len() as u32).to_le_bytes()); // str_off
        out.extend_from_slice(&(strings.len() as u32).to_le_bytes()); // str_len
        out.extend_from_slice(&types);
        out.extend_from_slice(&strings);
        out
    }

    #[test]
    fn parses_linux_6_1_and_6_12_btf_offsets() {
        // Linux <= 6.6 (atomic_t usage => cred.uid at +4)
        let btf_6_1 = build_synthetic_btf(4, 0, 1920);
        let off1 = parse_vmlinux_btf(&btf_6_1).unwrap();
        assert_eq!(off1.source, "btf");
        assert_eq!(off1.cred_usage, 0);
        assert_eq!(off1.cred_uid, 4);
        assert_eq!(off1.cred_gid, 8);
        assert_eq!(off1.cred_suid, 12);
        assert_eq!(off1.cred_euid, 20);
        assert_eq!(off1.cred_fsuid, 28);
        assert_eq!(off1.cred_cap_permitted, Some(48));
        assert_eq!(off1.cred_cap_effective, Some(56));
        assert_eq!(off1.cred_user_ns, Some(132));
        assert_eq!(off1.task_real_cred, 1920);
        assert_eq!(off1.task_cred, 1928);
        assert_eq!(off1.task_seccomp, Some(2240));

        // Linux >= 6.8 / Android 16 GKI 6.12 (atomic_long_t usage => cred.uid at +8, kflag=1)
        let btf_6_12 = build_synthetic_btf(8, 1, 2176);
        let off2 = parse_vmlinux_btf(&btf_6_12).unwrap();
        assert_eq!(off2.cred_usage, 0);
        assert_eq!(off2.cred_uid, 8);
        assert_eq!(off2.cred_euid, 24);
        assert_eq!(off2.cred_fsuid, 32);
        assert_eq!(off2.cred_cap_permitted, Some(52));
        assert_eq!(off2.cred_cap_effective, Some(60));
        assert_eq!(off2.cred_user_ns, Some(136));
        assert_eq!(off2.task_real_cred, 2176);
        assert_eq!(off2.task_cred, 2184);
        assert_eq!(off2.task_seccomp, Some(2496));
    }

    #[test]
    fn validate_offsets_rejects_out_of_range_cap_eff_and_seccomp() {
        let base = KernelOffsets {
            source: "btf",
            cred_usage: 0,
            cred_uid: 8,
            cred_gid: 12,
            cred_suid: 16,
            cred_euid: 24,
            cred_fsuid: 32,
            cred_cap_permitted: Some(52),
            cred_cap_effective: Some(60),
            cred_user_ns: Some(136),
            task_real_cred: 2176,
            task_cred: 2184,
            task_seccomp: Some(2496),
        };
        assert!(validate_offsets(&base).is_ok());

        let mut bad_cap = base;
        bad_cap.cred_cap_effective = Some(256);
        assert!(validate_offsets(&bad_cap).is_err());

        let mut bad_seccomp = base;
        bad_seccomp.task_seccomp = Some(16_384);
        assert!(validate_offsets(&bad_seccomp).is_err());
    }
}
