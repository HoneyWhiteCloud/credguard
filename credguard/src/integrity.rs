use std::{
    collections::HashMap,
    fs::{self, File, OpenOptions},
    io::{BufReader, Read, Write},
    path::{Path, PathBuf},
};

use log::{debug, info, warn};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

const BOOT_ID_PATH: &str = "/proc/sys/kernel/random/boot_id";

pub const DEFAULT_UMH_SYSCTL_PATHS: &[&str] =
    &["/proc/sys/kernel/modprobe", "/proc/sys/kernel/core_pattern"];

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct IntegrityViolation {
    pub path: String,
    pub expected_sha256: String,
    pub actual_sha256: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct SysctlViolation {
    pub path: String,
    pub expected_value: String,
    pub actual_value: String,
}

struct WatchedSysctl {
    baseline: String,
    last_reported: Option<String>,
}

/// Lightweight startup-baseline monitor for Usermodehelper (UMH) sysctl paths
/// (`/proc/sys/kernel/modprobe`, `/proc/sys/kernel/core_pattern`).
pub struct SysctlBaselineMonitor {
    entries: HashMap<PathBuf, WatchedSysctl>,
}

impl SysctlBaselineMonitor {
    pub fn new_default() -> Self {
        Self::new(DEFAULT_UMH_SYSCTL_PATHS)
    }

    pub fn new<P: AsRef<Path>>(paths: &[P]) -> Self {
        let mut entries = HashMap::new();
        for p in paths {
            let path = p.as_ref().to_path_buf();
            if entries.contains_key(&path) {
                continue;
            }
            match read_sysctl_trimmed(&path) {
                Ok(val) => {
                    info!(
                        "UMH sysctl baseline recorded: {} = {:?}",
                        path.display(),
                        val
                    );
                    entries.insert(
                        path,
                        WatchedSysctl {
                            baseline: val,
                            last_reported: None,
                        },
                    );
                }
                Err(err) => {
                    debug!("Skipping unreadable UMH sysctl {}: {err}", path.display());
                }
            }
        }
        Self { entries }
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    pub fn poll_all(&mut self) -> Vec<SysctlViolation> {
        let mut violations = Vec::new();
        for (path, watched) in &mut self.entries {
            let actual = match read_sysctl_trimmed(path) {
                Ok(val) => val,
                Err(err) => {
                    warn!("Failed to read UMH sysctl {}: {err}", path.display());
                    continue;
                }
            };
            if actual == watched.baseline {
                watched.last_reported = None;
                continue;
            }
            if watched.last_reported.as_deref() == Some(actual.as_str()) {
                continue;
            }
            watched.last_reported = Some(actual.clone());
            violations.push(SysctlViolation {
                path: path.to_string_lossy().into_owned(),
                expected_value: watched.baseline.clone(),
                actual_value: actual,
            });
        }
        violations.sort_by(|a, b| a.path.cmp(&b.path));
        violations
    }
}

fn read_sysctl_trimmed(path: &Path) -> std::io::Result<String> {
    let raw = fs::read_to_string(path)?;
    Ok(raw.trim().to_string())
}

#[derive(Debug, Serialize, Deserialize)]
struct BaselineCache {
    boot_id: String,
    hashes: HashMap<String, String>,
}

struct WatchedFile {
    baseline: String,
    last_reported: Option<String>,
}

/// Computes and tracks SHA-256 baselines for critical read-only system binaries/libraries.
pub struct IntegrityMonitor {
    entries: HashMap<PathBuf, WatchedFile>,
}

impl IntegrityMonitor {
    pub fn new_with_cache(paths: &[String], cache_path: &Path) -> Self {
        let boot_id = read_boot_id().unwrap_or_default();
        Self::new_with_boot_id(paths, cache_path, &boot_id)
    }

    pub fn new_with_boot_id(paths: &[String], cache_path: &Path, boot_id: &str) -> Self {
        let cached_hashes = load_cached_hashes(cache_path, boot_id);
        let mut entries = HashMap::new();
        let mut persisted_hashes = HashMap::new();

        for raw in paths {
            let candidate = Path::new(raw);
            let canonical = match fs::canonicalize(candidate) {
                Ok(p) => p,
                Err(err) => {
                    debug!("Skipping missing integrity target {raw}: {err}");
                    continue;
                }
            };
            if entries.contains_key(&canonical) {
                continue;
            }
            let key_str = canonical.to_string_lossy().into_owned();
            if let Some(cached_hash) = cached_hashes.get(&key_str) {
                info!(
                    "Integrity baseline restored from boot cache for {}",
                    canonical.display()
                );
                persisted_hashes.insert(key_str, cached_hash.clone());
                entries.insert(
                    canonical,
                    WatchedFile {
                        baseline: cached_hash.clone(),
                        last_reported: None,
                    },
                );
                continue;
            }

            match sha256_file(&canonical) {
                Ok(hash) => {
                    info!("Integrity baseline recorded for {}", canonical.display());
                    persisted_hashes.insert(key_str, hash.clone());
                    entries.insert(
                        canonical,
                        WatchedFile {
                            baseline: hash,
                            last_reported: None,
                        },
                    );
                }
                Err(err) => {
                    warn!(
                        "Failed to hash integrity target {}: {err}",
                        canonical.display()
                    );
                }
            }
        }

        if !boot_id.is_empty() && !persisted_hashes.is_empty() {
            save_cached_hashes(cache_path, boot_id, persisted_hashes);
        }

        Self { entries }
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    /// Checks a specific path (if tracked) and emits a violation once per distinct tampered hash.
    pub fn check_path(&mut self, path: &Path) -> Option<IntegrityViolation> {
        let key = fs::canonicalize(path).unwrap_or_else(|_| path.to_path_buf());
        let watched = self.entries.get_mut(&key)?;
        Self::verify_entry(&key, watched)
    }

    /// Checks all baselined files and returns any newly observed tampering violations.
    pub fn poll_all(&mut self) -> Vec<IntegrityViolation> {
        let mut violations = Vec::new();
        for (path, watched) in &mut self.entries {
            if let Some(v) = Self::verify_entry(path, watched) {
                violations.push(v);
            }
        }
        violations
    }

    fn verify_entry(path: &Path, watched: &mut WatchedFile) -> Option<IntegrityViolation> {
        let actual = match sha256_file(path) {
            Ok(hash) => hash,
            Err(err) => {
                warn!("Failed to re-hash {}: {err}", path.display());
                return None;
            }
        };

        if actual == watched.baseline {
            watched.last_reported = None;
            return None;
        }

        if watched.last_reported.as_deref() == Some(actual.as_str()) {
            return None;
        }

        watched.last_reported = Some(actual.clone());
        Some(IntegrityViolation {
            path: path.to_string_lossy().into_owned(),
            expected_sha256: watched.baseline.clone(),
            actual_sha256: actual,
        })
    }
}

fn read_boot_id() -> Option<String> {
    fs::read_to_string(BOOT_ID_PATH)
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

fn load_cached_hashes(cache_path: &Path, boot_id: &str) -> HashMap<String, String> {
    if boot_id.is_empty() {
        return HashMap::new();
    }
    let Ok(raw) = fs::read_to_string(cache_path) else {
        return HashMap::new();
    };
    match serde_json::from_str::<BaselineCache>(&raw) {
        Ok(cache) if cache.boot_id == boot_id => cache.hashes,
        _ => HashMap::new(),
    }
}

fn save_cached_hashes(cache_path: &Path, boot_id: &str, hashes: HashMap<String, String>) {
    if let Some(parent) = cache_path.parent() {
        if !parent.as_os_str().is_empty() {
            let _ = fs::create_dir_all(parent);
        }
    }
    let cache = BaselineCache {
        boot_id: boot_id.to_string(),
        hashes,
    };
    let Ok(encoded) = serde_json::to_string_pretty(&cache) else {
        return;
    };

    let mut opts = OpenOptions::new();
    opts.create(true).write(true).truncate(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }

    match opts.open(cache_path) {
        Ok(mut file) => {
            if let Err(err) = file.write_all(encoded.as_bytes()) {
                warn!("Failed to persist baseline cache: {err}");
            }
        }
        Err(err) => {
            warn!(
                "Failed to create baseline cache {}: {err}",
                cache_path.display()
            );
        }
    }
}

fn sha256_file(path: &Path) -> std::io::Result<String> {
    let file = File::open(path)?;
    let mut reader = BufReader::new(file);
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];

    loop {
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }

    let digest = hasher.finalize();
    Ok(hex_encode(&digest))
}

fn hex_encode(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detects_tampering_and_persists_baseline_across_same_boot_id() {
        let dir = std::env::temp_dir().join(format!("credguard-integrity-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();

        let target = dir.join("sample.bin");
        let cache = dir.join("baseline.json");
        fs::write(&target, b"clean-binary-v1").unwrap();

        let paths = vec![
            target.to_string_lossy().into_owned(),
            dir.join("nonexistent").to_string_lossy().into_owned(),
        ];
        let mut monitor = IntegrityMonitor::new_with_boot_id(&paths, &cache, "boot-1");
        assert_eq!(monitor.len(), 1);
        assert!(monitor.poll_all().is_empty());

        // Tamper file and verify immediate detection without duplicate spam
        fs::write(&target, b"dirty-wrap-payload").unwrap();
        assert!(monitor.check_path(&target).is_some());
        assert!(monitor.poll_all().is_empty());

        // Simulate daemon restart on the SAME boot_id while file is still tampered:
        // clean baseline must be restored from cache and immediately flag the tamper!
        let mut restarted = IntegrityMonitor::new_with_boot_id(&paths, &cache, "boot-1");
        assert_eq!(restarted.poll_all().len(), 1);

        // Simulate reboot (new boot_id): baseline updates to current disk contents
        fs::write(&target, b"clean-after-reboot").unwrap();
        let mut rebooted = IntegrityMonitor::new_with_boot_id(&paths, &cache, "boot-2");
        assert!(rebooted.poll_all().is_empty());

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn sysctl_baseline_detects_umh_tamper_and_deduplicates() {
        let dir = std::env::temp_dir().join(format!("credguard-sysctl-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();

        let modprobe = dir.join("modprobe");
        let core_pattern = dir.join("core_pattern");
        fs::write(&modprobe, "/sbin/modprobe\n").unwrap();
        fs::write(&core_pattern, "core\n").unwrap();

        let mut mon = SysctlBaselineMonitor::new(&[
            modprobe.clone(),
            core_pattern.clone(),
            dir.join("missing"),
        ]);
        assert_eq!(mon.len(), 2);
        assert!(mon.poll_all().is_empty());

        // Tamper core_pattern -> single violation, subsequent poll deduplicated
        fs::write(&core_pattern, "|/data/local/tmp/pwn.sh\n").unwrap();
        let v1 = mon.poll_all();
        assert_eq!(v1.len(), 1);
        assert_eq!(v1[0].expected_value, "core");
        assert_eq!(v1[0].actual_value, "|/data/local/tmp/pwn.sh");
        assert!(mon.poll_all().is_empty());

        // Tamper with a different value -> fires again
        fs::write(&core_pattern, "|/dev/evil\n").unwrap();
        assert_eq!(mon.poll_all().len(), 1);

        // Restore then re-tamper with original evil value -> fires again
        fs::write(&core_pattern, "core\n").unwrap();
        assert!(mon.poll_all().is_empty());
        fs::write(&core_pattern, "|/dev/evil\n").unwrap();
        assert_eq!(mon.poll_all().len(), 1);

        let _ = fs::remove_dir_all(&dir);
    }
}
