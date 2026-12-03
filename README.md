# Ackbell

Ackbell 把起床闹钟和日常提醒放在一个首页：**闹钟在 Android 本机准点响，不用部署服务；提醒可以发到多台 Android 和 Windows 设备，处理一次即可。**

## 下载安装

从 [最新版本](https://github.com/4o4E/Ackbell/releases/latest) 下载：

- **Android**：安装 APK。允许通知、精确闹钟和全屏提醒，检查系统闹钟音量及后台运行权限。设备关机或应用被强行停止时，不要依赖它响铃。
- **Windows x64**：下载 ZIP，解压整个目录，运行 `Ackbell.exe`。关闭窗口后提醒仍在右下角托盘运行；右键托盘图标可配置「登录时静默启动」或选择「退出」。登录启动默认不弹窗口，更新前先从托盘退出。

## 设置起床闹钟

1. 在「我的安排」点「新建闹钟」，选择时间、铃声和重复规则。「工作日」按国内放假和调休补班安排，不是简单的周一到周五。内置 2024–2026 年日历，可联网更新；缺少某年的数据时会提示。
2. 要让明天的 08:40 闹钟晚响 10 分钟，展开它的卡片，打开「日期调整」，选「仅下一次」并推迟 10 分钟。要暂停一段假期，则选开始和结束日期，再选「暂停」。
3. 同一个闹钟在同一天只能有一种调整：暂停、提前或推迟、改到指定时间。起止日都包含在内，只调整原本会响的日期，到期自动恢复。首页卡片上的开关可直接启停该安排。

手机断网也能按已保存的规则响铃。「设置」中可导出和导入闹钟备份，包含日期调整和家居关联，不含连接令牌。导入成功会**替换**本机闹钟，不是合并。

## 在多台设备上接收提醒

先[部署提醒服务](#部署提醒服务)。在 Android 首页打开「提醒」，或运行 Windows 客户端。首次连接时按引导填写**服务根地址**、**访问令牌**和**本设备名称**。多个设备使用相同的地址和令牌，分别取不同的设备名称。

例如要在手机和电脑上提醒吃午饭：让两台设备各连接一次，在任一端新增规则，从日历和钟面选择日期、时间（如 11:59），选择是否重复，再勾选接收设备。自定义重复可用分钟、小时、天或周。各端按已经同步的规则自行通知，不需要服务端在 11:59 在线推送。

- 划掉未读通知会重新显示，点开正文也不算完成；明确点「已读」后，本机撤回，其他设备在**下次成功同步**后撤回。Android 会定期同步，断网或省电时可能更晚。
- 在任意已连接设备的历史中都能看到已读和未读提醒。「取消已读」会让目标设备重新通知，仍是同一条记录。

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

将 [Ackbell Alarm 集成目录](integrations/home_assistant/custom_components/chronos_alarm) 复制到 Home Assistant 配置目录的 `custom_components/chronos_alarm/`，重启 HA。在「设置 → 设备与服务 → 添加集成」搜索 **Ackbell Alarm**，勾选允许执行的脚本。

在手机「家居联动」填写 HA 地址和 HA 长期访问令牌（不是提醒服务令牌），刷新脚本列表，再在具体闹钟的「关联任务」选择脚本。例如将控制巴法云虚拟开关的开机脚本设为响铃前 5 分钟：明天的闹钟推迟 10 分钟，只有预先关联的任务随之推迟，小爱音箱里的其他定时任务不变。

手机离线修改后，本机闹钟立即按新时间响，**HA 在确认同步前仍按旧安排执行**。停止联动时先删除关联、等同步确认，再断开连接。

开发、构建和接口资料见[技术文档](docs/development.md)。

## 来源与许可证

早期原型参考 [meenbeese/Chronos](https://github.com/meenbeese/Chronos)，保留上游署名与许可证。Ackbell 使用独立的应用入口、闹钟响铃界面和前台服务。

Copyright (C) 2025 Kuzey Bilgin

Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License. You may obtain a copy at <https://www.apache.org/licenses/LICENSE-2.0>.

Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and limitations under the License.
