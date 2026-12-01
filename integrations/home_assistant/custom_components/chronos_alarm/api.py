"""Authenticated HTTP API for Chronos phone snapshots and allowlisted scripts."""
from __future__ import annotations

from datetime import timezone
from typing import Any

from aiohttp import web
from homeassistant.components.http import HomeAssistantView
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant

from . import DOMAIN, ChronosStore, normalize_snapshot


class ScriptsView(HomeAssistantView):
    url = "/api/chronos_alarm/scripts"
    name = "api:chronos_alarm:scripts"
    requires_auth = True

    def __init__(self, hass: HomeAssistant) -> None:
        self.hass = hass

    async def get(self, request: web.Request) -> web.Response:
        result = []
        for entry in self.hass.config_entries.async_entries(DOMAIN):
            allowed = set(entry.options.get("allowed_scripts", entry.data.get("allowed_scripts", [])))
            for entity_id in sorted(allowed):
                state = self.hass.states.get(entity_id)
                result.append({"entity_id": entity_id, "name": state.name if state else entity_id})
        return self.json(result)


class SnapshotView(HomeAssistantView):
    url = "/api/chronos_alarm/snapshots"
    name = "api:chronos_alarm:snapshots"
    requires_auth = True

    def __init__(self, hass: HomeAssistant) -> None:
        self.hass = hass

    async def post(self, request: web.Request) -> web.Response:
        try:
            payload: Any = await request.json()
            if not isinstance(payload, dict):
                raise ValueError("request body must be a JSON object")
            allowed = set()
            for entry in self.hass.config_entries.async_entries(DOMAIN):
                allowed.update(entry.options.get("allowed_scripts", entry.data.get("allowed_scripts", [])))
            snapshot = normalize_snapshot(payload, allowed)
            store: ChronosStore | None = next(iter(self.hass.data.get(DOMAIN, {}).values()), None)
            if store is None:
                raise ValueError("Ackbell Alarm integration is not loaded")
            accepted, current = await store.async_accept(snapshot)
            return self.json({"accepted": accepted, "alarm_id": snapshot.alarm_id,
                              "revision": current["revision"], "deleted": current["deleted"],
                              "coverage_until": current["coverage_until"], "status": "synced"})
        except (KeyError, TypeError, ValueError) as err:
            return self.json_message(str(err), status_code=400)


def async_register_views(hass: HomeAssistant) -> None:
    hass.http.register_view(ScriptsView(hass))
    hass.http.register_view(SnapshotView(hass))
