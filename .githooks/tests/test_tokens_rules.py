from __future__ import annotations

import sys
import unittest
from pathlib import Path

HOOKS_DIR = Path(__file__).resolve().parent.parent
if str(HOOKS_DIR) not in sys.path:
    sys.path.insert(0, str(HOOKS_DIR))

from checks.tokens_rules import BYTE_LIMIT, check_token_limits


class TestTokensRules(unittest.TestCase):
    def test_blocks_oversized_kotlin_file(self):
        path = "music-domain/src/commonMain/kotlin/com/niki914/neomusic/domain/Huge.kt"
        res = check_token_limits(
            [path],
            size_getter=lambda _: BYTE_LIMIT + 400,
            content_getter=lambda _: "package com.niki914.neomusic.domain\n",
        )
        self.assertEqual(len(res.findings), 1)
        self.assertEqual(res.findings[0].rule, "file-token-limit")
        self.assertEqual(res.findings[0].severity, "block")

    def test_allows_within_limit(self):
        path = "music-domain/src/commonMain/kotlin/Ok.kt"
        res = check_token_limits(
            [path],
            size_getter=lambda _: BYTE_LIMIT,
            content_getter=lambda _: "",
        )
        self.assertEqual(res.findings, [])

    def test_ignores_swift_and_excluded_and_codegen(self):
        paths = [
            "NeoMusic/Huge.swift",
            "Packages/Huge.kt",
            "music-domain/build/Huge.kt",
            "music-domain/src/commonMain/kotlin/Foo_Impl.kt",
            "music-domain/src/commonMain/kotlin/BuildConfig.kt",
            "music-domain/src/commonMain/kotlin/Gen.kt",
            "music-domain/src/commonMain/kotlin/Ignored.kt",
        ]
        headers = {
            "music-domain/src/commonMain/kotlin/Gen.kt": "// @generated\nclass Gen\n",
            "music-domain/src/commonMain/kotlin/Ignored.kt": "// githooks:ignore-file file-token-limit\n",
        }
        res = check_token_limits(
            paths,
            size_getter=lambda _: BYTE_LIMIT + 1000,
            content_getter=lambda p: headers.get(p, ""),
        )
        self.assertEqual(res.findings, [])
        self.assertEqual(res.scanned_count, 6)
        self.assertEqual(res.ignored, 6)


if __name__ == "__main__":
    unittest.main()
