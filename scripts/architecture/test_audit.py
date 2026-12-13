"""Keep the ADR evidence index synchronized with the decisions and the checks it cites."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class EvidenceIndexTest(unittest.TestCase):
    def test_each_decision_has_a_review_and_existing_evidence(self):
        matrix = (ROOT / "docs/architecture-audit/decisions.md").read_text()
        rows = {}
        tests = {p.stem for p in (ROOT / 'backend').glob('*/*/src/test/java/**/*Test.java')}
        for line in matrix.splitlines():
            if not re.match(r"^\| \d{3} ", line):
                continue
            number, status, evidence, assessment = [s.strip() for s in line.strip('|').split('|')]
            self.assertNotIn(number, rows)
            self.assertTrue(assessment)
            if status == 'Accepted':
                self.assertNotEqual(evidence, '-')
                for item in evidence.split(', '):
                    self.assertTrue(item in tests or (ROOT / item).is_file(), item)
            rows[number] = status
        decisions = {}
        for file in (ROOT / "docs/adr").glob("ADR-[0-9][0-9][0-9]-*.md"):
            number = file.name[4:7]
            self.assertNotIn(number, decisions)
            match = re.search(r"(?im)^(?:\*\*Status:\*\*|## Status)\s+(Accepted|Proposed|Superseded)\b",
                              file.read_text())
            self.assertIsNotNone(match, str(file))
            decisions[number] = match[1].title()
        self.assertTrue(decisions)
        self.assertEqual(decisions, rows)
