# Ackbell 开发与发布

日常安装和部署见[用户指南](../README.md)。开发资料按职责划分：

- [产品与架构决定](decisions.md)：本地闹钟、跨设备提醒的边界，以及界面测试方式。
- [提醒服务](reminder-server.md)：镜像构建、YAML 规则、同步接口、持久化及验收。
- [Windows 客户端](windows.md)：构建免安装包、托盘和系统通知、实机验证及卸载清理。
- [Home Assistant 集成](home-assistant.md)：脚本允许列表、同步协议及隔离实例验证。
- [项目级 OpenSpec 技能](../.agents/skills/)用于创建、实施和归档变更；OMP 的 `/opsx-*` 命令定义单独保存在 [`.omp/commands/`](../.omp/commands/)。

## Android 构建与验证

在 Android Studio 打开仓库根目录。使用 JDK 21、Android SDK 36 和 Gradle Wrapper；本机 SDK 路径可写在 `local.properties`，不需要 Flutter。以下命令从仓库根目录执行，Windows 使用 `gradlew.bat`：

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
```

调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。调试包名 `com.meenbeese.chronos.debug` 与正式包独立。在专用设备验证 Room 迁移：

```sh
adb -s <设备序列号> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <设备序列号> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <设备序列号> shell am instrument -w -r com.meenbeese.chronos.debug.test/androidx.test.runner.AndroidJUnitRunner
```

在普通 **Debug** 包的「设置」连续点版本号五次，打开「调试工具」，并显示应用内浮动按钮。「填充测试数据」加载起床闹钟、临时日期调整、四条提醒规则和通知历史；「清空测试数据」只清空测试区；「退出测试模式」切回正常数据。测试数据在当前进程内有效，不注册系统闹钟、不发通知或连接 HA。`dev` 和 `release` 只显示版本号，不开放调试入口。

本地响铃通过 `AlarmManager.setAlarmClock` 注册，前台服务负责播放和振动，网络同步在解锁后初始化。验证离线响铃时应关闭网络、重启设备，不打开应用，在锁屏状态观察响铃和停止操作；不要用收到后台任务日志代替响铃验证。

闹钟备份不含凭证或同步状态。导入先校验整个 JSON，再通过事务替换闹钟、调整及关联，随后更新系统计划和 HA 快照。旧列表缺少 `timeMinute` 时从原时间戳恢复本地时分，根据星期标记恢复重复规则；未指定日期的一次性闹钟使用下一次本地发生日期。工作日日历来自 [Homalos/chinese-days](https://github.com/Homalos/chinese-days)，版本与许可证随应用资源保存。

## 签名与发布

`dev` 和 `release` 使用同一包名、versionCode 和项目签名，同版本或更新版本可覆盖安装；其他签名的 Chronos 安装不能直接覆盖。构建签名包时，通过环境变量 `ACKBELL_STORE_FILE`、`ACKBELL_STORE_PASSWORD` 提供 PKCS12 密钥库（别名 `ackbell`），运行 `:app:assembleDev` 或 `:app:assembleRelease`。

维护者在 `gradle.properties` 设置 `ackbellVersion` 后推送对应的 `vX.Y.Z` 标签。[发布工作流](../.github/workflows/build.yml) 使用仓库 Secrets `ACKBELL_KEYSTORE`（Base64）和 `ACKBELL_STORE_PASSWORD` 签名，检查通过后发布 APK、Windows x64 免安装 ZIP，以及 GHCR 的版本标签和 `latest`。普通分支不需要发布密钥。真实令牌、密钥库和部署数据均不应提交。
