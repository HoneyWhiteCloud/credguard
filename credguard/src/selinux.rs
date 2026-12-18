use std::{
    fs,
    path::{Path, PathBuf},
};

pub const SELINUX_ENFORCE_PATH: &str = "/sys/fs/selinux/enforce";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SelinuxTransition {
    PermissiveAtStart,
    ChangedToPermissive,
    RestoredToEnforcing,
}

impl SelinuxTransition {
    pub const fn as_event_str(self) -> &'static str {
        match self {
            Self::PermissiveAtStart => "selinux_permissive_initial",
            Self::ChangedToPermissive => "selinux_permissive",
            Self::RestoredToEnforcing => "selinux_enforcing",
        }
    }

    pub const fn severity(self) -> &'static str {
        match self {
            Self::PermissiveAtStart | Self::ChangedToPermissive => "critical",
            Self::RestoredToEnforcing => "info",
        }
    }
}

pub struct SelinuxMonitor {
    enforce_path: PathBuf,
    last_state: Option<u8>,
}

impl SelinuxMonitor {
    pub fn new(enforce_path: impl Into<PathBuf>) -> Self {
        Self {
            enforce_path: enforce_path.into(),
            last_state: None,
        }
    }

    pub fn init(&mut self) -> Option<SelinuxTransition> {
        let state = read_enforce_file(&self.enforce_path);
        self.last_state = state;
        if state == Some(0) {
            Some(SelinuxTransition::PermissiveAtStart)
        } else {
            None
        }
    }

    pub fn poll(&mut self) -> Option<SelinuxTransition> {
        let current = read_enforce_file(&self.enforce_path)?;
        let prev = self.last_state.replace(current);
        match (prev, current) {
            (Some(1), 0) => Some(SelinuxTransition::ChangedToPermissive),
            (Some(0), 1) => Some(SelinuxTransition::RestoredToEnforcing),
            _ => None,
        }
    }
}

pub fn read_enforce_file(path: &Path) -> Option<u8> {
    let raw = fs::read_to_string(path).ok()?;
    match raw.trim() {
        "0" => Some(0),
        "1" => Some(1),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detects_enforcing_to_permissive_transition() {
        let dir = std::env::temp_dir().join(format!(
            "credguard-selinux-test-{}",
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("enforce");

        fs::write(&path, "1\n").unwrap();
        let mut mon = SelinuxMonitor::new(&path);
        assert_eq!(mon.init(), None);
        assert_eq!(mon.poll(), None);

        fs::write(&path, "0\n").unwrap();
        assert_eq!(mon.poll(), Some(SelinuxTransition::ChangedToPermissive));
        assert_eq!(mon.poll(), None);

        fs::write(&path, "1\n").unwrap();
        assert_eq!(mon.poll(), Some(SelinuxTransition::RestoredToEnforcing));

        let _ = fs::remove_dir_all(&dir);
    }
}
