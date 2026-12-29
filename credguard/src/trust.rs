use std::{
    collections::{HashMap, HashSet},
    fs::{self, File},
    io::{Read, Seek, SeekFrom},
    path::{Path, PathBuf},
    process::Command,
    time::{Duration, Instant, SystemTime},
};

use credguard_common::AID_USER_OFFSET;
use log::{debug, info};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::config::Config;

const KSU_ALLOWLIST_MAGIC: u32 = 0x7f4b_5355;
const SUKISU_DYNAMIC_MANAGERS_MAGIC: u32 = 0x4d53_4b44;
const APK_SIG_BLOCK_MAGIC: &[u8; 16] = b"APK Sig Block 42";
const APK_SIG_V2_ID: u32 = 0x7109_871a;
const APK_SIG_V3_ID: u32 = 0xf053_68c0;
const APK_SIG_V31_ID: u32 = 0x1b93_ad61;
const MAX_APK_CERT_LEN: u32 = 0x4000;
const MAX_ZIP_EOCD_SCAN: u64 = 65_557;
const REGISTRY_REFRESH_THROTTLE: Duration = Duration::from_secs(2);
const SESSION_TTL: Duration = Duration::from_secs(600);
const SESSION_MAX_ENTRIES: usize = 2048;

/// Built-in well-known Root Manager package names.
pub(crate) const KNOWN_MANAGER_PACKAGES: &[&str] = &[
    "me.weishu.kernelsu",
    "me.weishu.kernelsu.next",
    "org.bakasu.bakasu",
    "com.resukisu.resukisu",
    "com.sukisu.ultra",
    "com.sukisu.nova",
    "com.sukisu.manager",
    "shirkneko.zako.sukisu",
    "irk.stary.sukisu",
    "com.sakisu.sakisu",
    "com.rifsxd.ksunext",
    "com.kowx712.ksu",
    "com.anatdx.yukisu",
    "me.garfieldhan.holysu",
    "com.topjohnwu.magisk",
    "io.github.vvb2060.magisk",
    "io.github.vvb2060.magisk.lite",
    "io.github.huskydg.magisk",
    "nya.kitsune.magisk",
    "me.bmax.apatch",
];

/// Built-in official KSU/ReSukiSU/BakaSU/SukiSU/SakiSU/RKSU/MKSU/KSU-Next APK v2 cert keys.
pub(crate) const BUILTIN_MANAGER_SIGNATURES: &[(u32, &str, &str)] = &[
    (
        0x0377,
        "d3469712b6214462764a1d8d3e5cbe1d6819a0b629791b9f4101867821f1df64",
        "BakaSU",
    ), // Baka-SU/BakaSU & ReSukiSU
    (
        0x033b,
        "c371061b19d8c7d7d6133c6a9bafe198fa944e50c1b31c9d8daa8d7f1fc2d2d6",
        "KernelSU",
    ), // tiann/KernelSU
    (
        0x0375,
        "484fcba6e6c43b1fb09700633bf2fb4758f13cb0b2f4457b80d075084b26c588",
        "KOWSU",
    ), // KOWX712/KernelSU
    (
        0x035c,
        "947ae944f3de4ed4c21a7e4f7953ecf351bfa2b36239da37a34111ad29993eef",
        "SukiSU-Ultra",
    ), // SukiSU-Ultra
    (
        0x0310,
        "f5391718452b269336a4cf0077b2fc4f9ae91253f061126a2708d5017134287c",
        "SakiSU",
    ), // XingChenRS/SakiSU
    (
        0x0396,
        "f415f4ed9435427e1fdf7f1fccd4dbc07b3d6b8751e4dbcec6f19671f427870b",
        "RKSU",
    ), // rsuntk/KernelSU (RKSU)
    (
        0x0180,
        "7e0c6d7278a3bb8e364e0fcba95afaf3666cf5ff3c245a3b63c8833bd0445cc4",
        "MKSU",
    ), // 5ec1cff/KernelSU (MKSU)
    (
        0x03e6,
        "79e590113c4c4c0c222978e413a5faa801666957b1212a328e46c00c69821bf7",
        "KernelSU-Next",
    ), // KernelSU-Next
];

const PROBE_APP_PACKAGE: &str = "com.credguard.probe";
const KSU_DEBUG_MANAGER_APPID_PATH: &str =
    "/sys/module/kernelsu/parameters/ksu_debug_manager_appid";

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
pub struct AutoAllowEntry {
    pub app_id: u32,
    pub package: String,
    pub source: &'static str,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct RootGrantDiff {
    pub app_id: u32,
    pub package: String,
    pub source: &'static str,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CertKey {
    pub size: Option<u32>,
    pub sha256: String,
    pub source: &'static str,
}

impl CertKey {
    fn matches(&self, cert_len: u32, cert_sha256: &str) -> bool {
        if let Some(expected_len) = self.size {
            if expected_len != cert_len {
                return false;
            }
        }
        self.sha256.eq_ignore_ascii_case(cert_sha256)
    }
}

#[derive(Debug, Clone)]
pub struct TrustPaths {
    pub packages_list: PathBuf,
    pub data_app_dir: PathBuf,
    pub ksu_dynamic_manager: PathBuf,
    pub ksu_dynamic_manager_alt: PathBuf,
    pub ksu_dynamic_managers_bin: PathBuf,
    pub ksu_allowlist: PathBuf,
    pub apatch_package_config: PathBuf,
    pub magisk_db: PathBuf,
    pub magisk_bin: PathBuf,
}

impl TrustPaths {
    pub fn android_default() -> Self {
        Self {
            packages_list: PathBuf::from("/data/system/packages.list"),
            data_app_dir: PathBuf::from("/data/app"),
            ksu_dynamic_manager: PathBuf::from("/data/adb/ksu/.dynamic_manager"),
            ksu_dynamic_manager_alt: PathBuf::from("/data/adb/ksu/dynamic_manager"),
            ksu_dynamic_managers_bin: PathBuf::from("/data/adb/ksu/.dynamic_managers"),
            ksu_allowlist: PathBuf::from("/data/adb/ksu/.allowlist"),
            apatch_package_config: PathBuf::from("/data/adb/ap/package_config"),
            magisk_db: PathBuf::from("/data/adb/magisk.db"),
            magisk_bin: PathBuf::from("/data/adb/magisk/magisk"),
        }
    }

    fn watched_files(&self) -> [&Path; 7] {
        [
            &self.packages_list,
            &self.ksu_dynamic_manager,
            &self.ksu_dynamic_manager_alt,
            &self.ksu_dynamic_managers_bin,
            &self.ksu_allowlist,
            &self.apatch_package_config,
            &self.magisk_db,
        ]
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct FileStamp {
    len: u64,
    mtime: Option<SystemTime>,
}

fn file_stamp(path: &Path) -> Option<FileStamp> {
    let meta = fs::metadata(path).ok()?;
    Some(FileStamp {
        len: meta.len(),
        mtime: meta.modified().ok(),
    })
}

/// Dynamically discovers trusted App IDs (CredGuard self, known/dynamic Root managers, and
/// Root-manager-authorized apps) with file-stamp caching and cryptographic APK v2 verification.
pub struct TrustedRegistry {
    paths: TrustPaths,
    auto_allow_self_and_managers: bool,
    auto_allow_root_granted_apps: bool,
    self_packages: Vec<String>,
    stamps: [Option<FileStamp>; 7],
    last_refresh_check: Option<Instant>,
    pkg_to_appid: HashMap<String, u32>,
    appid_to_pkgs: HashMap<u32, Vec<String>>,
    /// Direct trusted mapping from `app_id -> (source, primary_package)`.
    direct_trusted: HashMap<u32, (&'static str, String)>,
    /// Active manager certificate keys (dynamic + built-in) for APK v2 verification.
    manager_cert_keys: Vec<CertKey>,
    /// Lazy cache for APK signature checks (`app_id -> Some((source, pkg))` or `None`).
    apk_sig_cache: HashMap<u32, Option<(&'static str, String)>>,
    /// Indexed `package -> base.apk` map built lazily when APK signature check is needed.
    apk_index: Option<HashMap<String, PathBuf>>,
    /// Cached Magisk DB query results keyed by `magisk.db` stamp.
    magisk_cache: Option<(FileStamp, Option<u32>, Vec<u32>)>,
    /// Snapshot of previously trusted non-self Root grant App IDs for runtime diff auditing.
    prev_root_granted: HashMap<u32, (String, &'static str)>,
    /// Whether the initial startup load has completed (prevents false `root_grant_changed` on boot).
    initialized: bool,
    /// Accumulated runtime diffs caught during lazy `maybe_reload()` or explicit `reload_and_diff()`.
    pending_root_grant_diffs: Vec<RootGrantDiff>,
}

impl TrustedRegistry {
    pub fn from_config(config: &Config) -> Self {
        Self::new(config, TrustPaths::android_default())
    }

    pub fn new(config: &Config, paths: TrustPaths) -> Self {
        let mut self_packages = vec!["com.credguard.app".to_string()];
        let cfg_pkg = config.notify_app_package.trim();
        if !cfg_pkg.is_empty() && !self_packages.iter().any(|p| p == cfg_pkg) {
            self_packages.push(cfg_pkg.to_string());
        }

        let mut reg = Self {
            paths,
            auto_allow_self_and_managers: config.auto_allow_self_and_managers,
            auto_allow_root_granted_apps: config.auto_allow_root_granted_apps,
            self_packages,
            stamps: [None; 7],
            last_refresh_check: None,
            pkg_to_appid: HashMap::new(),
            appid_to_pkgs: HashMap::new(),
            direct_trusted: HashMap::new(),
            manager_cert_keys: Vec::new(),
            apk_sig_cache: HashMap::new(),
            apk_index: None,
            magisk_cache: None,
            prev_root_granted: HashMap::new(),
            initialized: false,
            pending_root_grant_diffs: Vec::new(),
        };
        reg.reload();
        reg
    }

    /// Forces a reload (bypassing throttle & Magisk stamp cache) and returns newly added Root grants.
    pub fn reload_and_diff(&mut self) -> Vec<RootGrantDiff> {
        self.magisk_cache = None;
        self.reload();
        self.take_root_grant_diffs()
    }

    /// Drains any pending runtime Root grant additions observed since the last drain.
    pub fn take_root_grant_diffs(&mut self) -> Vec<RootGrantDiff> {
        let mut out = std::mem::take(&mut self.pending_root_grant_diffs);
        out.sort_by(|a, b| {
            a.app_id
                .cmp(&b.app_id)
                .then_with(|| a.package.cmp(&b.package))
        });
        out
    }

    /// Checks whether `uid` belongs to an auto-allowlisted app, returning its source label.
    pub fn check_uid(&mut self, uid: u32) -> Option<&'static str> {
        if !self.auto_allow_self_and_managers && !self.auto_allow_root_granted_apps {
            return None;
        }

        let app_id = uid % AID_USER_OFFSET;
        if let Some(&(src, _)) = self.direct_trusted.get(&app_id) {
            return Some(src);
        }
        if let Some(Some((src, _))) = self.apk_sig_cache.get(&app_id) {
            return Some(src);
        }

        // Throttled reload on cache miss so newly installed or newly authorized apps are picked up.
        self.maybe_reload();

        if let Some(&(src, _)) = self.direct_trusted.get(&app_id) {
            return Some(src);
        }
        if !self.auto_allow_self_and_managers || self.manager_cert_keys.is_empty() {
            return None;
        }
        if let Some(cached) = self.apk_sig_cache.get(&app_id) {
            return cached.as_ref().map(|(src, _)| *src);
        }

        let matched = self.verify_appid_apk_signature(app_id);
        let result = matched.as_ref().map(|(src, _)| *src);
        self.apk_sig_cache.insert(app_id, matched);
        result
    }

    /// Recognizes a custom-signed or disguised KernelSU/ReSukiSU/SukiSU/BakaSU Manager APK at
    /// runtime when the kernel itself has already transitioned its bundled `/data/app/.../libksud.so`
    /// binary into the `u:r:ksu:*` SELinux domain.
    pub fn observe_kernel_verified_manager(
        &mut self,
        uid: u32,
        exe: Option<&str>,
        cmdline: Option<&str>,
        selinux: Option<&str>,
    ) -> Option<&'static str> {
        if !self.auto_allow_self_and_managers {
            return None;
        }
        let sctx = selinux?;
        if !sctx.starts_with("u:r:ksu:") {
            return None;
        }
        let candidate_path = exe.filter(|p| is_manager_libksud_path(p)).or_else(|| {
            cmdline
                .and_then(|c| c.split_whitespace().next())
                .filter(|p| is_manager_libksud_path(p))
        })?;

        let app_id = uid % AID_USER_OFFSET;
        if app_id < credguard_common::AID_APP_START {
            return None;
        }
        let pkg = pkg_from_data_app_path(candidate_path)
            .map(ToString::to_string)
            .unwrap_or_else(|| self.primary_pkg_for(app_id));
        if pkg == PROBE_APP_PACKAGE {
            return None;
        }

        self.direct_trusted.entry(app_id).or_insert_with(|| {
            info!(
                "Auto-allowlisted kernel-verified KSU dynamic manager app_id={} pkg={} via {}",
                app_id, pkg, candidate_path
            );
            ("dynamic_manager", pkg)
        });
        Some("dynamic_manager")
    }

    /// Returns all auto-allowlisted entries, eagerly verifying `/data/app` APKs against dynamic
    /// and built-in manager signatures so disguised dynamic managers appear in UI/CLI previews.
    pub fn list_all_eager(&mut self) -> Vec<AutoAllowEntry> {
        self.reload();

        let mut merged: HashMap<u32, AutoAllowEntry> = HashMap::new();
        for (&app_id, (source, pkg)) in &self.direct_trusted {
            merged.insert(
                app_id,
                AutoAllowEntry {
                    app_id,
                    package: pkg.clone(),
                    source,
                },
            );
        }

        if self.auto_allow_self_and_managers && !self.manager_cert_keys.is_empty() {
            let apk_map = index_data_app_apks(&self.paths.data_app_dir);
            for (pkg, apk_path) in &apk_map {
                let Some(&app_id) = self.pkg_to_appid.get(pkg) else {
                    continue;
                };
                if merged.contains_key(&app_id) {
                    continue;
                }
                if let Some((cert_len, cert_hash)) = extract_apk_v2_cert_sha256(apk_path) {
                    if let Some(key) = self
                        .manager_cert_keys
                        .iter()
                        .find(|k| k.matches(cert_len, &cert_hash))
                    {
                        merged.insert(
                            app_id,
                            AutoAllowEntry {
                                app_id,
                                package: pkg.clone(),
                                source: key.source,
                            },
                        );
                    }
                }
            }
        }

        let mut out: Vec<AutoAllowEntry> = merged.into_values().collect();
        out.sort_by_key(|e| (e.app_id, e.package.clone()));
        out
    }

    fn maybe_reload(&mut self) {
        let now = Instant::now();
        if let Some(prev) = self.last_refresh_check {
            if now.duration_since(prev) < REGISTRY_REFRESH_THROTTLE {
                return;
            }
        }
        self.last_refresh_check = Some(now);

        let watched = self.paths.watched_files();
        let mut current = [None; 7];
        for (slot, path) in current.iter_mut().zip(watched.iter()) {
            *slot = file_stamp(path);
        }
        if current != self.stamps {
            self.reload();
        }
    }

    fn reload(&mut self) {
        let watched = self.paths.watched_files();
        for (slot, path) in self.stamps.iter_mut().zip(watched.iter()) {
            *slot = file_stamp(path);
        }
        self.last_refresh_check = Some(Instant::now());

        self.pkg_to_appid.clear();
        self.appid_to_pkgs.clear();
        self.direct_trusted.clear();
        self.manager_cert_keys.clear();
        self.apk_sig_cache.clear();
        self.apk_index = None;

        if let Ok(raw) = fs::read_to_string(&self.paths.packages_list) {
            parse_packages_list(&raw, &mut self.pkg_to_appid, &mut self.appid_to_pkgs);
        }

        if self.auto_allow_self_and_managers {
            for pkg in &self.self_packages {
                if let Some(&app_id) = self.pkg_to_appid.get(pkg) {
                    self.direct_trusted
                        .entry(app_id)
                        .or_insert(("self_app", pkg.clone()));
                }
            }

            for &pkg in KNOWN_MANAGER_PACKAGES {
                if let Some(&app_id) = self.pkg_to_appid.get(pkg) {
                    self.direct_trusted
                        .entry(app_id)
                        .or_insert(("root_manager", pkg.to_string()));
                }
            }

            // Load dynamic manager keys from BakaSU / FinaSU / SukiSU-Ultra first (higher priority).
            load_dynamic_manager_json_or_text(
                &self.paths.ksu_dynamic_manager,
                &mut self.manager_cert_keys,
            );
            load_dynamic_manager_json_or_text(
                &self.paths.ksu_dynamic_manager_alt,
                &mut self.manager_cert_keys,
            );
            let sukisu_pkgs = load_sukisu_dynamic_managers(
                &self.paths.ksu_dynamic_managers_bin,
                &self.pkg_to_appid,
                &mut self.manager_cert_keys,
            );
            for pkg in sukisu_pkgs {
                if let Some(&app_id) = self.pkg_to_appid.get(&pkg) {
                    self.direct_trusted
                        .entry(app_id)
                        .or_insert(("dynamic_manager", pkg));
                }
            }

            for &(size, sha256, _) in BUILTIN_MANAGER_SIGNATURES {
                self.manager_cert_keys.push(CertKey {
                    size: Some(size),
                    sha256: sha256.to_string(),
                    source: "root_manager",
                });
            }

            if let Ok(raw) = fs::read_to_string(KSU_DEBUG_MANAGER_APPID_PATH) {
                if let Ok(uid) = raw.trim().parse::<u32>() {
                    let app_id = uid % AID_USER_OFFSET;
                    if app_id >= credguard_common::AID_APP_START {
                        let pkg = self.primary_pkg_for(app_id);
                        if pkg != PROBE_APP_PACKAGE {
                            self.direct_trusted
                                .entry(app_id)
                                .or_insert(("root_manager", pkg));
                        }
                    }
                }
            }
        }

        if self.auto_allow_root_granted_apps {
            if let Ok(bytes) = fs::read(&self.paths.ksu_allowlist) {
                for (app_id, pkg) in parse_ksu_allowlist(&bytes, &self.pkg_to_appid) {
                    let display_pkg = pkg.unwrap_or_else(|| self.primary_pkg_for(app_id));
                    if display_pkg == PROBE_APP_PACKAGE {
                        continue;
                    }
                    self.direct_trusted
                        .entry(app_id)
                        .or_insert(("ksu_allowlist", display_pkg));
                }
            }

            if let Ok(raw) = fs::read_to_string(&self.paths.apatch_package_config) {
                for (app_id, pkg) in parse_apatch_package_config(&raw, &self.pkg_to_appid) {
                    let display_pkg = pkg.unwrap_or_else(|| self.primary_pkg_for(app_id));
                    if display_pkg == PROBE_APP_PACKAGE {
                        continue;
                    }
                    self.direct_trusted
                        .entry(app_id)
                        .or_insert(("apatch_allowlist", display_pkg));
                }
            }
        }

        if self.auto_allow_self_and_managers || self.auto_allow_root_granted_apps {
            let (requester_uid, policy_uids) = self.load_magisk_db_cached();
            if self.auto_allow_self_and_managers {
                if let Some(uid) = requester_uid {
                    let app_id = uid % AID_USER_OFFSET;
                    let pkg = self.primary_pkg_for(app_id);
                    if pkg != PROBE_APP_PACKAGE {
                        self.direct_trusted
                            .entry(app_id)
                            .or_insert(("root_manager", pkg));
                    }
                }
            }
            if self.auto_allow_root_granted_apps {
                for uid in policy_uids {
                    let app_id = uid % AID_USER_OFFSET;
                    let pkg = self.primary_pkg_for(app_id);
                    if pkg == PROBE_APP_PACKAGE {
                        continue;
                    }
                    self.direct_trusted
                        .entry(app_id)
                        .or_insert(("magisk_allowlist", pkg));
                }
            }
        }

        let mut current_root_granted: HashMap<u32, (String, &'static str)> = HashMap::new();
        for (&app_id, &(source, ref pkg)) in &self.direct_trusted {
            if source != "self_app" {
                current_root_granted.insert(app_id, (pkg.clone(), source));
            }
        }
        if self.initialized {
            for (&app_id, (pkg, source)) in &current_root_granted {
                if !self.prev_root_granted.contains_key(&app_id)
                    && !self
                        .pending_root_grant_diffs
                        .iter()
                        .any(|d| d.app_id == app_id)
                {
                    self.pending_root_grant_diffs.push(RootGrantDiff {
                        app_id,
                        package: pkg.clone(),
                        source,
                    });
                }
            }
        }
        self.prev_root_granted = current_root_granted;
        self.initialized = true;

        info!(
            "TrustedRegistry loaded {} direct trusted apps and {} manager cert keys",
            self.direct_trusted.len(),
            self.manager_cert_keys.len()
        );
    }

    fn primary_pkg_for(&self, app_id: u32) -> String {
        self.appid_to_pkgs
            .get(&app_id)
            .and_then(|v| v.first())
            .cloned()
            .unwrap_or_else(|| format!("uid:{app_id}"))
    }

    fn verify_appid_apk_signature(&mut self, app_id: u32) -> Option<(&'static str, String)> {
        let pkgs = self.appid_to_pkgs.get(&app_id)?.clone();
        if self.apk_index.is_none() {
            self.apk_index = Some(index_data_app_apks(&self.paths.data_app_dir));
        }
        let apk_index = self.apk_index.as_ref()?;
        for pkg in pkgs {
            let Some(apk_path) = apk_index.get(&pkg) else {
                continue;
            };
            let Some((cert_len, cert_hash)) = extract_apk_v2_cert_sha256(apk_path) else {
                continue;
            };
            if let Some(key) = self
                .manager_cert_keys
                .iter()
                .find(|k| k.matches(cert_len, &cert_hash))
            {
                info!(
                    "Auto-allowlisted app_id={} pkg={} via {} (cert size=0x{:x})",
                    app_id, pkg, key.source, cert_len
                );
                return Some((key.source, pkg));
            }
        }
        None
    }

    fn load_magisk_db_cached(&mut self) -> (Option<u32>, Vec<u32>) {
        let Some(stamp) = file_stamp(&self.paths.magisk_db) else {
            return (None, Vec::new());
        };
        if let Some((cached_stamp, req, uids)) = &self.magisk_cache {
            if *cached_stamp == stamp {
                return (*req, uids.clone());
            }
        }
        if !self.paths.magisk_bin.exists() {
            return (None, Vec::new());
        }

        let requester = query_magisk_sqlite(
            &self.paths.magisk_bin,
            "SELECT value FROM settings WHERE key='requester'",
        );
        let requester = if requester.is_empty() {
            query_magisk_sqlite(
                &self.paths.magisk_bin,
                "SELECT value FROM strings WHERE key='requester'",
            )
        } else {
            requester
        };
        let requester = requester.into_iter().find_map(|line| {
            let val = line.split('=').next_back()?.trim();
            if let Ok(uid) = val.parse::<u32>() {
                Some(uid)
            } else {
                self.pkg_to_appid.get(val).copied()
            }
        });

        let policies: Vec<u32> = query_magisk_sqlite(
            &self.paths.magisk_bin,
            "SELECT uid FROM policies WHERE policy=2",
        )
        .into_iter()
        .filter_map(|line| line.split('=').next_back()?.trim().parse::<u32>().ok())
        .collect();

        self.magisk_cache = Some((stamp, requester, policies.clone()));
        (requester, policies)
    }
}

/// Tracks PIDs of authorized root sessions so descendant `uid=0` executions in `u:r:su:*` /
/// `u:r:magisk:*` do not trigger false-positive `unexpected_su_domain` alerts.
pub struct AllowedSessionTracker {
    daemon_pid: u32,
    self_exe: Option<String>,
    allowed_pids: HashMap<u32, (Instant, &'static str)>,
}

impl AllowedSessionTracker {
    pub fn new() -> Self {
        Self::with_daemon_pid(
            std::process::id(),
            std::env::current_exe()
                .ok()
                .map(|p| p.to_string_lossy().into_owned()),
        )
    }

    pub fn with_daemon_pid(daemon_pid: u32, self_exe: Option<String>) -> Self {
        Self {
            daemon_pid,
            self_exe,
            allowed_pids: HashMap::new(),
        }
    }

    /// Returns `true` if the event originated from the credguard daemon itself or its direct child.
    pub fn is_daemon_or_child(&self, pid: u32, ppid: Option<u32>) -> bool {
        pid == self.daemon_pid || ppid == Some(self.daemon_pid)
    }

    /// Marks `pid` as an authorized root session started by `source`.
    pub fn mark_allowed(&mut self, pid: u32, source: &'static str, now: Instant) {
        if pid == 0 {
            return;
        }
        if self.allowed_pids.len() >= SESSION_MAX_ENTRIES {
            self.prune(now);
        }
        self.allowed_pids.insert(pid, (now, source));
    }

    /// Checks whether a `PrivilegedExec` (`uid == 0`) belongs to an authorized root session tree
    /// (propagating trust from parent PID or authorized root daemon binaries to child PID).
    pub fn check_and_propagate_exec(
        &mut self,
        pid: u32,
        ppid: Option<u32>,
        exe: Option<&str>,
        parent_exe: Option<&str>,
        allowed_exes: &[String],
        now: Instant,
    ) -> Option<&'static str> {
        if self.is_daemon_or_child(pid, ppid) {
            self.mark_allowed(pid, "self_daemon", now);
            return Some("self_daemon");
        }

        if let Some(&(ts, src)) = self.allowed_pids.get(&pid) {
            if now.duration_since(ts) <= SESSION_TTL {
                self.allowed_pids.insert(pid, (now, src));
                return Some(src);
            }
        }

        if let Some(parent) = ppid {
            if let Some(&(ts, src)) = self.allowed_pids.get(&parent) {
                if now.duration_since(ts) <= SESSION_TTL {
                    self.mark_allowed(pid, src, now);
                    return Some(src);
                }
            }
        }

        let is_trusted_exe = |candidate: Option<&str>| -> bool {
            let Some(path) = candidate else {
                return false;
            };
            if self.self_exe.as_deref() == Some(path) {
                return true;
            }
            allowed_exes.iter().any(|p| p == path)
        };

        // Never infer APatch authorization from comm, a SuperCall or a KPM alone.
        // The exact configured apd executable must belong to this process or its parent.
        let apd = "/data/adb/ap/bin/apd";
        if (exe == Some(apd) || parent_exe == Some(apd)) && allowed_exes.iter().any(|p| p == apd) {
            self.mark_allowed(pid, "apatch_session", now);
            return Some("apatch_session");
        }
        if is_trusted_exe(exe) || is_trusted_exe(parent_exe) {
            self.mark_allowed(pid, "trusted_session", now);
            return Some("trusted_session");
        }

        None
    }

    fn prune(&mut self, now: Instant) {
        self.allowed_pids
            .retain(|_, (ts, _)| now.duration_since(*ts) <= SESSION_TTL);
    }
}

pub fn parse_packages_list(
    raw: &str,
    pkg_to_appid: &mut HashMap<String, u32>,
    appid_to_pkgs: &mut HashMap<u32, Vec<String>>,
) {
    for line in raw.lines() {
        let mut parts = line.split_whitespace();
        let Some(pkg) = parts.next() else {
            continue;
        };
        let Some(uid_str) = parts.next() else {
            continue;
        };
        let Ok(uid) = uid_str.parse::<u32>() else {
            continue;
        };
        let app_id = uid % AID_USER_OFFSET;
        pkg_to_appid.insert(pkg.to_string(), app_id);
        let entry = appid_to_pkgs.entry(app_id).or_default();
        if !entry.iter().any(|p| p == pkg) {
            entry.push(pkg.to_string());
        }
    }
}

#[derive(Deserialize)]
struct BakaDynamicManagerJson {
    size: u32,
    hash: String,
}

pub fn load_dynamic_manager_json_or_text(path: &Path, out: &mut Vec<CertKey>) {
    let Ok(raw) = fs::read_to_string(path) else {
        return;
    };
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return;
    }

    if let Ok(parsed) = serde_json::from_str::<BakaDynamicManagerJson>(trimmed) {
        let hash = parsed.hash.trim().to_ascii_lowercase();
        if (0x100..=0x1000).contains(&parsed.size) && is_valid_sha256_hex(&hash) {
            out.push(CertKey {
                size: Some(parsed.size),
                sha256: hash,
                source: "dynamic_manager",
            });
            return;
        }
    }

    // Fallback plain-text parser (e.g., FinaSU / KSU-Universal `size hash` lines).
    for line in trimmed.lines() {
        let mut size_opt: Option<u32> = None;
        let mut hash_opt: Option<String> = None;
        for token in line.split(|c: char| c.is_whitespace() || c == ':' || c == '=' || c == ',') {
            let tok = token.trim().trim_matches('"');
            if is_valid_sha256_hex(tok) {
                hash_opt = Some(tok.to_ascii_lowercase());
            } else if let Some(hex_body) = tok.strip_prefix("0x").or_else(|| tok.strip_prefix("0X"))
            {
                if let Ok(v) = u32::from_str_radix(hex_body, 16) {
                    if (0x100..=0x1000).contains(&v) {
                        size_opt = Some(v);
                    }
                }
            } else if let Ok(v) = tok.parse::<u32>() {
                if (0x100..=0x1000).contains(&v) {
                    size_opt = Some(v);
                }
            }
        }
        if let Some(hash) = hash_opt {
            out.push(CertKey {
                size: size_opt,
                sha256: hash,
                source: "dynamic_manager",
            });
        }
    }
}

/// Parses SukiSU-Ultra `/data/adb/ksu/.dynamic_managers` (`magic == 0x4d534b44`).
pub fn load_sukisu_dynamic_managers(
    path: &Path,
    pkg_to_appid: &HashMap<String, u32>,
    out_keys: &mut Vec<CertKey>,
) -> Vec<String> {
    let Ok(bytes) = fs::read(path) else {
        return Vec::new();
    };
    if bytes.len() < 16 {
        return Vec::new();
    }
    let magic = u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]);
    let enabled = u32::from_le_bytes([bytes[8], bytes[9], bytes[10], bytes[11]]);
    let count = u32::from_le_bytes([bytes[12], bytes[13], bytes[14], bytes[15]]);
    if magic != SUKISU_DYNAMIC_MANAGERS_MAGIC || enabled == 0 || count == 0 {
        return Vec::new();
    }

    let body = &bytes[16..];
    let mut seen_hashes = HashSet::new();
    let mut matched_pkgs = Vec::new();

    for token in extract_ascii_nul_tokens(body) {
        if is_valid_sha256_hex(&token) {
            let lower = token.to_ascii_lowercase();
            if seen_hashes.insert(lower.clone()) {
                out_keys.push(CertKey {
                    size: None,
                    sha256: lower,
                    source: "dynamic_manager",
                });
            }
        } else if pkg_to_appid.contains_key(&token) && !matched_pkgs.contains(&token) {
            matched_pkgs.push(token);
        }
    }
    matched_pkgs
}

/// Parses KernelSU/BakaSU `/data/adb/ksu/.allowlist` (`magic == 0x7f4b5355`).
pub fn parse_ksu_allowlist(
    bytes: &[u8],
    pkg_to_appid: &HashMap<String, u32>,
) -> Vec<(u32, Option<String>)> {
    if bytes.len() < 8 {
        return Vec::new();
    }
    let magic = u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]);
    if magic != KSU_ALLOWLIST_MAGIC {
        return Vec::new();
    }

    let payload = &bytes[8..];
    let mut results = Vec::new();
    let mut seen = HashSet::new();

    // Try standard ARM64 C `struct app_profile` strides (776 or 768 bytes).
    for stride in [776usize, 768usize] {
        if !payload.is_empty() && payload.len().is_multiple_of(stride) {
            let mut valid_chunks = true;
            let mut candidate = Vec::new();
            for chunk in payload.chunks_exact(stride) {
                let key_bytes = &chunk[4..260];
                let nul_pos = key_bytes.iter().position(|&b| b == 0).unwrap_or(256);
                let Ok(pkg) = std::str::from_utf8(&key_bytes[..nul_pos]) else {
                    valid_chunks = false;
                    break;
                };
                if !pkg.is_empty() && !pkg.bytes().all(|b| b.is_ascii_graphic()) {
                    valid_chunks = false;
                    break;
                }
                let uid_raw = i32::from_le_bytes([chunk[260], chunk[261], chunk[262], chunk[263]]);
                let allow_su = chunk[264] != 0;
                if allow_su && uid_raw >= 0 {
                    let app_id = (uid_raw as u32) % AID_USER_OFFSET;
                    let pkg_opt = (!pkg.is_empty()).then(|| pkg.to_string());
                    candidate.push((app_id, pkg_opt.clone()));
                    if let Some(p) = pkg_opt {
                        if let Some(&live_id) = pkg_to_appid.get(&p) {
                            if live_id != app_id {
                                candidate.push((live_id, Some(p)));
                            }
                        }
                    }
                }
            }
            if valid_chunks {
                for (app_id, pkg) in candidate {
                    if seen.insert(app_id) {
                        results.push((app_id, pkg));
                    }
                }
                return results;
            }
        }
    }

    // Fork-resilient fallback: anchor on known package names in `packages.list` inside payload.
    for (pkg, &app_id) in pkg_to_appid {
        let needle = pkg.as_bytes();
        if needle.len() < 3 || needle.len() >= 256 {
            continue;
        }
        let mut search_from = 0usize;
        while search_from + 265 <= payload.len() {
            let Some(rel) = find_subslice(&payload[search_from..], needle) else {
                break;
            };
            let pos = search_from + rel;
            search_from = pos + 1;
            if pos + 265 > payload.len() {
                break;
            }
            if payload[pos + needle.len()] != 0 {
                continue;
            }
            let uid_raw = i32::from_le_bytes([
                payload[pos + 256],
                payload[pos + 257],
                payload[pos + 258],
                payload[pos + 259],
            ]);
            if uid_raw >= 0 && ((uid_raw as u32) % AID_USER_OFFSET) == app_id {
                let allow_su = payload[pos + 260] != 0;
                if allow_su && seen.insert(app_id) {
                    results.push((app_id, Some(pkg.clone())));
                }
                break;
            }
        }
    }

    results
}

/// Parses APatch `/data/adb/ap/package_config` CSV (`pkg,exclude,allow,uid,...`).
pub fn parse_apatch_package_config(
    raw: &str,
    pkg_to_appid: &HashMap<String, u32>,
) -> Vec<(u32, Option<String>)> {
    let mut out = Vec::new();
    let mut seen = HashSet::new();

    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with("pkg,") {
            continue;
        }
        let cols: Vec<&str> = trimmed.split(',').collect();
        if cols.len() < 4 {
            continue;
        }
        let pkg = cols[0].trim();
        let allow = cols[2].trim();
        if allow != "1" {
            continue;
        }
        // An obsolete CSV row must not authorize a different app after UID reuse.
        let Ok(uid) = cols[3].trim().parse::<u32>() else {
            continue;
        };
        let app_id = uid % AID_USER_OFFSET;
        if !pkg_to_appid.is_empty() && pkg_to_appid.get(pkg) != Some(&app_id) {
            continue;
        }
        if seen.insert(app_id) {
            out.push((app_id, (!pkg.is_empty()).then(|| pkg.to_string())));
        }
    }
    out
}

/// Extracts `(cert_len, lowercase_sha256_hex)` from an APK's APK Signing Block v2 (or v3 fallback).
pub fn extract_apk_v2_cert_sha256(apk_path: &Path) -> Option<(u32, String)> {
    let mut file = File::open(apk_path).ok()?;
    let file_len = file.metadata().ok()?.len();
    if file_len < 64 {
        return None;
    }

    let scan_len = file_len.min(MAX_ZIP_EOCD_SCAN) as usize;
    let tail_start = file_len - (scan_len as u64);
    file.seek(SeekFrom::Start(tail_start)).ok()?;
    let mut tail = vec![0u8; scan_len];
    file.read_exact(&mut tail).ok()?;

    // Find ZIP EOCD (`0x06054b50`) matching trailing comment length.
    let mut cd_offset: Option<u64> = None;
    if tail.len() >= 22 {
        for pos in (0..=tail.len() - 22).rev() {
            if tail[pos..pos + 4] == [0x50, 0x4b, 0x05, 0x06] {
                let comment_len = u16::from_le_bytes([tail[pos + 20], tail[pos + 21]]) as usize;
                if pos + 22 + comment_len == tail.len() {
                    let off = u32::from_le_bytes([
                        tail[pos + 16],
                        tail[pos + 17],
                        tail[pos + 18],
                        tail[pos + 19],
                    ]);
                    cd_offset = Some(u64::from(off));
                    break;
                }
            }
        }
    }

    let cd_offset = cd_offset?;
    if cd_offset < 32 || cd_offset > file_len {
        return None;
    }

    let pairs_end = cd_offset - 24;
    file.seek(SeekFrom::Start(pairs_end)).ok()?;
    let block_size = read_u64_le(&mut file)?;
    let mut magic = [0u8; 16];
    file.read_exact(&mut magic).ok()?;
    if &magic != APK_SIG_BLOCK_MAGIC {
        return None;
    }
    if block_size < 24 || block_size + 8 > cd_offset || block_size > 16 * 1024 * 1024 {
        return None;
    }

    let block_head = cd_offset - block_size - 8;
    file.seek(SeekFrom::Start(block_head)).ok()?;
    let head_size = read_u64_le(&mut file)?;
    if head_size != block_size {
        return None;
    }

    let mut cur_pos = block_head + 8;
    let mut v2_cert: Option<(u32, String)> = None;
    let mut v3_cert: Option<(u32, String)> = None;

    while cur_pos + 12 <= pairs_end {
        file.seek(SeekFrom::Start(cur_pos)).ok()?;
        let pair_len = read_u64_le(&mut file)?;
        if pair_len < 4 || pair_len > pairs_end - (cur_pos + 8) {
            break;
        }
        let id = read_u32_le(&mut file)?;
        let val_start = cur_pos + 12;
        let pair_end = cur_pos + 8 + pair_len;

        if id == APK_SIG_V2_ID {
            v2_cert = parse_first_signer_cert(&mut file, val_start, pair_end);
        } else if v3_cert.is_none() && (id == APK_SIG_V3_ID || id == APK_SIG_V31_ID) {
            v3_cert = parse_first_signer_cert(&mut file, val_start, pair_end);
        }

        cur_pos = pair_end;
    }

    v2_cert.or(v3_cert)
}

fn parse_first_signer_cert(file: &mut File, start: u64, end: u64) -> Option<(u32, String)> {
    if start + 24 > end {
        return None;
    }
    file.seek(SeekFrom::Start(start)).ok()?;
    let _signers_seq_len = read_u32_le(file)?;
    let _signer_len = read_u32_le(file)?;
    let _signed_data_len = read_u32_le(file)?;
    let digests_seq_len = read_u32_le(file)?;

    let after_digests = start
        .checked_add(16)?
        .checked_add(u64::from(digests_seq_len))?;
    if after_digests + 8 > end {
        return None;
    }
    file.seek(SeekFrom::Start(after_digests)).ok()?;
    let _certs_seq_len = read_u32_le(file)?;
    let cert_len = read_u32_le(file)?;
    if cert_len == 0 || cert_len > MAX_APK_CERT_LEN {
        return None;
    }
    let cert_end = after_digests
        .checked_add(8)?
        .checked_add(u64::from(cert_len))?;
    if cert_end > end {
        return None;
    }

    let mut cert = vec![0u8; cert_len as usize];
    file.read_exact(&mut cert).ok()?;
    let digest = Sha256::digest(&cert);
    Some((cert_len, hex_lower(&digest)))
}

pub(crate) fn index_data_app_apks(data_app_dir: &Path) -> HashMap<String, PathBuf> {
    let mut map = HashMap::new();
    let Ok(level1) = fs::read_dir(data_app_dir) else {
        return map;
    };
    for entry in level1.flatten() {
        let p = entry.path();
        if !p.is_dir() {
            continue;
        }
        let name = entry.file_name();
        let name_str = name.to_string_lossy();
        if name_str.starts_with("~~") {
            if let Ok(level2) = fs::read_dir(&p) {
                for sub in level2.flatten() {
                    let sp = sub.path();
                    if let Some(pkg) = pkg_from_app_dirname(&sub.file_name().to_string_lossy()) {
                        let apk = sp.join("base.apk");
                        if apk.is_file() {
                            map.insert(pkg.to_string(), apk);
                        }
                    }
                }
            }
        } else if let Some(pkg) = pkg_from_app_dirname(&name_str) {
            let apk = p.join("base.apk");
            if apk.is_file() {
                map.insert(pkg.to_string(), apk);
            }
        }
    }
    map
}

fn is_manager_libksud_path(path: &str) -> bool {
    path.starts_with("/data/app/")
        && (path.ends_with("/lib/arm64/libksud.so")
            || path.ends_with("/lib/arm64-v8a/libksud.so")
            || path.ends_with("/lib/arm/libksud.so"))
}

fn pkg_from_data_app_path(path: &str) -> Option<&str> {
    let rest = path.strip_prefix("/data/app/")?;
    for seg in rest.split('/') {
        if seg.starts_with("~~") || seg == "lib" || seg == "arm64" || seg == "arm64-v8a" {
            continue;
        }
        if let Some(pkg) = pkg_from_app_dirname(seg) {
            return Some(pkg);
        }
    }
    None
}

fn pkg_from_app_dirname(name: &str) -> Option<&str> {
    let pkg = name.split('-').next()?;
    if pkg.contains('.')
        && pkg
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'_')
    {
        Some(pkg)
    } else {
        None
    }
}

pub(crate) fn query_magisk_sqlite(magisk_bin: &Path, sql: &str) -> Vec<String> {
    match Command::new(magisk_bin).args(["--sqlite", sql]).output() {
        Ok(out) if out.status.success() => String::from_utf8_lossy(&out.stdout)
            .lines()
            .map(str::trim)
            .filter(|l| !l.is_empty())
            .map(String::from)
            .collect(),
        Ok(out) => {
            debug!("magisk --sqlite returned {}", out.status);
            Vec::new()
        }
        Err(err) => {
            debug!("failed to execute magisk --sqlite: {err}");
            Vec::new()
        }
    }
}

fn extract_ascii_nul_tokens(bytes: &[u8]) -> Vec<String> {
    let mut out = Vec::new();
    let mut cur = Vec::new();
    for &b in bytes {
        if b.is_ascii_graphic() {
            cur.push(b);
        } else {
            if cur.len() >= 4 {
                if let Ok(s) = String::from_utf8(cur.clone()) {
                    out.push(s);
                }
            }
            cur.clear();
        }
    }
    if cur.len() >= 4 {
        if let Ok(s) = String::from_utf8(cur) {
            out.push(s);
        }
    }
    out
}

fn find_subslice(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    haystack.windows(needle.len()).position(|w| w == needle)
}

fn is_valid_sha256_hex(s: &str) -> bool {
    s.len() == 64 && s.bytes().all(|b| b.is_ascii_hexdigit())
}

fn read_u32_le(f: &mut File) -> Option<u32> {
    let mut buf = [0u8; 4];
    f.read_exact(&mut buf).ok()?;
    Some(u32::from_le_bytes(buf))
}

fn read_u64_le(f: &mut File) -> Option<u64> {
    let mut buf = [0u8; 8];
    f.read_exact(&mut buf).ok()?;
    Some(u64::from_le_bytes(buf))
}

fn hex_lower(bytes: &[u8]) -> String {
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

    fn build_synthetic_v2_apk(cert_bytes: &[u8]) -> Vec<u8> {
        // Minimal fake ZIP content before APK Signing Block
        let mut buf = vec![0x50, 0x4b, 0x03, 0x04];
        buf.extend_from_slice(&[0u8; 28]);

        // Build v2 signing scheme payload:
        // signers_seq_len(4) + signer_len(4) + signed_data_len(4) + digests_seq_len(4) + digests(4)
        // + certs_seq_len(4) + cert_len(4) + cert_bytes
        let mut signed_data = Vec::new();
        signed_data.extend_from_slice(&4u32.to_le_bytes()); // digests_seq_len = 4
        signed_data.extend_from_slice(&[0xaa, 0xbb, 0xcc, 0xdd]); // dummy digest
        let certs_seq_len = (4 + cert_bytes.len()) as u32;
        signed_data.extend_from_slice(&certs_seq_len.to_le_bytes());
        signed_data.extend_from_slice(&(cert_bytes.len() as u32).to_le_bytes());
        signed_data.extend_from_slice(cert_bytes);

        let mut signer = Vec::new();
        signer.extend_from_slice(&(signed_data.len() as u32).to_le_bytes());
        signer.extend_from_slice(&signed_data);

        let mut signers = Vec::new();
        signers.extend_from_slice(&(signer.len() as u32).to_le_bytes());
        signers.extend_from_slice(&signer);

        let mut v2_value = Vec::new();
        v2_value.extend_from_slice(&(signers.len() as u32).to_le_bytes());
        v2_value.extend_from_slice(&signers);

        let pair_len = (4 + v2_value.len()) as u64;
        // APK Sig Block size = pairs + size_footer(8) + magic(16)
        let block_size = (8 + pair_len) + 8 + 16;

        buf.extend_from_slice(&block_size.to_le_bytes());
        buf.extend_from_slice(&pair_len.to_le_bytes());
        buf.extend_from_slice(&APK_SIG_V2_ID.to_le_bytes());
        buf.extend_from_slice(&v2_value);
        buf.extend_from_slice(&block_size.to_le_bytes());
        buf.extend_from_slice(APK_SIG_BLOCK_MAGIC);

        let cd_offset = buf.len() as u32;
        // Minimal Central Directory placeholder (8 bytes)
        buf.extend_from_slice(&[0x50, 0x4b, 0x01, 0x02, 0, 0, 0, 0]);

        // EOCD (22 bytes)
        buf.extend_from_slice(&[0x50, 0x4b, 0x05, 0x06]);
        buf.extend_from_slice(&[0u8; 12]);
        buf.extend_from_slice(&cd_offset.to_le_bytes());
        buf.extend_from_slice(&0u16.to_le_bytes()); // comment len = 0
        buf
    }

    #[test]
    fn extracts_apk_v2_cert_and_matches_baka_dynamic_manager() {
        let dir = std::env::temp_dir().join(format!("credguard-trust-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let app_dir = dir.join("app/~~randA/com.disguised.manager-randB");
        fs::create_dir_all(&app_dir).unwrap();

        let fake_cert = vec![0x30u8; 0x355];
        let expected_hash = hex_lower(&Sha256::digest(&fake_cert));
        let apk_path = app_dir.join("base.apk");
        fs::write(&apk_path, build_synthetic_v2_apk(&fake_cert)).unwrap();

        let (size, hash) = extract_apk_v2_cert_sha256(&apk_path).unwrap();
        assert_eq!(size, 0x355);
        assert_eq!(hash, expected_hash);

        let packages_list = dir.join("packages.list");
        fs::write(
            &packages_list,
            "com.credguard.app 10361 0 /data/user/0/com.credguard.app default\n\
             com.disguised.manager 10444 0 /data/user/0/com.disguised.manager default\n\
             com.evil.untrusted 10555 0 /data/user/0/com.evil.untrusted default\n",
        )
        .unwrap();

        let dyn_mgr = dir.join(".dynamic_manager");
        fs::write(
            &dyn_mgr,
            format!(r#"{{"size": {}, "hash": "{}"}}"#, 0x355, expected_hash),
        )
        .unwrap();

        let paths = TrustPaths {
            packages_list,
            data_app_dir: dir.join("app"),
            ksu_dynamic_manager: dyn_mgr,
            ksu_dynamic_manager_alt: dir.join("none1"),
            ksu_dynamic_managers_bin: dir.join("none2"),
            ksu_allowlist: dir.join("none3"),
            apatch_package_config: dir.join("none4"),
            magisk_db: dir.join("none5"),
            magisk_bin: dir.join("none6"),
        };

        let cfg = Config::default();
        let mut reg = TrustedRegistry::new(&cfg, paths);

        // Multi-user UID (user 10 -> 1010361) still resolves to self_app
        assert_eq!(reg.check_uid(10_361), Some("self_app"));
        assert_eq!(reg.check_uid(1_010_361), Some("self_app"));
        // Disguised BakaSU dynamic manager verified cryptographically by v2 cert!
        assert_eq!(reg.check_uid(10_444), Some("dynamic_manager"));
        // Unknown app is NOT allowed
        assert_eq!(reg.check_uid(10_555), None);

        let all = reg.list_all_eager();
        assert!(all
            .iter()
            .any(|e| e.app_id == 10_444 && e.source == "dynamic_manager"));
        assert!(all
            .iter()
            .any(|e| e.app_id == 10_361 && e.source == "self_app"));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn parses_ksu_allowlist_and_apatch_config() {
        let mut pkg_map = HashMap::new();
        pkg_map.insert("com.termux".to_string(), 10_210);
        pkg_map.insert("bin.mt.plus".to_string(), 10_220);

        // Build KSU .allowlist with 2 entries (776-byte stride): one allowed, one denied
        let mut ksu_bin = Vec::new();
        ksu_bin.extend_from_slice(&KSU_ALLOWLIST_MAGIC.to_le_bytes());
        ksu_bin.extend_from_slice(&4u32.to_le_bytes());

        let mut e1 = vec![0u8; 776];
        e1[0..4].copy_from_slice(&2u32.to_le_bytes());
        e1[4..4 + "com.termux".len()].copy_from_slice(b"com.termux");
        e1[260..264].copy_from_slice(&10_210i32.to_le_bytes());
        e1[264] = 1; // allow_su = true
        ksu_bin.extend_from_slice(&e1);

        let mut e2 = vec![0u8; 776];
        e2[0..4].copy_from_slice(&2u32.to_le_bytes());
        e2[4..4 + "bin.mt.plus".len()].copy_from_slice(b"bin.mt.plus");
        e2[260..264].copy_from_slice(&10_220i32.to_le_bytes());
        e2[264] = 0; // allow_su = false
        ksu_bin.extend_from_slice(&e2);

        let ksu_parsed = parse_ksu_allowlist(&ksu_bin, &pkg_map);
        assert_eq!(ksu_parsed, vec![(10_210, Some("com.termux".to_string()))]);

        let apatch_csv = "pkg,exclude,allow,uid,to_uid,sctx\n\
                          bin.mt.plus,0,1,10220,0,u:r:magisk:s0\n\
                          com.untrusted,1,0,10999,0,u:r:untrusted_app:s0\n";
        assert!(parse_apatch_package_config("bin.mt.plus,0,1,10355,0", &pkg_map).is_empty());
        let ap_parsed = parse_apatch_package_config(apatch_csv, &pkg_map);
        assert_eq!(ap_parsed, vec![(10_220, Some("bin.mt.plus".to_string()))]);
    }

    #[test]
    fn apatch_lineage_requires_configured_exact_exe() {
        let mut s = AllowedSessionTracker::with_daemon_pid(987, None);
        let now = Instant::now();
        let apd = "/data/adb/ap/bin/apd";
        assert_eq!(
            s.check_and_propagate_exec(90, Some(89), None, Some(apd), &[], now),
            None
        );
        assert_eq!(
            s.check_and_propagate_exec(90, Some(89), None, Some("apd"), &[apd.into()], now),
            None
        );
        assert_eq!(
            s.check_and_propagate_exec(90, Some(89), None, Some(apd), &[apd.into()], now),
            Some("apatch_session")
        );
    }

    #[test]
    fn session_tracker_propagates_allowed_lineage_only() {
        let mut tracker = AllowedSessionTracker::with_daemon_pid(
            500,
            Some("/data/adb/modules/credguard/bin/credguard".to_string()),
        );
        let now = Instant::now();
        let exes = vec!["/data/adb/ksud".to_string()];

        // Daemon child (`cmd activity broadcast`) is auto-allowed
        assert_eq!(
            tracker.check_and_propagate_exec(
                501,
                Some(500),
                Some("/system/bin/cmd"),
                None,
                &exes,
                now
            ),
            Some("self_daemon")
        );

        // Authorized app escalates on PID 1000, spawns sh (1001) -> awk (1002)
        tracker.mark_allowed(1000, "self_app", now);
        assert_eq!(
            tracker.check_and_propagate_exec(
                1001,
                Some(1000),
                Some("/system/bin/sh"),
                None,
                &exes,
                now
            ),
            Some("self_app")
        );
        assert_eq!(
            tracker.check_and_propagate_exec(
                1002,
                Some(1001),
                Some("/system/bin/awk"),
                None,
                &exes,
                now
            ),
            Some("self_app")
        );

        // Unrelated exploit PID 9999 spawning sh under netd (ppid 300) is NOT allowed
        assert_eq!(
            tracker.check_and_propagate_exec(
                9999,
                Some(300),
                Some("/system/bin/sh"),
                Some("/system/bin/netd"),
                &exes,
                now
            ),
            None
        );
    }

    #[test]
    fn recognizes_kernel_verified_disguised_ksu_manager_and_excludes_probe() {
        let dir = std::env::temp_dir().join(format!(
            "credguard-trust-resukisu-test-{}",
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();

        let packages_list = dir.join("packages.list");
        fs::write(
            &packages_list,
            "com.credguard.probe 10500 0 /data/user/0/com.credguard.probe default\n\
             com.custom.disguised 10361 0 /data/user/0/com.custom.disguised default\n",
        )
        .unwrap();

        // KSU allowlist contains com.credguard.probe, which must still remain excluded for testing
        let mut ksu_bin = Vec::new();
        ksu_bin.extend_from_slice(&KSU_ALLOWLIST_MAGIC.to_le_bytes());
        ksu_bin.extend_from_slice(&4u32.to_le_bytes());
        let mut e1 = vec![0u8; 776];
        e1[0..4].copy_from_slice(&2u32.to_le_bytes());
        e1[4..4 + "com.credguard.probe".len()].copy_from_slice(b"com.credguard.probe");
        e1[260..264].copy_from_slice(&10_500i32.to_le_bytes());
        e1[264] = 1;
        ksu_bin.extend_from_slice(&e1);
        let ksu_allowlist = dir.join(".allowlist");
        fs::write(&ksu_allowlist, ksu_bin).unwrap();

        let paths = TrustPaths {
            packages_list,
            data_app_dir: dir.join("app"),
            ksu_dynamic_manager: dir.join("none0"),
            ksu_dynamic_manager_alt: dir.join("none1"),
            ksu_dynamic_managers_bin: dir.join("none2"),
            ksu_allowlist,
            apatch_package_config: dir.join("none4"),
            magisk_db: dir.join("none5"),
            magisk_bin: dir.join("none6"),
        };

        let cfg = Config::default();
        let mut reg = TrustedRegistry::new(&cfg, paths);

        // com.credguard.probe must not be auto-allowlisted even if in KSU .allowlist
        assert_eq!(reg.check_uid(10_500), None);

        // Custom-signed disguised ReSukiSU/KSU manager running libksud.so in u:r:ksu:s0 is recognized
        let exe = "/data/app/~~Ta6SrwzhoQtRxpSi9fLjAQ==/com.custom.disguised-p9J332JN_gE2faxxy9mqPA==/lib/arm64/libksud.so";
        assert_eq!(
            reg.observe_kernel_verified_manager(10_361, Some(exe), None, Some("u:r:ksu:s0")),
            Some("dynamic_manager")
        );
        // Subsequent checks (e.g. /system/bin/sh spawned by the manager) hit cached direct_trusted
        assert_eq!(reg.check_uid(10_361), Some("dynamic_manager"));

        // Untrusted app NOT in u:r:ksu:s0 is never accepted
        assert_eq!(
            reg.observe_kernel_verified_manager(
                10_999,
                Some(exe),
                None,
                Some("u:r:untrusted_app:s0")
            ),
            None
        );

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn reload_and_diff_detects_new_root_grants_without_initial_noise() {
        let dir = std::env::temp_dir().join(format!("credguard-trust-diff-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();

        let packages_list = dir.join("packages.list");
        fs::write(
            &packages_list,
            "com.credguard.app 10361 0 /data/user/0/com.credguard.app default\n\
             com.termux 10210 0 /data/user/0/com.termux default\n\
             bin.mt.plus 10220 0 /data/user/0/bin.mt.plus default\n",
        )
        .unwrap();

        let ksu_allowlist = dir.join(".allowlist");
        let mut ksu_bin = Vec::new();
        ksu_bin.extend_from_slice(&KSU_ALLOWLIST_MAGIC.to_le_bytes());
        ksu_bin.extend_from_slice(&4u32.to_le_bytes());
        fs::write(&ksu_allowlist, &ksu_bin).unwrap();

        let apatch_cfg = dir.join("package_config");
        fs::write(&apatch_cfg, "pkg,exclude,allow,uid,to_uid,sctx\n").unwrap();

        let paths = TrustPaths {
            packages_list,
            data_app_dir: dir.join("app"),
            ksu_dynamic_manager: dir.join("none0"),
            ksu_dynamic_manager_alt: dir.join("none1"),
            ksu_dynamic_managers_bin: dir.join("none2"),
            ksu_allowlist: ksu_allowlist.clone(),
            apatch_package_config: apatch_cfg.clone(),
            magisk_db: dir.join("none5"),
            magisk_bin: dir.join("none6"),
        };

        let cfg = Config::default();
        let mut reg = TrustedRegistry::new(&cfg, paths);

        // Initial load must never emit startup grants as runtime diffs
        assert!(reg.take_root_grant_diffs().is_empty());
        assert!(reg.reload_and_diff().is_empty());

        // Append newly granted com.termux to KSU .allowlist
        let mut entry = vec![0u8; 776];
        entry[0..4].copy_from_slice(&2u32.to_le_bytes());
        entry[4..4 + "com.termux".len()].copy_from_slice(b"com.termux");
        entry[260..264].copy_from_slice(&10_210i32.to_le_bytes());
        entry[264] = 1;
        ksu_bin.extend_from_slice(&entry);
        fs::write(&ksu_allowlist, &ksu_bin).unwrap();

        let diffs = reg.reload_and_diff();
        assert_eq!(
            diffs,
            vec![RootGrantDiff {
                app_id: 10_210,
                package: "com.termux".to_string(),
                source: "ksu_allowlist",
            }]
        );
        // Subsequent idempotent reload produces no duplicate diffs
        assert!(reg.reload_and_diff().is_empty());

        // Even if check_uid() races ahead of inotify and triggers maybe_reload(), the diff is queued!
        reg.last_refresh_check = None;
        fs::write(
            &apatch_cfg,
            "pkg,exclude,allow,uid,to_uid,sctx\nbin.mt.plus,0,1,10220,0,u:r:magisk:s0\n",
        )
        .unwrap();
        assert_eq!(reg.check_uid(10_220), Some("apatch_allowlist"));
        let queued = reg.take_root_grant_diffs();
        assert_eq!(
            queued,
            vec![RootGrantDiff {
                app_id: 10_220,
                package: "bin.mt.plus".to_string(),
                source: "apatch_allowlist",
            }]
        );

        let _ = fs::remove_dir_all(&dir);
    }
}
