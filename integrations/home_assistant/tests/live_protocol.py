"""Live protocol checks against a real isolated Home Assistant instance.

Run with CHRONOS_HA_URL and CHRONOS_HA_TOKEN set. The selected script must
exist in the integration allowlist. No fake HA objects or mocked endpoints.
"""
from __future__ import annotations

import json
import os
import unittest
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timedelta, timezone


class LiveProtocolTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.base = os.environ["CHRONOS_HA_URL"].rstrip("/")
        cls.token = os.environ["CHRONOS_HA_TOKEN"]
        cls.script = os.environ["CHRONOS_HA_SCRIPT"]
        cls.installation = f"live-test-{uuid.uuid4()}"
        cls.alarm_id = 741203
        cls.coverage = (datetime.now(timezone.utc) + timedelta(days=30)).isoformat()
        cls.at_utc = (datetime.now(timezone.utc) + timedelta(days=2)).replace(second=0, microsecond=0)

    def request(self, path: str, body: dict | None = None, token: str | None = None):
        headers = {"Accept": "application/json"}
        credential = self.token if token is None else token
        if credential:
            headers["Authorization"] = f"Bearer {credential}"
        data = json.dumps(body).encode() if body is not None else None
        if data:
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(self.base + path, data=data, headers=headers)
        with urllib.request.urlopen(request, timeout=15) as response:
            return response.status, json.loads(response.read())

    def snapshot(self, revision: int, *, deleted=False, offset=0):
        return {
            "installation_id": self.installation,
            "alarm_id": self.alarm_id,
            "revision": revision,
            "deleted": deleted,
            "coverage_until": self.coverage,
            "instances": [] if deleted else [{
                "at_utc": self.at_utc.isoformat(),
                "entity_id": self.script,
                "offset_minutes": offset,
            }],
        }

    def post(self, payload):
        return self.request("/api/chronos_alarm/snapshots", payload)[1]

    def test_authentication_allowlist_versions_retransmit_and_tombstone(self):
        with self.assertRaises(urllib.error.HTTPError) as unauthorized:
            self.request("/api/chronos_alarm/scripts", token="")
        self.assertEqual(unauthorized.exception.code, 401)
        _, scripts = self.request("/api/chronos_alarm/scripts")
        self.assertIn(self.script, {item["entity_id"] for item in scripts})
        too_far = self.snapshot(1)
        too_far["coverage_until"] = (datetime.now(timezone.utc) + timedelta(days=31)).isoformat()
        with self.assertRaises(urllib.error.HTTPError) as out_of_window:
            self.request("/api/chronos_alarm/snapshots", too_far)
        self.assertEqual(out_of_window.exception.code, 400)

        first = self.snapshot(1)
        response = self.post(first)
        self.assertTrue(response["accepted"])
        self.assertEqual(response["revision"], 1)
        self.assertTrue(self.post(first)["accepted"], "same revision retransmission must be idempotent")

        newer = self.snapshot(2, offset=-15)
        self.assertEqual(self.post(newer)["revision"], 2)
        stale = self.post(self.snapshot(1))
        self.assertFalse(stale["accepted"])
        self.assertEqual(stale["revision"], 2, "old revision must not roll back stored state")

        forbidden = self.snapshot(3)
        forbidden["instances"][0]["entity_id"] = "script.not_in_allowlist"
        with self.assertRaises(urllib.error.HTTPError) as rejected:
            self.request("/api/chronos_alarm/snapshots", forbidden)
        self.assertEqual(rejected.exception.code, 400)

        deleted = self.snapshot(3, deleted=True)
        result = self.post(deleted)
        self.assertTrue(result["accepted"])
        self.assertTrue(result["deleted"])
        self.assertEqual(result["revision"], 3)
        stale_after_delete = self.post(newer)
        self.assertFalse(stale_after_delete["accepted"])
        self.assertTrue(stale_after_delete["deleted"], "stale resend must not resurrect a tombstone")


if __name__ == "__main__":
    unittest.main()
