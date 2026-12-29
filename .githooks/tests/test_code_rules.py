from __future__ import annotations

import sys
import unittest
from pathlib import Path

HOOKS_DIR = Path(__file__).resolve().parent.parent
if str(HOOKS_DIR) not in sys.path:
    sys.path.insert(0, str(HOOKS_DIR))

from checks.code_rules import check_code_files, is_general_code_path


def _run(path: str, code: str, active_rules: set[str] | None = None):
    lines = code.splitlines()
    return check_code_files(
        {path: code},
        {path: list(range(1, len(lines) + 1))},
        active_rules=active_rules,
    )


class TestCodeRules(unittest.TestCase):
    def test_path_filter_kotlin_only(self):
        self.assertTrue(is_general_code_path("music-domain/src/commonMain/kotlin/A.kt"))
        self.assertTrue(is_general_code_path("build.gradle.kts"))
        self.assertFalse(is_general_code_path("NeoMusic/App.swift"))
        self.assertFalse(is_general_code_path("Packages/Foo/Bar.kt"))
        self.assertFalse(is_general_code_path("NeoMusicTests/Foo.kt"))
        self.assertFalse(is_general_code_path("NeoMusicWidget/Foo.kt"))
        self.assertFalse(is_general_code_path("music-domain/build/generated/A.kt"))
        self.assertFalse(is_general_code_path(".gradle/A.kts"))
        self.assertFalse(is_general_code_path(".tmp/A.kt"))
        self.assertFalse(is_general_code_path(".idea/A.kt"))
        self.assertFalse(is_general_code_path("scripts/tool.py"))
        self.assertFalse(is_general_code_path("scripts/run.sh"))
        self.assertFalse(is_general_code_path(".githooks/pre-commit"))
        self.assertFalse(is_general_code_path("Localizable.xcstrings"))
        self.assertFalse(is_general_code_path("res/values/strings.xml"))

    def test_swift_ignored_even_if_passed_directly(self):
        res = _run("App/Foo.swift", "// comment\nprint(1)\nNSLock()\n")
        self.assertEqual(res.findings, [])

    def test_monitor_lock(self):
        code = "synchronized(lock) {\n}\n@Synchronized fun f() {}\n"
        res = _run("mod/src/commonMain/kotlin/A.kt", code, {"monitor-lock"})
        self.assertEqual([f.lineno for f in res.findings], [1, 3])
        self.assertTrue(all(f.severity == "block" for f in res.findings))

    def test_monitor_lock_ignore_directive(self):
        code = "// githooks:ignore monitor-lock atomic swap\nsynchronized(lock) {}\n"
        res = _run("mod/src/commonMain/kotlin/A.kt", code, {"monitor-lock", "no-comment"})
        self.assertEqual(res.findings, [])
        self.assertEqual(res.ignored, 1)

    def test_uncancellable_run_catching(self):
        code = "val a = runCatching { 1 }\nval b = a.mapCatching { it + 1 }\nval c = runCatchingCancellable { 2 }\n"
        res = _run("mod/src/commonMain/kotlin/A.kt", code, {"uncancellable-run-catching"})
        self.assertEqual([f.lineno for f in res.findings], [1, 2])

    def test_bare_catch(self):
        code = "} catch (e: Exception) {\n} catch (_: Throwable) {\n} catch (e: IOException) {\n"
        res = _run("mod/src/commonMain/kotlin/A.kt", code, {"bare-catch"})
        self.assertEqual([f.lineno for f in res.findings], [1, 2])
        self.assertTrue(all(f.severity == "warn" for f in res.findings))

    def test_log_api(self):
        code = (
            "import android.util.Log\n"
            "fun f() {\n"
            "  Log.d(\"t\", \"m\")\n"
            "  println(\"x\")\n"
            "  print(\"y\")\n"
            "  System.out.println(\"z\")\n"
            "  val url = \"https://example.com\"\n"
            "}\n"
        )
        res = _run("mod/src/androidMain/kotlin/A.kt", code, {"log-api"})
        self.assertEqual([f.lineno for f in res.findings], [1, 3, 4, 5, 6])

    def test_no_comment_and_legacy_comment_kt_and_kts(self):
        kt = (
            "// normal comment\n"
            "// WHY: protocol requires fixed 16-byte IV\n"
            "// WHY: previously used CBC\n"
            "// ktlint-disable\n"
            "// noinspection UNUSED\n"
            "/** KDoc */\n"
            "val url = \"https://example.com\"\n"
        )
        res = _run("mod/src/commonMain/kotlin/A.kt", kt, {"no-comment", "legacy-comment"})
        by_rule = [(f.rule, f.lineno) for f in res.findings]
        self.assertIn(("no-comment", 1), by_rule)
        self.assertIn(("no-comment", 6), by_rule)
        self.assertIn(("legacy-comment", 2), by_rule)
        self.assertIn(("legacy-comment", 3), by_rule)
        self.assertNotIn(("no-comment", 2), by_rule)
        self.assertNotIn(("no-comment", 3), by_rule)
        self.assertNotIn(("no-comment", 4), by_rule)
        self.assertNotIn(("no-comment", 5), by_rule)
        self.assertNotIn(("no-comment", 7), by_rule)

        kts = "// 不再使用旧插件\nplugins {}\n"
        res_kts = _run("build.gradle.kts", kts, {"no-comment", "legacy-comment"})
        self.assertEqual({f.rule for f in res_kts.findings}, {"no-comment", "legacy-comment"})

    def test_inline_fqn_skips_kts_and_imports(self):
        kt = (
            "package com.niki914.neomusic.test\n"
            "import java.util.UUID\n"
            "val a: java.util.UUID = UUID.randomUUID()\n"
            "val b: kotlinx.coroutines.CancellationException? = null\n"
            "val c: org.example.Foo? = null\n"
        )
        res = _run("mod/src/commonMain/kotlin/A.kt", kt, {"inline-fqn"})
        self.assertEqual([f.lineno for f in res.findings], [4, 5])

        kts = "val x: org.gradle.api.Project? = null\n"
        res_kts = _run("build.gradle.kts", kts, {"inline-fqn"})
        self.assertEqual(res_kts.findings, [])

    def test_safety_rules_skip_kts(self):
        kts = "println(\"ok\")\nsynchronized(this) {}\nrunCatching { 1 }\n"
        res = _run(
            "build.gradle.kts",
            kts,
            {"monitor-lock", "uncancellable-run-catching", "bare-catch", "log-api"},
        )
        self.assertEqual(res.findings, [])


if __name__ == "__main__":
    unittest.main()
