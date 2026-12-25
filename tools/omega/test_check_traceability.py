"""Tests of the checker of the traceability table."""
import unittest

from check_traceability import problems

HEAD = "| ID | Requirement | State | Code | Tests | Evidence or gap |\n|---|---|---|---|---|---|\n"


def check(*rows):
    return problems(HEAD + "\n".join(rows), {"Engine"}, {"EngineTest"})


class CheckTraceability(unittest.TestCase):
    def test_good_rows(self):
        found, states = check("| 1.1 | A | VERIFIED | Engine | EngineTest | |", "| 1.2 | B | NOT STARTED | - | - | |")
        self.assertEqual([], found)
        self.assertEqual({"VERIFIED": 1, "NOT STARTED": 1}, dict(states))

    def test_unknown_names_and_states(self):
        found, _ = check("| 1.1 | A | DONE | Other | OtherTest | |")
        self.assertEqual(3, len(found), found)

    def test_verified_needs_a_test(self):
        self.assertEqual(["1.1: VERIFIED without a test"], check("| 1.1 | A | VERIFIED | Engine | - | |")[0])

    def test_an_open_row_needs_a_reason(self):
        self.assertEqual(["1.1: BLOCKED without a reason"], check("| 1.1 | A | BLOCKED | - | - | |")[0])

    def test_ids_are_unique_and_rows_complete(self):
        found, _ = check("| 1.1 | A | NOT STARTED | - | - | |", "| 1.1 | A | NOT STARTED | - | - | |", "| 1.2 | A |")
        self.assertEqual(["1.1: the ID stands twice", "1.2: 2 columns, expected 6"], found)

    def test_an_empty_table_is_a_problem(self):
        self.assertEqual(["no requirement rows found"], problems("", set(), set())[0])


if __name__ == "__main__":
    unittest.main()
