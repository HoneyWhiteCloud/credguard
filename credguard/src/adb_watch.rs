use std::{
    collections::{HashMap, HashSet},
    ffi::CString,
    fs, io,
    mem::size_of,
    os::fd::{AsRawFd, FromRawFd, OwnedFd},
    os::unix::ffi::OsStrExt,
    path::{Path, PathBuf},
    ptr,
    time::{Duration, Instant},
};

use log::{debug, warn};
use tokio::io::{unix::AsyncFd, Interest};

pub const DEFAULT_ADB_DIR: &str = "/data/adb";

const WATCH_MASK: u32 =
    libc::IN_CREATE | libc::IN_MODIFY | libc::IN_MOVED_TO | libc::IN_DELETE | libc::IN_CLOSE_WRITE;

const TAMPER_DEDUP_WINDOW: Duration = Duration::from_secs(2);
const CONFIG_CHANGE_DEDUP_WINDOW: Duration = Duration::from_secs(30);
const TAMPER_DEDUP_MAX_ENTRIES: usize = 256;

const IGNORED_SELF_FILES: &[&str] = &[
    "events.jsonl",
    "events.jsonl.1",
    "daemon.log",
    "credguard.pid",
    "baseline.json",
    "config.toml.tmp",
];

const MANAGED_TOP_SUBDIRS: &[&str] = &[
    "service.d",
    "post-fs-data.d",
    "modules",
    "ksu",
    "metamodule",
    "magisk",
    "ap",
    "credguard",
];

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AdbWatchEvent {
    PersistenceTamper { path: String, action: &'static str },
    ModuleConfigChanged { path: String, action: &'static str },
    TrustDbChanged { path: String, action: &'static str },
}

struct WatchState {
    fd: i32,
    base_dir: PathBuf,
    modules_dir: PathBuf,
    wd_to_path: HashMap<i32, PathBuf>,
    path_to_wd: HashMap<PathBuf, i32>,
    recent_tamper: HashMap<(String, bool), Instant>,
    recent_config: HashMap<(String, bool), Instant>,
}

impl WatchState {
    fn new(fd: i32, base_dir: &Path) -> Self {
        Self {
            fd,
            base_dir: base_dir.to_path_buf(),
            modules_dir: base_dir.join("modules"),
            wd_to_path: HashMap::new(),
            path_to_wd: HashMap::new(),
            recent_tamper: HashMap::new(),
            recent_config: HashMap::new(),
        }
    }

    fn add_watch(&mut self, dir: &Path) {
        if !dir.is_dir() || self.path_to_wd.contains_key(dir) {
            return;
        }
        let Ok(c_path) = CString::new(dir.as_os_str().as_bytes()) else {
            return;
        };
        // SAFETY: `self.fd` is an open inotify descriptor and `c_path` is NUL-terminated.
        let wd = unsafe { libc::inotify_add_watch(self.fd, c_path.as_ptr(), WATCH_MASK) };
        if wd < 0 {
            debug!(
                "Skipping inotify watch for {}: {}",
                dir.display(),
                io::Error::last_os_error()
            );
            return;
        }
        let owned = dir.to_path_buf();
        self.wd_to_path.insert(wd, owned.clone());
        self.path_to_wd.insert(owned, wd);
    }

    fn add_initial_watches(&mut self) {
        self.add_watch(&self.base_dir.clone());
        for sub in MANAGED_TOP_SUBDIRS {
            self.add_watch(&self.base_dir.join(sub));
        }
        self.watch_module_subdirs(&self.modules_dir.clone());
    }

    fn watch_module_subdirs(&mut self, modules_dir: &Path) {
        let Ok(entries) = fs::read_dir(modules_dir) else {
            return;
        };
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() {
                self.add_watch(&p);
            }
        }
    }

    fn parse_buffer(&mut self, buf: &[u8], out: &mut Vec<AdbWatchEvent>) {
        let hdr_size = size_of::<libc::inotify_event>();
        let mut offset = 0usize;
        let now = Instant::now();
        let mut seen_trust_in_batch: HashSet<String> = HashSet::new();

        while offset + hdr_size <= buf.len() {
            // SAFETY: bounds checked above; kernel writes packed `inotify_event` records sequentially.
            let ev = unsafe {
                ptr::read_unaligned(buf[offset..].as_ptr().cast::<libc::inotify_event>())
            };
            let name_start = offset + hdr_size;
            let name_len = ev.len as usize;
            if name_start + name_len > buf.len() {
                break;
            }
            offset = name_start + name_len;

            if (ev.mask & libc::IN_IGNORED) != 0 {
                if let Some(old_path) = self.wd_to_path.remove(&ev.wd) {
                    self.path_to_wd.remove(&old_path);
                }
                continue;
            }

            let Some(parent_dir) = self.wd_to_path.get(&ev.wd).cloned() else {
                continue;
            };

            let name_bytes = &buf[name_start..name_start + name_len];
            let nul = name_bytes
                .iter()
                .position(|&b| b == 0)
                .unwrap_or(name_bytes.len());
            if nul == 0 {
                continue;
            }
            let Ok(filename) = std::str::from_utf8(&name_bytes[..nul]) else {
                continue;
            };

            let full_path = parent_dir.join(filename);
            if (ev.mask & libc::IN_ISDIR) != 0 {
                if (ev.mask & (libc::IN_CREATE | libc::IN_MOVED_TO)) != 0 {
                    if parent_dir == self.base_dir && MANAGED_TOP_SUBDIRS.contains(&filename) {
                        self.add_watch(&full_path);
                        if filename == "modules" {
                            self.watch_module_subdirs(&full_path);
                        }
                    } else if parent_dir == self.modules_dir {
                        self.add_watch(&full_path);
                    }
                }
                continue;
            }

            if IGNORED_SELF_FILES.contains(&filename) {
                continue;
            }

            let action = mask_to_action(ev.mask);
            let full_str = full_path.to_string_lossy().into_owned();
            let is_delete = (ev.mask & libc::IN_DELETE) != 0;

            if is_persistence_file(filename) {
                if should_emit_deduped(
                    &mut self.recent_tamper,
                    TAMPER_DEDUP_WINDOW,
                    &full_str,
                    is_delete,
                    now,
                ) {
                    out.push(AdbWatchEvent::PersistenceTamper {
                        path: full_str,
                        action,
                    });
                }
            } else if is_config_file(filename) {
                if should_emit_deduped(
                    &mut self.recent_config,
                    CONFIG_CHANGE_DEDUP_WINDOW,
                    &full_str,
                    is_delete,
                    now,
                ) {
                    out.push(AdbWatchEvent::ModuleConfigChanged {
                        path: full_str,
                        action,
                    });
                }
            } else if is_trust_db_file(filename) && seen_trust_in_batch.insert(full_str.clone()) {
                out.push(AdbWatchEvent::TrustDbChanged {
                    path: full_str,
                    action,
                });
            }
        }
    }
}

fn should_emit_deduped(
    cache: &mut HashMap<(String, bool), Instant>,
    window: Duration,
    path: &str,
    is_delete: bool,
    now: Instant,
) -> bool {
    if cache.len() >= TAMPER_DEDUP_MAX_ENTRIES {
        cache.retain(|_, ts| now.duration_since(*ts) <= window);
    }
    let key = (path.to_string(), is_delete);
    if let Some(&prev) = cache.get(&key) {
        if now.duration_since(prev) < window {
            return false;
        }
    }
    cache.insert(key, now);
    true
}

/// Asynchronous `/data/adb` inotify watcher using kernel-builtin `inotify_init1` + Tokio `AsyncFd`.
pub struct AdbWatcher {
    async_fd: AsyncFd<OwnedFd>,
    state: WatchState,
}

impl AdbWatcher {
    pub fn android_default() -> io::Result<Self> {
        Self::new(Path::new(DEFAULT_ADB_DIR))
    }

    pub fn new(base_dir: &Path) -> io::Result<Self> {
        if !base_dir.is_dir() {
            return Err(io::Error::new(
                io::ErrorKind::NotFound,
                format!("adb watch root {} does not exist", base_dir.display()),
            ));
        }

        // SAFETY: standard Linux syscall returning a new non-blocking cloexec inotify fd.
        let raw_fd = unsafe { libc::inotify_init1(libc::IN_NONBLOCK | libc::IN_CLOEXEC) };
        if raw_fd < 0 {
            return Err(io::Error::last_os_error());
        }
        // SAFETY: `raw_fd` was just created and validated >= 0.
        let owned_fd = unsafe { OwnedFd::from_raw_fd(raw_fd) };
        // SAFETY: `owned_fd` owns a valid open inotify fd for the lifetime of `AsyncFd`.
        let async_fd = unsafe { AsyncFd::register_with_interest(owned_fd, Interest::READABLE) }?;

        let mut state = WatchState::new(async_fd.get_ref().as_raw_fd(), base_dir);
        state.add_initial_watches();

        Ok(Self { async_fd, state })
    }

    pub fn watched_count(&self) -> usize {
        self.state.wd_to_path.len()
    }

    pub async fn next_events(&mut self) -> io::Result<Vec<AdbWatchEvent>> {
        let mut out = Vec::new();
        loop {
            let mut guard = self.async_fd.readable().await?;
            let fd = guard.get_inner().as_raw_fd();
            loop {
                let mut buf = [0u8; 8192];
                // SAFETY: `fd` is owned by `self.async_fd` and `buf` is valid writable storage.
                let n =
                    unsafe { libc::read(fd, buf.as_mut_ptr().cast::<libc::c_void>(), buf.len()) };
                if n > 0 {
                    self.state.parse_buffer(&buf[..n as usize], &mut out);
                    continue;
                }
                if n == 0 {
                    break;
                }
                let err = io::Error::last_os_error();
                if err.kind() == io::ErrorKind::Interrupted {
                    continue;
                }
                if err.kind() == io::ErrorKind::WouldBlock {
                    guard.clear_ready();
                    let n_retry = unsafe {
                        libc::read(fd, buf.as_mut_ptr().cast::<libc::c_void>(), buf.len())
                    };
                    if n_retry > 0 {
                        self.state.parse_buffer(&buf[..n_retry as usize], &mut out);
                        continue;
                    }
                    break;
                }
                return Err(err);
            }
            if !out.is_empty() {
                return Ok(out);
            }
        }
    }
}

/// Waits for `/data/adb` inotify events when enabled, or remains pending forever when disabled.
pub async fn wait_optional_events(watcher: &mut Option<AdbWatcher>) -> Vec<AdbWatchEvent> {
    match watcher.as_mut() {
        Some(w) => match w.next_events().await {
            Ok(events) => events,
            Err(err) => {
                warn!("inotify /data/adb watcher failed ({err}); disabling watcher");
                *watcher = None;
                Vec::new()
            }
        },
        None => std::future::pending().await,
    }
}

fn is_persistence_file(filename: &str) -> bool {
    filename.ends_with(".sh") || filename == "sepolicy.rule"
}

fn is_config_file(filename: &str) -> bool {
    matches!(
        filename,
        "module.prop"
            | "system.prop"
            | "config.toml"
            | ".litemode_enable"
            | ".overlay_enable"
            | "modules.img"
    )
}

fn is_trust_db_file(filename: &str) -> bool {
    matches!(
        filename,
        ".allowlist"
            | ".dynamic_managers"
            | ".dynamic_manager"
            | "dynamic_manager"
            | "magisk.db"
            | "magisk.db-wal"
            | "magisk.db-journal"
            | "package_config"
    )
}

fn mask_to_action(mask: u32) -> &'static str {
    if (mask & libc::IN_DELETE) != 0 {
        "deleted"
    } else if (mask & libc::IN_MOVED_TO) != 0 {
        "moved_to"
    } else if (mask & libc::IN_CREATE) != 0 {
        "created"
    } else if (mask & libc::IN_CLOSE_WRITE) != 0 {
        "written"
    } else {
        "modified"
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn watches_persistence_trust_db_new_modules_and_ignores_self_files() {
        let dir =
            std::env::temp_dir().join(format!("credguard-adb-watch-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(dir.join("service.d")).unwrap();
        fs::create_dir_all(dir.join("post-fs-data.d")).unwrap();
        fs::create_dir_all(dir.join("modules/existing_mod")).unwrap();
        fs::create_dir_all(dir.join("ksu")).unwrap();
        fs::create_dir_all(dir.join("ap")).unwrap();
        fs::create_dir_all(dir.join("credguard")).unwrap();

        let mut watcher = AdbWatcher::new(&dir).unwrap();
        assert!(watcher.watched_count() >= 8);

        // 1. Self-log/cache writes MUST NOT emit any events
        let cg_dir = dir.join("credguard");
        for self_file in IGNORED_SELF_FILES {
            fs::write(cg_dir.join(self_file), b"self-output\n").unwrap();
        }
        // Trigger a real persistence file event right after to flush the inotify read cleanly
        let evil_sh = dir.join("service.d/evil.sh");
        fs::write(&evil_sh, b"#!/system/bin/sh\nid\n").unwrap();

        let events = tokio::time::timeout(Duration::from_secs(2), watcher.next_events())
            .await
            .unwrap()
            .unwrap();
        assert_eq!(events.len(), 1);
        assert!(matches!(
            &events[0],
            AdbWatchEvent::PersistenceTamper { path, .. } if path.ends_with("service.d/evil.sh")
        ));

        // 2. Module prop, system.prop & config.toml emit quiet ModuleConfigChanged (and dedup bursts)
        let mod_prop = dir.join("modules/existing_mod/module.prop");
        fs::write(&mod_prop, b"id=existing_mod\n").unwrap();
        fs::write(&mod_prop, b"id=existing_mod\ndescription=updated\n").unwrap();
        fs::write(dir.join("modules/existing_mod/system.prop"), b"ro.foo=1\n").unwrap();
        fs::write(cg_dir.join("config.toml"), b"watch_shell_uid = false\n").unwrap();

        let mut collected = Vec::new();
        while collected.len() < 3 {
            let batch = tokio::time::timeout(Duration::from_secs(2), watcher.next_events())
                .await
                .unwrap()
                .unwrap();
            collected.extend(batch);
        }
        assert_eq!(
            collected
                .iter()
                .filter(|e| matches!(
                    e,
                    AdbWatchEvent::ModuleConfigChanged { path, .. } if path.ends_with("module.prop")
                ))
                .count(),
            1
        );
        assert!(collected.iter().any(|e| matches!(
            e,
            AdbWatchEvent::ModuleConfigChanged { path, .. } if path.ends_with("system.prop")
        )));
        assert!(collected.iter().any(|e| matches!(
            e,
            AdbWatchEvent::ModuleConfigChanged { path, .. } if path.ends_with("config.toml")
        )));
        assert!(!collected
            .iter()
            .any(|e| matches!(e, AdbWatchEvent::PersistenceTamper { .. })));

        // 3. Trust DB changes emit TrustDbChanged
        fs::write(dir.join("ksu/.allowlist"), b"updated").unwrap();
        fs::write(dir.join("ap/package_config"), b"updated").unwrap();
        let mut trust_events = Vec::new();
        while trust_events.len() < 2 {
            let batch = tokio::time::timeout(Duration::from_secs(2), watcher.next_events())
                .await
                .unwrap()
                .unwrap();
            trust_events.extend(batch);
        }
        assert!(trust_events.iter().any(|e| matches!(
            e,
            AdbWatchEvent::TrustDbChanged { path, .. } if path.ends_with(".allowlist")
        )));
        assert!(trust_events.iter().any(|e| matches!(
            e,
            AdbWatchEvent::TrustDbChanged { path, .. } if path.ends_with("package_config")
        )));

        // 4. Newly created module subdirectory is dynamically watched
        let new_mod = dir.join("modules/runtime_mod");
        fs::create_dir_all(&new_mod).unwrap();
        // Give the watcher one event cycle to pick up IN_CREATE | IN_ISDIR before writing child
        let sep_tmp = dir.join("post-fs-data.d/boot_hook.sh");
        fs::write(&sep_tmp, b"echo hi\n").unwrap();
        let _ = tokio::time::timeout(Duration::from_secs(2), watcher.next_events())
            .await
            .unwrap()
            .unwrap();

        fs::write(new_mod.join("sepolicy.rule"), b"allow app root *\n").unwrap();
        let mod_events = tokio::time::timeout(Duration::from_secs(2), watcher.next_events())
            .await
            .unwrap()
            .unwrap();
        assert!(mod_events.iter().any(|e| matches!(
            e,
            AdbWatchEvent::PersistenceTamper { path, .. } if path.ends_with("runtime_mod/sepolicy.rule")
        )));

        let _ = fs::remove_dir_all(&dir);
    }
}
