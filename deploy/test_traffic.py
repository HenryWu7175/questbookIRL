"""Rehearse staging traffic changes without contacting Google Cloud."""
import json
import unittest
from unittest.mock import patch, call

import traffic


class TrafficTest(unittest.TestCase):
    old = "questbook-staging-raaaaaaaaaaaa"
    new = "questbook-staging-rbbbbbbbbbbbb"
    url = "https://staging.run.app"
    candidate = "https://candidate.run.app"

    def state(self, current):
        return json.dumps({"status": {"url": self.url, "traffic": [
            {"revisionName": current, "percent": 100},
            {"revisionName": self.new, "url": self.candidate},
            {"revisionName": self.old, "url": "https://old.run.app"},
        ]}})

    @patch("traffic.run")
    @patch("traffic.check")
    def test_failed_smoke_restores_previous_revision(self, check, run):
        run.return_value = self.state(self.old)
        check.side_effect = [None, RuntimeError("bad post-deploy health")]
        with patch("traffic.login", return_value="fixture"), patch("traffic.logout"):
            with self.assertRaises(RuntimeError):
                traffic.release("promote", self.new)
        self.assertEqual(run.call_args_list[1:], [
            call("update-traffic", traffic.SERVICE, "--to-revisions=" + rev + "=100")
            for rev in (self.new, self.old)
        ])

    @patch("traffic.run")
    @patch("traffic.check")
    def test_failed_candidate_leaves_traffic_untouched(self, check, run):
        run.return_value = self.state(self.old)
        check.side_effect = RuntimeError("authentication failed")
        with patch("traffic.login", return_value="fixture"), patch("traffic.logout"):
            with self.assertRaises(RuntimeError):
                traffic.release("promote", self.new)
        self.assertEqual(run.call_count, 1)

    @patch("traffic.run")
    @patch("traffic.check")
    def test_rollback_checks_target_and_service(self, check, run):
        run.return_value = self.state(self.new)
        traffic.release("rollback", self.old)
        run.assert_called_with("update-traffic", traffic.SERVICE, "--to-revisions=" + self.old + "=100")
        self.assertEqual(check.call_count, 2)

    def test_no_token_forwarding(self):
        with self.assertRaises(ValueError):
            traffic.probe("https://untrusted.example", "me", 200, "fixture")

    @patch("traffic.probe")
    def test_promotion_checks_anonymous_and_authenticated_access(self, probe):
        probe.side_effect = [{"status": "UP"}, {}, {}, {}, {"id": "12345678-abcd-4321-9876-123456789abc"}]
        traffic.check(self.url, "fixture")
        self.assertEqual(probe.call_args_list, [
            call(self.url, "health", 200),
            call(self.url, "me", 401),
            call(self.url, "me", 401, "invalid"),
            call(self.url, "pages", 401),
            call(self.url, "me", 200, "fixture"),
        ])


if __name__ == "__main__":
    unittest.main()
