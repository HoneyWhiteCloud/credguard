//! Read-only evidence. A package or a leftover directory alone never establishes authorization.
use crate::trust::{query_magisk_sqlite, KNOWN_MANAGER_PACKAGES};
use serde::Serialize;
use std::{fs, path::Path, process::Command};

#[derive(Default, Serialize)]
pub struct RootEnvironmentProfile {
    manager: String,
    evidence: String,
    package: Option<String>,
    version: Option<String>,
    candidates: Vec<String>,
    mount: String,
    susfs: bool,
    metamodule: bool,
    apatch: bool,
    apatch_files: Vec<String>,
    lite: bool,
    overlay: bool,
    magisk: bool,
    ksu: bool,
    zygisk: Option<bool>,
    denylist: Option<bool>,
}

fn label(pkg: &str) -> &'static str {
    match pkg {
        "com.rifsxd.ksunext" | "me.weishu.kernelsu.next" => "KernelSU-Next",
        "com.resukisu.resukisu" | "org.bakasu.bakasu" => "BakaSU",
        "com.sukisu.nova"
        | "com.sukisu.ultra"
        | "com.sukisu.manager"
        | "shirkneko.zako.sukisu"
        | "irk.stary.sukisu" => "SukiSU-Ultra",
        "com.kowx712.ksu" => "KOWSU",
        "io.github.vvb2060.magisk" | "io.github.vvb2060.magisk.lite" => "Magisk Alpha",
        "io.github.huskydg.magisk" | "nya.kitsune.magisk" => "Kitsune Mask / Delta",
        "com.topjohnwu.magisk" => "Magisk",
        "me.bmax.apatch" => "APatch",
        _ => "KernelSU",
    }
}

fn variant(v: &str) -> Option<&'static str> {
    let v = v.to_ascii_lowercase();
    [
        "FolkSU",
        "MKSU",
        "RKSU",
        "KOWSU",
        "BakaSU",
        "SukiSU-Ultra",
        "SukiSU",
        "KernelSU-Next",
        "APatch",
        "Kitsune",
        "Magisk Alpha",
    ]
    .into_iter()
    .find(|x| v.contains(&x.to_ascii_lowercase()))
}

fn setting(bin: &Path, sql: &str) -> Option<String> {
    let lines = query_magisk_sqlite(bin, sql);
    let value = lines.first()?.rsplit('=').next()?.trim();
    (!value.is_empty()).then(|| value.to_owned())
}

fn flag(bin: &Path, key: &str) -> Option<bool> {
    match setting(
        bin,
        &format!("SELECT value FROM settings WHERE key='{key}'"),
    )
    .as_deref()
    {
        Some("1") => Some(true),
        Some("0") => Some(false),
        _ => None,
    }
}

impl RootEnvironmentProfile {
    pub fn detect() -> Self {
        let base = Path::new("/data/adb");
        let bin = base.join("magisk/magisk");
        let mut profile = Self::inspect(Path::new("/"));
        // A verified daemon ancestor is stronger evidence than another manager left installed.
        let mut pid = std::process::id();
        for _ in 0..10 {
            let Some(parent) = fs::read_to_string(format!("/proc/{pid}/status"))
                .ok()
                .and_then(|raw| {
                    raw.lines()
                        .find_map(|l| l.strip_prefix("PPid:")?.trim().parse::<u32>().ok())
                })
            else {
                break;
            };
            if parent < 2 {
                break;
            }
            pid = parent;
            let Ok(exe) = fs::read_link(format!("/proc/{pid}/exe")) else {
                continue;
            };
            let family = match exe.to_str() {
                Some("/data/adb/ap/bin/apd" | "/data/adb/apd") => "APatch",
                Some("/data/adb/ksud" | "/data/adb/ksu/bin/ksud") => "KernelSU",
                Some(
                    "/data/adb/magisk/magisk"
                    | "/data/adb/magisk/magisk64"
                    | "/data/adb/magisk/magisk32",
                ) => "Magisk",
                _ => continue,
            };
            profile.evidence = family.to_owned();
            profile.select_family(family);
            break;
        }
        if bin.is_file() {
            profile.zygisk = flag(&bin, "zygisk");
            profile.denylist = flag(&bin, "denylist");
            if let Some(requester) =
                setting(&bin, "SELECT value FROM settings WHERE key='requester'")
                    .or_else(|| setting(&bin, "SELECT value FROM strings WHERE key='requester'"))
            {
                let list = fs::read_to_string("/data/system/packages.list").unwrap_or_default();
                if let Some(pkg) = list.lines().find_map(|line| {
                    let mut fields = line.split_whitespace();
                    let pkg = fields.next()?;
                    (pkg == requester || fields.next() == Some(&requester)).then(|| pkg.to_owned())
                }) {
                    if profile.evidence == "Magisk" || (!profile.ksu && !profile.apatch) {
                        profile.manager = if KNOWN_MANAGER_PACKAGES.contains(&pkg.as_str()) {
                            label(&pkg)
                        } else {
                            "Magisk"
                        }
                        .into();
                        profile.package = Some(pkg);
                    }
                }
            }
        }
        if let Some(pkg) = &profile.package {
            if let Ok(out) = Command::new("/system/bin/dumpsys")
                .args(["package", pkg])
                .output()
            {
                if let Some(ver) = String::from_utf8_lossy(&out.stdout)
                    .lines()
                    .find_map(|l| l.trim().strip_prefix("versionName="))
                {
                    profile.version = Some(ver.chars().take(80).collect());
                }
            }
        }
        if let Some(pkg) = &profile.package {
            if profile.manager == "KernelSU" {
                // MKSU and RKSU can share the stock package name. Use the existing cert inventory.
                if let Some(apk) =
                    crate::trust::index_data_app_apks(Path::new("/data/app")).get(pkg)
                {
                    if let Some((len, digest)) = crate::trust::extract_apk_v2_cert_sha256(apk) {
                        if let Some((_, _, name)) = crate::trust::BUILTIN_MANAGER_SIGNATURES
                            .iter()
                            .copied()
                            .find(|(size, sha, _)| *size == len && *sha == digest)
                        {
                            profile.manager = name.into();
                        }
                    }
                }
            }
        }
        if let Some(name) = profile.version.as_deref().and_then(variant) {
            profile.manager = name.into();
        }
        profile
    }

    fn select_family(&mut self, family: &str) {
        let matching: Vec<_> = self
            .candidates
            .iter()
            .filter(|pkg| {
                let candidate = match label(pkg) {
                    "APatch" => "APatch",
                    "Magisk" | "Kitsune Mask / Delta" | "Magisk Alpha" => "Magisk",
                    _ => "KernelSU",
                };
                candidate == family
            })
            .collect();
        self.package = if matching.len() == 1 {
            Some(matching[0].clone())
        } else {
            None
        };
        self.manager = self
            .package
            .as_deref()
            .map(label)
            .unwrap_or(family)
            .to_owned();
    }

    fn inspect(root: &Path) -> Self {
        let base = root.join("data/adb");
        let list = fs::read_to_string(root.join("data/system/packages.list")).unwrap_or_default();
        let packages: Vec<_> = list
            .lines()
            .filter_map(|l| l.split_whitespace().next())
            .collect();
        let mut p = Self {
            susfs: root.join("proc/susfs").exists() || root.join("sys/module/susfs").exists(),
            lite: base.join(".litemode_enable").exists(),
            overlay: base.join(".overlay_enable").exists(),
            magisk: base.join("magisk").is_dir() || base.join("magisk.db").is_file(),
            ksu: base.join("ksud").exists()
                || base.join("ksu").exists()
                || root.join("sys/module/kernelsu").exists(),
            ..Default::default()
        };
        p.apatch_files = ["bin/apd", "package_config", "modules.img", "version"]
            .into_iter()
            .filter(|f| base.join("ap").join(f).is_file())
            .map(String::from)
            .collect();
        p.apatch = !p.apatch_files.is_empty() || root.join("sys/module/kernelpatch").exists();
        p.metamodule = base.join("metamodule").exists()
            || fs::read_dir(base.join("modules"))
                .into_iter()
                .flatten()
                .flatten()
                .any(|e| {
                    let d = e.path();
                    !d.join("disable").exists()
                        && !d.join("remove").exists()
                        && fs::read_to_string(d.join("module.prop"))
                            .is_ok_and(|raw| raw.lines().any(|l| l.trim() == "metamodule=1"))
                });
        let mounts = fs::read_to_string(root.join("proc/self/mountinfo")).unwrap_or_default();
        let system_overlay = mounts.lines().any(|line| {
            matches!(
                line.split_whitespace().nth(4),
                Some("/system" | "/vendor" | "/product" | "/system_ext")
            ) && line.contains(" - overlay ")
                && line.contains("/data/adb/")
        });
        p.overlay |= system_overlay;
        p.mount = if p.metamodule {
            "Metamodule"
        } else if p.overlay {
            "OverlayFS"
        } else if p.magisk && !p.ksu && !p.apatch {
            "Magic Mount"
        } else {
            "—"
        }
        .into();
        p.candidates = KNOWN_MANAGER_PACKAGES
            .iter()
            .filter(|name| packages.contains(name))
            .map(|s| s.to_string())
            .collect();
        let families = p.apatch as u8 + p.ksu as u8 + p.magisk as u8;
        let family = if families != 1 {
            "—"
        } else if p.apatch {
            "APatch"
        } else if p.ksu {
            "KernelSU"
        } else {
            "Magisk"
        };
        p.select_family(family);
        if p.apatch && families == 1 {
            p.version = fs::read_to_string(base.join("ap/version"))
                .ok()
                .map(|v| v.trim().chars().take(80).collect());
        }
        p
    }
}

#[test]
fn detect_root_variants_and_evidence() {
    for (pkg, expected) in [
        ("com.sukisu.nova", "SukiSU-Ultra"),
        ("com.rifsxd.ksunext", "KernelSU-Next"),
        ("com.resukisu.resukisu", "BakaSU"),
    ] {
        assert!(KNOWN_MANAGER_PACKAGES.contains(&pkg));
        assert_eq!(label(pkg), expected);
    }
    assert_eq!(variant("v1.2-FolkSU"), Some("FolkSU"));
    let root = std::env::temp_dir().join(format!("cg-profile-{}", std::process::id()));
    for d in [
        "data/system",
        "data/adb/ksu",
        "data/adb/modules/meta",
        "sys/module/susfs",
        "data/adb/ap/bin",
    ] {
        fs::create_dir_all(root.join(d)).unwrap();
    }
    fs::write(
        root.join("data/system/packages.list"),
        "org.bakasu.bakasu 10502",
    )
    .unwrap();
    fs::write(
        root.join("data/adb/modules/meta/module.prop"),
        "metamodule=1",
    )
    .unwrap();
    let p = RootEnvironmentProfile::inspect(&root);
    assert_eq!(p.manager, "BakaSU");
    assert!(p.metamodule && p.susfs && !p.apatch);
    for f in ["ap/bin/apd", ".litemode_enable", ".overlay_enable"] {
        fs::write(root.join("data/adb").join(f), "").unwrap();
    }
    let p = RootEnvironmentProfile::inspect(&root);
    assert!(p.apatch && p.lite && p.overlay);
    fs::remove_dir_all(root).unwrap();
}
