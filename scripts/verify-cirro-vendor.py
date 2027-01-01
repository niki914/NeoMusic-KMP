#!/usr/bin/env python3
"""Sync and SHA-256 verify vendored Cirro UI infrastructure in androidApp/.

Usage:
  # Sync P2a only (shapes + kinetic + upstream licenses) and write manifest
  python3 scripts/verify-cirro-vendor.py --sync --group p2a

  # Sync full vendored set (p2a + p2b + p4) and write manifest
  python3 scripts/verify-cirro-vendor.py --sync --group all

  # Verify manifest checksums, upstream commit provenance (if Cirro repo present),
  # completeness, zero stray files, zero .so / com.nevoit.cirro / sfcompose / R.* references
  python3 scripts/verify-cirro-vendor.py
  python3 scripts/verify-cirro-vendor.py --group p4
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

P4_MATERIAL_FILES = {
    "app/src/main/java/com/nevoit/material/core/component/PopupMenu.kt",
    "app/src/main/java/com/nevoit/material/core/component/PopupLayer.kt",
    "app/src/main/java/com/nevoit/material/core/component/PopupMenuShadow.kt",
    "app/src/main/java/com/nevoit/material/core/component/BottomPopupMenu.kt",
    "app/src/main/java/com/nevoit/material/core/component/BottomPopupMenuNavigation.kt",
    "app/src/main/java/com/nevoit/material/core/component/ModalBottomDialog.kt",
    "app/src/main/java/com/nevoit/material/core/component/ModalBottomDialogHost.kt",
}

P5_MATERIAL_FILES = {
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

POPUP_MENU_UPSTREAM = "app/src/main/java/com/nevoit/material/core/component/PopupMenu.kt"

POPUP_MENU_CHECKMARK_VECTOR = """
private val PopupMenuCheckmarkIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "PopupMenuCheckmark",
        defaultWidth = 32.dp,
        defaultHeight = 32.dp,
        viewportWidth = 32f,
        viewportHeight = 32f,
    ).apply {
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(
                "M13.539,26.347C13.078,26.347 12.672,26.12 12.32,25.667L6.238,17.921C6.121,17.78 6.035,17.64 5.98,17.499C5.926,17.351 5.898,17.206 5.898,17.066C5.898,16.745 6.004,16.483 6.215,16.28C6.426,16.069 6.695,15.964 7.023,15.964C7.414,15.964 7.75,16.155 8.031,16.538L13.492,23.687L24.016,6.917C24.156,6.698 24.301,6.546 24.449,6.46C24.598,6.366 24.789,6.319 25.023,6.319C25.344,6.319 25.602,6.417 25.797,6.612C25.992,6.808 26.09,7.065 26.09,7.386C26.09,7.526 26.066,7.667 26.02,7.808C25.973,7.94 25.898,8.089 25.797,8.253L14.723,25.691C14.434,26.128 14.039,26.347 13.539,26.347Z"
            ).toNodes(),
            fill = androidx.compose.ui.graphics.SolidColor(Color.White),
        )
    }.build()
}
"""

VENDORED_DIRS = {
    "p2a": [
        ROOT / "androidApp" / "src" / "main" / "java" / "com" / "kyant" / "shapes",
        ROOT / "androidApp" / "src" / "main" / "java" / "com" / "nevoit" / "kinetic",
    ],
    "p2b": [
        ROOT / "androidApp" / "src" / "main" / "java" / "com" / "nevoit" / "material",
    ],
    "p4": [
        ROOT / "androidApp" / "src" / "main" / "java" / "sh" / "calvin" / "reorderable",
        ROOT / "androidApp" / "src" / "main" / "java" / "com" / "nevoit" / "material",
    ],
    "p5": [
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


def transform_upstream(upstream_path: str, raw: bytes) -> bytes:
    if upstream_path != POPUP_MENU_UPSTREAM:
        return raw
    text = raw.decode("utf-8")
    assert "import com.nevoit.cirro.R\n" in text, "Expected com.nevoit.cirro.R import in PopupMenu.kt"
    assert "painter = painterResource(R.drawable.checkmark)," in text, "Expected R.drawable.checkmark usage in PopupMenu.kt"
    text = text.replace("import com.nevoit.cirro.R\n", "")
    text = text.replace("import androidx.compose.ui.res.painterResource\n", "")
    text = text.replace(
        "painter = painterResource(R.drawable.checkmark),",
        "painter = rememberVectorPainter(PopupMenuCheckmarkIcon),",
    )
    text = text.rstrip("\n") + "\n" + POPUP_MENU_CHECKMARK_VECTOR.lstrip("\n")
    return text.encode("utf-8")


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
            if p.endswith(".kt") and p not in P5_MATERIAL_FILES and p not in P4_MATERIAL_FILES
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

    if group in ("p4", "all"):
        reorderable_src = sorted(
            p
            for p in git_text(
                cirro_repo, ["ls-tree", "-r", "--name-only", PINNED_COMMIT, "reorderable/src/main/kotlin/sh/calvin/reorderable"]
            ).splitlines()
            if p.endswith(".kt")
        )
        for src in reorderable_src:
            rel = src.removeprefix("reorderable/src/main/kotlin/")
            entries.append(
                {
                    "group": "p4",
                    "upstream_path": src,
                    "local_path": f"androidApp/src/main/java/{rel}",
                }
            )
        entries.append(
            {
                "group": "p4",
                "upstream_path": "reorderable/LICENSE",
                "local_path": "androidApp/licenses/reorderable-LICENSE",
            }
        )
        entries.append(
            {
                "group": "p4",
                "upstream_path": "reorderable/LICENSE.upstream",
                "local_path": "androidApp/licenses/reorderable-LICENSE.upstream",
            }
        )
        for src in sorted(P4_MATERIAL_FILES):
            rel = src.removeprefix("app/src/main/java/")
            entry = {
                "group": "p4",
                "upstream_path": src,
                "local_path": f"androidApp/src/main/java/{rel}",
            }
            if src == POPUP_MENU_UPSTREAM:
                entry["adapted"] = "decouple-checkmark-vector"
            entries.append(entry)

    if group in ("p5", "all"):
        for src in sorted(P5_MATERIAL_FILES):
            rel = src.removeprefix("app/src/main/java/")
            entries.append(
                {
                    "group": "p5",
                    "upstream_path": src,
                    "local_path": f"androidApp/src/main/java/{rel}",
                }
            )

    return entries


def sync(cirro_repo: Path, group: str) -> int:
    if group in ("p2b", "p4", "p5"):
        print(f"ERROR: --sync --group {group} is not allowed standalone; use --sync --group all to preserve all groups.", file=sys.stderr)
        return 1
    if not cirro_repo.exists():
        print(f"ERROR: Cirro repo not found at {cirro_repo}", file=sys.stderr)
        return 1

    entries = discover_entries(cirro_repo, group)
    manifest_files = []
    for entry in entries:
        raw = git_bytes(cirro_repo, ["show", f"{PINNED_COMMIT}:{entry['upstream_path']}"])
        transformed = transform_upstream(entry["upstream_path"], raw)
        dest = ROOT / entry["local_path"]
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(transformed)
        record = {
            "group": entry["group"],
            "upstream_path": entry["upstream_path"],
            "local_path": entry["local_path"],
            "sha256": sha256_bytes(transformed),
            "bytes": len(transformed),
        }
        if "adapted" in entry:
            record["adapted"] = entry["adapted"]
        manifest_files.append(record)

    manifest = {
        "upstream_repo": "niki914/Cirro",
        "pinned_commit": PINNED_COMMIT,
        "groups": ["p2a"] if group == "p2a" else ["p2a", "p2b", "p4", "p5"],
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
        "androidApp/licenses/reorderable-LICENSE",
        "androidApp/licenses/reorderable-LICENSE.upstream",
    ):
        if not (ROOT / required).exists():
            errors.append(f"Missing required notice/license file: {required}")

    check_upstream = cirro_repo.exists() and (cirro_repo / ".git").exists()
    selected_groups = (
        {"p2a", "p2b", "p4", "p5"} if group == "all" else {group}
    )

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

    all_expected_local_paths = {e["local_path"] for e in all_manifest_files}
    for entry in files:
        local_rel = entry["local_path"]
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
            expected_raw = transform_upstream(entry["upstream_path"], upstream_raw)
            expected_sha = sha256_bytes(expected_raw)
            if actual_sha != expected_sha:
                errors.append(
                    f"Upstream byte mismatch for {local_rel} vs {PINNED_COMMIT}:{entry['upstream_path']}"
                )
        if local_rel.endswith(".kt"):
            text = raw.decode("utf-8")
            for pattern, label in FORBIDDEN_PATTERNS:
                if pattern.search(text):
                    errors.append(f"Forbidden {label} found in {local_rel}")

    for g in sorted(selected_groups):
        for vdir in VENDORED_DIRS.get(g, []):
            if not vdir.exists():
                continue
            for actual_file in sorted(p for p in vdir.rglob("*") if p.is_file()):
                rel = actual_file.relative_to(ROOT).as_posix()
                if rel not in all_expected_local_paths:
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
    parser.add_argument("--sync", action="store_true", help="Copy files from Cirro and regenerate manifest")
    parser.add_argument("--group", choices=("p2a", "p2b", "p4", "p5", "all"), default="all", help="Target vendoring group")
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
