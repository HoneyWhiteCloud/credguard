use std::{
    fs::{self, File, OpenOptions},
    io::{BufWriter, Write},
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};

use anyhow::Context;
use serde::Serialize;

/// Append-only JSONL writer with single-backup size-based rotation (`<path>.1`).
///
/// Every record can carry a stable `event_id` (`<daemon-start-ms-hex>-<counter-hex>`), allocated
/// via [`JsonlLogger::next_event_id`] *before* the notification is dispatched so the Android app
/// can deep-link a notification to the exact JSONL record it describes.
pub struct JsonlLogger {
    path: PathBuf,
    backup_path: PathBuf,
    max_bytes: u64,
    current_bytes: u64,
    writer: BufWriter<File>,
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
        let (writer, current_bytes) = open_append(&path)?;

        let start_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as u64)
            .unwrap_or(0);

        Ok(Self {
            path,
            backup_path,
            max_bytes,
            current_bytes,
            writer,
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

    pub fn write_record<T: Serialize>(&mut self, record: &T) -> anyhow::Result<()> {
        let mut line = serde_json::to_string(record).context("failed to serialize log record")?;
        line.push('\n');

        if self.max_bytes > 0
            && self.current_bytes > 0
            && self.current_bytes + (line.len() as u64) > self.max_bytes
        {
            self.rotate()?;
        }

        self.writer
            .write_all(line.as_bytes())
            .context("failed to write JSONL record")?;
        self.writer
            .flush()
            .context("failed to flush JSONL record")?;
        self.current_bytes += line.len() as u64;
        Ok(())
    }

    fn rotate(&mut self) -> anyhow::Result<()> {
        self.writer.flush()?;
        if self.backup_path.exists() {
            let _ = fs::remove_file(&self.backup_path);
        }
        fs::rename(&self.path, &self.backup_path).with_context(|| {
            format!(
                "failed to rotate {} to {}",
                self.path.display(),
                self.backup_path.display()
            )
        })?;
        let (writer, current_bytes) = open_append(&self.path)?;
        self.writer = writer;
        self.current_bytes = current_bytes;
        Ok(())
    }
}

fn open_append(path: &Path) -> anyhow::Result<(BufWriter<File>, u64)> {
    let file = OpenOptions::new()
        .create(true)
        .append(true)
        .open(path)
        .with_context(|| format!("failed to open log file {}", path.display()))?;
    let size = file.metadata().map(|m| m.len()).unwrap_or(0);
    Ok((BufWriter::new(file), size))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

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
