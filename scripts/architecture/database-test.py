"""Focused regression checks for the ADR-008 gate. Run from repository root."""
import sys
import unittest
from pathlib import Path
from unittest.mock import patch

sys.dont_write_bytecode = True
import database


def configuration(service):
    return (Path('backend/services') / service / 'src/main/resources/application.yml').read_text()


class BoundaryTest(unittest.TestCase):
    def test_current_profiles(self):
        for name, schema in database.SERVICES.items():
            with self.subTest(name=name):
                self.assertEqual([], list(database.check_config(name, schema, configuration(name), [])))

    def test_mismatched_configuration(self):
        original = configuration('crm-service')
        for key, override in [('currentSchema=crm', 'currentSchema=quote'),
                              ('DB_NAME:opencrm', 'DB_NAME:other'),
                              ('ddl-auto: validate', 'ddl-auto: create'),
                              ('"[default_schema]": crm', '"[default_schema]": quote'),
                              ('schemas: crm', 'schemas: quote'),
                              ('classpath:db/migration', 'classpath:another/path')]:
            with self.subTest(key=key):
                issues = database.check_config('crm-service', 'crm', original.replace(key, override), [])
                self.assertTrue(list(issues))

    def test_profile_and_compose_overrides(self):
        base = configuration('product-service')
        invalid = '\n---\nspring:\n  flyway:\n    baseline-on-migrate: true'
        self.assertTrue(list(database.check_config('product-service', 'product', base + invalid, [])))
        for name in ['SPRING_FLYWAY_SCHEMAS', 'DB_NAME', 'SPRING_DATASOURCE_URL']:
            env = [('services.product-service.environment.' + name, 'other')]
            self.assertTrue(list(database.check_config('product-service', 'product', base, env)))

    def test_pricebook_consumer_has_no_history(self):
        invalid = configuration('pricebook-service').replace('enabled: false', 'enabled: true')
        self.assertTrue(list(database.check_config('pricebook-service', 'pricing', invalid, [])))
        self.assertTrue(list(database.check_versions('pricebook-service', [Path('V1__prices.sql')])))

    def test_versions_match_flyway_semantics(self):
        original = Path('V1_2__first.sql')
        for other in ['V1.2.0__again.sql', 'V01_2__again.sql', 'v2__ignored.sql']:
            self.assertTrue(list(database.check_versions('pricing-service', [original, Path(other)])))
        self.assertEqual([], list(database.check_versions('pricing-service', [original, Path('V1_3__ok.sql')])))

    def test_cross_schema_access(self):
        for text in ['select 1 FROM "quote"."quotes"', 'join\nproduct.products p on true',
                     'references crm.leads(id)', 'SET search_path TO pricing, public;',
                     '@Table(name="quotes", schema = "quote")', 'CREATE SCHEMA unexpected',
                     'ALTER TABLE IF EXISTS quote.quotes ADD COLUMN bad text']:
            with self.subTest(text=text):
                self.assertTrue(list(database.sql_violations('pricing', text)))
        local = '-- from quote.quotes\n select * from pricing.products; SET search_path TO pricing;'
        self.assertEqual([], list(database.sql_violations('pricing', local)))

    def test_exception_never_covers_new_references(self):
        path = Path('backend/services') / next(iter(database.KNOWN_SQL))
        read = Path.read_text

        def inject(file):
            return read(file) + ('\nSELECT * FROM crm.leads;' if file == path else '')

        with patch.object(Path, 'read_text', inject):
            self.assertIn(f'{path}: foreign SQL schema crm', list(database.audit()))


if __name__ == '__main__':
    unittest.main()
