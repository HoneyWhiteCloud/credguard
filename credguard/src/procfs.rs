use std::{
    fs,
    path::{Path, PathBuf},
};

use serde::Serialize;

const MAX_CMDLINE_BYTES: usize = 256;
const MAX_FD_SCAN: usize = 64;
const MAX_NOTABLE_FDS: usize = 16;

#[derive(Debug, Clone, Default, Serialize)]
pub struct ProcSnapshot {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub cmdline: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub exe: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub ppid: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub selinux: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub status_uid: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub parent_comm: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub parent_exe: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub parent_selinux: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub notable_fds: Option<Vec<String>>,
}

impl ProcSnapshot {
    /// Captures `/proc/<pid>` (and thread-specific `/proc/<pid>/task/<tid>`) metadata
    /// with optional parent-process, open-FD, and SELinux context forensics.
    pub fn capture_with(
        pid: u32,
        tid: u32,
        include_parent: bool,
        include_fds: bool,
        include_selinux: bool,
    ) -> Self {
        let base = PathBuf::from(format!("/proc/{pid}"));
        let task_base = if tid > 0 && tid != pid {
            let candidate = base.join("task").join(tid.to_string());
            if candidate.exists() {
                candidate
            } else {
                base.clone()
            }
        } else {
            base.clone()
        };
        if !base.exists() && !task_base.exists() {
            return Self::default();
        }

        let cmdline = read_cmdline(&base);
        let exe = read_exe(&base);
        let selinux = if include_selinux {
            read_selinux(&task_base).or_else(|| {
                if task_base != base {
                    read_selinux(&base)
                } else {
                    None
                }
            })
        } else {
            None
        };
        let (ppid, status_uid) = {
            let (t_ppid, t_uid) = read_status_fields(&task_base);
            if task_base != base && (t_ppid.is_none() || t_uid.is_none()) {
                let (p_ppid, p_uid) = read_status_fields(&base);
                (t_ppid.or(p_ppid), t_uid.or(p_uid))
            } else {
                (t_ppid, t_uid)
            }
        };

        let (parent_comm, parent_exe, parent_selinux) = if include_parent {
            if let Some(parent_pid) = ppid.filter(|&p| p > 0) {
                let pbase = PathBuf::from(format!("/proc/{parent_pid}"));
                (
                    read_trimmed(&pbase.join("comm")),
                    read_exe(&pbase),
                    if include_selinux {
                        read_selinux(&pbase)
                    } else {
                        None
                    },
                )
            } else {
                (None, None, None)
            }
        } else {
            (None, None, None)
        };

        let notable_fds = if include_fds {
            read_notable_fds(&base)
        } else {
            None
        };

        Self {
            cmdline,
            exe,
            ppid,
            selinux,
            status_uid,
            parent_comm,
            parent_exe,
            parent_selinux,
            notable_fds,
        }
    }
}

fn read_exe(base: &Path) -> Option<String> {
    fs::read_link(base.join("exe"))
        .ok()
        .map(|p| p.to_string_lossy().into_owned())
}

fn read_selinux(base: &Path) -> Option<String> {
    read_trimmed(&base.join("attr/current"))
}

fn read_trimmed(path: &Path) -> Option<String> {
    fs::read_to_string(path)
        .ok()
        .map(|s| s.trim_matches(['\0', '\n', '\r', ' ']).to_string())
        .filter(|s| !s.is_empty())
}

fn read_cmdline(base: &Path) -> Option<String> {
    let mut bytes = fs::read(base.join("cmdline")).ok()?;
    if bytes.is_empty() {
        return None;
    }
    if bytes.len() > MAX_CMDLINE_BYTES {
        bytes.truncate(MAX_CMDLINE_BYTES);
    }
    for b in &mut bytes {
        if *b == 0 {
            *b = b' ';
        }
    }
    let text = String::from_utf8_lossy(&bytes).trim().to_string();
    (!text.is_empty()).then_some(text)
}

fn read_status_fields(base: &Path) -> (Option<u32>, Option<String>) {
    let Ok(status) = fs::read_to_string(base.join("status")) else {
        return (None, None);
    };

    let mut ppid = None;
    let mut uid = None;
    for line in status.lines() {
        if let Some(rest) = line.strip_prefix("PPid:") {
            ppid = rest.trim().parse::<u32>().ok();
        } else if let Some(rest) = line.strip_prefix("Uid:") {
            let normalized = rest.split_whitespace().collect::<Vec<_>>().join(" ");
            if !normalized.is_empty() {
                uid = Some(normalized);
            }
        }
        if ppid.is_some() && uid.is_some() {
            break;
        }
    }
    (ppid, uid)
}

fn read_notable_fds(base: &Path) -> Option<Vec<String>> {
    let entries = fs::read_dir(base.join("fd")).ok()?;
    let mut out = Vec::new();
    for entry in entries.take(MAX_FD_SCAN).flatten() {
        let Ok(target) = fs::read_link(entry.path()) else {
            continue;
        };
        let s = target.to_string_lossy();
        if is_notable_fd(&s) && !out.iter().any(|existing| existing == s.as_ref()) {
            out.push(s.into_owned());
            if out.len() >= MAX_NOTABLE_FDS {
                break;
            }
        }
    }
    (!out.is_empty()).then_some(out)
}

fn is_notable_fd(target: &str) -> bool {
    if target == "/dev/null" || target.starts_with("/dev/pts/") {
        return false;
    }
    [
        ".ko", ".so", "/data/", "/vendor/", "/dev/", "memfd:", "/tmp/",
    ]
    .iter()
    .any(|needle| target.contains(needle))
}
