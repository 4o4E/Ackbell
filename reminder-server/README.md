# Ackbell reminder server

Standalone Ktor/JVM service implementing the shared `chronos.reminders` wire protocol. It stores the editable authoritative configuration in YAML and durable schedule/history/action state in SQLite. No push service or production credentials are required.

## Docker Compose

**部署**（Linux 服务器）：下载本目录的 `compose.yaml` 到独立部署目录。默认拉取 `ghcr.io/4o4e/ackbell:latest`；要固定版本可使用对应的 `vX.Y.Z` 标签。部署机不需要 Java、Gradle 或 Android SDK。

可选：从源码自行构建同名镜像（从仓库根目录运行；Windows 用 `gradlew.bat`）：

```sh
./gradlew :reminder-server:installDist
docker build -t ghcr.io/4o4e/ackbell:latest -f reminder-server/Dockerfile reminder-server/build/install/reminder-server
```

首次部署，在 `compose.yaml` 所在目录运行：

```sh
# 创建仅部署用户可读写的 .env；已有文件时拒绝覆盖。
(umask 077; set -C; printf 'CHRONOS_TOKEN=%s\n' "$(openssl rand -hex 32)" > .env)
sudo install -d -m 0700 -o 1000 -g 1000 reminder-data
docker compose up -d
```

默认只监听宿主机 `127.0.0.1:8080`，适合由同机反向代理提供 HTTPS。要让手机和 Windows 在可信局域网直连，在 `.env` 增加 `ACKBELL_BIND_ADDRESS=服务器的局域网IP`（换成实际 IP），再执行 `docker compose up -d`；可用 `ACKBELL_PORT` 更改宿主机端口。不要把明文 HTTP 暴露到公网。

客户端填写服务**根地址**（如 `https://提醒服务域名` 或 `http://192.168.1.10:8080`）、同一个 `CHRONOS_TOKEN` 的值和设备名称。手机不要填写 `localhost`，token 前不用加 `Bearer`。该 token 可读写全部提醒；轮换时更新 `.env`，重新执行 `docker compose up -d`，然后在各设备更新 token。

`./reminder-data/` 保存 `reminders.yaml`、SQLite 及其日志，重建容器复用原目录。迁移时先 `docker compose stop`，备份整个目录；`.env` 作为凭证单独保管。

## Run without Docker

Run the distribution on Java 17 or newer. Extract `reminder-server.zip`, set the variables below, and run `bin\reminder-server.bat` on Windows or `bin/reminder-server` on Linux. Keep the data directory outside the extracted application so upgrades preserve rules and history.

```powershell
$env:CHRONOS_TOKEN = '<private bearer token>'
$env:CHRONOS_DATA_DIR = 'D:\Chronos\reminders'
.\bin\reminder-server.bat
```

Environment:

| Variable | Default | Meaning |
| --- | --- | --- |
| `CHRONOS_TOKEN` | required | Bearer token; never written to YAML, database, or request logs. |
| `CHRONOS_DATA_DIR` | `./reminder-data` | Directory for persistent files. |
| `CHRONOS_REMINDER_CONFIG` | `$CHRONOS_DATA_DIR/reminders.yaml` | Authoritative editable YAML file. |
| `CHRONOS_REMINDER_DB` | `$CHRONOS_DATA_DIR/reminders.sqlite` | SQLite database; WAL is enabled. |
| `CHRONOS_HOST` | `0.0.0.0` | Ktor bind address. |
| `CHRONOS_PORT` | `8080` | Ktor port, 1–65535. |

Keep the token in a secret manager/environment injection. Terminate TLS at a trusted reverse proxy before exposing the service beyond a protected network. `/healthz` is an unauthenticated liveness endpoint; application endpoints require `Authorization: Bearer <token>`.

## Authoritative YAML

The service creates an empty YAML file when none exists. A populated file has this shape:

```yaml
version: 0
devices:
  - id: phone-1
    name: Phone
rules:
  - id: morning
    title: Morning check
    body: Remember your medicine
    at: 1800000000000
    interval: 86400000
    targets:
      - phone-1
    enabled: true
```

`at` is an absolute UTC epoch-millisecond base occurrence. `interval` is milliseconds (`0` means one-time; otherwise it must be at least 60,000). `interval` may be omitted (defaults to `0`); `enabled` may be omitted (defaults to `true`). Rules must target registered devices. Device IDs and rule IDs are stable identifiers, not display names.

Rules edited through `PUT /api/rules` and new device registrations are published back into this same YAML. To edit it manually, preserve valid YAML and the exact top-level `version`, `devices`, and `rules` fields; the server validates the whole file and publishes a valid semantic edit as one new configuration version on startup or the next API request. Invalid edits return `422` and do not alter SQLite state. YAML replacement uses a temporary file in the same directory and an atomic rename. YAML is replaced before the SQLite transaction; after a process crash, startup reconciles a valid YAML edit against the last committed database version.

## HTTP API

Both request endpoints accept UTF-8 `application/json`, require a bearer token, and enforce a 1 MiB request-body limit.

### `POST /api/sync`

```json
{
  "device": {"id":"phone-1","name":"Phone"},
  "cursor": 0,
  "items": [],
  "actions": []
}
```

First sync registers the device (and publishes the device list/configuration version if it is new). Cursor `0` requests the complete rule, device, and history snapshot; subsequent cursors receive only changed history plus rules/devices when their version changed. Responses are transaction-consistent with their cursor. History is global: any authenticated registered device can view and mark every item, including due occurrences targeted at an offline device.

Client `items` are occurrence hints only. The server derives title, body, targets, read state, and generation from the authoritative rule/history and returns that item. A missing local occurrence that no longer belongs to authoritative history is returned in `rejected`; clients should discard that temporary item/action. Valid actions always return the current authoritative item, including stale-generation acknowledgements. An action can change read state only when its generation matches. Action IDs are durable and idempotent: an identical retry is safe; reusing an ID with different contents returns `409`.

### `PUT /api/rules`

```json
{
  "version": 3,
  "rules": [
    {"id":"morning","title":"Morning check","body":"","at":1800000000000,
     "interval":86400000,"targets":["phone-1"],"enabled":true}
  ]
}
```

The submitted version must equal the current configuration version; a stale version returns `409`. Rules are validated as a complete set and either wholly published or rejected. Success returns `204 No Content`. An unchanged rule set is a no-op. Changed rule revisions are retained in SQLite so due occurrences from prior revisions can still be materialized; unchanged rules are not rewritten or rescanned from the beginning.

## Persistence and history

SQLite stores current configuration, immutable rule revisions with occurrence scan cursors, materialized items, cursor change events, and idempotent actions. Due history is materialized for all target sets regardless of which device happens to sync. Occurrence identity is `(ruleId, at)`; item display/content/targets are frozen when the server materializes it. Read changes increment generation, so old acknowledgements after restart or reopen cannot overwrite newer state. No history expiry is applied.

A sync batch materializes at most 10,000 not-yet-scanned occurrences and resumes from persisted scan cursors on the next sync; this bounds one request without dropping old history. Configuration and item changes are committed with their cursor events in a single SQLite transaction.

## Acceptance walkthrough

1. Start with a temporary data directory and a test token; sync a device, then use the returned config version to save a rule targeted at another registered device with a due timestamp.
2. Sync from a different registered device and confirm the response contains the server-authored due item, regardless of target device availability or forged item fields submitted by the client.
3. Mark it read, restart the server against the same files, retry the identical action, then reopen it with the current generation. Confirm generation increases and an older generation cannot change it.
4. Edit the YAML with a valid rule/device change and confirm the next sync publishes it; replace it with invalid YAML and confirm the API returns `422` while the last SQLite config/history remains intact.
5. Confirm a stale `PUT /api/rules` version returns `409`, invalid/missing local history is reported in `rejected`, and a request above 1 MiB is rejected with `413`.

From a source checkout, build the distribution with `./gradlew :reminder-server:distZip`; run the protocol integration checks with `./gradlew :reminder-server:test`.
