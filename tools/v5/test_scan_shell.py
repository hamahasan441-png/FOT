"""Proof runs for tools/v5/scan_shell.py (V5 N02 acceptance 4): a deliberate removal of the
shell's provenance badge, or a route outside the shell, fails the scan."""
from __future__ import annotations

import io
import re
import shutil
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import scan_shell  # noqa: E402

REPO = Path(__file__).resolve().parents[2]
FILES = (scan_shell.SHELL, scan_shell.APP, scan_shell.POLICY, scan_shell.MAPPING, scan_shell.CHART, scan_shell.LAB_CHART, scan_shell.LAB,
         scan_shell.LAB_MARKET, scan_shell.LAB_REPLAY)


class ScanShellProofTest(unittest.TestCase):
    def setUp(self) -> None:
        self.root = Path(tempfile.mkdtemp(prefix="scan_shell_"))
        for rel in FILES:
            dst = self.root / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(REPO / rel, dst)
        (self.root / "feature/demo/src/main").mkdir(parents=True)

    def tearDown(self) -> None:
        shutil.rmtree(self.root, ignore_errors=True)

    def run_scan(self) -> tuple[int, str]:
        out = io.StringIO()
        with redirect_stdout(out):
            code = scan_shell.main(["--root", str(self.root)])
        return code, out.getvalue()

    def mutate(self, rel: str, old: str, new: str, count: int = 1) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"fixture text not found in {rel}: {old!r}")
        path.write_text(text.replace(old, new, count), encoding="utf-8")

    def assert_fails(self, needle: str) -> None:
        code, out = self.run_scan()
        self.assertEqual(1, code, out)
        self.assertIn(needle, out)

    def test_current_sources_pass(self) -> None:
        code, out = self.run_scan()
        self.assertEqual(0, code, out)

    def test_removing_the_provenance_badge_fails(self) -> None:
        text = (self.root / scan_shell.SHELL).read_text(encoding="utf-8")
        line = next(ln for ln in text.splitlines() if "FotProvenanceBadge(provenance" in ln)
        self.mutate(scan_shell.SHELL, line + "\n", "")
        self.assert_fails("FotTopBar must render FotProvenanceBadge")

    def test_commenting_out_the_badge_fails(self) -> None:
        self.mutate(scan_shell.SHELL, "FotProvenanceBadge(provenance", "// FotProvenanceBadge(provenance")
        self.assert_fails("FotTopBar")

    def test_showing_the_badge_conditionally_fails(self) -> None:
        text = (self.root / scan_shell.SHELL).read_text(encoding="utf-8")
        line = next(ln for ln in text.splitlines() if "FotProvenanceBadge(provenance" in ln)
        self.mutate(scan_shell.SHELL, line, "                if (!compact) {\n" + line + "\n                }")
        self.assert_fails("conditionally")

    def test_dropping_the_shell_top_bar_from_the_app_fails(self) -> None:
        self.mutate(scan_shell.APP, "                if (!fullChart) ShellTopBar(", "                if (!fullChart) NoShellTopBar(")
        self.assert_fails("FotApp must call ShellTopBar exactly once")

    def test_hiding_the_status_bar_on_some_routes_fails(self) -> None:
        self.mutate(scan_shell.APP, "                if (!fullChart) ShellStatusBar(source", "                if (currentRoute != \"risk\") ShellStatusBar(source")
        self.assert_fails("ShellStatusBar is called conditionally")

    def test_hiding_the_top_bar_on_wide_screens_fails(self) -> None:
        self.mutate(scan_shell.APP, "                if (!fullChart) ShellTopBar(", "                if (showRail) ShellTopBar(")
        self.assert_fails("ShellTopBar is called conditionally")

    def test_a_full_chart_without_the_source_of_the_prices_fails(self) -> None:
        self.mutate(scan_shell.CHART, "SYNTHETIC DEMO", "CHART")
        self.assert_fails("must name the source of the prices")

    def test_hiding_the_bars_on_every_route_fails(self) -> None:
        self.mutate(scan_shell.APP, " && currentRoute == TERMINAL_ROUTE", "")
        self.assert_fails("only the full chart of the terminal route and the Lab may hide the bars")

    def test_a_third_screen_without_the_bars_fails(self) -> None:
        self.mutate(scan_shell.APP, "currentRoute == FotDestinations.LAB_ROUTE\n", "currentRoute == FotDestinations.LAB_ROUTE || currentRoute == \"settings\"\n")
        self.assert_fails("only the full chart of the terminal route and the Lab may hide the bars")

    def test_a_lab_without_the_source_of_the_prices_fails(self) -> None:
        self.mutate(scan_shell.LAB_CHART, "        PriceSource(", "        if (controller.immersive) PriceSource(")
        self.assert_fails("the chart of the Lab must name the source of the prices")

    def test_a_lab_with_a_chart_of_its_own_fails(self) -> None:
        self.mutate(scan_shell.LAB_MARKET, "ResearchChart(pane,", "FotChartPane(pane,")
        self.assert_fails("the chart of the Lab must name the source of the prices")

    def test_a_replay_cannot_bypass_the_shared_source_label(self) -> None:
        self.mutate(scan_shell.LAB_REPLAY, "ResearchChart(terminal,", "FotChartPane(terminal,")
        self.assert_fails("the chart of the Lab must name the source of the prices")

    def test_a_lab_cannot_take_over_the_ordinary_terminal(self) -> None:
        self.mutate(scan_shell.LAB_MARKET, "controller.labTerminal", "controller.terminal")
        self.assert_fails("the chart of the Lab must name the source of the prices")

    def test_both_lab_layouts_have_a_chart(self) -> None:
        self.mutate(scan_shell.LAB, "LabChart(controller, m,", "MissingChart(controller, m,")
        self.assert_fails("the chart of the Lab must name the source of the prices")

    def test_a_campaign_with_a_chart_of_its_own_fails(self) -> None:
        self.mutate(scan_shell.LAB, "if (m != null) LabChart(controller, m, modifier)", "if (m != null) FotChartPane(controller.labTerminal, modifier)")
        self.assert_fails("the chart of the Lab must name the source of the prices")

    def test_a_frame_that_draws_beside_the_shared_chart_fails(self) -> None:
        for old in ("chart(Modifier.weight(wideChart)", "chart(Modifier.weight(tallChart)"):
            with self.subTest(old):
                self.tearDown()
                self.setUp()
                self.mutate(scan_shell.LAB, old, "Other" + old)
                self.assert_fails("the chart of the Lab must name the source of the prices")

    def test_a_second_nav_host_fails(self) -> None:
        self.mutate(scan_shell.APP, "NavHost(navController = navController", "NavHost(navController = navController, x = NavHost(y)", 1)
        self.assert_fails("exactly one NavHost")

    def test_provenance_not_from_the_policy_fails(self) -> None:
        self.mutate(scan_shell.APP, "ShellPresentation.provenance(status.provenance)", "FotProvenance.SYNTHETIC")
        self.assert_fails("ShellPresentation.provenance(status.provenance)")

    def test_policy_letting_synthetic_through_fails(self) -> None:
        self.mutate(scan_shell.POLICY, "ShellDataSource.SYNTHETIC -> ShellProvenance.SYNTHETIC", "ShellDataSource.SYNTHETIC -> ShellProvenance.LIVE")
        self.assert_fails("ShellProvenancePolicy must keep")

    def test_a_screen_hardcoding_live_or_a_second_badge_fails(self) -> None:
        (self.root / "feature/demo/src/main/Demo.kt").write_text(
            "fun Demo() { FotProvenanceBadge(FotProvenance.LIVE) }\n", encoding="utf-8")
        code, out = self.run_scan()
        self.assertEqual(1, code, out)
        self.assertIn("hard-coded FotProvenance.LIVE", out)
        self.assertIn("second FotProvenanceBadge", out)

    def test_comments_and_strings_do_not_count(self) -> None:
        (self.root / "feature/demo/src/main/Demo.kt").write_text(
            '// FotProvenance.LIVE\nval s = "FotProvenanceBadge("\nval c = \'{\'\n', encoding="utf-8")
        code, out = self.run_scan()
        self.assertEqual(0, code, out)
        self.assertTrue(re.search(r"PASS", out))


if __name__ == "__main__":
    unittest.main()
