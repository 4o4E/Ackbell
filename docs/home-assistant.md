# Ackbell Alarm Home Assistant 集成

本目录实现 `chronos_alarm` 自定义集成及 Android 同步协议接收端。它只执行用户在 HA 配置流程中明确允许的 `script.*` 实体；手机不能提交服务名、模板、任意实体或脚本代码。生产 HA/WOL 不属于本指南的测试目标。

## 协议 v1

HA HTTP API 强制 `requires_auth=True`，客户端使用 HA Long-Lived Access Token 的 `Authorization: Bearer <token>`：

- `GET /api/chronos_alarm/scripts` → `[{"entity_id":"script...","name":"..."}]`，只列出配置流程允许的脚本。
- `POST /api/chronos_alarm/snapshots`：

```json
{
  "installation_id": "stable-install-uuid",
  "alarm_id": 7,
  "revision": 12,
  "deleted": false,
  "coverage_until": "2026-11-26T08:00:00Z",
  "instances": [
    {"at_utc":"2026-10-28T07:00:00Z","entity_id":"script.wake_house","offset_minutes":-10}
  ]
}
```

所有时间戳为带时区 ISO-8601；Android/core 内部的快照时间是 Unix epoch millis，wire 转为 UTC。一个实例和脚本组合的执行时刻为 `at_utc + offset_minutes`，偏移绝对分钟可跨午夜（例如 00:05 加 -10 分钟为前一日 23:55），HA 不二次计算闹钟规则或日历。基础实例和最终执行时刻都必须严格早于 `coverage_until`，最终执行时刻必须仍在未来；快照过期不补跑。删除用 `deleted:true, instances:[]` tombstone。

HA 按 `installation_id:alarm_id` 持久化完整快照、revision、覆盖边界、删除标记和执行身份。高 revision 原子替换当前安排并取消旧回调；相同 revision/相同内容为幂等重传，同 revision 不同内容返回 HTTP 400；低 revision 不改变数据/任务，响应 `accepted:false` 并回传当前revision和删除状态。响应格式为 `{"accepted":true,"alarm_id":7,"revision":12,"deleted":false,"coverage_until":"...","status":"synced"}`。只有 accepted 且响应 revision 与请求一致才能确认手机 outbox；版本过旧的响应不能确认更新版本。

重启时集成从 HA Store 恢复，只重新安排未来且未过 coverage 的任务。每个执行身份由 installation/alarm/revision/实例/脚本确定，重传不重复安排；触发前再次检查当前 revision，并持久化执行身份。HA 崩溃和设备动作之间不能实现严格 exactly-once：记录执行与调用脚本存在不可原子化窗口，不声称完全一次。已调用的设备动作无法通过后续取消撤回。

HA 拒绝超过当前时刻 30 天加 5 分钟容差的 coverage，避免已认证客户端意外建立无限远安排。
## 安装到隔离 Home Assistant

前提：Home Assistant Core 2026.10.4（Python 3.14.2 或兼容发行构建）、隔离配置目录、一个用于验证的无副作用脚本实体。测试不得连接用户生产 HA、巴法云或 WOL。

1. 将仓库中的 [chronos_alarm 集成目录](../integrations/home_assistant/custom_components/chronos_alarm) 整目录复制到隔离配置目录的 `custom_components/chronos_alarm/`。不要把 HA 配置/令牌放进本仓库。
2. 重启隔离 HA，在 **设置 → 设备与服务 → 添加集成** 搜索 **Ackbell Alarm**。
3. 在集成选项中勾选明确用于验收的 `script.*` 实体。集成拒绝不在该允许列表中的实体。修改允许列表后重新载入集成。
4. 为隔离实例生成专用的 HA Long-Lived Access Token；只临时传入环境变量，不写入仓库或工作区文件。Android 地址可配置 HTTPS 或用户明确选择的局域网 HTTP；HTTPS 推荐。HTTP 会使 Authorization Bearer Token 在网络中明文传输，不要在公共网络使用。Android 偏好文件由 Keystore 加密并应从云备份/设备迁移排除。

```sh
export CHRONOS_HA_URL='http://127.0.0.1:18123'
read -rs -p '隔离实例访问令牌：' CHRONOS_HA_TOKEN
export CHRONOS_HA_TOKEN
export CHRONOS_HA_SCRIPT='script.chronos_verify'
python -m unittest integrations.home_assistant.tests.live_protocol
```

若隔离 HA 使用自签名 TLS 证书，先配置受信 CA/证书，不要通过关闭 TLS 验证绕过身份校验。测试会验证未认证请求被拒绝、允许列表、当前 revision 接受、重传幂等、旧版本不回退、非法脚本拒绝及 tombstone 不复活。环境变量离开 shell 前清除。

## 真实执行/重启验收

在隔离 HA 中创建计数器 `counter.chronos_runs` 和脚本 `script.chronos_verify`，脚本仅调用 `counter.increment` 增加该计数器，不连接生产设备。通过手机连接同一实例，写入未来几分钟的安排并确认 HA 持久化；观察计数器实际增加一次，再调整响铃时间验证旧任务取消；删除关联并同步验证任务撤销；在未来安排触发前重启 HA，验证恢复后按时执行。跨午夜偏移应核对基础实例日期、最终执行时间及脚本的 `last_triggered`，过期安排重启后不得执行。不要用生产 HA/WOL 测试代替隔离验收。

## 边界与运维

手机离线修改立即影响手机本地响铃，但 HA 继续执行最后已确认的有效安排；应用必须显示未同步。WorkManager 仅在联网后补齐完整未来30天快照，且每日由 Core 产生新 revision 更新 coverage。认证失败通过 Android 状态/通知提示，不重试无效令牌且不影响本地响铃。Android 不保存巴法云密钥。隔离验证完成后删除临时 token，并清理隔离 HA 数据目录。

生产接入时，将已有巴法云虚拟开关/WOL操作放入 HA 脚本并加入允许列表，再在手机对应闹钟中关联该脚本。联动范围由每个闹钟的关联列表决定；不会修改其他小爱音响定时任务或米家内部自动化。

手机“断开连接”只删除本机凭证，HA 已确认的有效安排仍会执行。停止联动应先删除关联并确认同步成功，再删除凭证。
