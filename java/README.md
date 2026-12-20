# 迷因世界 · Java 后端

[产品路线图](../docs/ROADMAP.md) · [首周任务书](../docs/JAVA_MVP_TASK.md) · [验收](../docs/ACCEPTANCE.md)。`main` 仅运行 Java 服务。公共馆藏、个人收藏、主题展览与个人展馆共用 MySQL 和受控媒体，二维展墙与五种漫游视角读取同一场展览。授权原图试展另用会话隔离的本地快照。旧版功能差异和历史数据见[项目说明](../README.md)。

## 三分钟试用

Windows x64，需 PowerShell 7、JDK 21、MySQL 8.0 程序目录。默认读取 `C:\Program Files\MySQL\MySQL Server 8.0\bin` 下的程序，安装位置不同可设置 `WORLD_MYSQL_BIN`。自带 Maven Wrapper 3.9.11，首次下载构建依赖需要网络。不依赖 Python 服务、Docker 或系统 MySQL 服务。

1. 双击 [Start Java World.cmd](<../Start Java World.cmd>)。在 `http://127.0.0.1:8012` 打开，仅监听本机。不要转发端口，**三组测试账号密码是公开的**，登录框可查看。新库为空；只上传自制测试图。
2. 普通窗口 `curator / gallery-a` 贡献 PNG 或 JPEG，勾选公开确认并写备注。InPrivate 窗口用 `visitor / gallery-b` 上传同一份文件、换个标题，检查作品号和首位署名不变、自己的备注为空。任一人移除不会影响另一人。
3. 新的独立浏览器配置或先退出再登录 `operator / gallery-ops`。点「下架」，刷新普通用户页面并重试旧原件链接；点「恢复」后检查备注。展开「后台任务」看最近 100 条生成和清理任务，手动刷新；仅 `MANUAL` 能重新排队。
4. 在启动窗口按 Ctrl+C。脚本只停止它自己启动的进程。若终端被直接关闭，可从仓库根运行 `pwsh -NoProfile -File java/mysql-lab.ps1 status` 检查；用相同命令加 `stop` 代替 `status` 正常停库。

本机实例由 [mysql-lab.ps1](mysql-lab.ps1) 以 `--no-defaults` 和独立数据目录初始化，MySQL 仅绑定 `127.0.0.1:13317`，不接 3306，不注册系统服务。把整个 `.runtime/` 视为私有：`java-mysql` 含实例数据和随机本地连接配置；`java-media` 保存演示原图及缩略图，均不提交。不要把目录当成可公开备份。库与文件需配对保留。不要从外部注入其他 Spring 数据源配置。

## 本机邀请与独立账号

从仓库根运行 `pwsh -NoProfile -File java/run.ps1 -Invites 2`，或双击 [mvnw.cmd](mvnw.cmd) 选 `3`。普通启动默认签发 0 张，`-Invites` 最多 20 张，不与 `-Study` 或 `-Check` 组合。只在开馆窗口显示，关闭或重启服务后原码失效；勿记录终端输出。[签发脚本](invitations.ps1)用系统随机数为每张邀请生成 16 字节，Java 进程仅接收 SHA-256 摘要，本次服务启动起有效 30 分钟。网页和公开的演示馆员均不能签发。

[会员服务](src/main/java/world/Members.java)通过 Spring Security 读取演示身份或 `world_member`。用户名用 3–24 位 ASCII 字母、数字、`_`、`-`，字母开头，统一小写。保留演示用户名，受邀者只能成为普通会员。密码至少 12 个字符，UTF-8 最多 72 字节；只存 BCrypt 摘要。用户名主键和邀请码摘要唯一约束在同一条 INSERT 生效，重名不耗码，并发领同一张只成功一次。身份持久，登录会话不持久：登录或注册成功会换会话，闲置 30 分钟或退出后要重新登录。不同浏览器配置隔离账号，普通标签页共享会话。

## 独立内测馆

[首次开馆与发码](../README.md#独立内测馆--自己当馆员) · [启动器](pilot.ps1) · [身份与邀请](src/main/java/world/Members.java) · [后台、切版与定时备份](HOSTING.md) · [可选私网 HTTPS](ACCESS.md)。仅限单实例，默认只在本机使用；不是公网配置。演示馆的口令和窗口发码说明不适用于内测馆。

- 首次在 PowerShell 7.1+ 执行 `pwsh -NoProfile -File java/pilot.ps1 init -Registrar mykeeper`。账号和密码要求同会员，另保留三个演示名。输入时遮蔽密码，由标准输入交给离线初始化程序，不把密码放在命令行。通过实例校验后在空馆创建唯一馆员，`world_registrar` 保存 BCrypt 摘要。初始化不启动网页；重复初始化不会重置密码。不能通过网页注册为馆员。
- 日常用 `pwsh -NoProfile -File java/pilot.ps1 start` 开馆，换成 `status` 查询、`stop` 停馆。前台模式 `open` 可加 `-NoBrowser`；`check` 启动并确认内测模式后立即停馆。默认网页和数据库只绑定 `127.0.0.1`，分别用 `18014` 和 `13319`。内测库 `world_java_pilot`、媒体与连接配置独立保存在 `.runtime/pilot/`，Cookie 名为 `WORLD_PILOT_SESSION`。内测入口要求已初始化馆员，不启用演示身份、试展、启动窗口邀请或共享 Redis。意外关闭后可用 `pwsh -NoProfile -File java/mysql-lab.ps1 status -Pilot` 检查，核对后将 `status` 换为 `stop` 停库。
- 馆员网页签发的邀请仅返回一次原码。服务端内存保留摘要、编号和到期时间，使用、撤销或停馆后不可再用。已注册会员持久保存。待用邀请不进备份；恢复副本按备份中的馆员记录决定是否启用演示身份，不继承原登录会话。
- **版本边界**：当前为 25 表。上一轮 v0.1 开发版 21 表整馆包使用 `93dcbd9`，v0.0.9 的 19 表整馆包使用 `722aa1d` 恢复，v0.0.8 的 18 表包使用 `a196ab5`，v0.0.7 的 16 表包使用 `787fc2d`。旧内测馆保持原版运行，不跨结构执行 `update`。
- **升级演示馆前**：若要保留旧状态，先用对应旧版停馆备份并留存源码，再启动新版。新版会补建缺失的表，演示馆的馆员表为空；不把演示馆转换成内测馆。升级后请按新版再次备份。浏览器私藏包不受改表影响。

## 办一场展

- [公共图片校验](src/main/java/world/Pictures.java)支持 PNG、JPEG 及符合[帧预算和格式检查](src/main/java/world/Gif.java)的 GIF87a/89a 动图。单件 8 MiB、1200 万像素；GIF 画布每边最多 8192，最多 120 帧，按整幅画布计的累计像素最多 6000 万。文本绘制、未知扩展和不完整图像流不入藏。按完整原件字节去重；首帧等比 PNG 缩略图不替换原件。私藏、私藏备份和私人试展不增加 GIF 格式。
- [展馆](src/main/java/world/Museums.java) `PUT /api/museums/me` 可传 `theme`（`linen`、`pine`、`dusk`），不传则保留原设置；没有样式记录时取 `linen`。目录和公开馆页只返回已开放展馆，未开放时仅本人可访问自己的门厅。引导只读取本人已有收藏与展览，不另存进度。

1. 用普通账号收藏或贡献 1–30 件在架作品。选「主题展览 → 新建展览」，写展名和序言，点选作品。拖动排序柄或用上移、下移决定顺序，首件可见作品作封面。可选胡桃木、象牙白、墨黑框，铭牌须另写，不读取私人备注或感想作为默认内容。离开前的修改提醒不等于已自动保存。
2. 「保存并预览」后只有本人可读。可检查访客视角，再点「公开展览」并确认。默认回环模式下把「本场展览链接」复制到本机另一个浏览器窗口，访客可匿名看、登录后收藏。私网 HTTPS 则须先登录。策展人可将非空公开展保存为 [PNG 海报](src/main/resources/static/poster.js)：浏览器绘制前后核对身份、公开状态、版本和当前封面。海报仅取公开作品与展览文字，不带访问凭据；撤展不能收回已下载的文件。
3. 编辑前先撤回，重新保存会**完整替换**展项；希望保留下架展项时不要保存仅含可见项的清单。撤展不撤回馆藏，不影响已收藏的人。本人移除收藏时引用它的展项一并移除，再收藏不会自动挂回。作品下架则仅隐藏，恢复后仍按展览权限显示。
4. 预览或公开展里点「入馆漫游」进入[同源展厅](src/main/resources/static/walk.html)，可在两座 3D 馆和三种沿墙视角间切换。个人展馆另在「个人展馆 → 我的展馆」编辑并确认开放，关馆不撤展。馆页 `/?museum=curator` 只展示该账号已公开的展览。

[桌面展墙](acceptance/exhibition.png) · [窄屏展墙](acceptance/exhibition-mobile.png) · [展览接口](src/main/java/world/Exhibitions.java) · [个人展馆](src/main/java/world/Museums.java)。隔离测试库中的合成展览不自动进入你的演示库。

## 授权试展

双击 [Private Study.cmd](<Private Study.cmd>)，或从仓库根运行 `pwsh -NoProfile -File java/run.ps1 -Study`。同一 Java 服务、同一回环端口。该模式需要 `.runtime/java-study/` 已存在，不从 Vault 自动补图。启动器每次生成一次性随机票据，经 URL 片段交给浏览器，页面先移除片段，再提交给[试展控制器](src/main/java/world/Study.java)。只授予当前浏览器会话，其他窗口若共用同一配置也共用该会话。登录、退出、30 分钟会话闲置或重启后须重新开试展。不是操作系统级隔离；原件在磁盘上未加密。

[离线取样器](src/test/java/world/VaultSampleExport.java)不在运行包和默认测试清单中。只有再次明确获准、确认 Vault 已正常停写、目标不存在且本机运行目录已初始化时，才在 `java/` 执行 `.\mvnw.cmd -ntp -B '-Dtest=VaultSampleExport' '-Dworld.export=originals-200' test`。有事务旁文件时停止，不要手动删除它们。按默认仓有效图片索引抽样、只读核验原件 SHA-256、完整解码、等比筛选、生成预览并核对字节，满 200 张才启用快照。不覆盖旧样本，不从试展写入公共馆藏。

## 公开作品举报

[会员和馆员操作](../README.md#举报公开作品与查看反馈) · [处理接口](src/main/java/world/Moderation.java) · [页面](src/main/resources/static/reports.js)。举报对象仅为当前在架的公共作品，不依赖个人收藏。没有向举报人或馆员返回其他人的收藏、标签或私人描述。服务端为归属与去重保存提交账号，馆员待办不显示提交人账号；说明和处理理由是自由文本，不能保证匿名。

- 每人每件最多一条待处理，其他人的举报独立处理。提交、处理和直接下架/恢复以同一作品行串行化。举报记录只追加，每条至多一条决定，去重与状态检查在事务中完成。处理时的决定和作品状态变更同一事务提交。不会按举报数自动下架、恢复或删除。
- `DISMISSED` 驳回不改变作品状态；`SUSPENDED` 仅针对在架作品；`ALREADY_SUSPENDED` 仅在已下架时结案，不二次操作。下架后举报列表只保留作品号，不再返回作品标题和媒体入口。操作记录保留当时的决定，恢复作品不改写它。直接操作不自动处理未结举报。
- 举报说明与操作记录随服务端整馆备份保存，不补造历史操作。旧版升级见[版本说明](#独立内测馆)。

### 私密反馈与异议

[反馈接口](src/main/java/world/Feedback.java) · [来信页面](src/main/resources/static/feedback.js) · [隔离与并发测试](src/test/java/world/FeedbackTest.java)。普通会员 `POST /api/feedback` 传 `category`（`IDEA`、`BUG`、`DISPUTE`）和 `detail`，`GET /api/feedback` 只读本人来信。馆员 `GET /api/admin/feedback` 查看来信和账号，待答复优先；`POST /api/admin/feedback/{id}/reply` 传 `reply`，每封只能答复一次。内容去首尾空白后 1–500 字。

仅 `DISPUTE` 可带 `reportId`。只有本人已处理举报可关联，未处理、他人和不存在的编号统一返回 404。重复关联或重复答复返回 409。关联会让馆员知道该举报的提交账号，提交前页面会提示。不自动改变举报决定和作品状态，不开放私人收藏。正式裁决、响应时限和留存规则待确认。

## 整馆备份与独立恢复

这是管理员的**本机离线**工具，不是单个账号的数据导出。前台启动的按 Ctrl+C，后台内测馆用 `pilot.ps1 stop`，确认相应 MySQL 已停。内测馆离线备份优先用已发布版本；[运行中备份](HOSTING.md#备份)则暂停请求和媒体任务，不必重启。不要在归档期间启动其他 World 进程。以下命令均在仓库根目录运行，`spring` 换成从未用过的副本名，`-File` 换成实际备份路径：

```powershell
# 在 backups/ 下按时间生成新文件。二选一，记下输出的路径。
pwsh -NoProfile -File java/archive.ps1 backup          # 演示馆
pwsh -NoProfile -File java/archive.ps1 backup -Pilot   # 独立内测馆；校验、恢复和打开副本不加此选项
# 如果已有备份，从这里开始。check 不启动 MySQL，只检查包头、架构版本与完整性。
pwsh -NoProfile -File java/archive.ps1 check -File '.\backups\world-main-20261220-120000.mwworld'
pwsh -NoProfile -File java/archive.ps1 restore -File '.\backups\world-main-20261220-120000.mwworld' -Name spring
pwsh -NoProfile -File java/archive.ps1 open -Name spring
```

- **确认恢复成功**：恢复只写新目录 `.runtime/copy-spring/`，MySQL 为 `127.0.0.1:13318`，网页为 `http://127.0.0.1:18013`。一次只开一个副本。重新登录，检查「恢复副本」提示、原有收藏与展览，近看原图。旧登录会话和策展授权不沿用。修改只留在副本，普通启动仍开原馆。按 Ctrl+C 停止后，`backup -Name spring` 可另存副本。若异常中断，用 `pwsh -NoProfile -File java/mysql-lab.ps1 status -Copy copy-spring` 查库，确认后将 `status` 改为 `stop` 停库。
- **备份范围**：[归档器](src/main/java/world/WorldArchive.java)打包 25 张业务表（含独立馆员、展馆主题和个性设置、入藏和开幕时间、私人感想、举报说明、处理理由、馆员记录、反馈和答复）、所有登记的原图（含下架）和已完成的缩略图。不含浏览器私藏、试展、连接配置或 Redis 缓存。包内有密码摘要、私人文字和媒体，**未加密**。只用可信来源的包，另存至受保护的介质，校验不证明来源。
- **失败处理**：出现未完成写入或运行中的任务时，重新开对应的馆，让任务完成后再停馆备份。缺图或原图不匹配时先核对源馆，不用空目录代替。目标文件、恢复目录均不覆盖。恢复失败时保留现场，查明原因后换新名称重试；只有完整恢复并写入成功标记的副本才可打开。
- **版本兼容**：`.mwworld` v1 要求归档格式与打包时的 [schema.sql](src/main/resources/schema.sql) 内容摘要一致（统一 CRLF 为 LF，注释变化也会影响摘要）。请随备份另记当时的 Git 提交号，若工作区未提交还须保留相应源码。遇到版本不符，先在独立目录用原版本恢复核验；不跳过校验、不在原馆上试迁移。没有跨版本自动迁移或原地覆盖恢复。

## 复现

从 `Meme World Project` 根目录运行（任选一次验证方式）：

```powershell
# 只验证演示馆构建和启动，探测 /api/holdings 后退出
pwsh -NoProfile -File java/run.ps1 -Check
# 真实 MySQL 实验库 + JUnit + 临时 Redis 进程
pwsh -NoProfile -File java/verify.ps1
# 独立演练：双邀请账号和自制图，从测试库备份、校验并恢复到新副本，不与其他验收模式组合
pwsh -NoProfile -File java/verify.ps1 -Recovery
# 单独运行：新建一次性内测馆，初始化、Edge 邀请、重启和整馆恢复，勿与其他验收并行
pwsh -NoProfile -File java/verify-pilot.ps1
# Java Playwright 使用已安装的 Edge，含 20 次并发 HTTP 和合成图漫游
pwsh -NoProfile -File java/verify.ps1 -Browser
# 另起空实验库，5 张自制图：浏览器授权、HTTP 草稿操作、冲突保留、3D 与撤权，不调模型
pwsh -NoProfile -File java/verify.ps1 -Curation
# 可选：配对受信的朝汐仓库，调用其已配置的真实模型，产生模型费用；与其余浏览器模式分开跑
pwsh -NoProfile -File java/verify.ps1 -LiveZhaoXi '..\..\朝汐ZhaoXi'
# 仅限已获授权且已有快照的本机：同时检查 200 件试展，不会重新取样
pwsh -NoProfile -File java/verify.ps1 -Browser -Study
```

[内测馆演练](verify-pilot.ps1)在 `.runtime/pilot-drill-*/` 新建独立运行目录，用临时账号、自签回环证书和候选包变体复验后台开馆、切版、失败回退、HTTPS 登录、写入限流、运行中备份和独立恢复，不读取原馆。不需要安装证书或配置网络。演练后的本机副本和未加密测试包保留在演练目录，不提交。

[verify.ps1](verify.ps1) 不应并行执行。**馆藏与展览集成测试在每个用例前后清空 `world_java_test` 的二十一张实验表**，先断言库名、端口和测试身份；不清空 `world_java_demo`。Edge 模式占用 `18012`，仅向测试库贡献合成图，媒体写到独立的 `.runtime/browser-*`。[常规浏览器回归](labs/browser/src/test/java/world/BrowserAcceptanceTest.java)把自制图片的截图放在 `java/labs/browser/target/`；[私展回归](labs/browser/src/test/java/world/PrivateWalkTest.java)仅用已有快照，不截图。回归使用临时真实 Redis 进程，测后关闭。Playwright、SQLite JDBC、测试 Redis 不打入应用包。

`-Browser` 覆盖同账号 240 件自制作品的工作台，以及另一个账号从本机私藏确认贡献的独立原件。仅在此次 `18012` 测试进程将每账号上传额度设为 300 次/分钟。普通服务和独立策展回归仍默认 30 次/分钟。测试图和私人试展无关。

[恢复演练](verify-recovery.ps1)起点为 `world_java_test` 和独立媒体目录。它另外占用 `18013` 和 `13318`，只在全新的 `.runtime/copy-drill-*/` 中创建恢复实例，不清空或替换原馆。脚本结束后保留演练副本和 `.runtime/recovery-test-*/` 中的合成包，每次运行需要额外磁盘空间。

## 本机私藏的边界

[私藏备份](src/main/resources/static/local-backup.js)只接受 `.mwalbum` v1，包含账号名、记录号、创建时间、原图及私人整理信息。导出从当前账号重新读取全部记录；恢复先校验完整性、账号、字段和图片，再由用户确认，在单次 IndexedDB 事务中按记录号补缺。同图不同记录可并存，导入旧包可能找回曾移除的记录，不会覆盖现有编辑。限制见[使用说明](../README.md#备份与恢复两份数据分别保存)。同名检查不能证明身份或文件来源。不同名称的恢复馆在相同端口使用各自的 IndexedDB 名称。

[本机私藏](src/main/resources/static/local.js)仅向普通会员展示。使用当前来源的 IndexedDB `world-local-album`，`pictures` 以 `(owner,id)` 为键，按当前登录名索引读取。每次进入或手动刷新读出该账号的记录，在内存中过滤，每页显示 12 张；原图是 Blob，预览与单张导出用临时 URL。提交本地事务成功才提示保存，旧页面的编辑和移除会比对记录版本。浏览器禁用存储或容量不足时不转为上传，不保证清理站点数据后可恢复。

私藏没有服务端接口、不写 MySQL、不发查重请求。只有单独输入公开标题并授权后，[贡献表单](src/main/resources/static/world.js)才复核当前登录身份，复用 `POST /api/contributions`。字段只有 `requestId`、`destination=public`、`title`、`image`，上传文件名固定为 `artwork.png` 或 `artwork.jpg`。原件按字节保留，可能含元数据。发表不自动移除本机记录，私藏不会进入账号收藏整理索引、布展选图或委托接口。

账号只隔离常规界面，不抵御同一浏览器配置、同源脚本或设备使用者直接访问站点数据。开发测试与普通开馆端口不同，私藏不互通。浏览器站点数据不在服务端备份范围；没有自动接管旧站点的 IndexedDB。

## 收藏工作台的边界

[工作台](src/main/resources/static/desk.js)读取本人全部在架收藏及[整理索引](src/main/java/world/CollectionDesk.java)，在页面内按标题、已保存的备注、感想和标签匹配字面子串，组合收藏夹与标签筛选，每页渲染 24 件。页面内记住本次登录的视图、搜索、筛选、排序、页码与滚动位置；换号或整页重载清空，离开工作台清勾选。搜索词不写入地址或服务端。分页仅限界面，不代表已实现海量收藏的服务端分页。登录普通会员才能访问收藏接口，整理数据不进入公共目录、展览响应或委托接口。

新增四张关联表，用 `CREATE TABLE IF NOT EXISTS` 兼容已有 Java 库，不改写旧收藏。创建收藏关系时同一事务写入时间；移除由复合外键级联清理个人引用。收藏夹与整理动作独立，移出夹不会移除收藏。参见[领域约定](../docs/DOMAIN_MODEL.md#33-collectionentry属于自己的收藏)。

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
- [贡献限流](src/main/java/world/UploadQuota.java)：默认每账号 30 次/60 秒，从首次放行起算，按进程计数，重启重置。`WORLD_UPLOAD_LIMIT` 可改额度。设置 `WORLD_UPLOAD_SHARED=true` 才使用 Redis/Lua 共享配额，须同时配置上述端口，各实例保持同一窗口和额度；共享模式断连返回 503，不向每台实例重新发额度。Redis 重启丢键或淘汰会重置窗口，不是计费用账本。
- [接口边界](src/main/java/world/GalleryApi.java)：登录、解析 multipart、明确选择公开后，先计次再读图、做业务校验与入库。已进入该步骤的坏图和请求重放也计次。超额返回 429 和整数秒 `Retry-After`，不延长窗口。不保护到达 Tomcat 之前的流量，也不能替代请求大小限制。详见[实验与命令](labs/README.md)。

## 最小 API

[浏览器会话](src/main/java/world/Accounts.java) 使用 Spring Security 会话 Cookie，SameSite=Strict，网页写请求带 `X-World-Client: java-mvp`，不开放跨域。仅供本机，不能把公开测试密码当生产鉴权。独立的 [Agent 接口](src/main/java/world/AgentCuration.java) 只接受短期 Bearer 授权，不读取浏览器会话。见[朝汐接入与并发语义](../docs/CURATION.md)。

| 路径 | 说明 |
| --- | --- |
| `GET /api/gallery-mode` | 访客可见 `pilot`，仅演示模式另返回演示账号说明 `hint`。 |
| `POST /api/admin/invitations` | 仅独立内测馆的馆员。返回 `id,expiresAt,code`；每码一次，30 分钟有效，同时待用上限 20 张，满额 409。 |
| `GET /api/admin/invitations`、`DELETE /api/admin/invitations/{id}` | 仅独立内测馆的馆员。按签发顺序返回待用的 `id,expiresAt`，不返回原码、摘要或注册者信息；撤销不再待用的码返回 409。 |
| `POST /api/register` | 仅未登录时，JSON `username,password,invitation`。成功直接登录，返回 `username,admin`。无效、过期、已用码或不合规输入 422，重名 409。若响应丢失，先用该账号登录核对。 |
| `POST /api/login`、`GET /api/me`、`POST /api/logout` | JSON `username,password`；登录后保留 Cookie。 |
| `POST /api/contributions` | multipart：`requestId` 为 UUID、`title` 1–120 字、`image` 为 PNG、JPEG 或 [GIF](#办一场展)，最多 8 MiB/1200 万像素、`destination=public`。成功返回 `artifactId,matched`；429 看 `Retry-After`，共享额度不可用返回 503。 |
| `GET /api/lobby`、`GET /api/lobby/surprise` | [世界大厅](src/main/java/world/Lobby.java)只展示 3 场最近开幕的非空公开展、6 件在架新作和按馆名排序的前 3 座开放馆。重开展刷新开幕时间，缺失时间的旧展排最后。随机从全部非空公开展和开放馆选择，无目标 404。 |
| `GET /api/holdings`、`GET /api/collection` | 公共目录、本人收藏；均含 `mime`，隐藏下架作品。个人列表另含 `reflection`，按 `collectedAt`（UTC，旧记录为 null）最新在前。 |
| `GET /api/holdings/{id}/history` | [藏品档案](src/main/java/world/Provenance.java)：只返回当前在架作品、首次入藏 `createdAt`（UTC，未记录为 null）与现有公开引用 `shows`；不含私人数据。 |
| `PUT /api/collection/{id}/reflection` | 本人的在架收藏，`reflection` 最多 500 个 Unicode 码点，空白清除。感想与收藏关系一并移除，不进入委托。 |
| `GET /api/collection/ids` | 本人在架收藏的作品号数组，公共目录、展墙与漫游核对收藏状态，不需要读取备注。 |
| `POST / PUT / DELETE /api/collection/{id}` | 收藏、保存 `{"note":"…"}`、移除。展墙和漫游收藏使用 `POST …/{id}?exhibitionId=展号`，来源须仍公开且包含该作品，否则 404。 |
| `GET /api/collection/organization` | 本人 `folders` 列表，`tags` 和 `memberships` 按在架作品号列出私人标签和所属夹号。 |
| `POST /api/collection/folders`、`PUT /api/collection/folders/{folderId}` | 创建、重命名，传 `{"name":"…"}`，1–40 字，同账号内重名 409。创建时可加 `ids` 一起归档，任一作品失效则连同新夹一起回滚。 |
| `POST /api/collection/organize` | `{"ids":[1,2],"tag":"晚归","add":true}`，或将 `tag` 换为 `folderId` 数字。一次 1–200 件，标签 1–24 字。`add:false` 只移除标签或夹内关系。夹不属于本人或不存在返回 404，任一收藏失效返回 409，整批不写入。 |
| `GET /api/exhibitions`、`GET /api/exhibitions/{id}` | 公开展与本人的私密展；直达 `/?exhibition={id}`。非本人访问未公开展返回 404。 |
| `POST /api/exhibitions`、`PUT /api/exhibitions/{id}` | JSON `title,intro,items`；每项传 `artifactId,caption,frame`，按数组顺序陈列。新展一律私密，返回 `id,version`；修改另传 `expectedVersion`。 |
| `POST /api/exhibitions/{id}/{publish,withdraw}` | 仅本人，传 `{"expectedVersion":当前版本号}`，公开前复核全部展项；版本冲突 409。 |
| `PUT /api/collection/{id}/curation` | 本人的策展资料 `description,scene,mood`（上限分别为 240、60、60 字），全空清除。 |
| `GET / POST / DELETE /api/curation/grant` | 本人查看、签发、撤销；签发传 `{"writable":false}` 或显式允许写入，只有签发时返回令牌。 |
| `GET /api/museums`、`GET /api/museums/{owner}` | 目录限开放馆；馆主可预览未开放馆，仍只列公开展览，封面跳过下架作品。 |
| `GET /api/museums/{owner}/desk` | 仅本人：最近 4 件在架收藏、最新私人草稿和可选封面。访客预览不请求工作台。 |
| `PUT /api/museums/me` | 仅普通账号；馆名 `name` 1–60 字、简介 `intro` 最多 600 字。显式 `published: true` 开馆。可选 `theme`（`linen` / `pine` / `dusk`）、`emblem`（`arch` / `sprout` / `orbit` / `reed`）、`motto`（最多 100 字）、`coverId`（本人公开展的在架作品）、`featuredId`（本人公开展）。这些可选字段省略保留；两个编号传 null 清空。 |
| `POST /study/unlock`、`GET /study/status` | 一次性授予会话试展访问；状态仅表示当前会话能否看展。 |
| `GET /study/pieces`、`GET /study/{id}/{thumbnail,original}` | 需单独的会话授权，编号不是馆藏 ID。不支持发布、收藏或修改。 |
| `GET /media/{id}/{original,thumbnail,download}` | 服务端读私有文件，无公开路径；下架或缩略图尚未生成时 404。 |
| `POST /api/reports`、`GET /api/reports` | 普通会员提交 `artifactId,category,detail`，返回举报 `id`；原因 `PRIVACY / RIGHTS / CONTENT / OTHER`，说明可空、最多 500 字。不可用作品 404，重复待办 409。GET 仅列本人记录、处理理由与时间。 |
| `GET /api/admin/reports`、`POST /api/admin/reports/{id}/decision` | 仅馆员；待办在前。提交 `outcome,reason`，处理理由 1–500 字，已处理或与作品当前在架状态冲突时 409。 |
| `GET / POST /api/feedback` | 仅普通会员，本人[反馈与异议](#私密反馈与异议)。提交 `category,detail,reportId?`，返回 `id`。 |
| `GET /api/admin/feedback`、`POST /api/admin/feedback/{id}/reply` | 仅馆员查看和答复；提交 `reply`，不会影响作品状态。 |
| `GET /api/admin/actions` | 仅馆员，最近 100 条记录，含处理人、作品号、关联举报号（直接操作为空）、结果、理由和时间。 |
| `GET /api/admin/holdings`、`POST /api/admin/holdings/{id}/{suspend,restore}` | 仅馆员；页面直接操作要求填写 `reason`。旧客户端无请求体时记录为未附说明；重复变更返回 409。 |
| `GET /api/admin/jobs`、`POST /api/admin/jobs/{id}/retry` | 任务状态与人工重放，不接受任意存储路径。 |

局限：演示馆和恢复副本只限本机，演示账号仍固定且口令公开。独立内测馆可显式启用私网 HTTPS；此时上表中的匿名内容读取均须先登录，关闭委托和试展。内测请求限额与媒体空间见[运行保护](HOSTING.md#运行保护)；没有密码找回、改名、注销、公网部署、网关流量治理或真实运营负载。默认应用不依赖 MinIO、RocketMQ 或 Redisson。目前已接入馆藏、收藏、策展与漫游，不等于原型全量移植。未把历史图片、试展样本或个人资料导入应用数据库。
