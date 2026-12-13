import re
import unittest
from pathlib import Path

import http_inventory as http


class HttpInventoryTests(unittest.TestCase):
    def test_rejects_unclassified_client_and_dynamic_path(self):
        with self.assertRaisesRegex(ValueError, 'Unclassified'):
            http.check_client(Path('new-service/src/main/java/New.java'), 'WebClient.builder()')
        with self.assertRaisesRegex(ValueError, 'Unresolved'):
            http.calls('Client', 'return client.get().uri(dynamic).retrieve();')

    def test_expands_branches_and_ignores_comments(self):
        source = '''
            // client.get().uri("/api/v1/not-a-call").retrieve()
            return client.get().uri(n ? "/api/v1/a" : "/api/v1/b").retrieve();
        '''
        self.assertEqual([row['path'] for row in http.calls('Client', http.code(source))],
                         ['/api/v1/a', '/api/v1/b'])

    def test_cycle_is_directional_and_conditional(self):
        edges = [('a', 'b'), ('b', 'c')]
        self.assertEqual(http.cycles(edges), [])
        self.assertEqual(http.cycles(edges + [('c', 'a'), ('a', 'a'), ('c', 'a')]),
                         [['a', 'a'], ['a', 'b', 'c', 'a']])

    def test_unknown_verbs_paths_and_missing_query_fail(self):
        operations = {'/api/v1/books/{id}': {'get': {'operationId': 'book',
            'parameters': [{'in': 'query', 'required': True, 'name': 'asOf'}]}}}
        for method, path, query in [('POST', '/api/v1/books/{id}', ['asOf']),
                                    ('GET', '/api/v1/books/recent', ['asOf']),
                                    ('GET', '/api/v1/books/{id}', [])]:
            with self.assertRaises(ValueError):
                http.provider(operations, method, path, query)
        self.assertEqual(http.provider(operations, 'GET', '/api/v1/books/{bookId}', ['asOf'])['operationId'], 'book')

    def test_inventory_resolves_alternate_handlers_and_default_url_cycles(self):
        snapshot = http.http_inventory()
        operations = {row['path']: row for row in snapshot['operations']}
        self.assertEqual(operations['/api/v1/assets']['provider']['operationId'], 'AssetQueryController_installedBase')
        self.assertEqual(operations['/api/v1/configuration/validate']['provider']['service'], 'configuration-engine')
        self.assertIn(['approval-routing', 'quote-service', 'approval-routing'], snapshot['default_url_cycles'])
        conditional = ['approval-routing', 'contract-asset-management', 'approval-routing']
        self.assertNotIn(conditional, snapshot['default_url_cycles'])
        self.assertIn(conditional, snapshot['all_url_cycles'])
        self.assertTrue(all(row['connect_seconds'] and row['read_seconds'] for row in snapshot['clients'].values()))

    def test_wrong_port_and_missing_interceptor_are_rejected(self):
        file, = http.SERVICES.glob('pricing-service/src/main/java/**/RestPriceBookAsOfClient.java')
        text = http.code(file.read_text())
        def check(changed):
            name = ('pricing-service', file.stem)
            return http.transport(name[0], name[1], 'restClient', changed, {name: (file, changed)})

        with self.assertRaisesRegex(ValueError, 'expected pricebook-service'):
            check(re.sub(r'@Value\("[^"]+"\)', '@Value("${opencrm.services.pricebook.url:http://localhost:8083}")', text))
        with self.assertRaisesRegex(ValueError, 'outbound auth'):
            check(text.replace('serviceToken()', 'other()'))

    def test_baseline_rejects_transport_or_edge_drift(self):
        for change in [{'auth': 'user'}, {'timeout': 1}, {'retry': True}, {'path': '/other'}]:
            with self.assertRaisesRegex(ValueError, 'drift'):
                http.verify({'calls': [{}]}, {'calls': [change]})


if __name__ == '__main__':
    unittest.main()
