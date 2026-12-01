# Proposal

## Why

起床闹钟必须按时本地响铃；普通提醒允许延迟，却要让用户在任一目标设备处理后不再受到其他设备打扰。现有 Chronos 只将手机计划同步给 HA，没有多设备提醒历史或统一已读状态。

## What Changes

- Android 与 Windows 从后端取得规则，自行持久化并按 Unix 毫秒时间戳触发；不新增时区配置，不要求 Android 保持网络长连接。
- 统一编辑界面操作同一份 YAML，选择接收设备；明确点击已读才结束，划掉本机通知应立即恢复，全部历史可查看、可取消已读重新通知。
- 采用已批准 KMP / Compose、Ktor、SQLite / Room、Windows 原生通知适配；既有手机闹钟、HA 关联和 WOL 执行边界保留。
- 新增独立提醒数据库，不迁移或覆盖已有闹钟数据库。新增数据归属和数据保留方案列入设计供确认。

## Capabilities

### New Capabilities
- `device-reminders`：基于文件配置、在多设备本地触发并共享处理状态的提醒。

### Modified Capabilities
- 无。原闹钟的按时响铃、日期调整和家居任务语义不变。

## Impact

涉及 Android 客户端、新 Windows 客户端及原生通知组件、KMP 领域和界面模块、新 Ktor 服务、规则文件、状态存储及真机验收。生产 HA、巴法云和真实开机操作不属于本次验收。