import contextlib
import io
import tempfile
import unittest
from pathlib import Path

import check_dependencies as c

TREE = r"""
releaseRuntimeClasspath - Resolved configuration for runtime for variant: release
+--- project :core:model
|    +--- org.jetbrains.kotlin:kotlin-stdlib:2.2.21
|    |    \--- org.jetbrains:annotations:13.0 -> 23.0.0
|    \--- androidx.annotation:annotation:1.8.1 (*)
+--- androidx.compose:compose-bom:2025.12.01
|    +--- androidx.compose.ui:ui:1.10.0 (c)
+--- androidx.compose.ui:ui -> 1.10.0
+--- com.example:strict:{strictly 1.0} -> 1.0
+--- com.example:old:1.0 -> com.example:new:2.0
\--- com.example:missing:1.0 (n)
"""


class DependenciesTest(unittest.TestCase):
    def run_main(self, text, ask):
        with tempfile.TemporaryDirectory() as d, contextlib.redirect_stdout(io.StringIO()) as out:
            f = Path(d, "deps.txt")
            f.write_text(text)
            return c.main(f, ask), out.getvalue()

    def test_the_resolved_versions_count(self):
        self.assertEqual([
            ("androidx.annotation:annotation", "1.8.1"), ("androidx.compose.ui:ui", "1.10.0"), ("androidx.compose:compose-bom", "2025.12.01"),
            ("com.example:new", "2.0"), ("com.example:strict", "1.0"), ("org.jetbrains.kotlin:kotlin-stdlib", "2.2.21"), ("org.jetbrains:annotations", "23.0.0"),
        ], c.libraries(TREE))

    def test_every_page_is_read_and_each_answer_belongs_to_its_library(self):
        asked = []

        def ask(body):
            asked.append(body)
            q = body["queries"]
            if len(asked) == 1:
                return {"results": [{}, {"vulns": [{"id": "GHSA-1"}], "next_page_token": "t"}]}
            self.assertEqual("t", q[0]["page_token"])
            return {"results": [{"vulns": [{"id": "GHSA-2"}]}]}

        self.assertEqual([("b:b", "2", "GHSA-1"), ("b:b", "2", "GHSA-2")], c.problems([("a:a", "1"), ("b:b", "2")], ask))

    def test_a_problem_fails_and_only_a_reason_explains_it(self):
        found = [("a:a", "1", "GHSA-1")]
        self.assertEqual(found, c.unexplained(found, []))
        self.assertEqual(found, c.unexplained(found, [{"library": "a:a", "version": "1", "id": "GHSA-1", "reason": " "}]))
        self.assertEqual(found, c.unexplained(found, [{"library": "a:a", "version": "2", "id": "GHSA-1", "reason": "other version"}]))
        self.assertEqual([], c.unexplained(found, [{"library": "a:a", "version": "1", "id": "GHSA-1", "reason": "The call is not used."}]))
        code, text = self.run_main(TREE, lambda b: {"results": [{"vulns": [{"id": "GHSA-9"}]}] + [{}] * (len(b["queries"]) - 1)})
        self.assertEqual(1, code)
        self.assertIn("PROBLEM androidx.annotation:annotation:1.8.1 GHSA-9", text)

    def test_no_answer_is_never_a_pass(self):
        def broken(_):
            raise OSError("no network")
        for ask in (broken, lambda b: {}, lambda b: {"results": []}, lambda b: {"results": [{"vulns": [{}]}] * len(b["queries"])}):
            code, text = self.run_main(TREE, ask)
            self.assertEqual(2, code, text)
            self.assertIn("NOT CHECKED", text)
        self.assertEqual(2, self.run_main("nothing here", lambda b: {"results": []})[0])
        self.assertEqual(0, self.run_main(TREE, lambda b: {"results": [{}] * len(b["queries"])})[0])


if __name__ == "__main__":
    unittest.main()
