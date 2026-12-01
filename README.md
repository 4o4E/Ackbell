# Ackbell

Ackbell 是 Kotlin / Compose 应用：手机离线执行工作日闹钟与日期调整，Home Assistant 执行关联任务，Android 和 Windows 按已同步规则显示普通提醒。

仓库根目录就是 Ackbell 的 Gradle Kotlin DSL 多模块项目，可直接用 Android Studio 打开。[产品与架构决定](docs/decisions.md)说明闹钟与提醒的数据来源、离线行为、部署方式，以及 Storybook 和正式界面的区别。

## 下载与发布

[GitHub Releases](https://github.com/4o4E/Ackbell/releases) 提供签名的 Android APK 和 Windows x64 免安装应用 ZIP。Windows 解压整个目录后运行 `Ackbell.exe`；后端镜像为 `ghcr.io/4o4e/ackbell:latest`，也可按发布 tag 固定版本。

维护者在 `gradle.properties` 设置 `ackbellVersion` 后推送对应的 `vX.Y.Z` 标签。GitHub Actions 运行检查、构建三端，通过后发布镜像和下载包。普通分支检查不需要签名私钥或仓库写权限。

Android 的 `dev` 和 `release` 使用同一包名、versionCode 和项目签名，可在同版本或向更新版本覆盖安装。普通 `debug` 使用独立包名。安装公开首版不能接管其他签名的 Chronos 数据。自行构建签名包时设置 `ACKBELL_STORE_FILE` 和 `ACKBELL_STORE_PASSWORD`（PKCS12，别名 `ackbell`），运行 `:app:assembleDev` 或 `:app:assembleRelease`；CI 从仓库 Secrets `ACKBELL_KEYSTORE`（Base64）及 `ACKBELL_STORE_PASSWORD` 取得相同密钥。不要把密钥、密码或已解码文件放入 Git。

## 使用方式

1. 新建闹钟，设置本地时间、铃声和重复规则：一次性、每周或中国工作日。
2. 从闹钟卡片进入「日期调整」，选择包含首尾两天的日期范围，再选择暂停、偏移分钟或指定时间。单日调整的开始日期和结束日期相同；「仅下一次」按下一次响铃对应的基础日期填写单日范围，跨午夜偏移也使用原始日期。
3. 同一闹钟的调整区间不能重叠。保存前可以预览新的响铃时间、关联任务时间和区间结束后的原规则。编辑已有调整不会与自身冲突；删除调整可提前恢复原规则。
4. 首页「我的安排」显示本机闹钟和已连接服务的提醒规则。点击卡片展开详情，右侧开关启停该项；提醒规则变更需要联网。本应用不提供秒表或倒计时。

日期调整作用于基础规则原本应当响铃的日期，不会额外创建一个休息日闹钟。偏移范围为 -1439 至 1439 分钟，允许跨越午夜；指定时间按设备本地时间解释。

中国工作日依据法定休假和调休补班，不等同于周一至周五。内置 2024–2026 年日历，来源为 [Homalos/chinese-days](https://github.com/Homalos/chinese-days)，来源版本及许可证记录于应用资源。可以联网更新日历；缺少目标年份数据时明确提示，不猜测未来放假安排。

## 本地响铃与系统设置

本地计划保存在设备保护存储中，使用 Android `AlarmManager.setAlarmClock` 注册系统闹钟。响铃由独立前台服务播放音频和振动，不依赖 HA、网络连接或闹钟页面保持打开。开机、解锁、系统时间或时区变化、应用更新时重新计算本地计划。

安装后请允许通知、精确闹钟和全屏提醒，并在设备系统设置中允许本应用后台运行。厂商的后台限制、用户强行停止应用、关闭通知、设备关机或铃声音量为零均可能影响提醒；采用系统 API 不代表能够绕过这些限制。使用家居联动时，还需允许本应用访问网络。

网络同步仅在用户解锁后初始化。HA 无法连接不会阻止已保存的本地闹钟响铃，也不会阻止进入本地编辑；连接错误显示在家居联动区域。

## Home Assistant 联动

安装并配置仓库中的 [Ackbell Alarm 自定义集成](integrations/home_assistant/README.md)，在 HA 侧明确允许本应用调用的 `script.*` 实体。随后在手机「家居联动」的「连接设置」中输入 HA 地址和长期访问令牌，刷新脚本列表，再从指定闹钟的「关联任务」选择脚本及相对响铃的偏移分钟。配置完成后，可以通过「管理」展开连接与同步操作。

- 仅调整该闹钟明确关联的任务，不修改其他 HA 自动化。
- 手机发送带递增版本号的具体 UTC 执行实例，覆盖未来 30 天；后台每日续期，恢复联网后发送待确认更改。
- HA 保存计划后才返回确认。主界面的「已确认」代表接收端已接受当前版本；等待同步或同步失败时，HA 仍可能执行上次确认的安排。
- 手动关闭、删除闹钟或删除关联会发送取消安排。一次性闹钟正常响铃结束，不会取消已经确认的正偏移任务。
- 手机长期离线不会继续延长 HA 覆盖时间；已接受且尚未到期的 HA 计划仍由 HA 独立执行。HA 停机期间错过的任务不补执行。
- HA 凭证使用 Android Keystore 保护的存储，不写入闹钟数据库、备份 JSON 或日志。仅支持直接访问的 HTTP/HTTPS 地址；HTTPS 使用系统证书校验，不跟随重定向。HTTP 仅应在可信本地网络使用。
- 断开手机连接只删除手机凭证，不会撤回 HA 已确认的计划；停止联动前，应先删除关联并确认同步。

米家和巴法云保持既有控制链路：由 HA 脚本控制已经接入的实体，例如巴法云虚拟开关，再由服务器执行 WOL。应用不直接接管小爱音箱内部的定时任务。实际实体名称、凭证和生产设备接入由用户环境配置。

## 闹钟备份

设置中的导出功能生成版本化 JSON，包含闹钟设置、重复规则、日期调整和 HA 实体关联，不包含 HA 凭证或临时同步状态。

导入先解析并校验整个文件，再通过一个数据库事务替换闹钟、调整和关联。无效版本、数据格式或重叠区间不会清空现有闹钟。成功后取消旧系统计划、注册新计划，并发送对应的新版本和删除通知。

支持旧版闹钟列表 JSON。旧文件缺少 `timeMinute` 时从原时间戳恢复本地时分，依据星期标记恢复每周或一次性规则；缺少日期的一次性闹钟安排到下一个本地发生日期。

## 多设备提醒

起床用「闹钟」，需要完成后再标记的事项用「提醒」。在 Android 闹钟首页打开「提醒」，或打开 Windows 提醒客户端，填写同一提醒服务的地址、访问令牌和本机名称。各设备先连接一次，才会出现在规则的设备选择列表。

两端可以编辑同一份规则：设置标题、内容、时间和目标设备。规则以 Unix 毫秒时间戳保存；设备各自计算和触发，服务端不在到点时推送通知。规则文件与图形界面共享版本，同时修改会提示冲突。目标设备只决定哪里弹通知；任意已连接设备都能查看和处理全部历史。

点击通知正文只打开详情；明确点「已读」后本机结束，其他设备在下一次成功同步时撤回。划掉尚未处理的通知，客户端检测到后本机重新显示；横幅自然收起不等于删除。历史中的「取消已读」重新通知，不新建第二条历史。关闭系统通知权限、强行停止应用或设备关机会影响系统展示。

Android 采用系统后台任务定期增量同步，不保持 WebSocket，不为同步打开界面。系统允许时可以冷启动后台进程；周期至少 15 分钟，省电模式、断网可能进一步延迟。已缓存的提醒在本地执行；普通提醒可以迟到，不占用起床闹钟的精确响铃机制。Windows 在登录用户的托盘中运行，关闭窗口后继续工作，睡眠恢复时检查待处理提醒。

后端在独立目录维护 YAML 规则和 SQLite 状态；不会读写原手机闹钟库。仅在可信局域网使用 HTTP，跨网使用 HTTPS；服务令牌不属于可分享的规则文件。HA、米家与 WOL 继续使用原有闹钟关联，不会因为多台设备收到同一提醒而重复执行。

部署顺序：按[提醒服务 Docker Compose 部署说明](reminder-server/README.md#docker-compose)加载镜像并在 `.env` 配置 `CHRONOS_TOKEN`，启动后端。在 Android 首页点「提醒」或打开 [Windows 客户端](reminder-desktop/README.md)，填写设备能访问的服务根地址和同一 token，各自设置设备名称。首次连接后即可在「新增规则」里勾选设备。部署机只需 Docker Compose；Windows 客户端自带运行时。

## 构建与验证

需要 JDK 21、Android SDK 36 和 Android 构建工具；不需要 Flutter。通过 `local.properties` 配置本机 SDK 路径，使用仓库的 Gradle Wrapper。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
```

Windows 使用 `gradlew.bat`。调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，调试包名为 `com.meenbeese.chronos.debug`，可与正式包并存。

设备上的真实 Room 迁移验证：

```sh
adb -s <设备序列号> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <设备序列号> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <设备序列号> shell am instrument -w -r com.meenbeese.chronos.debug.test/androidx.test.runner.AndroidJUnitRunner
```

HA 接收端的真实协议验证入口见集成说明。验证实体应使用独立实例中的计数器脚本，不连接生产电脑或其他真实家居设备。

项目级 OpenSpec 技能位于 `.omp/skills/`，闹钟和多设备提醒分别由 `phone-first-alarm` 和 `device-scheduled-reminders` 两个变更记录。原项目的开发和许可证约定继续适用。

## 来源与许可证

早期原型参考 [meenbeese/Chronos](https://github.com/meenbeese/Chronos)，保留上游署名与许可证。Ackbell 使用独立的应用入口、闹钟响铃界面和前台服务。

Copyright (C) 2025 Kuzey Bilgin

Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License. You may obtain a copy at <https://www.apache.org/licenses/LICENSE-2.0>.

Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and limitations under the License.
