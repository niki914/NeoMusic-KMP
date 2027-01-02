#!/usr/bin/env python3
"""NeoMusic packaging entry point.

One front door for building distributable packages (Android APK, unsigned
iOS IPA, VPhone IPA) and running the test suites. This script only
packages; it never installs anything onto a device or simulator.

It delegates the heavy lifting to the existing build engines instead of
reimplementing them:

  - iOS:     ./build-ipa.sh            (xcframework build, xcodebuild,
                                        bundle-id checks, IPA packing,
                                        optional VPhone ad-hoc signing)
  - Android: ./gradlew :androidApp:assemble<Variant>
  - iOS tests: scripts/verify.sh       (simulator pick, xcresult checks)
  - KMP/Android tests: ./gradlew <test tasks>

Every package command ends by printing the artifact's absolute path
(ARTIFACT=), its containing folder (ARTIFACT_DIR=, open it in Finder to
see the package), its SHA-256, and its size.

Each platform has one build_* function and one subparser, so adding a
Mac package later means adding one function and one subparser; nothing
else needs to change.
"""

import argparse
import hashlib
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
DIST = ROOT / "dist"

# ---------------------------------------------------------------------------
# Small helpers
# ---------------------------------------------------------------------------


def ensure_java_home() -> None:
    """Fall back to the system JDK 21, mirroring build-apple-xcframework.sh."""
    if not os.environ.get("JAVA_HOME"):
        candidate = Path(
            "/Library/Java/JavaVirtualMachines/openjdk-21.jdk/Contents/Home"
        )
        if candidate.is_dir():
            os.environ["JAVA_HOME"] = str(candidate)


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def human_size(num_bytes: int) -> str:
    size = float(num_bytes)
    for unit in ("B", "KiB", "MiB", "GiB"):
        if size < 1024 or unit == "GiB":
            return f"{size:.1f} {unit}" if unit != "B" else f"{int(size)} B"
        size /= 1024
    return f"{size:.1f} GiB"


def run_streaming(cmd: list[str]) -> tuple[int, str]:
    """Run a command, echo its output live, and return (exit code, output)."""
    print("+ " + " ".join(cmd), flush=True)
    try:
        proc = subprocess.Popen(
            cmd,
            cwd=ROOT,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            bufsize=1,
        )
    except FileNotFoundError:
        print(f"error: command not found: {cmd[0]}", file=sys.stderr)
        return 127, ""
    lines: list[str] = []
    assert proc.stdout is not None
    try:
        for line in proc.stdout:
            sys.stdout.write(line)
            lines.append(line)
    except KeyboardInterrupt:
        proc.terminate()
        return 130, "".join(lines)
    return proc.wait(), "".join(lines)


def report_artifact(path: Path) -> None:
    """Print the full artifact location block at the end of a build."""
    path = path.resolve()
    print()
    print("=" * 57)
    print(f"ARTIFACT={path}")
    print(f"ARTIFACT_DIR={path.parent}")
    print(f"SHA256={sha256_of(path)}")
    print(f"SIZE={human_size(path.stat().st_size)}")
    print("=" * 57)
    print(f"Open in Finder: open \"{path.parent}\"")


def copy_to_dist(src: Path, subdir: str, filename: str) -> Path:
    dest_dir = DIST / subdir
    dest_dir.mkdir(parents=True, exist_ok=True)
    dest = dest_dir / filename
    if src.resolve() != dest.resolve():
        shutil.copy2(src, dest)
    return dest


# ---------------------------------------------------------------------------
# Android
# ---------------------------------------------------------------------------


def android_version() -> tuple[str, int]:
    """Read versionName/versionCode from androidApp/build.gradle.kts."""
    text = (ROOT / "androidApp/build.gradle.kts").read_text(encoding="utf-8")
    name_match = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    code_match = re.search(r"versionCode\s*=\s*(\d+)", text)
    if not name_match or not code_match:
        raise SystemExit("error: could not read Android version from build.gradle.kts")
    return name_match.group(1), int(code_match.group(1))


def build_android(variant: str, clean: bool) -> int:
    ensure_java_home()
    tasks: list[str] = []
    if clean:
        tasks.append("clean")
    tasks.append(f":androidApp:assemble{variant}")
    code, _ = run_streaming([str(ROOT / "gradlew"), *tasks])
    if code != 0:
        return code

    apk_dir = ROOT / f"androidApp/build/outputs/apk/{variant.lower()}"
    candidates = sorted(apk_dir.glob("*.apk"))
    # Gradle also emits *-aligned.apk intermediates in some setups; the
    # installable artifact is the one named androidApp-<variant>.apk.
    preferred = [p for p in candidates if p.name == f"androidApp-{variant.lower()}.apk"]
    src = (preferred or candidates or [None])[0]
    if src is None:
        print(f"error: no APK found under {apk_dir}", file=sys.stderr)
        return 1

    version_name, version_code = android_version()
    suffix = "unsigned" if variant == "Release" else variant.lower()
    filename = f"NeoMusic-{version_name}-b{version_code}-android-{suffix}.apk"
    # ponytail: release APKs are unsigned (no signingConfig in the project);
    # rename keeps that visible instead of pretending otherwise.
    artifact = copy_to_dist(src, "android", filename)
    report_artifact(artifact)
    return 0


# ---------------------------------------------------------------------------
# iOS (unsigned / VPhone ad-hoc; sign later with a sideloading tool)
# ---------------------------------------------------------------------------


def build_ios(config: str, vphone: bool, skip_kmp: bool, clean: bool, output_dir: str) -> int:
    cmd = [
        "bash",
        str(ROOT / "build-ipa.sh"),
        "--configuration",
        config,
        "--output-dir",
        output_dir,
    ]
    if vphone:
        cmd.append("--vphone")
    if skip_kmp:
        cmd.append("--skip-kmp")
    if clean:
        cmd.append("--clean")

    code, output = run_streaming(cmd)
    if code != 0:
        return code

    matches = re.findall(r"IPA ready\s*:\s*(\S+)", output)
    if not matches:
        print("error: build-ipa.sh succeeded but printed no IPA path", file=sys.stderr)
        return 1
    report_artifact(Path(matches[-1]))
    return 0


# ---------------------------------------------------------------------------
# Tests
# ---------------------------------------------------------------------------

KMP_TEST_TASKS = [
    ":music-domain:jvmTest",
    ":netease-protocol:jvmTest",
    ":netease-feature:jvmTest",
]
ANDROID_TEST_TASKS = [":androidApp:testDebugUnitTest"]


def run_tests(suite: str) -> int:
    ensure_java_home()
    if suite == "kmp":
        code, _ = run_streaming([str(ROOT / "gradlew"), *KMP_TEST_TASKS])
        return code
    if suite == "android":
        code, _ = run_streaming([str(ROOT / "gradlew"), *ANDROID_TEST_TASKS])
        return code
    if suite == "all":
        for task_list in (KMP_TEST_TASKS, ANDROID_TEST_TASKS):
            code, _ = run_streaming([str(ROOT / "gradlew"), *task_list])
            if code != 0:
                return code
        code, _ = run_streaming(["bash", str(ROOT / "scripts/verify.sh"), "all"])
        return code
    # Remaining suites are verify.sh tiers: app|ui|ipad|front|audio|locked
    code, _ = run_streaming(["bash", str(ROOT / "scripts/verify.sh"), suite])
    return code


# ---------------------------------------------------------------------------
# Artifact listing
# ---------------------------------------------------------------------------

ARTIFACT_SUFFIXES = {".ipa", ".apk", ".aab", ".dmg", ".zip"}


def list_artifacts(with_sha: bool) -> int:
    if not DIST.is_dir():
        print(f"No artifacts yet: {DIST} does not exist.")
        return 0
    found = sorted(
        p for p in DIST.rglob("*") if p.is_file() and p.suffix in ARTIFACT_SUFFIXES
    )
    if not found:
        print(f"No artifacts found under {DIST}")
        return 0
    for path in found:
        line = f"{path.resolve()}  {human_size(path.stat().st_size)}"
        if with_sha:
            line += f"  sha256:{sha256_of(path)}"
        print(line)
    print(f"\n{len(found)} artifact(s) under {DIST}")
    return 0


# ---------------------------------------------------------------------------
# CLI
# ---------------------------------------------------------------------------


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="package.py",
        description=(
            "NeoMusic packaging entry point. Builds packages only; it never "
            "installs anything. Every package command prints ARTIFACT= "
            "(absolute file path), ARTIFACT_DIR= (its folder, open in "
            "Finder), SHA256=, and SIZE= at the end."
        ),
        epilog=(
            "Examples:\n"
            "  python3 package.py android debug\n"
            "  python3 package.py android release\n"
            "  python3 package.py ios release\n"
            "  python3 package.py ios debug --vphone\n"
            "  python3 package.py test kmp\n"
            "  python3 package.py test ios ui\n"
            "  python3 package.py artifacts\n"
        ),
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    sub = parser.add_subparsers(dest="command", metavar="<command>")
    sub.required = True

    p_android = sub.add_parser(
        "android",
        help="Build an Android APK package (no install).",
        description=(
            "Build an Android APK with Gradle (:androidApp:assemble<Variant>) "
            "and copy it to dist/android/ with a unified name. The debug APK "
            "is signed with the debug key; the release APK is unsigned "
            "because the project has no release signingConfig."
        ),
    )
    p_android.add_argument(
        "variant",
        choices=["debug", "release"],
        help="Build variant: debug or release.",
    )
    p_android.add_argument(
        "--clean",
        action="store_true",
        help="Run Gradle 'clean' before building.",
    )
    p_android.set_defaults(handler=lambda a: build_android(a.variant.capitalize(), a.clean))

    p_ios = sub.add_parser(
        "ios",
        help="Build an unsigned iOS IPA package (no install).",
        description=(
            "Build an iOS IPA via ./build-ipa.sh using the locked-dependency "
            "project (NeoMusic.xcodeproj). Packages are UNSIGNED (or, with "
            "--vphone, ad-hoc signed so vphoned's re-sign keeps entitlements) "
            "and must be re-signed with a sideloading tool such as SideStore "
            "or LiveContainer before install. This command never installs."
        ),
    )
    p_ios.add_argument(
        "configuration",
        choices=["debug", "release"],
        help="Xcode configuration: debug or release.",
    )
    p_ios.add_argument(
        "--vphone",
        action="store_true",
        help=(
            "Ad-hoc sign the app so VPhone (vphoned) re-signing preserves "
            "entitlements, including keychain-access-groups. Output suffix "
            "is -vphone instead of -unsigned."
        ),
    )
    p_ios.add_argument(
        "--skip-kmp",
        action="store_true",
        help="Skip rebuilding NeoMusicCore.xcframework; reuse the existing one.",
    )
    p_ios.add_argument(
        "--clean",
        action="store_true",
        help="Delete .build-ipa/DerivedData and re-resolve SPM packages first.",
    )
    p_ios.add_argument(
        "--output-dir",
        default="dist",
        metavar="DIR",
        help="Output directory for the IPA (default: dist, relative to repo root).",
    )
    p_ios.set_defaults(
        handler=lambda a: build_ios(
            a.configuration.capitalize(), a.vphone, a.skip_kmp, a.clean, a.output_dir
        )
    )

    p_test = sub.add_parser(
        "test",
        help="Run a test suite (no packaging).",
        description=(
            "Run tests without building a distributable package. "
            "'kmp' and 'android' run Gradle unit tests; 'ios' delegates to "
            "scripts/verify.sh tiers (which manage simulator selection and "
            "xcresult validation). 'all' runs everything in sequence."
        ),
    )
    p_test.add_argument(
        "suite",
        nargs="?",
        default="kmp",
        choices=["kmp", "android", "ios", "all"],
        help="Test suite: kmp (Gradle JVM unit tests, default), android "
        "(androidApp unit tests), ios (delegates to scripts/verify.sh), "
        "all (kmp + android + ios all).",
    )
    p_test.add_argument(
        "tier",
        nargs="?",
        default=None,
        choices=["all", "app", "ui", "ipad", "front", "audio", "locked"],
        help=(
            "iOS tier for 'test ios': all (default; boundaries, FFmpegAudio, "
            "FrontAM package, NeoMusic unit + UI tests), app, ui, ipad, "
            "front, audio, locked (pinned FrontAM, independent project). "
            "Ignored for other suites."
        ),
    )

    def _test_handler(a: argparse.Namespace) -> int:
        if a.suite == "ios":
            return run_tests(a.tier or "all")
        if a.tier is not None:
            print("error: tier only applies to 'test ios ...'", file=sys.stderr)
            return 2
        return run_tests(a.suite)

    p_test.set_defaults(handler=_test_handler)

    p_artifacts = sub.add_parser(
        "artifacts",
        help="List packages already built under dist/.",
        description=(
            "Print the absolute path and size of every package found under "
            "dist/ (.ipa/.apk/.aab/.dmg/.zip). ARTIFACT_DIR of a build is "
            "the folder containing its ARTIFACT line."
        ),
    )
    p_artifacts.add_argument(
        "--sha256",
        action="store_true",
        help="Also print each artifact's SHA-256 (slower on large files).",
    )
    p_artifacts.set_defaults(handler=lambda a: list_artifacts(a.sha256))

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    handler = getattr(args, "handler", None)
    if handler is None:  # pragma: no cover - subparsers are required
        parser.print_help()
        return 2
    return int(handler(args))


if __name__ == "__main__":
    sys.exit(main())
