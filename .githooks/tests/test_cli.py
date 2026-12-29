from __future__ import annotations

import io
import sys
import unittest
from contextlib import redirect_stdout
from pathlib import Path

HOOKS_DIR = Path(__file__).resolve().parent.parent
if str(HOOKS_DIR) not in sys.path:
    sys.path.insert(0, str(HOOKS_DIR))

from checks import ALL_RULE_NAMES
from cli import main, resolve_active_rules


class TestCli(unittest.TestCase):
    def test_exact_rule_set_kotlin_only(self):
        expected = {
            "monitor-lock",
            "uncancellable-run-catching",
            "bare-catch",
            "log-api",
            "no-comment",
            "legacy-comment",
            "inline-fqn",
            "file-token-limit",
            "dir-file-count",
            "dir-nesting-depth",
            "module-file-count",
        }
        self.assertEqual(set(ALL_RULE_NAMES), expected)

    def test_resolve_active_rules(self):
        self.assertEqual(
            resolve_active_rules(["safety"], None),
            {"monitor-lock", "uncancellable-run-catching", "bare-catch", "log-api"},
        )
        self.assertEqual(
            resolve_active_rules(["hygiene"], None),
            {"no-comment", "legacy-comment", "inline-fqn"},
        )
        self.assertEqual(
            resolve_active_rules(["architecture"], None),
            {"file-token-limit", "dir-file-count", "dir-nesting-depth", "module-file-count"},
        )
        self.assertEqual(
            resolve_active_rules(["safety"], ["monitor-lock,log-api"]),
            {"monitor-lock", "log-api"},
        )

    def test_list_rules_output(self):
        buf = io.StringIO()
        with redirect_stdout(buf):
            rc = main(["--list-rules"])
        self.assertEqual(rc, 0)
        out = buf.getvalue()
        for rule in ALL_RULE_NAMES:
            self.assertIn(rule, out)
        self.assertNotIn("xcstrings-alignment", out)
        self.assertNotIn("strings-alignment", out)
        self.assertNotIn("rounded-corner-shape", out)


if __name__ == "__main__":
    unittest.main()
