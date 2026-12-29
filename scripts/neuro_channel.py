#!/usr/bin/env python3
"""Neuro-Channel Release Spec validator, versionCode calculator, version syncer, and notes composer.

Strictly implements the six-channel Neuro-Channel Release Spec (A / C / M / D / E / S):
  - A: Adrenaline (Hotfix) — NEVER "Epinephrine"
  - C: Cortisol   (Canary)
  - M: Melatonin  (Nightly)
  - D: Dopamine   (Preview)
  - E: Endorphin  (Stable)
  - S: Serotonin  (LTS)
"""

from __future__ import annotations

import argparse
import dataclasses
import datetime as dt
import hashlib
import os
import pathlib
import re
import subprocess
import sys
from typing import Optional


PROJECT_NAME = "CredGuard"
CJK_RE = re.compile(r"[\u4e00-\u9fff\u3000-\u303f\uff00-\uffef]")


@dataclasses.dataclass(frozen=True)
class ChannelSpec:
    code: str
    en: str
    anchor: str
    slug: str

    @property
    def badge(self) -> str:
        return f"[{self.code}]"

    @property
    def suffix(self) -> str:
        return f"[{self.code}] {self.en} ({self.anchor})"


CHANNELS: dict[str, ChannelSpec] = {
    "A": ChannelSpec("A", "Adrenaline", "Hotfix", "adrenaline"),
    "C": ChannelSpec("C", "Cortisol", "Canary", "cortisol"),
    "M": ChannelSpec("M", "Melatonin", "Nightly", "melatonin"),
    "D": ChannelSpec("D", "Dopamine", "Preview", "dopamine"),
    "E": ChannelSpec("E", "Endorphin", "Stable", "endorphin"),
    "S": ChannelSpec("S", "Serotonin", "LTS", "serotonin"),
}

CHANNEL_ALIASES: dict[str, str] = {
    "a": "A",
    "adrenaline": "A",
    "hotfix": "A",
    "c": "C",
    "cortisol": "C",
    "canary": "C",
    "m": "M",
    "melatonin": "M",
    "nightly": "M",
    "d": "D",
    "dopamine": "D",
    "preview": "D",
    "e": "E",
    "endorphin": "E",
    "stable": "E",
    "s": "S",
    "serotonin": "S",
    "lts": "S",
}

FORBIDDEN_SEMVER_WORDS = (
    "adrenaline",
    "epinephrine",
    "cortisol",
    "melatonin",
    "dopamine",
    "endorphin",
    "serotonin",
)

EPOCH_DATE = dt.date(2025, 1, 1)
MAX_VERSION_CODE = 2_147_483_647
MIN_RELEASE_VERSION_CODE = 8  # Existing v0.4.0-beta.1 shipped with versionCode=7

RE_PLAIN = re.compile(r"^v(?P<maj>\d+)\.(?P<min>\d+)\.(?P<pat>\d+)$")
RE_CANARY = re.compile(
    r"^v(?P<maj>\d+)\.(?P<min>\d+)\.(?P<pat>\d+)-alpha\.0\.(?P<date>\d{8})$"
)
RE_NIGHTLY = re.compile(
    r"^v(?P<maj>\d+)\.(?P<min>\d+)\.(?P<pat>\d+)-alpha\.(?P<date>\d{8})$"
)
RE_PRERELEASE = re.compile(
    r"^v(?P<maj>\d+)\.(?P<min>\d+)\.(?P<pat>\d+)-(?P<pre>alpha|beta|rc)\.(?P<num>\d+)$"
)


@dataclasses.dataclass(frozen=True)
class ParsedSemVer:
    raw: str
    major: int
    minor: int
    patch: int
    shape: str  # "plain" | "canary" | "nightly" | "alpha" | "beta" | "rc"
    prenum: Optional[int] = None
    date_str: Optional[str] = None

    @property
    def is_prerelease_semver(self) -> bool:
        return self.shape != "plain"

    @property
    def cargo_version(self) -> str:
        return self.raw[1:] if self.raw.startswith("v") else self.raw


@dataclasses.dataclass(frozen=True)
class ResolvedRelease:
    release_tag: str
    semver_version: str
    cargo_version: str
    version_code: int
    channel: ChannelSpec
    release_title: str
    is_prerelease: bool
    make_latest: str  # "true" | "false" | "legacy"
    dry_run: bool


def reject_epinephrine(text: str, context: str) -> None:
    if re.search(r"\bepinephrine\b", text, re.IGNORECASE):
        raise ValueError(
            f"Neuro-Channel Release Spec violation in {context}: "
            "forbidden spelling 'Epinephrine' detected. Must use 'Adrenaline' for channel [A]."
        )


def parse_yyyymmdd(date_str: str) -> dt.date:
    try:
        return dt.datetime.strptime(date_str, "%Y%m%d").date()
    except ValueError as exc:
        raise ValueError(f"Invalid YYYYMMDD date in tag: {date_str!r}") from exc


def parse_semver_tag(tag: str) -> ParsedSemVer:
    reject_epinephrine(tag, "tag")

    if "-" in tag:
        pre_part = tag.split("-", 1)[1].lower()
        for word in FORBIDDEN_SEMVER_WORDS:
            if re.search(rf"(^|[.-]){re.escape(word)}($|[.-])", pre_part):
                raise ValueError(
                    f"Neuro-Channel Release Spec Section 2.1 violation: tag {tag!r} embeds "
                    f"neurotransmitter identifier {word!r} in SemVer pre-release segment, which breaks SemVer ordering."
                )

    m = RE_PLAIN.match(tag)
    if m:
        return ParsedSemVer(
            raw=tag,
            major=int(m.group("maj")),
            minor=int(m.group("min")),
            patch=int(m.group("pat")),
            shape="plain",
        )

    m = RE_CANARY.match(tag)
    if m:
        parse_yyyymmdd(m.group("date"))
        return ParsedSemVer(
            raw=tag,
            major=int(m.group("maj")),
            minor=int(m.group("min")),
            patch=int(m.group("pat")),
            shape="canary",
            date_str=m.group("date"),
        )

    m = RE_NIGHTLY.match(tag)
    if m:
        parse_yyyymmdd(m.group("date"))
        return ParsedSemVer(
            raw=tag,
            major=int(m.group("maj")),
            minor=int(m.group("min")),
            patch=int(m.group("pat")),
            shape="nightly",
            date_str=m.group("date"),
        )

    m = RE_PRERELEASE.match(tag)
    if m:
        num = int(m.group("num"))
        if not (1 <= num <= 999):
            raise ValueError(
                f"Pre-release number .{num} in {tag!r} must be in 1..=999."
            )
        return ParsedSemVer(
            raw=tag,
            major=int(m.group("maj")),
            minor=int(m.group("min")),
            patch=int(m.group("pat")),
            shape=m.group("pre"),
            prenum=num,
        )

    raise ValueError(
        f"Unsupported SemVer tag format: {tag!r}. Expected one of: "
        "vX.Y.Z, vX.Y.Z-beta.N, vX.Y.Z-rc.N, vX.Y.Z-alpha.N, "
        "vX.Y.Z-alpha.YYYYMMDD, vX.Y.Z-alpha.0.YYYYMMDD, or rolling 'nightly'/'canary'."
    )


def compute_version_code(parsed: ParsedSemVer) -> int:
    if parsed.major > 20:
        raise ValueError(f"Major version {parsed.major} exceeds versionCode cap (<= 20).")
    if parsed.minor >= 100 or parsed.patch >= 100:
        raise ValueError(
            f"Tag {parsed.raw!r} exceeds versionCode slot bounds (minor < 100 and patch < 100)."
        )

    slot_base = parsed.major * 100_000_000 + parsed.minor * 1_000_000 + parsed.patch * 10_000

    if parsed.shape == "canary":
        assert parsed.date_str is not None
        days = max(0, min(2999, (parse_yyyymmdd(parsed.date_str) - EPOCH_DATE).days))
        code = slot_base + days
    elif parsed.shape == "alpha":
        assert parsed.prenum is not None
        code = slot_base + 3000 + parsed.prenum
    elif parsed.shape == "nightly":
        assert parsed.date_str is not None
        days = max(0, min(2999, (parse_yyyymmdd(parsed.date_str) - EPOCH_DATE).days))
        code = slot_base + 4000 + days
    elif parsed.shape == "beta":
        assert parsed.prenum is not None
        code = slot_base + 7000 + parsed.prenum
    elif parsed.shape == "rc":
        assert parsed.prenum is not None
        code = slot_base + 8000 + parsed.prenum
    elif parsed.shape == "plain":
        code = slot_base + 9000
    else:
        raise ValueError(f"Unhandled SemVer shape: {parsed.shape}")

    if not (MIN_RELEASE_VERSION_CODE <= code <= MAX_VERSION_CODE):
        raise ValueError(
            f"Computed versionCode {code} for {parsed.raw!r} is out of valid range "
            f"[{MIN_RELEASE_VERSION_CODE}, {MAX_VERSION_CODE}]."
        )
    return code


def normalize_channel_input(raw: str) -> str:
    cleaned = raw.strip()
    reject_epinephrine(cleaned, "channel input")
    if not cleaned or cleaned.lower() == "auto":
        return "auto"
    # Accept UI-friendly values like "E (Endorphin / Stable)" or "[E]"
    bracket = re.match(r"^\[?([ACMDES])\]?(?:\s|\(|$)", cleaned, re.IGNORECASE)
    if bracket:
        return bracket.group(1).upper()
    key = cleaned.lower()
    if key in CHANNEL_ALIASES:
        return CHANNEL_ALIASES[key]
    raise ValueError(
        f"Unknown Neuro-Channel value {raw!r}. Expected auto or one of A/C/M/D/E/S "
        "(adrenaline/cortisol/melatonin/dopamine/endorphin/serotonin)."
    )


def validate_channel_tag_compatibility(channel_code: str, parsed: ParsedSemVer) -> None:
    shape = parsed.shape
    if channel_code == "E":
        if shape != "plain":
            raise ValueError(
                f"Channel [E] Endorphin (Stable) requires a plain vX.Y.Z tag, got {parsed.raw!r}."
            )
    elif channel_code == "S":
        if shape != "plain":
            raise ValueError(
                f"Channel [S] Serotonin (LTS) requires a plain vX.Y.Z tag on lts/vX.Y, got {parsed.raw!r}."
            )
    elif channel_code == "C":
        if shape != "canary":
            raise ValueError(
                f"Channel [C] Cortisol (Canary) requires vX.Y.Z-alpha.0.YYYYMMDD (or rolling 'canary'), got {parsed.raw!r}."
            )
    elif channel_code == "M":
        if shape != "nightly":
            raise ValueError(
                f"Channel [M] Melatonin (Nightly) requires vX.Y.Z-alpha.YYYYMMDD (or rolling 'nightly'), got {parsed.raw!r}."
            )
    elif channel_code == "D":
        if shape not in ("beta", "rc"):
            raise ValueError(
                f"Channel [D] Dopamine (Preview) requires vX.Y.Z-beta.N or vX.Y.Z-rc.N, got {parsed.raw!r}."
            )
    elif channel_code == "A":
        if shape == "plain":
            if parsed.patch < 1:
                raise ValueError(
                    f"Channel [A] Adrenaline (Hotfix) plain tag must increment patch (vX.Y.(Z+1), patch >= 1), got {parsed.raw!r}."
                )
        elif shape not in ("alpha", "beta", "rc"):
            raise ValueError(
                f"Channel [A] Adrenaline (Hotfix) requires vX.Y.(Z+1) or pre-release hotfix -(alpha|beta|rc).N, got {parsed.raw!r}."
            )
    else:
        raise ValueError(f"Unsupported channel code: {channel_code!r}")


def format_channel_suffix(channel: ChannelSpec) -> str:
    return channel.suffix


def format_release_title(
    semver_version: str, channel: ChannelSpec, project_name: str = PROJECT_NAME
) -> str:
    return f"{project_name} {semver_version} {format_channel_suffix(channel)}"


def resolve_changelog_channel_suffix(version: str, release_name: str = "") -> str:
    """Normalize a version/release title into a pure-English CHANGELOG heading suffix."""
    cleaned_ver = (version or "").strip()
    cleaned_name = (release_name or "").strip()
    badge = extract_explicit_badge(cleaned_name)
    if badge and badge in CHANNELS:
        return CHANNELS[badge].suffix
    if cleaned_ver:
        try:
            parsed = parse_semver_tag(cleaned_ver)
            default_code = {
                "canary": "C",
                "nightly": "M",
                "beta": "D",
                "rc": "D",
                "alpha": "A",
                "plain": "E",
            }[parsed.shape]
            return CHANNELS[default_code].suffix
        except ValueError:
            pass
    return CHANNELS["E"].suffix


def read_git_annotated_tag_message(tag: str) -> tuple[str, str]:
    """Return (subject, body) if tag is an annotated git tag, else ('', '')."""
    if not tag:
        return "", ""
    obj_type = subprocess.run(
        ["git", "for-each-ref", f"refs/tags/{tag}", "--format=%(objecttype)"],
        text=True,
        capture_output=True,
    ).stdout.strip()
    if obj_type != "tag":
        return "", ""
    subj = subprocess.run(
        ["git", "for-each-ref", f"refs/tags/{tag}", "--format=%(contents:subject)"],
        text=True,
        capture_output=True,
    ).stdout.strip()
    body = subprocess.run(
        ["git", "for-each-ref", f"refs/tags/{tag}", "--format=%(contents:body)"],
        text=True,
        capture_output=True,
    ).stdout
    body = re.sub(
        r"-----BEGIN (?:PGP|SSH) SIGNATURE-----.*?-----END (?:PGP|SSH) SIGNATURE-----",
        "",
        body,
        flags=re.DOTALL,
    ).strip()
    return subj, body


def extract_explicit_badge(text: str) -> Optional[str]:
    if not text:
        return None
    reject_epinephrine(text, "tag/changelog metadata")
    m = re.search(r"\[([ACMDES])\]", text)
    if m:
        return m.group(1)
    return None


def is_lts_context(tag: str, branch: str) -> bool:
    if branch and (branch.startswith("lts/") or branch.startswith("refs/heads/lts/")):
        return True
    if not tag:
        return False
    verify = subprocess.run(
        ["git", "rev-parse", "--verify", "--quiet", f"refs/tags/{tag}"],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    if verify.returncode != 0:
        return False
    proc = subprocess.run(
        ["git", "branch", "-r", "--contains", f"refs/tags/{tag}"],
        text=True,
        capture_output=True,
    )
    if proc.returncode != 0:
        return False
    branches = [line.strip().split()[0] for line in proc.stdout.splitlines() if line.strip()]
    has_lts = any(b.startswith("origin/lts/") for b in branches)
    has_main = any(b in ("origin/main", "origin/master") for b in branches)
    return has_lts and not has_main


def read_changelog_heading_line(changelog_path: pathlib.Path, semver_version: str) -> str:
    if not changelog_path.is_file():
        return ""
    text = changelog_path.read_text(encoding="utf-8")
    m = re.search(
        rf"^##\s+\[?{re.escape(semver_version)}\]?(?=\s|$)[^\n]*$",
        text,
        re.MULTILINE,
    )
    return m.group(0) if m else ""


def read_base_xyz_from_cargo(cargo_toml_path: pathlib.Path) -> tuple[int, int, int]:
    text = cargo_toml_path.read_text(encoding="utf-8")
    in_pkg = False
    for line in text.splitlines():
        stripped = line.strip()
        if stripped.startswith("["):
            in_pkg = stripped in ("[workspace.package]", "[package]")
            continue
        if in_pkg:
            m = re.match(r'^version\s*=\s*"(\d+)\.(\d+)\.(\d+)', stripped)
            if m:
                return int(m.group(1)), int(m.group(2)), int(m.group(3))
    raise ValueError(f"Could not find workspace/package version in {cargo_toml_path}")


def resolve_release(
    *,
    tag: str,
    channel_input: str = "auto",
    rolling: str = "",
    date_override: str = "",
    dated_tag: bool = False,
    branch: str = "",
    dry_run: bool = False,
    repo_root: pathlib.Path = pathlib.Path("."),
    allow_git: bool = True,
) -> ResolvedRelease:
    req_channel = normalize_channel_input(channel_input)
    raw_tag = tag.strip()
    rolling_mode = rolling.strip().lower()

    if raw_tag.lower() in ("nightly", "canary"):
        rolling_mode = raw_tag.lower()

    if rolling_mode:
        if rolling_mode not in ("nightly", "canary"):
            raise ValueError(f"Unsupported rolling mode: {rolling_mode!r}")
        if date_override:
            parse_yyyymmdd(date_override)
            date_str = date_override
        else:
            # UTC+8 aligns with the circadian 02:00 Beijing nightly schedule
            date_str = dt.datetime.now(dt.timezone(dt.timedelta(hours=8))).strftime("%Y%m%d")
        maj, minor, pat = read_base_xyz_from_cargo(repo_root / "Cargo.toml")
        if rolling_mode == "canary":
            semver_raw = f"v{maj}.{minor}.{pat}-alpha.0.{date_str}"
            expected_ch = "C"
        else:
            semver_raw = f"v{maj}.{minor}.{pat}-alpha.{date_str}"
            expected_ch = "M"
        if req_channel != "auto" and req_channel != expected_ch:
            raise ValueError(
                f"Rolling mode {rolling_mode!r} requires channel [{expected_ch}], got [{req_channel}]."
            )
        parsed = parse_semver_tag(semver_raw)
        version_code = compute_version_code(parsed)
        channel = CHANNELS[expected_ch]
        release_tag = raw_tag if raw_tag else (parsed.raw if dated_tag else rolling_mode)
        return ResolvedRelease(
            release_tag=release_tag,
            semver_version=parsed.raw,
            cargo_version=parsed.cargo_version,
            version_code=version_code,
            channel=channel,
            release_title=format_release_title(parsed.raw, channel),
            is_prerelease=True,
            make_latest="false",
            dry_run=dry_run,
        )

    if not raw_tag:
        if not dry_run:
            raise ValueError(
                "Publishing a release without a tag is forbidden. Pass an explicit SemVer tag or use dry_run."
            )
        prop_path = repo_root / "module" / "module.prop"
        prop_text = prop_path.read_text(encoding="utf-8")
        vm = re.search(r"(?m)^version=(.+)$", prop_text)
        cm = re.search(r"(?m)^versionCode=(\d+)$", prop_text)
        if not vm or not cm:
            raise ValueError(f"Missing version or versionCode in {prop_path}")
        raw_ver_line = vm.group(1).strip()
        ver_token = raw_ver_line.split()[0]
        parsed = parse_semver_tag(ver_token)
        version_code = int(cm.group(1).strip())
        badge_in_prop = extract_explicit_badge(raw_ver_line)
        if req_channel != "auto":
            ch_code = req_channel
        elif badge_in_prop:
            ch_code = badge_in_prop
        else:
            ch_code = {
                "canary": "C",
                "nightly": "M",
                "beta": "D",
                "rc": "D",
                "alpha": "A",
                "plain": "E",
            }[parsed.shape]
        validate_channel_tag_compatibility(ch_code, parsed)
        channel = CHANNELS[ch_code]
        is_pre = ch_code in ("C", "M", "D") or parsed.is_prerelease_semver
        make_latest = "true" if ch_code == "E" else ("false" if (is_pre or ch_code == "S") else "legacy")
        return ResolvedRelease(
            release_tag=parsed.raw,
            semver_version=parsed.raw,
            cargo_version=parsed.cargo_version,
            version_code=version_code,
            channel=channel,
            release_title=format_release_title(parsed.raw, channel),
            is_prerelease=is_pre,
            make_latest=make_latest,
            dry_run=True,
        )

    parsed = parse_semver_tag(raw_tag)
    version_code = compute_version_code(parsed)
    on_lts = is_lts_context(raw_tag, branch) if allow_git else branch.startswith("lts/")

    if req_channel != "auto":
        ch_code = req_channel
    else:
        inferred: Optional[str] = None
        if allow_git:
            subj, body = read_git_annotated_tag_message(raw_tag)
            inferred = extract_explicit_badge(f"{subj}\n{body}")
        if not inferred:
            heading = read_changelog_heading_line(repo_root / "CHANGELOG.md", parsed.raw)
            inferred = extract_explicit_badge(heading)

        if inferred:
            validate_channel_tag_compatibility(inferred, parsed)
            ch_code = inferred
        elif parsed.shape == "plain" and on_lts:
            ch_code = "S"
        else:
            ch_code = {
                "canary": "C",
                "nightly": "M",
                "beta": "D",
                "rc": "D",
                "alpha": "A",
                "plain": "E",
            }[parsed.shape]

    validate_channel_tag_compatibility(ch_code, parsed)
    channel = CHANNELS[ch_code]

    if ch_code in ("C", "M", "D"):
        is_prerelease = True
        make_latest = "false"
    elif ch_code == "E":
        is_prerelease = False
        make_latest = "true"
    elif ch_code == "S":
        is_prerelease = False
        make_latest = "false"
    else:  # ch_code == "A"
        if parsed.is_prerelease_semver:
            is_prerelease = True
            make_latest = "false"
        else:
            is_prerelease = False
            make_latest = "false" if on_lts else "legacy"

    return ResolvedRelease(
        release_tag=raw_tag,
        semver_version=parsed.raw,
        cargo_version=parsed.cargo_version,
        version_code=version_code,
        channel=channel,
        release_title=format_release_title(parsed.raw, channel),
        is_prerelease=is_prerelease,
        make_latest=make_latest,
        dry_run=dry_run,
    )


def sync_project_versions(resolved: ResolvedRelease, repo_root: pathlib.Path) -> None:
    # 1. Sync module/module.prop
    prop_path = repo_root / "module" / "module.prop"
    prop_text = prop_path.read_text(encoding="utf-8")
    prop_text = re.sub(
        r"(?m)^version=.*$",
        f"version={resolved.semver_version} {resolved.channel.badge}",
        prop_text,
    )
    prop_text = re.sub(
        r"(?m)^versionCode=.*$",
        f"versionCode={resolved.version_code}",
        prop_text,
    )
    prop_text = re.sub(
        r"(?m)^description=.*$",
        f"description=Lightweight eBPF privilege escalation, LKM, kTLS, and SELinux monitor daemon — {resolved.channel.badge} {resolved.channel.en} ({resolved.channel.anchor}).",
        prop_text,
    )
    prop_path.write_text(prop_text, encoding="utf-8", newline="\n")

    # 2. Sync Cargo.toml ([workspace.package] version) and credguard-ebpf/Cargo.toml ([package] version)
    for rel_path, section in (
        ("Cargo.toml", "[workspace.package]"),
        ("credguard-ebpf/Cargo.toml", "[package]"),
    ):
        cargo_path = repo_root / rel_path
        lines = cargo_path.read_text(encoding="utf-8").splitlines(keepends=True)
        in_section = False
        replaced = False
        out_lines: list[str] = []
        for line in lines:
            stripped = line.strip()
            if stripped.startswith("["):
                in_section = stripped == section
            elif in_section and not replaced and re.match(r'^version\s*=\s*"[^"]+"', stripped):
                line = f'version = "{resolved.cargo_version}"\n'
                replaced = True
            out_lines.append(line)
        if not replaced:
            raise ValueError(f"Failed to sync version inside {section} in {cargo_path}")
        cargo_path.write_text("".join(out_lines), encoding="utf-8", newline="\n")


def channel_preamble(channel: ChannelSpec) -> str:
    if channel.code == "C":
        return (
            "> [!CAUTION]\n"
            f"> **{channel.suffix} — Risk Notice**\n"
            "> Cutting-edge experimental CI build that may be unstable. "
            "**Do not use on primary devices**; back up your data and `/data/adb/credguard/config.toml` before flashing."
        )
    if channel.code == "M":
        return (
            "> [!WARNING]\n"
            f"> **{channel.suffix} — Risk Notice**\n"
            "> Automated nightly CI build from the latest `main` commits without full regression testing. "
            "**Not recommended for primary devices**; back up `/data/adb/credguard/config.toml` and audit logs before upgrading."
        )
    if channel.code == "D":
        return (
            "> [!IMPORTANT]\n"
            f"> **{channel.suffix} — Preview Notice**\n"
            "> Early preview release for testing upcoming features. Generally usable but may carry edge-case compatibility risks; "
            "**avoid mission-critical daily drivers** and back up `/data/adb/credguard/config.toml` before upgrading."
        )
    if channel.code == "A":
        return (
            "> [!IMPORTANT]\n"
            f"> **{channel.suffix} — Hotfix Notice**\n"
            "> Emergency hotfix release addressing a critical crash or high-severity security defect. "
            "Review the affected version scope below and upgrade promptly."
        )
    return ""


def ensure_channel_preamble(body: str, channel: ChannelSpec) -> str:
    reject_epinephrine(body, "release notes")
    stripped = body.strip()
    if channel.code in ("C", "M", "D"):
        if not re.search(r"(Risk Notice|Preview Notice|Channel Notice|Not recommended for primary|Do not use on primary)", stripped, re.IGNORECASE):
            return f"{channel_preamble(channel)}\n\n{stripped}".strip()
    elif channel.code == "A":
        if not re.search(r"(Hotfix Notice|Channel Notice|Hotfix|Adrenaline)", stripped, re.IGNORECASE):
            return f"{channel_preamble(channel)}\n\n{stripped}".strip()
    return stripped


def sha256_file(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def compose_release_notes(
    *,
    release_tag: str,
    semver_version: str,
    version_code: int,
    channel: ChannelSpec,
    repo: str,
    dist_dir: pathlib.Path,
    repo_root: pathlib.Path = pathlib.Path("."),
    attested: bool = True,
) -> str:
    # 1. Annotated tag message
    tag_notes = ""
    tag_body_only = ""
    subj, body = read_git_annotated_tag_message(release_tag)
    if subj or body:
        tag_body_only = body
        generic_title = bool(
            re.fullmatch(
                rf"(?:Release\s+|CredGuard\s+)?{re.escape(release_tag)}(?:\s+\[{channel.code}\][^\n]*)?",
                subj,
                re.IGNORECASE,
            )
        )
        if body and generic_title:
            tag_notes = body
        else:
            tag_notes = f"{subj}\n\n{body}".strip() if body else subj

    # 2. Matching section in CHANGELOG.md
    changelog_notes = ""
    changelog_path = repo_root / "CHANGELOG.md"
    if changelog_path.is_file():
        cl_text = changelog_path.read_text(encoding="utf-8")
        pattern = re.compile(
            rf"^##\s+\[?{re.escape(semver_version)}\]?(?:\s[^\n]*)?$\n(.*?)(?=^##\s+|\Z)",
            re.MULTILINE | re.DOTALL,
        )
        m = pattern.search(cl_text)
        if m:
            changelog_notes = re.sub(r"\n---\s*$", "", m.group(1).strip()).strip()

    generic_subject = bool(
        tag_notes
        and not tag_body_only
        and re.fullmatch(
            rf"(?:Release\s+|CredGuard\s+)?{re.escape(release_tag)}(?:\s+\[{channel.code}\][^\n]*)?",
            tag_notes,
            re.IGNORECASE,
        )
    )
    if tag_notes and (tag_body_only or not generic_subject or not changelog_notes):
        notes = tag_notes
    elif changelog_notes:
        notes = changelog_notes
    else:
        tag_exists = (
            bool(release_tag)
            and subprocess.run(
                ["git", "rev-parse", "--verify", "--quiet", f"refs/tags/{release_tag}"],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            ).returncode
            == 0
        )
        target_ref = release_tag if tag_exists else "HEAD"
        prev_tag = ""
        desc = subprocess.run(
            ["git", "describe", "--tags", "--abbrev=0", f"{target_ref}^"],
            text=True,
            capture_output=True,
        )
        if desc.returncode == 0:
            cand = desc.stdout.strip()
            if cand and cand != release_tag:
                prev_tag = cand
        if prev_tag:
            rev_range = f"{prev_tag}..{target_ref}"
        else:
            has_ten = (
                subprocess.run(
                    ["git", "rev-parse", "--verify", "--quiet", f"{target_ref}~10"],
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                ).returncode
                == 0
            )
            rev_range = f"{target_ref}~10..{target_ref}" if has_ten else target_ref
        commits = subprocess.run(
            ["git", "log", rev_range, "--no-merges", "--pretty=format:- %s (%h)"],
            text=True,
            capture_output=True,
        ).stdout.strip()
        notes = "### Highlights\n" + (commits or f"- Build {semver_version}")

    notes = ensure_channel_preamble(notes, channel)

    mod_zip = f"credguard-{semver_version}.zip"
    app_apk = f"credguard-app-{semver_version}-release.apk"
    probe_apk = f"credguard-probe-{semver_version}-release.apk"

    asset_rows: list[str] = []
    for fname, desc_text in (
        (mod_zip, "Backend eBPF monitor module (Magisk / KernelSU / ReSukiSU / APatch)"),
        (app_apk, "Native control & alert app (`com.credguard.app`, zero `INTERNET` permission)"),
        (probe_apk, "*(Optional)* Benign boundary test probe app (`com.credguard.probe`)"),
    ):
        fpath = dist_dir / fname
        digest = f"`{sha256_file(fpath)}`" if fpath.is_file() else "_(not generated)_"
        asset_rows.append(f"| `{fname}` | {desc_text} | {digest} |")

    verify_line = (
        f"- **SLSA Provenance Verification**: `gh attestation verify {mod_zip} --repo {repo}`\n"
        if attested
        else ""
    )

    footer = (
        f"\n\n---\n\n"
        f"## Installation (`versionCode={version_code}`, `{channel.suffix}`)\n\n"
        f"| Artifact | Description | SHA-256 |\n"
        f"| :--- | :--- | :--- |\n"
        + "\n".join(asset_rows)
        + "\n\n"
        f"1. Flash `{mod_zip}` in your Root manager (KernelSU / BakaSU / SukiSU / APatch / Magisk) and **reboot** (upgrades automatically preserve `/data/adb/credguard/config.toml`).\n"
        f"2. Install `{app_apk}`, grant Root and notification permissions, and tap **Test Notification** to verify end-to-end alert delivery.\n"
        f"3. *(Optional)* Install `{probe_apk}` to verify high-risk behavior capture under a standard app sandbox; uninstall when finished.\n"
        f"{verify_line}"
        f"- Full checksum manifest is attached in `SHA256SUMS.txt`.\n"
    )
    return notes + footer


def run_self_test() -> None:
    # 1. Verify all six channels & exact fixed spellings (never Epinephrine)
    assert set(CHANNELS.keys()) == {"A", "C", "M", "D", "E", "S"}
    assert CHANNELS["A"].en == "Adrenaline"
    assert all("epinephrine" not in ch.en.lower() for ch in CHANNELS.values())

    # 2. Verify forbidden Epinephrine & SemVer neurotransmitter identifiers are rejected
    for bad_tag in (
        "v1.0.0-melatonin.1",
        "v1.0.0-dopamine.1",
        "v1.0.0-cortisol.1",
        "v1.0.0-adrenaline.1",
        "v1.0.0-epinephrine.1",
        "v1.0.0-endorphin.1",
        "v1.0.0-serotonin.1",
    ):
        try:
            parse_semver_tag(bad_tag)
            raise AssertionError(f"Expected rejection for invalid SemVer tag {bad_tag}")
        except ValueError:
            pass

    try:
        normalize_channel_input("Epinephrine")
        raise AssertionError("Expected rejection for 'Epinephrine'")
    except ValueError:
        pass

    # 3. Verify strict monotonic versionCode ordering across all channels within a patch & across patches
    ordered_tags = [
        "v0.4.0-alpha.0.20261219",  # [C] Canary
        "v0.4.0-alpha.0.20261220",  # [C] Canary next day
        "v0.4.0-alpha.1",           # [A] Pre-release alpha
        "v0.4.0-alpha.20261219",    # [M] Nightly
        "v0.4.0-alpha.20261220",    # [M] Nightly next day
        "v0.4.0-beta.1",            # [D] Preview beta.1
        "v0.4.0-beta.2",            # [D] Preview beta.2
        "v0.4.0-rc.1",              # [D] Preview rc.1
        "v0.4.0",                   # [E] Stable
        "v0.4.1-alpha.0.20261221",  # [C] Next patch canary
        "v0.4.1",                   # [A] Hotfix / [E] Stable
        "v1.0.0",                   # [E] Major stable
    ]
    codes = [compute_version_code(parse_semver_tag(t)) for t in ordered_tags]
    assert codes[0] > 7, f"Expected > 7, got {codes[0]}"
    for i in range(len(codes) - 1):
        assert codes[i] < codes[i + 1], (
            f"Non-monotonic versionCode: {ordered_tags[i]}={codes[i]} >= "
            f"{ordered_tags[i + 1]}={codes[i + 1]}"
        )

    # 4. Verify channel resolution, flags, and pure-English titles (zero CJK)
    r_stable = resolve_release(tag="v1.2.0", channel_input="auto", allow_git=False)
    assert r_stable.channel.code == "E"
    assert not r_stable.is_prerelease and r_stable.make_latest == "true"
    assert r_stable.release_title == "CredGuard v1.2.0 [E] Endorphin (Stable)"

    r_preview = resolve_release(tag="v1.3.0-rc.1", channel_input="auto", allow_git=False)
    assert r_preview.channel.code == "D"
    assert r_preview.is_prerelease and r_preview.make_latest == "false"
    assert r_preview.release_title == "CredGuard v1.3.0-rc.1 [D] Dopamine (Preview)"

    r_hotfix_stable = resolve_release(tag="v1.2.1", channel_input="A", allow_git=False)
    assert r_hotfix_stable.channel.code == "A"
    assert not r_hotfix_stable.is_prerelease and r_hotfix_stable.make_latest == "legacy"
    assert r_hotfix_stable.release_title == "CredGuard v1.2.1 [A] Adrenaline (Hotfix)"

    r_hotfix_pre = resolve_release(tag="v1.3.0-rc.2", channel_input="adrenaline", allow_git=False)
    assert r_hotfix_pre.channel.code == "A"
    assert r_hotfix_pre.is_prerelease and r_hotfix_pre.make_latest == "false"

    r_lts = resolve_release(tag="v1.2.2", channel_input="auto", branch="lts/v1.2", allow_git=False)
    assert r_lts.channel.code == "S"
    assert not r_lts.is_prerelease and r_lts.make_latest == "false"
    assert r_lts.release_title == "CredGuard v1.2.2 [S] Serotonin (LTS)"

    r_nightly = resolve_release(tag="v0.5.0-alpha.20261220", channel_input="auto", allow_git=False)
    assert r_nightly.channel.code == "M"
    assert r_nightly.is_prerelease and r_nightly.make_latest == "false"
    assert r_nightly.release_title == "CredGuard v0.5.0-alpha.20261220 [M] Melatonin (Nightly)"

    r_canary = resolve_release(tag="v0.5.0-alpha.0.20261220", channel_input="auto", allow_git=False)
    assert r_canary.channel.code == "C"
    assert r_canary.is_prerelease and r_canary.make_latest == "false"
    assert r_canary.release_title == "CredGuard v0.5.0-alpha.0.20261220 [C] Cortisol (Canary)"

    # 4b. Verify rolling mode with immutable dated SemVer tags (--dated-tag)
    r_nightly_dated = resolve_release(
        tag="",
        rolling="nightly",
        date_override="20261222",
        dated_tag=True,
        allow_git=False,
    )
    assert r_nightly_dated.channel.code == "M"
    assert r_nightly_dated.release_tag == r_nightly_dated.semver_version
    assert r_nightly_dated.release_tag.endswith("-alpha.20261222")
    assert r_nightly_dated.release_title == f"CredGuard {r_nightly_dated.semver_version} [M] Melatonin (Nightly)"
    assert r_nightly_dated.is_prerelease and r_nightly_dated.make_latest == "false"

    r_canary_dated = resolve_release(
        tag="",
        rolling="canary",
        date_override="20261222",
        dated_tag=True,
        allow_git=False,
    )
    assert r_canary_dated.channel.code == "C"
    assert r_canary_dated.release_tag == r_canary_dated.semver_version
    assert r_canary_dated.release_tag.endswith("-alpha.0.20261222")
    assert r_canary_dated.release_title == f"CredGuard {r_canary_dated.semver_version} [C] Cortisol (Canary)"
    assert r_canary_dated.is_prerelease and r_canary_dated.make_latest == "false"

    r_nightly_legacy = resolve_release(
        tag="",
        rolling="nightly",
        date_override="20261222",
        dated_tag=False,
        allow_git=False,
    )
    assert r_nightly_legacy.release_tag == "nightly"

    # 5. Verify incompatible channel/tag pair is rejected
    try:
        resolve_release(tag="v1.2.0-beta.1", channel_input="E", allow_git=False)
        raise AssertionError("Expected rejection for publishing beta tag as [E] Stable")
    except ValueError:
        pass

    # 6. Verify pure-English preamble & zero CJK across all generated release titles, preambles, and changelog suffixes
    for code, ch in CHANNELS.items():
        title = format_release_title("v1.0.0", ch)
        assert not CJK_RE.search(title), f"CJK detected in release title for [{code}]: {title}"
        pre = channel_preamble(ch)
        assert not CJK_RE.search(pre), f"CJK detected in preamble for [{code}]: {pre}"
        if code in ("C", "M", "D", "A"):
            rendered = ensure_channel_preamble("- Fix crash", ch)
            assert "Notice" in rendered, f"Missing risk/hotfix preamble for [{code}]"
            assert not CJK_RE.search(rendered), f"CJK detected in rendered preamble for [{code}]"

    # 7. Verify existing callout is not duplicated and changelog suffix normalization is pure English
    existing = "> [!IMPORTANT]\n> **[D] Dopamine (Preview) — Preview Notice**\n\n- Something"
    assert ensure_channel_preamble(existing, CHANNELS["D"]) == existing
    assert resolve_changelog_channel_suffix("v0.4.0-beta.1", "CredGuard v0.4.0-beta.1 [D] Dopamine (Preview)") == "[D] Dopamine (Preview)"
    assert resolve_changelog_channel_suffix("v0.4.0", "CredGuard v0.4.0 [E] Endorphin (Stable)") == "[E] Endorphin (Stable)"
    assert resolve_changelog_channel_suffix("v0.4.1", "CredGuard v0.4.1 [S] Serotonin (LTS)") == "[S] Serotonin (LTS)"

    print("neuro_channel.py self-test: ALL PASSED (A/C/M/D/E/S spec verified)")


def main() -> int:
    parser = argparse.ArgumentParser(description="CredGuard Neuro-Channel Release Spec utility")
    parser.add_argument("--self-test", action="store_true", help="Run built-in Neuro-Channel spec tests")
    sub = parser.add_subparsers(dest="cmd")

    p_res = sub.add_parser("resolve", help="Validate tag/channel, compute versionCode, and optionally sync files")
    p_res.add_argument("--tag", default="", help="Git tag (SemVer or rolling nightly/canary)")
    p_res.add_argument("--channel", default="auto", help="Channel override (auto|A|C|M|D|E|S|slug)")
    p_res.add_argument("--rolling", default="", help="Rolling mode (nightly|canary)")
    p_res.add_argument("--date", default="", help="Override YYYYMMDD date for rolling builds")
    p_res.add_argument(
        "--dated-tag",
        action="store_true",
        help="Use immutable dated SemVer tag (vX.Y.Z-alpha[.0].YYYYMMDD) instead of rolling tag name",
    )
    p_res.add_argument("--branch", default="", help="Current branch name (e.g. lts/v1.0)")
    p_res.add_argument("--dry-run", action="store_true", help="Dry-run precheck mode")
    p_res.add_argument("--sync-files", action="store_true", help="Sync module.prop and Cargo.toml files")
    p_res.add_argument("--github-output", default="", help="Append outputs to GITHUB_OUTPUT file")

    p_notes = sub.add_parser("notes", help="Compose Neuro-Channel compliant release notes")
    p_notes.add_argument("--tag", required=True, help="Release tag name")
    p_notes.add_argument("--semver", required=True, help="SemVer version string (e.g. v0.4.0-beta.2)")
    p_notes.add_argument("--version-code", required=True, type=int, help="Computed integer versionCode")
    p_notes.add_argument("--channel", required=True, help="Resolved channel code (A/C/M/D/E/S)")
    p_notes.add_argument("--repo", default="HoneyWhiteCloud/credguard", help="owner/repo")
    p_notes.add_argument("--dist-dir", default="dist", help="Directory containing built assets")
    p_notes.add_argument("--out", required=True, help="Output markdown path")
    p_notes.add_argument("--no-attestation", action="store_true", help="Omit SLSA attestation verify line")

    args = parser.parse_args()

    if args.self_test:
        run_self_test()
        return 0

    if args.cmd == "resolve":
        repo_root = pathlib.Path(".").resolve()
        resolved = resolve_release(
            tag=args.tag,
            channel_input=args.channel,
            rolling=args.rolling,
            date_override=args.date,
            dated_tag=args.dated_tag,
            branch=args.branch,
            dry_run=args.dry_run,
            repo_root=repo_root,
        )
        if args.sync_files:
            sync_project_versions(resolved, repo_root)

        outputs = {
            "release_tag": resolved.release_tag,
            "semver_version": resolved.semver_version,
            "cargo_version": resolved.cargo_version,
            "version_code": str(resolved.version_code),
            "channel_code": resolved.channel.code,
            "channel_badge": resolved.channel.badge,
            "channel_slug": resolved.channel.slug,
            "release_title": resolved.release_title,
            "is_prerelease": "true" if resolved.is_prerelease else "false",
            "make_latest": resolved.make_latest,
            "dry_run": "true" if resolved.dry_run else "false",
        }
        print(
            f"Resolved Neuro-Channel Release: tag={resolved.release_tag} semver={resolved.semver_version} "
            f"versionCode={resolved.version_code} channel={resolved.channel.badge} "
            f"prerelease={outputs['is_prerelease']} make_latest={resolved.make_latest} "
            f"dry_run={outputs['dry_run']}"
        )
        print(f"Title: {resolved.release_title}")
        if args.github_output:
            with open(args.github_output, "a", encoding="utf-8", newline="\n") as fh:
                for k, v in outputs.items():
                    fh.write(f"{k}={v}\n")
        return 0

    if args.cmd == "notes":
        ch_code = normalize_channel_input(args.channel)
        if ch_code not in CHANNELS:
            raise ValueError(f"Expected explicit channel code for notes, got {args.channel!r}")
        rendered = compose_release_notes(
            release_tag=args.tag,
            semver_version=args.semver,
            version_code=args.version_code,
            channel=CHANNELS[ch_code],
            repo=args.repo,
            dist_dir=pathlib.Path(args.dist_dir),
            repo_root=pathlib.Path(".").resolve(),
            attested=not args.no_attestation,
        )
        out_path = pathlib.Path(args.out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(rendered, encoding="utf-8", newline="\n")
        print(f"Wrote release notes to {out_path}")
        return 0

    parser.print_help()
    return 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except ValueError as err:
        print(f"::error::{err}", file=sys.stderr)
        sys.exit(1)
