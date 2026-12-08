# Ackbell

Ackbell 有「规则」「记录」「设置」三个入口。Android 和 Windows 都能编辑闹钟与提醒；**每条闹钟只在指定的一台 Android 上响，普通提醒可以由多台设备接收。**

## 下载安装

从 [最新版本](https://github.com/4o4E/Ackbell/releases/latest) 下载：

- **Android**：安装 APK。允许通知、精确闹钟和全屏提醒，检查系统闹钟音量及后台运行权限。设备关机或应用被强行停止时，不要依赖它响铃。
- **Windows x64**：下载 ZIP，解压整个目录，运行 `Ackbell.exe`。关闭窗口后提醒仍在右下角托盘运行；右键托盘图标可配置「登录时静默启动」或选择「退出」。登录启动默认不弹窗口。

从 1.1.0 起，打开「设置 → 版本与更新 → 检查更新」，发现新版后点「一键更新」。Android 需要允许 Ackbell 安装应用并确认系统安装；Windows 下载后会退出托盘、替换程序并重启，解压目录需要可写。1.0.1 及更早版本需先从 GitHub 手动更新一次（Windows 先从托盘退出）。客户端更新不改规则、设置或后端部署。

## 设置起床闹钟

1. 在「规则」点右下角加号，选择「闹钟」，再选唯一执行设备、时间、铃声和重复规则。新闹钟保存后直接启用；重复可选「响一次」「工作日」或「自定义」星期。「工作日」包含国内调休补班，排除法定放假。
   「响一次」不用选日期：按下一个匹配的时间响，响过后自动关闭。「自定义」先选每周星期，再在日历点选需要加响或跳过的日期；其他周保持原规则。
2. 要让明天的 08:40 晚响 10 分钟，打开闹钟，进入「日期调整」，选「仅下一次」并推迟 10 分钟。也可以暂停一段日期或换成指定时间；同一天只允许一种调整，结束后恢复平时规则。
3. 跨设备修改后，「等待设备应用」代表执行设备还没确认新的系统安排；只有「设备已应用」才代表本机调度已更新。如果更换执行设备，旧设备必须先撤销，新设备才开始响铃。

Android 可以在没有服务或断网时保存、执行本机闹钟。已有本机规则升级后保留，在首次连接时导入。设置可以导出本机闹钟备份；从备份替换本机规则应在尚未加入跨设备同步时操作。

## 在多台设备上接收提醒

先[部署服务](#部署提醒服务)，再在每台设备的「设置」页填写后端地址、访问令牌和本设备名称。多个设备使用同一地址与令牌，分别取不同的设备名。

例如要在手机和电脑上提醒吃午饭：让两台设备各连接一次，在任一端新增规则，选日期并从小时、分钟两列选 11:59，再选重复方式和接收设备。表单顶部会预览离下一次提醒还有多久。各端按已经同步的规则自行通知，不需要服务端在 11:59 在线推送。

修改会自动同步。其他设备定时拉取；也可以在「规则」或「记录」列表顶部向下拖动刷新。

- 划掉未读通知会重新显示，点开正文也不算完成；明确点「已读」后，本机撤回，其他设备在**下次成功同步**后撤回。Android 会定期同步，断网或省电时可能更晚。
- 在「记录」列表直接点「标记已读」或「取消已读」。取消已读会让目标设备重新通知，仍是同一条记录；点卡片正文只查看详情。

## 部署提醒服务

只用手机闹钟可跳过本节。部署多设备提醒需要 Docker Compose，不需要安装 Java。将仓库根目录的 [`compose.yaml`](compose.yaml) 和 [`.env.example`](.env.example) 放到同一个部署目录。首次部署（Linux）：

```sh
(umask 077; set -C; cat .env.example > .env)
openssl rand -hex 32
```

把生成的随机值填入 `.env` 的 `CHRONOS_TOKEN`。默认只监听本机，适合同机 HTTPS 反向代理；若要让手机在可信局域网直连，把 `ACKBELL_BIND_ADDRESS` 改为服务器实际的局域网 IP。然后在该目录运行：

```sh
sudo install -d -m 0700 -o 1000 -g 1000 reminder-data
docker compose up -d
```

客户端填写能从设备访问的根地址，例如 `http://192.168.1.10:8080`，不要填手机自己的 `localhost`。令牌填写原值，不加 `Bearer`。跨公网请使用 HTTPS；持有该令牌的设备都能读写提醒。

服务数据保存在 Compose 文件旁的 `reminder-data/`。**已有部署不必移动数据**：在原部署目录继续使用原 `.env` 和 `reminder-data/`，替换 `compose.yaml` 即可。如果要迁到仓库根目录，先在原部署目录执行 `docker compose down`，再把原 `.env` 和整个 `reminder-data/` 一起迁入，保留文件权限，然后在新目录启动。用空目录启动会看到一个全新的提醒服务。

日常升级运行 `docker compose pull` 和 `docker compose up -d`。轮换令牌后也要重新执行 `docker compose up -d`，并更新各设备上的令牌。

## 让家居任务跟随闹钟

在需要联动时，把 HA 服务根地址、长期访问令牌和允许关联的 `script.*` 清单填到 **Ackbell 服务端** `.env`，参见[家居联动和旧版迁移](docs/home-assistant.md)。Windows 和 Android 都从闹钟的「关联任务」编辑相对响铃的时间；客户端不用填写 HA 凭证。

例如把巴法云开机脚本设为响铃前 5 分钟。将明天的闹钟推迟 10 分钟后，只在指定 Android 确认新安排时，Ackbell 才更新这一条开机任务。其他自动化不变。家居安排已更新不等于电脑已启动。

开发、构建和接口资料见[技术文档](docs/development.md)。

## 来源与许可证

早期原型参考 [meenbeese/Chronos](https://github.com/meenbeese/Chronos)，保留上游署名与许可证。Ackbell 使用独立的应用入口、闹钟响铃界面和前台服务。

Copyright (C) 2025 Kuzey Bilgin

Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License. You may obtain a copy at <https://www.apache.org/licenses/LICENSE-2.0>.

Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and limitations under the License.
