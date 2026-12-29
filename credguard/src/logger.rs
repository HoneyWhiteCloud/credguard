use std::{
    fs::{self, File, OpenOptions},
    io::Write,
    os::unix::fs::{MetadataExt, OpenOptionsExt},
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};

use anyhow::Context;
use serde::Serialize;

fn lock_path(path: &Path) -> PathBuf {
    let mut name = path.as_os_str().to_owned();
    name.push(".lock");
    PathBuf::from(name)
}

/// Android shells without a flock applet keep the lock through their inherited fd 9.
pub fn lock_inherited_fd9(path: &Path) -> anyhow::Result<()> {
    let opened = fs::metadata("/proc/self/fd/9")?;
    let expected = fs::metadata(lock_path(path))?;
    if !opened.is_file() || (opened.dev(), opened.ino()) != (expected.dev(), expected.ino()) {
        anyhow::bail!("fd 9 is not the event log lock");
    }
    // SAFETY: flock borrows the fd, which remains owned by the invoking shell.
    if unsafe { libc::flock(9, libc::LOCK_EX | libc::LOCK_NB) } != 0 {
        return Err(std::io::Error::last_os_error().into());
    }
    Ok(())
}

/// Append-only JSONL writer with single-backup size-based rotation (`<path>.1`).
///
/// Every record can carry a stable `event_id` (`<daemon-start-ms-hex>-<counter-hex>`), allocated
/// via [`JsonlLogger::next_event_id`] *before* the notification is dispatched so the Android app
/// can deep-link a notification to the exact JSONL record it describes.
pub struct JsonlLogger {
    path: PathBuf,
    backup_path: PathBuf,
    max_bytes: u64,
    lock: File,
    event_id_prefix: String,
    event_counter: u64,
}

impl JsonlLogger {
    pub fn new(path: PathBuf, max_bytes: u64) -> anyhow::Result<Self> {
        if let Some(parent) = path.parent() {
            if !parent.as_os_str().is_empty() {
                fs::create_dir_all(parent)
                    .with_context(|| format!("failed to create log dir {}", parent.display()))?;
            }
        }

        let backup_path = PathBuf::from(format!("{}.1", path.display()));
        let lock = open_append(&lock_path(&path))?;
        // Check the destination now, but never cache a descriptor across external pruning.
        open_append(&path)?;

        let start_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as u64)
            .unwrap_or(0);

        Ok(Self {
            path,
            backup_path,
            max_bytes,
            lock,
            event_id_prefix: format!("{start_ms:x}"),
            event_counter: 0,
        })
    }

    /// Allocates a process-unique, monotonically increasing event identifier. The daemon start
    /// timestamp prefix keeps IDs unique across restarts without persisting a counter.
    pub fn next_event_id(&mut self) -> String {
        self.event_counter = self.event_counter.wrapping_add(1);
        format!("{}-{:x}", self.event_id_prefix, self.event_counter)
    }

    pub fn set_max_bytes(&mut self, max_bytes: u64) {
        self.max_bytes = max_bytes;
    }

    pub fn write_record<T: Serialize>(&mut self, record: &T) -> anyhow::Result<()> {
        let mut line = serde_json::to_string(record).context("failed to serialize log record")?;
        line.push('\n');

        // The app takes the same flock while pruning or clearing both generations.
        // Lock a stable sidecar, since rotation and pruning replace the log's inode.
        self.lock.lock().context("failed to lock event log")?;
        let result = self.append_locked(line.as_bytes());
        let unlocked = self.lock.unlock();
        result?;
        unlocked.context("failed to unlock event log")
    }

    fn append_locked(&self, line: &[u8]) -> anyhow::Result<()> {
        let mut writer = open_append(&self.path)?;
        let size = writer.metadata()?.len();
        if self.max_bytes > 0 && size > 0 && size.saturating_add(line.len() as u64) > self.max_bytes
        {
            fs::rename(&self.path, &self.backup_path).with_context(|| {
                format!(
                    "failed to rotate {} to {}",
                    self.path.display(),
                    self.backup_path.display()
                )
            })?;
            writer = open_append(&self.path)?;
        }
        writer
            .write_all(line)
            .context("failed to write JSONL record")
    }
}

fn open_append(path: &Path) -> anyhow::Result<File> {
    OpenOptions::new()
        .create(true)
        .append(true)
        .mode(0o600)
        .open(path)
        .with_context(|| format!("failed to open log file {}", path.display()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn follows_external_replacement_and_truncation() {
        let dir = std::env::temp_dir().join(format!("credguard-prune-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let path = dir.join("events.jsonl");
        let backup = dir.join("events.jsonl.1");
        let mut logger = JsonlLogger::new(path.clone(), 16).unwrap();
        logger.write_record(&json!({"seq":0})).unwrap();
        let pruned = dir.join("events.pruned");
        fs::write(&pruned, b"{}\n").unwrap();
        fs::rename(pruned, &path).unwrap();
        logger.write_record(&json!({"seq":1})).unwrap();
        assert_eq!(fs::read_to_string(&path).unwrap(), "{}\n{\"seq\":1}\n");
        fs::write(&path, b"").unwrap();
        logger.write_record(&json!({"seq":2})).unwrap();
        assert_eq!(fs::read_to_string(&path).unwrap(), "{\"seq\":2}\n");
        assert!(!backup.exists());
        logger.write_record(&json!({"seq":3})).unwrap();
        assert_eq!(fs::read_to_string(backup).unwrap(), "{\"seq\":2}\n");
        assert_eq!(fs::read_to_string(path).unwrap(), "{\"seq\":3}\n");
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn logger_writes_and_rotates() {
        let dir =
            std::env::temp_dir().join(format!("credguard-logger-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();

        let log_path = dir.join("events.jsonl");
        let backup_path = dir.join("events.jsonl.1");

        let mut logger = JsonlLogger::new(log_path.clone(), 80).unwrap();
        for i in 0..5 {
            logger
                .write_record(&json!({ "seq": i, "msg": "privilege_check_event" }))
                .unwrap();
        }

        assert!(log_path.exists());
        assert!(backup_path.exists());
        assert!(!fs::read_to_string(&log_path).unwrap().is_empty());
        assert!(!fs::read_to_string(&backup_path).unwrap().is_empty());

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn event_ids_are_unique_and_prefixed() {
        let dir = std::env::temp_dir().join(format!("credguard-evid-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();

        let mut logger = JsonlLogger::new(dir.join("events.jsonl"), 0).unwrap();
        let a = logger.next_event_id();
        let b = logger.next_event_id();
        assert_ne!(a, b);
        let (pa, ca) = a.split_once('-').unwrap();
        let (pb, cb) = b.split_once('-').unwrap();
        assert_eq!(pa, pb);
        assert_eq!(
            u64::from_str_radix(ca, 16).unwrap() + 1,
            u64::from_str_radix(cb, 16).unwrap()
        );

        let _ = fs::remove_dir_all(&dir);
    }
}
