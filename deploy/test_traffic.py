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

    @patch("traffic.time.sleep")
    @patch("traffic.subprocess.check_output")
    def test_automatic_release_waits_for_older_build_only(self, listing, sleep):
        builds = [{"id": str(i), "createTime": f"2026-12-18T07:00:0{i}Z",
                   "substitutions": {"_DEPLOY": "true"}, "status": "WORKING"} for i in range(3)]
        first = json.dumps(builds)
        builds[0]["status"] = "SUCCESS"
        listing.side_effect = [first, json.dumps(builds), "[]"]
        traffic.wait_for_turn("1")
        sleep.assert_called_once_with(15)
        with self.assertRaisesRegex(RuntimeError, "release order"):
            traffic.wait_for_turn("missing")

    def state(self, current):
        return json.dumps({"status": {"url": self.url, "latestReadyRevisionName": self.new, "traffic": [
            {"revisionName": current, "percent": 100},
            {"revisionName": self.new, "url": self.candidate},
            {"revisionName": self.old, "url": "https://old.run.app"},
        ]}})

    @patch("traffic.run")
    @patch("traffic.check")
    def test_failed_smoke_restores_previous_revision(self, check, run):
        run.return_value = self.state(self.old)
        check.side_effect = [None, RuntimeError("bad post-deploy health"), None]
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

    @patch("traffic.login", side_effect=AssertionError("CI must not sign in"))
    @patch("traffic.run")
    @patch("traffic.check")
    @patch("traffic.check_portal")
    def test_auto_switches_only_after_checks_and_restores_on_portal_failure(self, portal, check, run, login):
        run.return_value = self.state(self.old)
        portal.side_effect = [None, RuntimeError("portal unavailable")]
        with self.assertRaisesRegex(RuntimeError, "portal unavailable"):
            traffic.release("auto", self.new)
        self.assertEqual(portal.call_args_list, [call(self.candidate), call(self.url)])
        self.assertEqual(run.call_args_list[1:], [
            call("update-traffic", traffic.SERVICE, "--to-revisions=" + rev + "=100")
            for rev in (self.new, self.old)
        ])
        check.assert_called_with(self.url)

    @patch("traffic.run")
    @patch("traffic.check")
    @patch("traffic.check_portal")
    def test_automatic_release_probes_both_urls(self, portal, check, run):
        run.return_value = self.state(self.old)
        traffic.release("auto", self.new)
        self.assertEqual(portal.call_args_list, [call(self.candidate), call(self.url)])
        self.assertEqual(check.call_args_list, [call(self.candidate, None), call(self.url, None)])
        run.assert_called_with("update-traffic", traffic.SERVICE, "--to-revisions=" + self.new + "=100")

    @patch("traffic.run")
    @patch("traffic.check")
    @patch("traffic.check_portal")
    def test_auto_refuses_stale_revision_and_split_traffic(self, portal, check, run):
        run.return_value = self.state(self.new)
        with self.assertRaisesRegex(RuntimeError, "stale"):
            traffic.release("auto", self.old)
        run.return_value = self.state(self.old).replace('"percent": 100', '"percent": 50')
        with self.assertRaisesRegex(RuntimeError, "split"):
            traffic.release("auto", self.new)
        self.assertTrue(all(args[0][0] == "describe" for args in run.call_args_list))

    @patch("traffic.probe")
    def test_promotion_checks_anonymous_and_authenticated_access(self, probe):
        probe.side_effect = [{"status": "UP"}, {}, {}, {}, {}, {"id": "12345678-abcd-4321-9876-123456789abc"}]
        traffic.check(self.url, "fixture")
        self.assertEqual(probe.call_args_list, [
            call(self.url, "health", 200),
            call(self.url, "me", 401),
            call(self.url, "me", 401, "invalid"),
            call(self.url, "pages", 401),
            call(self.url, "me/pages", 401),
            call(self.url, "me", 200, "fixture"),
        ])


if __name__ == "__main__":
    unittest.main()
