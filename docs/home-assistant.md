# Ackbell 与 Home Assistant 联动

Ackbell 后端在到点时调用允许关联的 HA 脚本。HA 中的米家、巴法云虚拟开关及 WOL 脚本保持原样，不需要给 Windows 或 Android 写入 HA 凭证。

## 配置

在服务部署目录的 `.env` 填写 `CHRONOS_HA_URL`、`CHRONOS_HA_TOKEN` 和 `CHRONOS_HA_ACTIONS`。最后一项是逗号分隔的 HA 脚本实体（如 `script.wake_pc,script.open_blinds`）。令牌为 HA 长期访问令牌，不是 Ackbell 客户端的访问令牌。建议使用 HTTPS 或受信任的私有网络，并保护服务端 `.env`。

- **新部署**：确认 HA 中没有旧 Ackbell Alarm 调度后，设置 `CHRONOS_HA_LEGACY_CLEARED=true`。
- **由旧版迁移**：备份 Ackbell 服务卷和 HA 配置。先升级客户端，核对原有闹钟仍在原设备执行，并把需要迁移的既有关联脚本全部加入允许列表。保持新后端的 HA 功能未启用，直到旧调度端停用。然后在 HA 的设备与服务中禁用旧 **Ackbell Alarm** 集成条目，确认集成已卸载并取消其未来回调，最后把 `CHRONOS_HA_LEGACY_CLEARED` 设为 `true`、启用后端配置并重启 Ackbell。停用旧集成不删掉 HA 脚本。不要同时让两个调度端执行同一个任务。

两端在「规则」打开闹钟，选择「关联任务」，输入相对响铃的分钟数。负数提前、正数延后、0 同时。例如明早 08:40 的闹钟关联响铃前 5 分钟开机，电脑在 08:35 开启。执行设备离线时，后端继续使用最后已确认的版本；只有执行设备应用新规则后，后端才替换尚未执行的任务。

## 验收与边界

- 「设备已应用」表示系统调度成功；「家居安排已更新」只表示 Ackbell 接受了新安排，不表示 HA 脚本已执行。已经调用的动作不能用后续改时撤销。
- 后端持久化家居任务和每次任务的执行状态。重启不补过期任务，回执重放不重复创建同一动作。HTTP 调用后结果不明时会显示错误，不盲目重发。
- `:reminder-server:test --tests chronos.reminders.server.AlarmServiceTest` 使用临时 SQLite 和可控时钟，验收旧版本保护、唯一设备交接、家居更新顺序、重启及过期。验收真实 HA HTTP 时使用独立服务和只递增测试计数器的脚本，不连接生产米家、巴法云或 WOL。
