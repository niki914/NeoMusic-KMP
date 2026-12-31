#!/usr/bin/env python3
"""Sync and SHA-256 verify vendored Cirro UI infrastructure in androidApp/.

Usage:
  # Sync P2a only (shapes + kinetic + upstream licenses) and write manifest
  python3 scripts/verify-cirro-vendor.py --sync --group p2a

  # Sync full P2 (p2a + p2b) and write manifest
  python3 scripts/verify-cirro-vendor.py --sync --group all

  # Verify manifest checksums, upstream commit byte-identity (if Cirro repo present),
  # completeness, zero stray files, zero .so / com.nevoit.cirro / sfcompose / R.* references
  python3 scripts/verify-cirro-vendor.py
  python3 scripts/verify-cirro-vendor.py --group p2a
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_CIRRO_REPO = Path("/Users/niki/.repo_next/android/Cirro")
PINNED_COMMIT = "094f8660dbaea17f3039679d564c9be123cbaa16"
MANIFEST_PATH = ROOT / "androidApp" / "cirro-vendor-manifest.json"

DEFERRED_MATERIAL_FILES = {
    "app/src/main/java/com/nevoit/material/core/component/PopupMenu.kt",
    "app/src/main/java/com/nevoit/material/core/component/PopupLayer.kt",
    "app/src/main/java/com/nevoit/material/core/component/PopupMenuShadow.kt",
    "app/src/main/java/com/nevoit/material/core/component/BottomPopupMenu.kt",
    "app/src/main/java/com/nevoit/material/core/component/BottomPopupMenuNavigation.kt",
    "app/src/main/java/com/nevoit/material/core/component/ModalBottomDialog.kt",
    "app/src/main/java/com/nevoit/material/core/component/ModalBottomDialogHost.kt",
    "app/src/main/java/com/nevoit/material/core/component/NavigationBar.kt",
    "app/src/main/java/com/nevoit/material/core/component/SegmentedControl.kt",
    "app/src/main/java/com/nevoit/material/core/component/MaterialShapeButton.kt",
    "app/src/main/java/com/nevoit/material/navigation/CrossfadeNavContainer.kt",
    "app/src/main/java/com/nevoit/material/navigation/NavigationCaller.kt",
    "app/src/main/java/com/nevoit/material/navigation/NavigationCallerInput.kt",
    "app/src/main/java/com/nevoit/material/navigation/NavigationHost.kt",
    "app/src/main/java/com/nevoit/material/navigation/Navigator.kt",
    "app/src/main/java/com/nevoit/material/navigation/PageViewModelStores.kt",
}

VENDORED_DIRS = {
    "p2a": [
        ROOT / "androidApp" / "src" / "main" / "java" / "com" / "kyant" / "shapes",
        ROOT / "androidApp" / "src" / "main" / "java" / "com" / "nevoit" / "kinetic",
    ],
    "p2b": [
        ROOT / "androidApp" / "src" / "main" / "java" / "com" / "nevoit" / "material",
    ],
}

FORBIDDEN_PATTERNS = [
    (re.compile(r"\bcom\.nevoit\.cirro\b"), "com.nevoit.cirro reference"),
    (re.compile(r"\bsfcompose\b", re.IGNORECASE), "sfcompose reference"),
    (re.compile(r"(?<![\w.])loadLibrary\s*\(|\.so\b", re.IGNORECASE), "native .so / loadLibrary reference"),
    (
        re.compile(
            r"(?:^|[^\w.])R\.(?:drawable|string|color|raw|font|dimen|plurals|attr|style|id|layout|xml|anim|animator|mipmap|bool|integer|array|menu|navigation|transition|interpolator)\b"
        ),
        "Android R.* resource reference",
    ),
]


def git_bytes(cirro_repo: Path, args: list[str]) -> bytes:
    return subprocess.check_output(["git", "-C", str(cirro_repo)] + args)


def git_text(cirro_repo: Path, args: list[str]) -> str:
    return git_bytes(cirro_repo, args).decode("utf-8")


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def discover_entries(cirro_repo: Path, group: str) -> list[dict[str, str]]:
    entries: list[dict[str, str]] = []

    if group in ("p2a", "all"):
        shapes_src = sorted(
            p
            for p in git_text(
                cirro_repo, ["ls-tree", "-r", "--name-only", PINNED_COMMIT, "shapes/src/main/kotlin/com/kyant/shapes"]
            ).splitlines()
            if p.endswith(".kt")
        )
        for src in shapes_src:
            rel = src.removeprefix("shapes/src/main/kotlin/")
            entries.append(
                {
                    "group": "p2a",
                    "upstream_path": src,
                    "local_path": f"androidApp/src/main/java/{rel}",
                }
            )
        entries.append(
            {
                "group": "p2a",
                "upstream_path": "shapes/LICENSE",
                "local_path": "androidApp/licenses/shapes-LICENSE",
            }
        )
        entries.append(
            {
                "group": "p2a",
                "upstream_path": "LICENSE",
                "local_path": "androidApp/licenses/cirro-LICENSE",
            }
        )

        kinetic_src = sorted(
            p
            for p in git_text(
                cirro_repo, ["ls-tree", "-r", "--name-only", PINNED_COMMIT, "app/src/main/java/com/nevoit/kinetic"]
            ).splitlines()
            if p.endswith(".kt")
        )
        for src in kinetic_src:
            rel = src.removeprefix("app/src/main/java/")
            entries.append(
                {
                    "group": "p2a",
                    "upstream_path": src,
                    "local_path": f"androidApp/src/main/java/{rel}",
                }
            )

    if group in ("p2b", "all"):
        material_src = sorted(
            p
            for p in git_text(
                cirro_repo, ["ls-tree", "-r", "--name-only", PINNED_COMMIT, "app/src/main/java/com/nevoit/material"]
            ).splitlines()
            if p.endswith(".kt") and p not in DEFERRED_MATERIAL_FILES
        )
        for src in material_src:
            rel = src.removeprefix("app/src/main/java/")
            entries.append(
                {
                    "group": "p2b",
                    "upstream_path": src,
                    "local_path": f"androidApp/src/main/java/{rel}",
                }
            )

    return entries


def sync(cirro_repo: Path, group: str) -> int:
    if group == "p2b":
        print("ERROR: --sync --group p2b is not allowed standalone; use --sync --group all to preserve p2a entries.", file=sys.stderr)
        return 1
    if not cirro_repo.exists():
        print(f"ERROR: Cirro repo not found at {cirro_repo}", file=sys.stderr)
        return 1

    entries = discover_entries(cirro_repo, group)
    manifest_files = []
    for entry in entries:
        raw = git_bytes(cirro_repo, ["show", f"{PINNED_COMMIT}:{entry['upstream_path']}"])
        dest = ROOT / entry["local_path"]
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(raw)
        manifest_files.append(
            {
                "group": entry["group"],
                "upstream_path": entry["upstream_path"],
                "local_path": entry["local_path"],
                "sha256": sha256_bytes(raw),
                "bytes": len(raw),
            }
        )

    manifest = {
        "upstream_repo": "niki914/Cirro",
        "pinned_commit": PINNED_COMMIT,
        "groups": ["p2a"] if group == "p2a" else ["p2a", "p2b"],
        "file_count": len(manifest_files),
        "files": manifest_files,
    }
    MANIFEST_PATH.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Synced {len(manifest_files)} files (group={group}) from {PINNED_COMMIT} -> {MANIFEST_PATH.relative_to(ROOT)}")
    return 0


def verify(cirro_repo: Path, group: str) -> int:
    errors: list[str] = []

    if not MANIFEST_PATH.exists():
        print(f"ERROR: Manifest missing: {MANIFEST_PATH}", file=sys.stderr)
        return 1

    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    if manifest.get("pinned_commit") != PINNED_COMMIT:
        errors.append(
            f"Manifest pinned_commit mismatch: {manifest.get('pinned_commit')} != {PINNED_COMMIT}"
        )

    all_manifest_files = manifest.get("files", [])
    if manifest.get("file_count") != len(all_manifest_files):
        errors.append(
            f"Manifest file_count mismatch: header={manifest.get('file_count')} actual={len(all_manifest_files)}"
        )

    for required in (
        "androidApp/THIRD_PARTY_NOTICES.md",
        "androidApp/licenses/shapes-LICENSE",
        "androidApp/licenses/cirro-LICENSE",
    ):
        if not (ROOT / required).exists():
            errors.append(f"Missing required notice/license file: {required}")

    check_upstream = cirro_repo.exists() and (cirro_repo / ".git").exists()
    selected_groups = {"p2a"} if group == "p2a" else ({"p2b"} if group == "p2b" else {"p2a", "p2b"})

    files = [f for f in all_manifest_files if f.get("group") in selected_groups]
    if not files:
        errors.append(f"No manifest entries found for group={group}")

    if check_upstream:
        expected_upstream = {
            (e["upstream_path"], e["local_path"]) for e in discover_entries(cirro_repo, group)
        }
        actual_manifest_pairs = {(e["upstream_path"], e["local_path"]) for e in files}
        missing_in_manifest = sorted(expected_upstream - actual_manifest_pairs)
        extra_in_manifest = sorted(actual_manifest_pairs - expected_upstream)
        for up, loc in missing_in_manifest:
            errors.append(f"Manifest missing expected upstream file: {up} -> {loc}")
        for up, loc in extra_in_manifest:
            errors.append(f"Manifest contains unexpected file: {up} -> {loc}")

    expected_local_paths = set()
    for entry in files:
        local_rel = entry["local_path"]
        expected_local_paths.add(local_rel)
        local_file = ROOT / local_rel
        if not local_file.exists():
            errors.append(f"Missing vendored file: {local_rel}")
            continue
        raw = local_file.read_bytes()
        if len(raw) != entry.get("bytes"):
            errors.append(
                f"Byte size mismatch for {local_rel}: actual={len(raw)} manifest={entry.get('bytes')}"
            )
        actual_sha = sha256_bytes(raw)
        if actual_sha != entry["sha256"]:
            errors.append(
                f"SHA-256 mismatch for {local_rel}: actual={actual_sha} manifest={entry['sha256']}"
            )
        if check_upstream:
            upstream_raw = git_bytes(cirro_repo, ["show", f"{PINNED_COMMIT}:{entry['upstream_path']}"])
            upstream_sha = sha256_bytes(upstream_raw)
            if actual_sha != upstream_sha:
                errors.append(
                    f"Upstream byte mismatch for {local_rel} vs {PINNED_COMMIT}:{entry['upstream_path']}"
                )
        if local_rel.endswith(".kt"):
            text = raw.decode("utf-8")
            for pattern, label in FORBIDDEN_PATTERNS:
                if pattern.search(text):
                    errors.append(f"Forbidden {label} found in {local_rel}")

    # Check for any stray/unlisted files (not just .kt) in vendored directories
    for g in sorted(selected_groups):
        for vdir in VENDORED_DIRS.get(g, []):
            if not vdir.exists():
                continue
            for actual_file in sorted(p for p in vdir.rglob("*") if p.is_file()):
                rel = actual_file.relative_to(ROOT).as_posix()
                if rel not in expected_local_paths:
                    errors.append(f"Unlisted stray file in vendored dir: {rel}")

    if errors:
        print(f"FAILED ({len(errors)} error(s)):", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    upstream_note = " + upstream git commit & completeness verified" if check_upstream else " (manifest-only, Cirro repo absent)"
    print(f"OK: {len(files)} vendored files passed SHA-256 & guardrail checks (group={group}{upstream_note}).")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sync", action="store_true", help="Copy byte-identical files from Cirro and regenerate manifest")
    parser.add_argument("--group", choices=("p2a", "p2b", "all"), default="all", help="Target vendoring group")
    parser.add_argument("--cirro-repo", type=Path, default=DEFAULT_CIRRO_REPO, help="Path to local Cirro git repo")
    args = parser.parse_args()

    if args.sync:
        rc = sync(args.cirro_repo, args.group)
        if rc != 0:
            return rc
        return verify(args.cirro_repo, args.group)
    return verify(args.cirro_repo, args.group)


if __name__ == "__main__":
    sys.exit(main())
