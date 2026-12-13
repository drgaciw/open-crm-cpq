import unittest
from pathlib import Path

from architecture import inspect_reactor, validate, verify_artifacts

ROOT = Path(__file__).resolve().parents[2]


class ArchitectureTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.modules = inspect_reactor(ROOT)

    def test_reactor_is_governed(self):
        self.assertEqual([], validate(self.modules))

    def test_missing_http_timeouts_fail(self):
        bad = {**self.modules, 'crm-service': {**self.modules['crm-service'], 'unbounded': ['Example.java:1']}}
        self.assertTrue(any('unbounded' in issue for issue in validate(bad)))

    def test_service_dependencies_and_cycles_are_detected(self):
        bad = {name: dict(row) for name, row in self.modules.items()}
        bad['crm-service']['libraries'] = ['pricing-service']
        bad['pricing-service']['libraries'] = ['crm-service']
        findings = validate(bad)
        self.assertTrue(any('service dependency' in issue for issue in findings))
        self.assertTrue(any('cycle' in issue for issue in findings))

    def test_foreign_domain_rejected_even_if_pom_hides_it(self):
        bad = {**self.modules, 'common': {**self.modules['common'], 'imports': ['quote']}}
        self.assertTrue(any('foreign package' in issue for issue in validate(bad)))

    def test_reused_port_and_incomplete_package_fail(self):
        bad = {**self.modules, 'order-service': {**self.modules['order-service'], 'port': 8080}}
        self.assertTrue(any('port' in issue for issue in validate(bad)))
        self.assertTrue(verify_artifacts(Path('/missing-build'), self.modules))


class InternalContractTest(unittest.TestCase):
    def test_compiled_internal_schemas_cover_each_spring_handler(self):
        import json
        inventory = json.loads((ROOT / "docs/architecture-audit/http.json").read_text())
        directory = ROOT / "backend/contracts"
        snapshots = [directory / "authorization-service.openapi.json",
                     *sorted((directory / "internal").glob("*.openapi.json"))]
        actual = {}
        for path in snapshots:
            document = json.loads(path.read_text())
            service = document["info"]["title"]
            schemas = document["components"]["schemas"]
            self.assertTrue(schemas, path)
            for route, verbs in document["paths"].items():
                if not route.startswith("/internal/"):
                    continue
                for method, operation in verbs.items():
                    self.assertTrue(operation["responses"])
                    key = f"{service} {method.upper()} {route}"
                    self.assertNotIn(key, actual)
                    actual[key] = operation["operationId"]
        self.assertEqual({k: v["operationId"] for k, v in inventory["internal_providers"].items()}, actual)
