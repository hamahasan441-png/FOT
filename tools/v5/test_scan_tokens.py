"""Unit tests for tools/v5/scan_tokens.py (V5 G03). Run: python3 -m unittest discover -s tools/v5 -p 'test_*.py'"""
from __future__ import annotations

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import scan_tokens  # noqa: E402

FEATURE = "feature/demo/src/main/java/com/fot/feature/demo/DemoScreen.kt"


class ScanTokensTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.allowlist = self.root / "allow.json"

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def write(self, rel: str, text: str, newline: str = "\n") -> None:
        p = self.root / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(text.replace("\n", newline).encode("utf-8"))

    def run_scan(self, *extra: str) -> tuple[int, str]:
        buf = io.StringIO()
        with redirect_stdout(buf):
            code = scan_tokens.main(["--root", str(self.root), "--allowlist", str(self.allowlist), *extra])
        return code, buf.getvalue()

    def baseline(self, text: str) -> None:
        self.write(FEATURE, text)
        self.assertEqual(0, self.run_scan("--update")[0])

    def test_counts_each_kind_and_ignores_allowed_dp(self) -> None:
        counts = scan_tokens.count_violations(
            "val a = 12.sp\nval b = 8.5.sp\nval c = 4.dp\nval d = 0.dp\nval e = 1.dp\nval f = 1.5.dp\n"
            "val g = Color(0xFF000000)\nval h = config.screenWidthDp\nval i = FontFamily.Monospace\nval j = FontFamily.SansSerif\n"
        )
        self.assertEqual({"sp": 2, "dp": 2, "color": 1, "screenWidthDp": 1, "systemFont": 2}, counts)

    def test_comments_and_strings_are_not_counted(self) -> None:
        counts = scan_tokens.count_violations(
            '// 12.sp in a comment\n/* 4.dp\n Color(0x */\nval s = "9.sp and 4.dp"\nval t = """\n 3.dp\n"""\nval real = 2.dp\n'
        )
        self.assertEqual(1, counts["dp"])
        self.assertEqual(0, counts["sp"])
        self.assertEqual(0, counts["color"])

    def test_increase_fails_with_file_and_token_alternative(self) -> None:
        self.baseline("val a = 12.sp\n")
        self.write(FEATURE, "val a = 12.sp\nval b = 9.sp\n")
        code, out = self.run_scan()
        self.assertEqual(1, code)
        self.assertIn(f"INCREASE {FEATURE}: sp 1 -> 2", out)
        self.assertIn("FotTheme.tokens.type", out)
        self.assertIn("RESULT: FAIL", out)

    def test_decrease_passes_and_prints_reduction(self) -> None:
        self.baseline("val a = 12.sp\nval b = 4.dp\n")
        self.write(FEATURE, "val a = 12.sp\n")
        code, out = self.run_scan()
        self.assertEqual(0, code)
        self.assertIn(f"reduced {FEATURE}: dp 1 -> 0", out)
        self.assertIn("RESULT: PASS", out)

    def test_new_file_with_violations_fails(self) -> None:
        self.baseline("val a = 12.sp\n")
        self.write("feature/other/src/main/java/Other.kt", "val c = Color(0xFF112233)\n")
        code, out = self.run_scan()
        self.assertEqual(1, code)
        self.assertIn("NEW FILE WITH VIOLATIONS feature/other/src/main/java/Other.kt: color=1", out)

    def test_deleted_allowlisted_file_is_ignored(self) -> None:
        self.baseline("val a = 12.sp\n")
        (self.root / FEATURE).unlink()
        code, out = self.run_scan()
        self.assertEqual(0, code)
        self.assertIn("no longer exists (ignored)", out)

    def test_tests_generated_sources_and_theme_files_are_not_scanned(self) -> None:
        self.baseline("val a = 12.sp\n")
        self.write("feature/demo/src/test/java/DemoTest.kt", "val a = 99.sp\n")
        self.write("feature/demo/build/generated/source/Gen.kt", "val a = 99.sp\n")
        self.write("feature/demo/src/main/build/Gen.kt", "val a = 99.sp\n")
        self.write(scan_tokens.THEME_DIR + "Type.kt", "val a = 99.sp\n")
        code, _ = self.run_scan()
        self.assertEqual(0, code)

    def test_windows_line_endings_count_the_same(self) -> None:
        self.baseline("val a = 12.sp\n// 3.dp\nval b = 2.dp\n")
        self.write(FEATURE, "val a = 12.sp\n// 3.dp\nval b = 2.dp\n", newline="\r\n")
        code, out = self.run_scan()
        self.assertEqual(0, code, out)

    def test_allowlist_schema(self) -> None:
        self.baseline("val a = 12.sp\n")
        data = json.loads(self.allowlist.read_text())
        self.assertEqual(1, data["version"])
        self.assertEqual({"sp": 1, "dp": 0, "color": 0, "screenWidthDp": 0, "systemFont": 0}, data["files"][FEATURE])


if __name__ == "__main__":
    unittest.main()
