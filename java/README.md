# 迷因世界 · Java 后端

[产品路线图](../docs/ROADMAP.md) · [首周任务书](../docs/JAVA_MVP_TASK.md) · [验收](../docs/ACCEPTANCE.md)。Java 后端在 `Meme World Project/java`，`be09f2e` 已合入 `main`。当前支持公共馆藏、收藏和二维主题展，词典与三维展厅尚未接入。Python 原型继续使用自己的数据和启动入口，私藏仍只留本机。

## 三分钟试用

Windows x64，需 PowerShell 7、JDK 21、MySQL 8.0 程序目录。默认读取 `C:\Program Files\MySQL\MySQL Server 8.0\bin` 下的程序，安装位置不同可设置 `WORLD_MYSQL_BIN`。自带 Maven Wrapper 3.9.11，首次下载构建依赖需要网络。不依赖 Python 服务、Docker 或系统 MySQL 服务。

1. 双击 [Start Java World.cmd](<../Start Java World.cmd>)。在 `http://127.0.0.1:8012` 打开，仅监听本机。不要转发端口，**三组测试账号密码是公开的**，登录框可查看。新库为空；只上传自制测试图。
2. 普通窗口 `curator / gallery-a` 贡献 PNG 或 JPEG，勾选公开确认并写备注。InPrivate 窗口用 `visitor / gallery-b` 上传同一份文件、换个标题，检查作品号和首位署名不变、自己的备注为空。任一人移除不会影响另一人。
3. 新的独立浏览器配置或先退出再登录 `operator / gallery-ops`。点「下架」，刷新普通用户页面并重试旧原件链接；点「恢复」后检查备注。展开「后台任务」看最近 100 条生成和清理任务，手动刷新；仅 `MANUAL` 能重新排队。
4. 在启动窗口按 Ctrl+C。脚本只停止它自己启动的进程。若终端被直接关闭，可从仓库根运行 `pwsh -NoProfile -File java/mysql-lab.ps1 status` 检查；用相同命令加 `stop` 代替 `status` 正常停库。

本机实例由 [mysql-lab.ps1](mysql-lab.ps1) 以 `--no-defaults` 和独立数据目录初始化，MySQL 仅绑定 `127.0.0.1:13317`，不接 3306，不注册系统服务。把整个 `.runtime/` 视为私有：`java-mysql` 含实例数据和随机本地连接配置；`java-media` 保存演示原图及缩略图，均不提交。不要把目录当成可公开备份。库与文件需配对保留。不要从外部注入其他 Spring 数据源配置。

## 办一场展

1. 用普通账号收藏或贡献 1–30 件在架作品。选「主题展览 → 新建展览」，写展名和序言，点选作品。上移、下移决定顺序，首件可见作品作封面。可选胡桃木、象牙白、墨黑框，铭牌须另写，不读取私人备注作为默认内容。
2. 「保存并预览」后只有本人可读。检查展墙，再点「公开展览」并确认。把「本场展览链接」复制到本机另一个浏览器窗口，访客可匿名看、登录后收藏。只监听本机，不是公网分享链接。
3. 编辑前先撤回，重新保存会**完整替换**展项；希望保留下架展项时不要保存仅含可见项的清单。撤展不撤回馆藏，不影响已收藏的人。本人移除收藏时引用它的展项一并移除，再收藏不会自动挂回。作品下架则仅隐藏，恢复后仍按展览权限显示。

[桌面展墙](acceptance/exhibition.png) · [窄屏展墙](acceptance/exhibition-mobile.png) · [展览接口](src/main/java/world/Exhibitions.java)。隔离测试库中的合成展览不自动进入你的演示库。

## 复现

从 `Meme World Project` 根目录运行（任选一次验证方式）：

```powershell
# 只验证演示馆构建和启动，探测 /api/holdings 后退出
pwsh -NoProfile -File java/run.ps1 -Check
# 真实 MySQL 实验库 + JUnit + 临时 Redis 进程
pwsh -NoProfile -File java/verify.ps1
# 加上 Edge 和 20 个并发 HTTP 请求（Python 需要 Playwright、Pillow，本机已安装 Edge）
$py = (Resolve-Path '.\.venv\Scripts\python.exe').Path
pwsh -NoProfile -File java/verify.ps1 -Python $py
```

[verify.ps1](verify.ps1) 不应并行执行。**馆藏与展览集成测试在每个用例前后清空 `world_java_test` 的七张实验表**，先断言库名、端口和测试身份；不清空 `world_java_demo`。Edge 模式占用 `18012`，只对独立空测试库写合成图，测试后保留两件样本；每次浏览器运行使用独立 `.runtime/browser-*`，输出截图至 `java/target/`。命令使用测试进程而非线上服务。测试默认启动绑定回环随机端口的真实 Redis 进程，测试后关闭；它来自 Maven 测试依赖，不打入应用包。

## 一张图的生命周期

```text
会话 → 确认公开 → 核对账号额度 → 校验图片与 SHA-256 → 事务 A：上传尝试 WRITING（5 分钟）
  → 事务外：写唯一键文件 → 事务 B：锁尝试、争用 asset.sha256、读取作品当前状态
       ├─ 新原件：作品、本人收藏、缩略图任务一并提交 → PUBLISHED
       ├─ 已在架：补本人收藏，已有笔记不覆盖，冗余文件进清理 → MATCHED
       ├─ 已下架：不建立新关系，冗余文件进清理 → BLOCKED，返回 409
       └─ 事务回滚：A 已提交，过期后可被扫描 → ABANDONED，清理无引用文件
```

- [表结构](src/main/resources/schema.sql) · [贡献协议](src/main/java/world/Intake.java) · [查询与权限](src/main/java/world/Catalog.java)。请求唯一键 `(username,request_id)`，相同请求同参数返回原回执，不重新创建已移除的收藏；同键异参 409。文件与作品分别有 SHA-256 唯一约束，本版每个原件一件公共作品；个人收藏主键 `(username,artifact_id)`。像素相似不参与匹配。并发有暂存副本，不是秒传。
- [媒体任务](src/main/java/world/MediaJobs.java)：MySQL 与 MyBatis-Plus、JdbcTemplate 共用事务，READ COMMITTED。单个调度器约每秒一轮，最多取 16 项；`FOR UPDATE SKIP LOCKED` 短事务认领，60 秒租约、尝试号和带条件的结果更新阻止旧任务覆盖。缩略图等比缩至最长 640 像素。I/O 错误在 2 秒、10 秒后重试；累计三次进 `MANUAL`。回收时检查有效引用，不会因下架而清理原件。未做定期全盘对账，极端情况下仍需人工核对孤立文件。
- [缓存](src/main/java/world/Thumbnails.java)：默认关闭。给[启动脚本](run.ps1)所在进程设置 `WORLD_REDIS_PORT` 指向**专用、本机** Redis 后开启。每次先查 MySQL 当前可见性。同一 JVM、同一产物的重叠读取共用一个 `FutureTask`，失败移除；按不可变产物键缓存 ≤256 KiB 的缩略图，TTL 随机 105–135 秒。不存笔记、原件或权限；Redis 中断回源文件。没有证明比操作系统文件缓存更快。
- [贡献限流](src/main/java/world/UploadQuota.java)：默认每测试账号 30 次/60 秒，从首次放行起算，按进程计数，重启重置。`WORLD_UPLOAD_LIMIT` 可改额度。设置 `WORLD_UPLOAD_SHARED=true` 才使用 Redis/Lua 共享配额，须同时配置上述端口，各实例保持同一窗口和额度；共享模式断连返回 503，不向每台实例重新发额度。Redis 重启丢键或淘汰会重置窗口，不是计费用账本。
- [接口边界](src/main/java/world/GalleryApi.java)：登录、解析 multipart、明确选择公开后，先计次再读图、做业务校验与入库。已进入该步骤的坏图和请求重放也计次。超额返回 429 和整数秒 `Retry-After`，不延长窗口。不保护到达 Tomcat 之前的流量，也不能替代请求大小限制。详见[实验与命令](labs/README.md)。

## 最小 API

[会话](src/main/java/world/Accounts.java) 使用 Spring Security 会话 Cookie，SameSite=Strict，所有写请求带 `X-World-Client: java-mvp`，不开放跨域。仅供本机，不能把公开测试密码当生产鉴权。

| 路径 | 说明 |
| --- | --- |
| `POST /api/login`、`GET /api/me`、`POST /api/logout` | JSON `username,password`；登录后保留 Cookie。 |
| `POST /api/contributions` | multipart：`requestId` 为 UUID、`title` 1–120 字、`image` 最多 8 MiB/1200 万像素、`destination=public`。成功返回 `artifactId,matched`；429 看 `Retry-After`，共享额度不可用返回 503。 |
| `GET /api/holdings`、`GET /api/collection` | 公共目录、本人收藏；自动隐藏下架作品，公共响应不带笔记。 |
| `POST / PUT / DELETE /api/collection/{id}` | 收藏、保存 `{"note":"…"}`、移除；这里的 `id` 是作品号。 |
| `GET /api/exhibitions`、`GET /api/exhibitions/{id}` | 公开展与本人的私密展；直达 `/?exhibition={id}`。非本人访问未公开展返回 404。 |
| `POST /api/exhibitions`、`PUT /api/exhibitions/{id}` | JSON `title,intro,items`；每项传 `artifactId,caption,frame`，按数组顺序陈列。新展一律私密。 |
| `POST /api/exhibitions/{id}/{publish,withdraw}` | 仅本人可操作，公开前复核全部展项。 |
| `GET /media/{id}/{original,thumbnail,download}` | 服务端读私有文件，无公开路径；下架或缩略图尚未生成时 404。 |
| `GET /api/admin/holdings`、`POST /api/admin/holdings/{id}/{suspend,restore}` | 仅演示馆员。 |
| `GET /api/admin/jobs`、`POST /api/admin/jobs/{id}/retry` | 任务状态与人工重放，不接受任意存储路径。 |

局限：演示账号固定，非生产注册与密码管理；没有公网部署、网关流量治理或真实运营负载。默认应用不依赖 MinIO、RocketMQ 或 Redisson。当前是 Java 公共馆藏切片，不是 Python 产品全量移植。历史图片、个人资料与正式库从未导入。
