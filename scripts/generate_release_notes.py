#!/usr/bin/env python3
"""Single-source-of-truth (SSOT) release notes & update-android.json generator.

Produces both:
1. A clean GitHub Release markdown changelog (user-facing sections + collapsible maintenance/deps + compare link).
2. A structured `update-android.json` manifest with noise-free `highlights` aligned 1:1 with the Android app's
   `UpdateNoteCategory` (`feature`, `performance`, `security`, `ui`, `fix`, `other`).

Supports optional curated overrides at `docs/release-notes/<tag>.json` and optional non-blocking
LLM 4-locale (`zh`/`en`/`ja`/`ko`) summarization when `GEMINI_API_KEY` is configured.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import pathlib
import re
import subprocess
import urllib.error
import urllib.request
from typing import Any

USER_CATEGORIES = ("feature", "performance", "security", "ui", "fix", "other")
VALID_PRIORITIES = ("major", "minor", "patch")
CATEGORY_TITLES = {
    "feature": "### Features / 新功能",
    "performance": "### Performance / 性能与加速",
    "security": "### Security / 安全与校验",
    "ui": "### Design & UI / 界面与交互",
    "fix": "### Bug Fixes / 问题修复",
    "other": "### Other Changes / 其他改进",
}

CONVENTIONAL_RE = re.compile(
    r"^(?P<type>[a-zA-Z]+)(?:\((?P<scope>[^)]+)\))?(?P<bang>!)?:\s*(?P<desc>.+)$"
)
TRAILING_HASH_RE = re.compile(r"\s+\([0-9a-fA-F]{7,10}\)$")
TRAILING_PR_RE = re.compile(r"\s+\(#\d+\)$")
LEADING_HASH_RE = re.compile(r"^[0-9a-fA-F]{7,10}\s+")
MD_LINK_RE = re.compile(r"\[([^\]]+)]\([^)]+\)")
INLINE_CODE_RE = re.compile(r"`([^`]+)`")
BREAKING_MARKER_RE = re.compile(r"\bBREAKING[ -]CHANGE\b|\[highlight]", re.IGNORECASE)

MAINTENANCE_TYPES = frozenset({"ci", "test", "tests", "chore", "build", "refactor", "docs"})
DEP_SCOPE_KEYWORDS = frozenset({"deps", "deps-dev", "dep", "dependencies"})


def is_prerelease_tag(tag: str) -> bool:
    return "-" in tag.strip()


def find_previous_tag(commit_sha: str, channel: str) -> str:
    """Finds the previous release tag while respecting channel semantics.

    For `stable` releases, prerelease tags (`-rc`, `-beta`, `-alpha`) are excluded so the
    changelog covers everything since the last stable release rather than just the last RC.
    """
    cmd = ["git", "describe", "--tags", "--abbrev=0", f"{commit_sha}^", "--match", "v[0-9]*.[0-9]*.[0-9]*"]
    if channel.lower() == "stable":
        cmd.extend(["--exclude", "*-*"])
    result = subprocess.run(cmd, capture_output=True, text=True, check=False)
    return result.stdout.strip() if result.returncode == 0 else ""


def read_git_commits(prev_tag: str, commit_sha: str) -> list[dict[str, str]]:
    rev_range = f"{prev_tag}..{commit_sha}" if prev_tag else commit_sha
    cmd = ["git", "log", rev_range, "--no-merges", "--pretty=format:%h%x1f%s%x1e"]
    result = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if result.returncode != 0:
        return []
    commits: list[dict[str, str]] = []
    for raw_record in result.stdout.split("\x1e"):
        record = raw_record.strip()
        if not record:
            continue
        parts = record.split("\x1f", 1)
        if len(parts) == 2:
            commits.append({"hash": parts[0].strip(), "subject": parts[1].strip()})
        else:
            commits.append({"hash": "", "subject": parts[0].strip()})
    return commits


def classify_commit(subject: str) -> tuple[str, str, str, bool]:
    """Returns `(category, priority, clean_description, is_user_facing)` for a commit subject."""
    stripped = LEADING_HASH_RE.sub("", subject.strip())
    stripped = TRAILING_HASH_RE.sub("", stripped).strip()
    match = CONVENTIONAL_RE.match(stripped)

    commit_type = ""
    scope = ""
    is_breaking = bool(BREAKING_MARKER_RE.search(stripped))
    desc = stripped
    if match:
        commit_type = match.group("type").lower()
        scope = (match.group("scope") or "").lower()
        is_breaking = is_breaking or bool(match.group("bang"))
        desc = match.group("desc").strip()

    if _is_dependency_commit(commit_type, scope, stripped):
        return ("deps", "patch", _clean_release_text(stripped), False)

    if commit_type in MAINTENANCE_TYPES and not is_breaking:
        return ("maintenance", "patch", _clean_user_text(desc), False)

    category = _map_user_category(commit_type, scope, desc)
    priority = _resolve_priority(category, is_breaking)
    return (category, priority, _clean_user_text(desc), True)


def _is_dependency_commit(commit_type: str, scope: str, raw: str) -> bool:
    if raw.lower().startswith("bump "):
        return True
    if commit_type in {"chore", "build"} and any(token in scope for token in DEP_SCOPE_KEYWORDS):
        return True
    return False


def _map_user_category(commit_type: str, scope: str, desc: str) -> str:
    combined = f"{scope} {desc}".lower()
    if commit_type in {"sec", "security"} or _has_any(
        combined, ("security", "signature", "sha256", "sha-256", "checksum", "ssrf", "安全", "校验", "签名")
    ):
        return "security"
    if commit_type == "perf" or _has_any(
        combined, ("perf", "speed", "faster", "eta", "mirror", "resume", "性能", "加速", "速度", "续传")
    ):
        return "performance"
    if commit_type in {"ui", "ux", "style"} or _has_any(
        combined, ("ui", "ux", "theme", "carousel", "animation", "layout", "dialog", "界面", "动画", "主题", "交互")
    ):
        return "ui"
    if commit_type == "fix" or _has_any(combined, ("fix", "bug", "crash", "修复", "崩溃")):
        return "fix"
    if commit_type in {"feat", "feature"}:
        return "feature"
    return "other"


def _has_any(text: str, keywords: tuple[str, ...]) -> bool:
    for keyword in keywords:
        if keyword.isascii() and keyword.isalpha():
            if re.search(rf"\b{re.escape(keyword)}\b", text):
                return True
        elif keyword in text:
            return True
    return False


def _resolve_priority(category: str, is_breaking: bool) -> str:
    if is_breaking or category in {"feature", "security"}:
        return "major"
    if category in {"performance", "ui"}:
        return "minor"
    return "patch"


def _clean_release_text(text: str) -> str:
    return TRAILING_HASH_RE.sub("", text).strip()


def _clean_user_text(text: str) -> str:
    cleaned = TRAILING_HASH_RE.sub("", text)
    cleaned = TRAILING_PR_RE.sub("", cleaned)
    cleaned = MD_LINK_RE.sub(r"\1", cleaned)
    cleaned = INLINE_CODE_RE.sub(r"\1", cleaned)
    cleaned = re.sub(r"\[highlight]", "", cleaned, flags=re.IGNORECASE)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    return cleaned


def detect_lang_key(text: str) -> str:
    if any("\u3040" <= ch <= "\u30ff" for ch in text):
        return "ja"
    if any("\uac00" <= ch <= "\ud7af" for ch in text):
        return "ko"
    if any("\u4e00" <= ch <= "\u9fff" for ch in text):
        return "zh"
    return "en"


def load_curated_override(override_path: pathlib.Path | None) -> list[dict[str, Any]] | None:
    if not override_path or not override_path.is_file():
        return None
    try:
        data = json.loads(override_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return None
    raw_highlights = data.get("highlights") if isinstance(data, dict) else None
    return validate_highlights(raw_highlights)


VALID_VISUAL_TYPES = ("image", "animated_webp", "video", "compose_demo", "none")
MAX_VISUAL_BYTES_HARD_CAP = 2 * 1024 * 1024


def validate_visual(raw: Any) -> dict[str, Any] | None:
    if not isinstance(raw, dict):
        return None
    visual_type = str(raw.get("type", "none")).strip().lower()
    if visual_type not in VALID_VISUAL_TYPES:
        return None

    def _https_url(key: str) -> str | None:
        val = raw.get(key)
        if not isinstance(val, str):
            return None
        trimmed = val.strip()
        return trimmed if trimmed.lower().startswith("https://") else None

    url = _https_url("url")
    dark_url = _https_url("darkUrl")
    poster_url = _https_url("posterUrl")
    demo_key = raw.get("demoKey")
    demo_key_clean = demo_key.strip() if isinstance(demo_key, str) and demo_key.strip() else None

    alt_raw = raw.get("alt")
    alt: dict[str, str] = {}
    if isinstance(alt_raw, dict):
        alt = {
            str(k).lower(): str(v).strip()
            for k, v in alt_raw.items()
            if str(k).strip() and str(v).strip()
        }

    sha256_raw = raw.get("sha256")
    sha256 = (
        sha256_raw.strip().lower()
        if isinstance(sha256_raw, str) and re.fullmatch(r"[0-9a-fA-F]{64}", sha256_raw.strip())
        else None
    )

    aspect = raw.get("aspectRatio", 1.6)
    try:
        aspect_f = float(aspect)
        if not (0.8 <= aspect_f <= 3.0):
            aspect_f = 1.6
    except (TypeError, ValueError):
        aspect_f = 1.6

    max_bytes_raw = raw.get("maxBytes", 1_572_864)
    try:
        max_bytes = max(1, min(int(max_bytes_raw), MAX_VISUAL_BYTES_HARD_CAP))
    except (TypeError, ValueError):
        max_bytes = 1_572_864

    visual: dict[str, Any] = {"type": visual_type, "aspectRatio": aspect_f, "maxBytes": max_bytes}
    if url:
        visual["url"] = url
    if dark_url:
        visual["darkUrl"] = dark_url
    if poster_url:
        visual["posterUrl"] = poster_url
    if demo_key_clean:
        visual["demoKey"] = demo_key_clean
    if alt:
        visual["alt"] = alt
    if sha256:
        visual["sha256"] = sha256
    return visual


def validate_highlights(raw: Any) -> list[dict[str, Any]] | None:
    if not isinstance(raw, list):
        return None
    validated: list[dict[str, Any]] = []
    for entry in raw:
        if not isinstance(entry, dict):
            continue
        category = str(entry.get("category", "other")).strip().lower()
        if category not in USER_CATEGORIES:
            category = "other"
        priority = str(entry.get("priority", "minor")).strip().lower()
        if priority not in VALID_PRIORITIES:
            priority = "minor"
        i18n_raw = entry.get("i18n")
        if not isinstance(i18n_raw, dict):
            continue
        i18n = {
            str(k).lower(): str(v).strip()
            for k, v in i18n_raw.items()
            if str(k).strip() and str(v).strip()
        }
        if not i18n:
            continue
        item: dict[str, Any] = {"category": category, "priority": priority, "i18n": i18n}
        visual = validate_visual(entry.get("visual"))
        if visual is not None:
            item["visual"] = visual
        validated.append(item)
    return validated if validated else None


def build_rule_highlights(user_items: list[dict[str, str]], limit: int = 8) -> list[dict[str, Any]]:
    priority_rank = {"major": 3, "minor": 2, "patch": 1}
    sorted_items = sorted(user_items, key=lambda x: priority_rank.get(x["priority"], 1), reverse=True)
    seen: set[str] = set()
    highlights: list[dict[str, Any]] = []
    for item in sorted_items:
        text = item["description"].strip()
        key = text.lower()
        if not text or key in seen:
            continue
        seen.add(key)
        lang_key = detect_lang_key(text)
        highlights.append({
            "category": item["category"],
            "priority": item["priority"],
            "i18n": {lang_key: text},
        })
        if len(highlights) >= limit:
            break
    return highlights


def maybe_summarize_highlights_with_gemini(
    user_items: list[dict[str, str]],
    api_key: str,
    model: str = "gemini-2.5-flash",
    timeout_seconds: int = 20,
) -> list[dict[str, Any]] | None:
    if not api_key or not user_items:
        return None
    prompt_lines = [f"- [{it['category']}/{it['priority']}] {it['description']}" for it in user_items[:25]]
    prompt = (
        "Summarize these Android app release changes into 3 to 6 concise, user-friendly highlights. "
        "Return ONLY valid JSON with shape: "
        '{"highlights":[{"category":"feature|performance|security|ui|fix|other",'
        '"priority":"major|minor|patch","i18n":{"zh":"...","en":"...","ja":"...","ko":"..."}}]}. '
        "No markdown fences, no commit hashes, no PR numbers.\n\nChanges:\n"
        + "\n".join(prompt_lines)
    )
    payload = json.dumps({
        "contents": [{"parts": [{"text": prompt}]}],
        "generationConfig": {"responseMimeType": "application/json", "temperature": 0.2},
    }).encode("utf-8")
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"
    req = urllib.request.Request(url, data=payload, headers={"Content-Type": "application/json"}, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout_seconds) as resp:
            body = json.loads(resp.read().decode("utf-8"))
        text = body["candidates"][0]["content"]["parts"][0]["text"]
        parsed = json.loads(text)
        return validate_highlights(parsed.get("highlights"))
    except (urllib.error.URLError, TimeoutError, KeyError, IndexError, json.JSONDecodeError, ValueError):
        return None


def generate_release_bundle(
    commits: list[dict[str, str]],
    repo: str,
    tag: str,
    prev_tag: str,
    override_path: pathlib.Path | None = None,
    gemini_api_key: str = "",
) -> dict[str, Any]:
    grouped_user: dict[str, list[dict[str, str]]] = {cat: [] for cat in USER_CATEGORIES}
    deps_items: list[dict[str, str]] = []
    maintenance_items: list[dict[str, str]] = []
    all_user_items: list[dict[str, str]] = []

    for commit in commits:
        raw_subject = commit.get("subject", "").strip()
        commit_hash = commit.get("hash", "").strip()
        if not raw_subject:
            continue
        category, priority, clean_desc, is_user_facing = classify_commit(raw_subject)
        entry = {
            "category": category,
            "priority": priority,
            "description": clean_desc,
            "raw": _clean_release_text(raw_subject),
            "hash": commit_hash,
        }
        if is_user_facing:
            grouped_user[category].append(entry)
            all_user_items.append(entry)
        elif category == "deps":
            deps_items.append(entry)
        else:
            maintenance_items.append(entry)

    highlights = (
        load_curated_override(override_path)
        or (maybe_summarize_highlights_with_gemini(all_user_items, gemini_api_key) if gemini_api_key else None)
        or build_rule_highlights(all_user_items)
    )
    compare_url = f"https://github.com/{repo}/compare/{prev_tag}...{tag}" if repo and prev_tag and prev_tag != tag else ""
    markdown = render_changelog_markdown(grouped_user, deps_items, maintenance_items, highlights, compare_url)
    return {
        "previousTag": prev_tag,
        "compareUrl": compare_url,
        "highlights": highlights,
        "notes": markdown,
        "groupedUser": grouped_user,
        "deps": deps_items,
        "maintenance": maintenance_items,
    }


def render_changelog_markdown(
    grouped_user: dict[str, list[dict[str, str]]],
    deps_items: list[dict[str, str]],
    maintenance_items: list[dict[str, str]],
    highlights: list[dict[str, Any]],
    compare_url: str,
) -> str:
    sections: list[str] = []

    if highlights:
        highlight_lines = []
        visual_blocks = []
        for h in highlights[:5]:
            i18n = h["i18n"]
            zh = i18n.get("zh")
            en = i18n.get("en")
            if zh and en:
                highlight_lines.append(f"- {zh} / {en}")
            else:
                highlight_lines.append(f"- {zh or en or next(iter(i18n.values()))}")
            visual_md = _render_visual_markdown(h.get("visual"), zh or en or "")
            if visual_md:
                visual_blocks.append(visual_md)
        if highlight_lines:
            section = "### Highlights / 本次亮点\n\n" + "\n".join(highlight_lines)
            if visual_blocks:
                section += "\n\n" + "\n\n".join(visual_blocks[:2])
            sections.append(section)

    for category in USER_CATEGORIES:
        entries = grouped_user.get(category) or []
        if not entries:
            continue
        lines = []
        for entry in entries:
            suffix = f" ({entry['hash']})" if entry.get("hash") else ""
            lines.append(f"- {entry['raw']}{suffix}")
        sections.append(f"{CATEGORY_TITLES[category]}\n\n" + "\n".join(lines))

    internal_parts: list[str] = []
    if deps_items:
        dep_lines = [f"- {e['raw']}" + (f" ({e['hash']})" if e.get("hash") else "") for e in deps_items]
        internal_parts.append("**Dependencies / 依赖更新**\n\n" + "\n".join(dep_lines))
    if maintenance_items:
        maint_lines = [f"- {e['raw']}" + (f" ({e['hash']})" if e.get("hash") else "") for e in maintenance_items]
        internal_parts.append("**Internal Maintenance / 内部维护与 CI**\n\n" + "\n".join(maint_lines))
    if internal_parts:
        sections.append(
            "<details>\n<summary>Maintenance & Dependencies / 内部维护与依赖</summary>\n\n"
            + "\n\n".join(internal_parts)
            + "\n\n</details>"
        )

    if compare_url:
        sections.append(f"**Full Changelog / 完整变更**: {compare_url}")

    if not sections:
        return "- Maintenance release / 维护版本"
    return "\n\n".join(sections)


def _render_visual_markdown(visual: dict[str, Any] | None, fallback_alt: str) -> str:
    if not visual:
        return ""
    vtype = visual.get("type")
    alt_map = visual.get("alt") or {}
    alt_text = alt_map.get("en") or alt_map.get("zh") or fallback_alt or "Preview"
    url = visual.get("url")
    poster_url = visual.get("posterUrl")
    if vtype in {"image", "animated_webp"} and url:
        return f"![{alt_text}]({url})"
    if vtype == "video" and poster_url and url:
        return f"[![{alt_text}]({poster_url})]({url})"
    # compose_demo / none intentionally render nothing in GitHub Markdown (no dead images).
    return ""


def collect_apk_assets(apk_dir: pathlib.Path, repo: str, tag: str) -> dict[str, dict[str, Any]]:
    assets: dict[str, dict[str, Any]] = {}
    if not apk_dir.is_dir():
        return assets
    for apk in sorted(apk_dir.glob("Anshin-*.apk")):
        name = apk.name
        if "arm64-v8a" in name:
            abi = "arm64-v8a"
        elif "armeabi-v7a" in name:
            abi = "armeabi-v7a"
        elif "universal" in name:
            abi = "universal"
        else:
            continue
        sha256 = hashlib.sha256(apk.read_bytes()).hexdigest()
        assets[abi] = {
            "fileName": name,
            "size": apk.stat().st_size,
            "sha256": sha256,
            "downloadUrl": f"https://github.com/{repo}/releases/download/{tag}/{name}",
        }
    return assets


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate Anshin release changelog and update-android.json.")
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--version-code", type=int, default=0)
    parser.add_argument("--channel", default="stable")
    parser.add_argument("--tag", required=True)
    parser.add_argument("--repo", default="Tinnci/anshin")
    parser.add_argument("--commit-sha", default="HEAD")
    parser.add_argument("--prev-tag", default=None)
    parser.add_argument("--apk-dir", default="app/build/outputs/apk/release")
    parser.add_argument("--override-dir", default="docs/release-notes")
    parser.add_argument("--output-markdown", default="")
    parser.add_argument("--output-manifest", default="")
    parser.add_argument("--github-output", default="")
    args = parser.parse_args()

    prev_tag = args.prev_tag if args.prev_tag is not None else find_previous_tag(args.commit_sha, args.channel)
    commits = read_git_commits(prev_tag, args.commit_sha)
    override_path = pathlib.Path(args.override_dir) / f"{args.tag}.json"
    gemini_key = "" if os.environ.get("SKIP_LLM_NOTES") == "1" else os.environ.get("GEMINI_API_KEY", "").strip()

    bundle = generate_release_bundle(
        commits=commits,
        repo=args.repo,
        tag=args.tag,
        prev_tag=prev_tag,
        override_path=override_path,
        gemini_api_key=gemini_key,
    )

    if args.output_markdown:
        out_md = pathlib.Path(args.output_markdown)
        out_md.parent.mkdir(parents=True, exist_ok=True)
        out_md.write_text(bundle["notes"] + "\n", encoding="utf-8")

    if args.output_manifest:
        assets = collect_apk_assets(pathlib.Path(args.apk_dir), args.repo, args.tag)
        manifest = {
            "version": args.version_name,
            "versionCode": args.version_code,
            "channel": args.channel,
            "tag": args.tag,
            "previousTag": prev_tag,
            "compareUrl": bundle["compareUrl"],
            "commit": args.commit_sha,
            "releaseUrl": f"https://github.com/{args.repo}/releases/tag/{args.tag}",
            "notes": bundle["notes"],
            "highlights": bundle["highlights"],
            "assets": assets,
        }
        out_json = pathlib.Path(args.output_manifest)
        out_json.parent.mkdir(parents=True, exist_ok=True)
        out_json.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    if args.github_output:
        gh_out = pathlib.Path(args.github_output)
        with gh_out.open("a", encoding="utf-8") as fh:
            fh.write("changelog<<EOF\n")
            fh.write(bundle["notes"] + "\n")
            fh.write("EOF\n")
            fh.write(f"previous_tag={prev_tag}\n")

    if not args.output_markdown and not args.output_manifest and not args.github_output:
        print(bundle["notes"])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
