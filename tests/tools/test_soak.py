"""Unit tests for tools/soak.py."""
import importlib.util
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
_spec = importlib.util.spec_from_file_location("soak", ROOT / "tools" / "soak.py")
soak = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(soak)


class ParseTests(unittest.TestCase):
    def test_reads_runs_in_order_and_ignores_other_lines(self):
        out = "run 2 rss_kib 200\nwarning: something\nrun 1 rss_kib 100\n  run 3 rss_kib 300  \n"
        self.assertEqual(soak.parse_rss(out), [100, 200, 300])

    def test_empty_output(self):
        self.assertEqual(soak.parse_rss(""), [])


class EvaluateTests(unittest.TestCase):
    def test_flat_memory_after_warmup_passes(self):
        readings = [50_000, 90_000, 120_000] + [130_000] * 7
        ok, message = soak.evaluate(readings, runs=10, warmup=3, max_growth_kib=1024)
        self.assertTrue(ok, message)
        self.assertIn("growth 0 KiB", message)

    def test_steady_growth_fails(self):
        readings = [100_000 + 1_000 * i for i in range(50)]
        ok, message = soak.evaluate(readings, runs=50, warmup=5, max_growth_kib=8192)
        self.assertFalse(ok)
        self.assertIn("growth 44000 KiB", message)

    def test_growth_at_the_limit_passes(self):
        ok, _ = soak.evaluate([1, 10, 10 + 8192], runs=3, warmup=1, max_growth_kib=8192)
        self.assertTrue(ok)

    def test_missing_readings_fail(self):
        ok, message = soak.evaluate([1, 2], runs=3, warmup=1, max_growth_kib=10)
        self.assertFalse(ok)
        self.assertIn("expected 3 readings, got 2", message)

    def test_unreadable_rss_fails(self):
        ok, _ = soak.evaluate([1, -1, 2], runs=3, warmup=1, max_growth_kib=10)
        self.assertFalse(ok)

    def test_warmup_must_leave_runs(self):
        ok, message = soak.evaluate([1, 2], runs=2, warmup=2, max_growth_kib=10)
        self.assertFalse(ok)
        self.assertIn("warm-up", message)


class MainTests(unittest.TestCase):
    def test_bad_run_count_is_a_usage_error(self):
        self.assertEqual(soak.main(["--pslice", "x", "--runs", "1", "model.stl"]), 2)

    def test_missing_pslice_is_a_usage_error(self):
        self.assertEqual(soak.main(["--pslice", "/nonexistent/pslice", "model.stl"]), 2)


if __name__ == "__main__":
    unittest.main()
