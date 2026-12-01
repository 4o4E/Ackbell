"""Ackbell Alarm custom integration: authenticated, revisioned phone snapshots."""
from __future__ import annotations

import asyncio
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.event import async_track_point_in_utc_time
from homeassistant.helpers.storage import Store
from homeassistant.util import dt as dt_util

DOMAIN = "chronos_alarm"
PLATFORMS: list[str] = []
STORAGE_VERSION = 1


@dataclass(frozen=True)
class Instance:
    at_utc: datetime
    entity_id: str
    offset_minutes: int


@dataclass(frozen=True)
class Snapshot:
    installation_id: str
    alarm_id: int
    revision: int
    deleted: bool
    coverage_until: datetime
    instances: tuple[Instance, ...]


def normalize_snapshot(payload: dict[str, Any], allowed: set[str]) -> Snapshot:
    """Validate and canonicalize untrusted authenticated API data."""
    installation_id = payload["installation_id"]
    if not isinstance(installation_id, str) or not installation_id or len(installation_id) > 128:
        raise ValueError("installation_id must be a non-empty string up to 128 characters")
    alarm_id, revision = payload["alarm_id"], payload["revision"]
    if isinstance(alarm_id, bool) or not isinstance(alarm_id, int) or alarm_id < 0:
        raise ValueError("alarm_id must be a non-negative integer")
    if isinstance(revision, bool) or not isinstance(revision, int) or revision < 1:
        raise ValueError("revision must be a positive integer")
    deleted = payload["deleted"]
    if not isinstance(deleted, bool):
        raise ValueError("deleted must be boolean")
    coverage = dt_util.parse_datetime(payload["coverage_until"])
    if coverage is None or coverage.tzinfo is None:
        raise ValueError("coverage_until must be an ISO-8601 timezone-aware timestamp")
    coverage = coverage.astimezone(timezone.utc)
    if coverage > dt_util.utcnow() + timedelta(days=30, minutes=5):
        raise ValueError("coverage_until cannot extend beyond the 30-day snapshot window")
    raw_instances = payload["instances"]
    if not isinstance(raw_instances, list) or (deleted and raw_instances):
        raise ValueError("instances must be a list and deleted snapshots must be empty")
    instances: list[Instance] = []
    seen: set[tuple[str, datetime]] = set()
    for raw in raw_instances:
        if not isinstance(raw, dict):
            raise ValueError("each instance must be an object")
        entity_id, offset = raw["entity_id"], raw["offset_minutes"]
        at_utc = dt_util.parse_datetime(raw["at_utc"])
        if entity_id not in allowed:
            raise ValueError(f"script is not in the configured allowlist: {entity_id}")
        if isinstance(offset, bool) or not isinstance(offset, int) or not -1440 <= offset <= 1440:
            raise ValueError("offset_minutes must be an integer from -1440 to 1440")
        if at_utc is None or at_utc.tzinfo is None:
            raise ValueError("at_utc must be an ISO-8601 timezone-aware timestamp")
        instant = at_utc.astimezone(timezone.utc)
        key = (entity_id, instant)
        if key in seen:
            raise ValueError("duplicate script instance")
        seen.add(key)
        instances.append(Instance(instant, entity_id, offset))
    return Snapshot(installation_id, alarm_id, revision, deleted,
                    coverage, tuple(instances))


class ChronosStore:
    """Persistent snapshot revisions/tombstones and restart-safe future schedule."""
    def __init__(self, hass: HomeAssistant) -> None:
        self.hass = hass
        self.store = Store(hass, STORAGE_VERSION, f"{DOMAIN}.snapshots")
        self.data: dict[str, Any] = {"snapshots": {}, "executed": []}
        self.lock = asyncio.Lock()
        self.unsubscribers: dict[str, list[Any]] = {}

    async def async_load(self) -> None:
        saved = await self.store.async_load()
        if saved:
            self.data = saved
        now = dt_util.utcnow()
        for key, stored in self.data["snapshots"].items():
            coverage = dt_util.parse_datetime(stored["coverage_until"])
            if stored["deleted"] or coverage is None or coverage <= now:
                continue
            for item in stored["instances"]:
                at_utc = dt_util.parse_datetime(item["at_utc"])
                if at_utc is None or at_utc >= coverage:
                    continue
                execution = at_utc + timedelta(minutes=item["offset_minutes"])
                if now < execution < coverage:
                    self._schedule(key, stored["revision"], item, execution)

    async def async_accept(self, snapshot: Snapshot) -> tuple[bool, dict[str, Any]]:
        async with self.lock:
            key = f"{snapshot.installation_id}:{snapshot.alarm_id}"
            current = self.data["snapshots"].get(key)
            if current and snapshot.revision < current["revision"]:
                return False, current
            serial = {
                "installation_id": snapshot.installation_id,
                "alarm_id": snapshot.alarm_id,
                "revision": snapshot.revision,
                "deleted": snapshot.deleted,
                "coverage_until": snapshot.coverage_until.isoformat(),
                "instances": [{"at_utc": x.at_utc.isoformat(), "entity_id": x.entity_id,
                               "offset_minutes": x.offset_minutes} for x in snapshot.instances],
            }
            if current and snapshot.revision == current["revision"]:
                if serial != current:
                    raise ValueError("revision already exists with different content")
                return True, current
            self._cancel(key)
            # 锁内先持久化再确认/注册任务，避免并发版本重排导致旧revision被确认。
            self.data["snapshots"][key] = serial
            await self.store.async_save(self.data)
            now = dt_util.utcnow()
            if not snapshot.deleted and snapshot.coverage_until > now:
                for item in serial["instances"]:
                    at_utc = dt_util.parse_datetime(item["at_utc"])
                    if at_utc is None or at_utc >= snapshot.coverage_until:
                        continue
                    execution = at_utc + timedelta(minutes=item["offset_minutes"])
                    if now < execution < snapshot.coverage_until:
                        self._schedule(key, snapshot.revision, item, execution)
            return True, serial

    def _script_allowed(self, entity_id: str) -> bool:
        return any(
            entity_id in entry.options.get("allowed_scripts", entry.data.get("allowed_scripts", []))
            for entry in self.hass.config_entries.async_entries(DOMAIN)
        )

    def _schedule(self, key: str, revision: int, item: dict[str, Any], when: datetime) -> None:
        ident = f"{key}:{revision}:{item['at_utc']}:{item['entity_id']}"

        async def fire(_now: datetime) -> None:
            # 与快照更新共用锁，防止旧revision在更新持久化后才发起脚本调用。
            async with self.lock:
                latest = self.data["snapshots"].get(key)
                coverage = dt_util.parse_datetime(latest["coverage_until"]) if latest else None
                now = dt_util.utcnow()
                if (not latest or latest["revision"] != revision or latest["deleted"] or
                        coverage is None or coverage <= now or when >= coverage or
                        ident in self.data["executed"] or not self._script_allowed(item["entity_id"])):
                    return
                # 先保存执行身份再调用服务；设备调用窗口仍不承诺严格恰好一次。
                self.data["executed"].append(ident)
                self.data["executed"] = self.data["executed"][-10000:]
                await self.store.async_save(self.data)
                latest = self.data["snapshots"].get(key)
                coverage = dt_util.parse_datetime(latest["coverage_until"]) if latest else None
                if (not latest or latest["revision"] != revision or latest["deleted"] or
                        coverage is None or coverage <= dt_util.utcnow() or when >= coverage or
                        not self._script_allowed(item["entity_id"])):
                    return
                # 锁保持至HA接收服务调用，修改快照只能在此调用开始后生效。
                await self.hass.services.async_call(
                    "script", "turn_on", {"entity_id": item["entity_id"]}, blocking=False)

        self.unsubscribers.setdefault(key, []).append(
            async_track_point_in_utc_time(self.hass, fire, when))

    def _cancel(self, key: str) -> None:
        for unsub in self.unsubscribers.pop(key, []):
            unsub()


async def async_setup(hass: HomeAssistant, config: dict[str, Any]) -> bool:
    from .api import async_register_views
    async_register_views(hass)
    return True


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    store = ChronosStore(hass)
    await store.async_load()
    hass.data.setdefault(DOMAIN, {})[entry.entry_id] = store
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)
    return True


async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    store = hass.data[DOMAIN].pop(entry.entry_id)
    for key in list(store.unsubscribers):
        store._cancel(key)
    return await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
