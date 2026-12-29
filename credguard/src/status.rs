//! Acknowledgement is published after the in-memory swap, never on parse failure.
use crate::config::Config;
use std::{
    fs,
    io::{self, Write},
    os::unix::fs::OpenOptionsExt,
    path::Path,
};

fn atomic(path: &Path, bytes: &[u8], mode: u32) -> io::Result<()> {
    let tmp = path.with_extension(format!("cg-{}.tmp", std::process::id()));
    let mut file = fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(mode)
        .open(&tmp)?;
    let result = (|| {
        file.write_all(bytes)?;
        file.sync_all()?;
        fs::set_permissions(&tmp, std::os::unix::fs::PermissionsExt::from_mode(mode))?;
        fs::rename(&tmp, path)
    })();
    if result.is_err() {
        let _ = fs::remove_file(tmp);
    }
    result
}

fn description(raw: &str, status: &str) -> String {
    let mut result = String::new();
    for line in raw.lines() {
        if line.starts_with("description=") {
            result.push_str(line.split(" [CG | ").next().unwrap_or(line));
            result.push_str(&format!(" [CG | {status}]"));
        } else {
            result.push_str(line);
        }
        result.push('\n');
    }
    result
}

pub struct Runtime {
    pub hooks: usize,
    pub mode: &'static str,
    pub generation: u64,
}

impl Runtime {
    pub fn publish(&self, cfg: Option<&Config>) {
        let path = Path::new("/data/adb/credguard/runtime");
        let prop = Path::new("/data/adb/modules/credguard/module.prop");
        let pid = std::process::id();
        let summary = if let Some(c) = cfg {
            let record = format!(
                "{pid} {} {} {} {} log-lock-v1\n",
                self.hooks,
                self.mode,
                c.kernel_key(),
                self.generation
            );
            if let Err(e) = atomic(path, record.as_bytes(), 0o600) {
                log::warn!("runtime: {e}");
            }
            format!("运行中 | {} Hooks | {}", self.hooks, self.mode)
        } else {
            if !fs::read_to_string(path)
                .unwrap_or_default()
                .starts_with(&format!("{pid} "))
            {
                return;
            }
            let _ = fs::remove_file(path);
            "已停止".into()
        };
        if let Ok(raw) = fs::read_to_string(prop) {
            let updated = description(&raw, &summary);
            if updated != raw {
                if let Err(e) = atomic(prop, updated.as_bytes(), 0o644) {
                    log::warn!("module.prop: {e}");
                }
            }
        }
    }
}

#[test]
fn description_preserves_prefix() {
    let raw = "name=CredGuard\ndescription=Guard [D]\nversion=1\n";
    assert_eq!(
        description(&description(raw, "运行中"), "已停止"),
        "name=CredGuard\ndescription=Guard [D] [CG | 已停止]\nversion=1\n"
    );
}
