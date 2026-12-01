# Ackbell for Windows

这是在当前 Windows 用户会话运行的 Compose Desktop 客户端。规则、离线数据库、同步和配置界面与 Android 共用；通知通过随应用提供的原生组件进入 Windows 通知中心。

## 免安装应用包

从 [Releases](https://github.com/4o4E/Ackbell/releases) 下载 Windows x64 ZIP，将整个目录解压到固定位置，运行 `Ackbell.exe`。JVM 和 .NET 运行时已包含。更新时先从托盘退出，再替换应用目录；提醒数据独立保存在用户目录。

自行构建需要 Windows x64、JDK 21、.NET SDK 10、Windows SDK，不需要 WiX：

```powershell
.\gradlew.bat :reminder-desktop:createDistributable
```

应用目录位于 `reminder-desktop/build/compose/binaries/main/app/Ackbell/`。完整保留 EXE 旁边的 `app/` 和 `runtime/`。首次运行会将自包含的原生通知组件解压到用户数据目录。

开发启动：

```powershell
.\gradlew.bat :reminder-desktop:run
```

本机规则/历史数据库由 `desktopClient()` 管理；设置 `CHRONOS_DATA_DIR` 可隔离 QA 数据目录，默认位于 `%LOCALAPPDATA%\ChronosReminders\data`。桌面单实例路由文件、通知桥可执行文件和原生通知跟踪状态都位于此目录下（native 子目录），不会污染隔离验收的默认用户目录。如通过 Gradle 直接运行并需验证开机启动或冷通知激活，可用 `CHRONOS_LAUNCHER` 指向已安装的 `Ackbell.exe`，避免把 Gradle/JDK 进程注册成登录启动程序。

## 运行行为

- 首次启动窗口显示；关闭窗口只隐藏到系统托盘。托盘可打开主窗、切换“登录时启动”、退出应用。登录自启通过当前用户 `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` 注册，不提升权限；明确关闭后下次手动启动不会自动重新打开该设置。
- 登录启动后在隐藏窗口状态加载客户端、同步并调用本地 `tick()`；应用运行期间每秒检查到期实例/通知、每分钟执行增量同步。Windows 解锁、登录和从睡眠恢复事件会立即补算、同步和对账。网络失败保留客户端离线调度，不阻止到期提示。
- C# 进程常驻于交互用户会话，使用真正的 Windows Toast。唯一标识由 rule ID 与计划发生毫秒组成，并映射至 Windows Tag；服务端读状态/撤回会移除对应 Toast。点击正文只打开对应详情、不标已读；“已读”按钮只在记录 generation 仍匹配时提交已读。旧通知的迟到按钮不会覆盖重开状态。
- 手动在通知中心划掉会通过 `ToastNotification.Dismissed` 的 `UserCanceled` 事件立即恢复原条通知，通知中心历史/本地项不增条；通知横幅自然超时是 `TimedOut`，不会恢复或重复弹横幅。C# 还每秒核对通知中心历史，覆盖桥接进程重启后的手动清除检测。程序主动撤回按 generation 抑制删除回调。
- 连接凭证使用当前用户的 Windows DPAPI 加密，不存入规则文件或提醒数据库。本地状态位于上文的数据目录；通知注册与登录启动使用当前用户的注册表。

## Windows 实机验证清单

由主代理在非提权 Windows 用户会话真实运行，不以 Kotlin 单元测试或控制台日志替代系统通知中心：

1. 将 ZIP 解压到固定位置，首次启动后关闭主窗；确认系统托盘仍在、到期提醒仍执行、当前用户登录启动项指向解压目录的 `Ackbell.exe --background`。
2. 使用已注册设备规则安排一条未来提醒。点击正文确认对应详情打开且仍未读；关闭详情后检查提醒仍在/被恢复；点击“已读”确认本机立即撤回并同步后另一端也撤回。
3. 安排另一条提醒，任其横幅自然收起，确认通知中心保留且没有第二次横幅；手动从通知中心划掉，确认同一通知很快恢复且历史没有重复实例。
4. 重开已读提醒，确认旧通知的迟到操作不能覆盖新状态。目标设备只决定哪些设备展示该次通知，任意设备均可在历史中处理；调整规则的目标不会改写已经发生的记录。
5. 断网到期验证本机可触发；锁屏/睡眠后恢复，确认补算但不重复历史；登录启动后台不显示主界面。

## 卸载清理

先从托盘退出，再使用原生桥清理当前用户的 Windows Toast 注册、通知历史和自启动项，最后删除解压的应用目录：

```powershell
& "$env:LOCALAPPDATA\ChronosReminders\data\native\ChronosToastBridge.exe" --cleanup-notifications
```
如果运行时配置了 `CHRONOS_DATA_DIR`，清理命令也必须在同一环境变量值下执行。

本机提醒数据库目录不由清理命令自动删除；需要丢弃 QA 状态时再人工删除隔离的 `CHRONOS_DATA_DIR`。
