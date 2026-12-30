from __future__ import annotations

import sys
import unittest
from pathlib import Path

HOOKS_DIR = Path(__file__).resolve().parent.parent
if str(HOOKS_DIR) not in sys.path:
    sys.path.insert(0, str(HOOKS_DIR))

from checks.dir_rules import check_directory_layout, classify_source_location


class TestDirRules(unittest.TestCase):
    def test_kmp_source_sets_and_swift_ignored(self):
        for ss in ("commonMain", "commonTest", "jvmAndAndroidMain", "jvmMain", "jvmTest", "androidMain", "appleMain", "iosMain", "main", "test"):
            path = f"netease-protocol/src/{ss}/kotlin/com/niki914/neomusic/protocol/Foo.kt"
            loc = classify_source_location(path)
            self.assertIsNotNone(loc, f"expected match for {ss}")
            self.assertEqual(loc.module_root, f"netease-protocol/src/{ss}")
            self.assertEqual(
                loc.logical_root,
                f"netease-protocol/src/{ss}/kotlin/com/niki914/neomusic",
            )

        self.assertIsNone(classify_source_location("NeoMusic/Player/PlayerView.swift"))
        self.assertIsNone(classify_source_location("NeoMusicTests/PlayerTests.swift"))
        self.assertIsNone(classify_source_location("NeoMusicWidget/Widget.swift"))
        self.assertIsNone(classify_source_location("Packages/Kit/Sources/Kit/A.kt"))
        self.assertIsNone(classify_source_location("music-domain/build/generated/com/niki914/neomusic/A.kt"))

    def test_dir_file_count_limit(self):
        base = "music-domain/src/commonMain/kotlin/com/niki914/neomusic/domain/model"
        files = [f"{base}/Model{i}.kt" for i in range(13)]
        res = check_directory_layout(files)
        self.assertEqual([f.rule for f in res.findings], ["dir-file-count"])
        self.assertEqual(res.findings[0].path, base)

    def test_swift_files_do_not_count_toward_dir_limit(self):
        base = "music-domain/src/commonMain/kotlin/com/niki914/neomusic/domain/model"
        files = [f"{base}/Model{i}.kt" for i in range(12)] + [f"{base}/Extra{i}.swift" for i in range(5)]
        res = check_directory_layout(files)
        self.assertEqual(res.findings, [])

    def test_nesting_depth_limit(self):
        deep = "netease-protocol/src/commonMain/kotlin/com/niki914/neomusic/a/b/c/d/e/Foo.kt"
        ok = "netease-protocol/src/commonMain/kotlin/com/niki914/neomusic/a/b/c/d/Bar.kt"
        res = check_directory_layout([deep, ok])
        self.assertEqual([f.rule for f in res.findings], ["dir-nesting-depth"])
        self.assertIn("/a/b/c/d/e", res.findings[0].path)

    def test_module_file_count_limit(self):
        files = [
            f"netease-protocol/src/commonMain/kotlin/com/niki914/neomusic/p{i // 10}/File{i}.kt"
            for i in range(81)
        ]
        res = check_directory_layout(files)
        self.assertEqual([f.rule for f in res.findings], ["module-file-count"])
        self.assertEqual(res.findings[0].path, "netease-protocol/src/commonMain")

    def test_incremental_added_paths_filters_untouched_dirs(self):
        base = "music-domain/src/commonMain/kotlin/com/niki914/neomusic/domain/model"
        other = "music-domain/src/commonMain/kotlin/com/niki914/neomusic/domain/other"
        files = [f"{base}/Model{i}.kt" for i in range(13)] + [f"{other}/Ok.kt"]
        res = check_directory_layout(files, added_paths={f"{other}/Ok.kt"})
        self.assertEqual(res.findings, [])


if __name__ == "__main__":
    unittest.main()
