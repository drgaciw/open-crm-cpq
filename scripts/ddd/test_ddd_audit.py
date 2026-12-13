"""Regression tests for the DDD audit. No backend or live services required."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from domain_inventory import contracts, listeners, inspect_java
from ddd_audit import report_state, score, validate_policy


class InventoryTests(unittest.TestCase):
    def test_reject_unowned_or_duplicate_contract(self):
        declaration = 'public static final EventContract SALE_V1 = published("Sale", "crm", KafkaTopics.SALE, Sale.class);'
        topics = 'public static final String SALE = "sale.v1";'
        self.assertEqual("crm", contracts(declaration, topics, {"crm"})["SALE"]["owner"])
        for source, owners in [(declaration, set()), (declaration * 2, {"crm"}),
                               (declaration.replace("published", "other"), {"crm"})]:
            with self.assertRaises(ValueError):
                contracts(source, topics, owners)

    def test_literal_or_unknown_listener_is_rejected(self):
        for topic in ['"unmapped"', 'KafkaTopics.UNKNOWN', '{KafkaTopics.OK, "rogue"}']:
            with self.assertRaises(ValueError):
                listeners('@KafkaListener(topics = ' + topic + ')', {"OK": {}})

    def test_entity_cannot_take_a_transport_dependency(self):
        source = 'import org.springframework.web.client.RestClient;\n@Entity\nclass Thing {}'
        with self.assertRaises(ValueError):
            inspect_java("Thing", source, False)

    def test_reject_command_side_effect_in_read_only_method(self):
        with self.assertRaises(ValueError):
            inspect_java("Reader", '@Transactional(readOnly = true) public void get() { repo.save(row); }', False)

    def test_gateway_does_not_own_business_entities(self):
        with self.assertRaises(ValueError):
            inspect_java("Deal", '@Entity\nclass Deal {}', True)


class EvidenceTests(unittest.TestCase):
    def test_required_cases_cannot_be_omitted(self):
        suite = "com.opencrm.contract.service.SubscriptionFinancialReplayTest"
        with TemporaryDirectory() as d:
            path = Path(d) / f"TEST-{suite}.xml"
            path.write_text(f'<testsuite name="{suite}"><testcase name="other"/></testsuite>')
            self.assertEqual("unverified", report_state(path, 0))

    def test_report_must_show_real_fresh_execution(self):
        with TemporaryDirectory() as d:
            path = Path(d) / "TEST-a.RuleTest.xml"
            self.assertEqual("unverified", report_state(path, 0))
            for case, expected in [("", "unverified"), ("<testcase><skipped/></testcase>", "unverified"),
                                   ("<testcase><failure/></testcase>", "failed"),
                                   ("<testcase><error/></testcase>", "failed"),
                                   ("<testcase/>", "passed")]:
                path.write_text('<testsuite name="a.RuleTest">' + case + '</testsuite>')
                self.assertEqual(expected, report_state(path, 0))
            self.assertEqual("unverified", report_state(path, path.stat().st_mtime + 10))

    def test_score_retains_unknowns_excludes_na_and_prioritizes_p0(self):
        rows = {"boundaries": ["passed"], "aggregates": ["passed", "unverified"]}
        self.assertEqual((75, "Incomplete"), score(rows, False))
        self.assertEqual((100, "Blocked"), score({"boundaries": ["passed"]}, True))
        self.assertEqual((100, "Excellent"), score({"boundaries": ["passed"]}, False))

    def test_missing_service_is_an_error(self):
        with self.assertRaises(ValueError):
            validate_policy({}, {"crm-service"})
