import unittest

from readiness import summarize


class ReadinessTest(unittest.TestCase):
    def test_nearest_rank_percentiles_and_correlation_count(self):
        result = summarize([(ms, ms <= 95) for ms in range(100, 0, -1)])
        self.assertEqual((50, 95, 99, 95),
                         tuple(result[key] for key in ("p50_ms", "p95_ms", "p99_ms", "correlated")))

    def test_empty_or_over_budget_is_not_success(self):
        with self.assertRaises(ValueError):
            summarize([])
        with self.assertRaises(ValueError):
            summarize([(25, False), (50, True)], 49)
        self.assertEqual(50, summarize([(50, True)], 50)["p95_ms"])
