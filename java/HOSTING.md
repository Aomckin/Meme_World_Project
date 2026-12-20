# 在自己的 Windows 电脑上托管内测馆

维护者在仓库根目录用 PowerShell 7.1+、JDK 21 与 MySQL 8.0 操作。默认只有 `http://127.0.0.1:18014`，独立 MySQL 永远只监听 `127.0.0.1:13319`。电脑关机、睡眠、退出 Windows 登录或维护时可能不可用。启动器不安装服务、计划任务，不改防火墙、路由、系统证书或开机设置。

## 首次与日常

- 新馆按[首次初始化](../README.md#独立内测馆--自己当馆员)操作。`init` 只创建一个馆员并保存首版程序，不启动网页；不重置已有馆员。不要把真实数据放进演示馆。
- **旧馆不要直接切版**：v0.0.9（`87e266e` 或 `722aa1d`）是 19 表；v0.1 开发版为 21 表，新增 `museum_style` 和 `pilot_feedback`。`update` 会拒绝不同的架构摘要。旧馆应保留原版程序和源码，用旧版停馆、`archive.ps1 backup -Pilot` 备份，使用 `722aa1d` 校验并独立恢复核对。没有约定跨版迁移前不要重做初始化、清空目录或改摘要。新建空馆直接按当前版本初始化即可。
- 后台命令在根目录逐条运行。`start` 返回后可以关掉终端，停馆用 `stop`。前台的 `open` 会打开浏览器并等待 Ctrl+C，也可用 `open -NoBrowser`；`check` 启动、检查后即停。

```powershell
pwsh -NoProfile -File java/pilot.ps1 start
pwsh -NoProfile -File java/pilot.ps1 status
pwsh -NoProfile -File java/pilot.ps1 stop
```

`status` 可看网页地址、进程、版本、数据库和媒体目录、磁盘余量、上次备份及日志位置。`ready` 表示已启动且有近期健康记录，`backup` 表示备份中，`degraded` 时先查日志、磁盘与数据库。`stopped` 表示没有受管网页进程，不代表异常退出后的 MySQL 一定已停。若开馆提示数据库端口被占，先核对 `pwsh -NoProfile -File java/mysql-lab.ps1 status -Pilot`，确认本馆网页、备份和其他操作都已结束后再把 `status` 换成 `stop`。不要按端口杀进程。关机前建议正常停馆。

## 发布与回退

```powershell
pwsh -NoProfile -File java/pilot.ps1 update
pwsh -NoProfile -File java/pilot.ps1 rollback
```

两者成功后都是后台运行。先通知使用者保存工作，备份，并确认没有其他开发构建同时写入 `java/target`。`update` 从**当前工作区**打包含前端的程序，不自动拉取 Git，也不会运行整套测试。源码有未提交改动时版本显示 `+local`，应另保留源码。日常 `start` 直接校验并使用 `.runtime/pilot/releases/` 下的 JAR，不依赖 `target`；编辑源码和编译不会热改正在运行的馆。切其他分支不会替换活进程，停馆、切版请使用匹配的启动脚本。

- 旧版仍在线时构建、复制候选包、检查包能启动离线指令及架构摘要。拒绝不兼容的切换；涉及改表须另定迁移、备份、验证及恢复步骤。旧版在线且切换后新进程未通过启动检查时，尝试重新启动原版，并向命令行报告发布失败。若配置、证书、磁盘或数据库本身有问题，原版也可能起不来，按 `status` 和日志排查。
- 成功启动后才登记版本。`rollback` 在当前与前一版之间切换，**不撤销数据库写入或媒体变化**。版本 ID 和 SHA-256 用于识别构建，不验证代码来源。不要编辑发布记录或手动替换 JAR。脚本不清理历史包和演练目录，应定期核查空间，保留当前、前一版及备份对应的程序和源码。
- 停馆或切版后重新登录，未用邀请和临时授权需重发。启动检查不保存或代输馆员密码；实际发布后另用浏览器核对登录、首页、原图、缩略图与下载权限。私网开馆必须显式传[地址和证书](ACCESS.md)，运行中更新或回退需再次提供相同地址和证书口令，不自动降级为 HTTP。

## 运行保护

`.runtime/pilot/` 仅供开馆人访问。`logs/pilot.log` 按天和 8 MiB 分卷，归档最多 14 天、合计 64 MiB。日志不是公开状态页，不要分享原始日志或整个运行目录。`java-mysql`、`java-media`、`runs`、`releases`、`backups` 和本机配置相互独立。

下列为默认值，可在 `.runtime/pilot/limits.properties` 逐行覆盖后重新开馆。文件可省略，只接受下列正整数项。单个请求仍限 8 MiB 图片和 1200 万像素。

```properties
world.media.max-bytes=21474836480
world.media.min-free-bytes=2147483648
world.rate.login-limit=12
world.rate.register-limit=6
world.rate.write-limit=120
world.rate.window-ms=60000
world.upload.limit=30
```

- 媒体上限 20 GiB，保留磁盘空间 2 GiB。新文件落盘前合计原图、预览、下架和待清理文件；空间不足拒写（507），无法核算返回 503。清理磁盘或调整限额后重试；缩略图任务按原机制重试，必要时从馆员页面处理。不要手动删除媒体。
- 每个客户端地址分别累计登录、注册，每个账号累计写操作；退出和撤销授权不受写额度影响。默认窗口一分钟，上传另按账号限每分钟 30 次。超出请求窗口返回 429 和 `Retry-After`。仅单实例内存计数，重启清零；共用地址的受邀者共用入口额度。不是公网网关或流量防护服务。

## 备份

运行中执行 `pwsh -NoProfile -File java/pilot.ps1 backup`，会返回校验通过的 `.mwworld` 路径。停馆后可用 `pwsh -NoProfile -File java/archive.ps1 backup -Pilot`；后者使用当前发布包，输出到仓库的 `backups/`，不执行异盘复制。

**默认不设置定时备份。** 若希望开馆期间每天备份，在 `.runtime/pilot/schedule.json` 写入下列配置，改为自己的时间和已存在的可信加密介质目录，重启生效。没有准备好第二份介质时可只填 `time`；本机副本不能防整盘损坏。

```json
{"time":"03:00","mirror":"F:/WorldBackups"}
```

- 按电脑本地时间，当天达到指定时间后首次运行就执行，错过多天只补当天。当天手动执行也算一次；失败后检查并手动再试，不无限重试。不开机、不运行就不会执行。调度不写入 Windows。
- 备份先等已接收的同步请求完成，短暂停接新请求（503）并暂停媒体任务，重新使用[整馆归档器](src/main/java/world/WorldArchive.java)校验数据库、原图和已完成缩略图。本机快照在 `.runtime/pilot/backups/`；快照完成后恢复请求，再向配置的其他卷复制并逐字节比对，不覆盖已有文件。大馆维护时间取决于馆藏大小和磁盘速度。
- `status` 显示最近一次运行中备份结果。`failed` 时检查磁盘、媒体及未完成租约；`mirror-failed` 表示本机文件已生成但第二份失败，接回正确介质后重新执行。选择**不同物理介质**，盘符和卷不同不代表物理独立。没有自动删除旧备份；定期检查可用空间，保留已验证的多代备份。
- 文件含密码摘要、私人文字和已下架内容，**未加密**。只使用可信来源，另保留对应版本。按[独立恢复](README.md#整馆备份与独立恢复)在空副本检查登录、媒体与治理状态，不覆盖原馆。浏览器私藏另导出 `.mwalbum`；当前馆员未用的邀请码、会话和本机配置不进包。
