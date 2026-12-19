# 迷因世界计划 · Meme World Project

**日常开发**：在根目录双击 [Start Java World.cmd](<Start Java World.cmd>)，打开 `http://127.0.0.1:8012`。使用登录框列出的测试账号和自制图片，体验公共入藏、独立收藏和[二维展览](java/acceptance/exhibition.png)。不要上传私人图片。

**其他入口**在 `scripts/`：[Python 原型](<scripts/Start World.cmd>) · [独立试展](<scripts/Gallery Lab.cmd>) · [Vault 只读模式](<scripts/Start World with Vault.cmd>)。Java 与 Python 属于同一个项目，不共享数据库、媒体或登录状态。

**开发资料**：[运行与架构](java/README.md) · [首周任务](docs/JAVA_MVP_TASK.md) · [验收记录](docs/ACCEPTANCE.md) · [长期路线](docs/ROADMAP.md)。首周优先完成后端验证与简历准备，暂停扩展展馆。

---

以下是 **Python 原型**说明。原有浏览器私藏、样本、3D 与词典仍使用原来的入口。

**v0.0.3 · Windows 本机 3D 展馆初版**。收藏作品、布置有独立铭牌的展览，走进其他账号开放的展馆。默认以天光馆、自由行走和原位近看作为 3D 观展入口，保留绿绸馆与旧三版。World 的账号、数据库、媒体和会话都与 Meme Vault 独立。

## 自由 3D 试展（Gallery Lab）

**这台电脑已有样本，直接双击 [Gallery Lab.cmd](<scripts/Gallery Lab.cmd>)**。会在本机随机端口启动独立试展并请求浏览器打开；若未自动打开，复制终端显示的临时地址。无需登录或先启动 World、Vault。不要转发该地址；关闭标签页不会停服，在启动窗口按 Ctrl+C 结束。

- 默认进入白色「天光馆 3D」，30 件分挂在三间相连的展室。顶部换到「绿绸馆 3D」，同组作品改为错层挂画，可以绕到双面展墙背后，穿过门洞进入红色邻室。[两馆与近看实景（自制画作）](docs/acceptance/free-museums.jpg)。两馆均需 WebGL 2，推荐本机 Edge。无需下载模型、引擎或纹理。
- **桌面 FPS**：在 3D 馆单击空白处或按 H，隐藏界面并请求浏览器锁定鼠标。如果提示请允许。直接移动鼠标环顾，不用按住；用屏幕中心的小点对准作品后单击近看。近看时会释放鼠标，退后再恢复环顾。按 H 或 Esc 退出 FPS，恢复普通指针。浏览器拒绝锁定时只能在窗口内移动环顾；切回普通界面后可直接点画或操作菜单。
- **漫游手感**：按 H 或 Esc 退出 FPS，点右上角滑杆按钮或底部馆号。移动速度、鼠标灵敏度可分别调到 25%–200%，每档 5%。「恢复默认」将两项还原为 100%，不改变站位或画幅。移速适用于行走、加速、摇杆、升降和滚轮；灵敏度只调 FPS 鼠标环顾。两馆共用设置，浏览器允许本地存储时刷新同一地址仍生效。Gallery Lab 重启可能换端口，换端口后需重新设置。
- **行走**：WASD 移动，按住 Shift 加速，滚轮小步前后移动，Q 降 E 升，R 回入口。方向键也能行走和转向。触屏用左下摇杆、右侧 ± 及滑动环顾。右上小地图标出位置和朝向。F 全屏。
- **看画**：点画移动到框前，保留墙面和铭牌，← → 看相邻展项；再点画面或按 Esc 退后。同馆返回先前机位，跨馆后退至新馆入口。底部馆号可跳馆，PageUp / PageDown 换馆。画幅可试调 75%–100%，更换布局会重置机位，不改策展记录。
- [原三版（自制画作）](docs/acceptance/gallery-lab.jpg) 仍可从顶部切换，窄屏横滑选择。沿墙拖动或滚轮、方向键移动，点门换厅，支持每厅 2、4、6 件。点画改为放大场景，不再自动打开信息窗。
- 私人试展是用户授权的一次性快照：240 张 Vault 缩略图，默认每馆 30 件，共 8 组。采用本地序号，不带真实标题、标签、描述或原图，近看也只是放大缩略图。样本保存在 `.runtime/private-walk/`，**不加密**，与源库后续变动无关，不进 Git 或 World 备份。仅在自己控制的电脑使用；任何能读该目录的人都能看到图片。停服后移除这个目录即可清除本机试展样本。
- 换机器时需先安装下文运行依赖。只有在明确授权且确实要重新抽样时才运行 `.\.venv\Scripts\python.exe -m world.preview --sample`，来源同 `WORLD_VAULT_DIR`，不会覆盖现有样本。普通启动试展不访问 Vault。

**在 World 中使用**：打开有作品的展览或「私人预览」→「入馆漫游」。使用该展览有权展示的作品和铭牌，近看访问受控原图，可进入藏品详情。原平面页面保留；试展样本不会混入正式展览。

## 第一次运行 World

1. 双击 [Start World.cmd](<scripts/Start World.cmd>)，保持窗口打开，浏览器访问 [127.0.0.1:8011](http://127.0.0.1:8011)。需要 Python 3.11+；缺少环境时会创建 `.venv` 并安装依赖，需要联网。
2. 首页选择「创建我的展馆」，设定账号、馆长昵称和至少 10 位密码。没有密码找回功能。展馆默认私密，勾选开放后才在目录出现。关馆不等于撤展；馆名和昵称随公开展览展示。
3. 「我的收藏」选择 PNG/JPEG/GIF（每件最多 8 MiB）。「仅存本机」把图片放在当前浏览器，不上传。「贡献给公共馆藏」经确认后上传原图和标题，公开贡献者昵称，由服务端管理。每个账号累计限 30 件新上传，相同公共原件只加入收藏，不消耗新名额。
4. 「策展室」创建私密展览，按列表顺序勾选多件作品挂墙，编辑铭牌、画框和顺序。每个表单单独保存，请先保存当前编辑再排序或跳转。私人预览不改变公开状态。
5. 本机私藏不进入服务端策展室。若要公开，选「贡献此原件 → 确认贡献」。贡献后本机副本、标签和描述保留，不会同步到账号收藏。原图可能包含位置等元数据，请先核对。首页「公共馆藏」可直接查看和下载已入藏作品，登录后可收藏、布展和标注关联。
6. 按 Ctrl+C 停止。重启继续使用 `data/world.db` 与 `data/media/`。旧库建议先备份。第一次启动新版时，仅给已入藏作品（包括下架作品）补建指纹，不转移、删除或公开旧版私人文件。不要用旧程序操作已升级的库。

仅用于本机演示：预置账号 `curator` / `gallery-a` 和 `visitor` / `gallery-b`，已有库可能在初始化时改过密码。不要将私人内容放进演示账号。当前没有邀请制、线上举报审核或外网限流，请勿转发端口或投入公网使用。

## 本机私藏不是云备份

- 使用支持 IndexedDB 的浏览器并启用 JavaScript。页面打开后，本机保存、预览、标签、描述、搜索、另存原图和移除均在浏览器内完成。即使存储不可用也不会自动改成上传。首次打开或刷新 World 仍需要服务运行。
- 缓存按浏览器配置、站点来源（包括主机和端口）和 World 账号分区。退出不会清空；切换账号后界面不显示前一账号的私藏。没有设备级加密，请勿把共用浏览器配置当成保密空间。
- 清除站点数据、无痕窗口关闭或浏览器回收空间都可能丢失缓存。另存原图保留副本，World 备份不包含这一区域。下方「账号收藏」的私人记录仍在服务端，账号搜索词会进入请求和浏览器历史。

## 馆藏管理与权限

- `POST /collection/upload` 只接受 `destination=public`；`private` 和缺少选择的请求返回 422，不创建媒体或记录。服务端在写事务中按原件 SHA-256 查重；已入藏的原件只添加或复用本人的收藏，不变更原作品标题、署名、入藏时间和任何人的笔记。仅文件名和标题不同不算新作品，已下架原件重传返回 409。
- 在公共藏品详情可查看相近画面提示、按编号公开标注版本候选、改编、同梗或一般关联，或撤回自己的标注。仅在架馆藏可互相关联。不同字节不会被自动合并；画面相似可能误判或漏报，GIF 仅比较首帧。
- 个人移除账号收藏只清除自己的记录及相应展项。无人收藏的馆藏仍能在 `/holdings` 和 `/api/holdings` 找到。按藏品编号倒序每批 30 件，使用 `next_before` 作为下一批的 `before`。
- 旧版服务端私藏仍允许本人下载和私展。旧版公开授权仍可撤回，上传者移除这类收藏也会撤回公开。上传者可在「转为公共馆藏」确认，向 `POST /collection/{entry_id}/contribute` 提交 `artifact_id` 及 `confirm=contribute`。命中同一公共原件时，另收藏现有馆藏，不改旧记录、旧权限和已布置的展项。历史重复馆藏不追溯合并。
- 仅由受信任的服务端操作者执行下列命令，目录换成实际 World 数据目录，`42` 换成公共藏品编号（不是个人收藏编号）。下架后目录、展览、检索、原图、缩略图、下载均不再提供该作品，贡献者也不能自行恢复；保留各人笔记和展项。恢复会使已有公开展项重新可见。已下载的副本不能追回。

```powershell
.\.venv\Scripts\python.exe -m world.holdings suspend data 42
.\.venv\Scripts\python.exe -m world.holdings restore data 42
```

## 迷因词典与作品版本

1. 从首页或「公共馆藏」打开「迷因词典」（`/memes`），按名称或释义查找。登录后可以创建公开词条，填写名称和释义。两项去掉首尾空格后都相同会打开已有词条；同名不同义可并存。词条有独立编号，即使没有作品也保留。暂未开放改名、修订释义或删除词条，请勿填入个人信息。
2. 进入词条，用「从账号收藏标注作品」选择在架公共馆藏；也可从任何在架公共作品页「标注所属迷因」。标注显示昵称，可选填公开理由。多人标注同一件作品只计一件；重复提交同一归属仅更新自己的理由。撤回请到作品页点「撤回此归属」。这不改变任何人的收藏、作品或其他标注。
3. 跨梗作品可分别标注多个词条，在词条页沿作品的「也属于」跳转。要表达改编方向，在**新作**页点「标注与另一件馆藏的关系」，选「改编自」，填**原作**编号。两件作品都归入同一词条时，该词条会展示这条改编关系。不会从画面相似、同梗标注或改编关系推断词条归属。
4. 压缩版、不同尺寸等文件可以先独立贡献，再在**候选文件**的作品页标注「可能是同一作品的不同版本」，目标填**主作品**编号。服务端操作者核实后才登记。主作品页可打开和下载其他版本，来源页可返回主作品。登记不是合并：不复制文件，不改变原编号、署名、收藏、展项、词条归属和重复上传时的匹配对象。

```powershell
# 示例：主作品 #42，候选文件来自 #53；两条命令分别为确认、解除，不必连续执行。
.\.venv\Scripts\python.exe -m world.holdings attach-version data 42 53
.\.venv\Scripts\python.exe -m world.holdings detach-version data 42 53
```

- 一件主作品可挂多份文件，但不能形成多级嵌套。撤回个人候选标注不等于解除已登记版本。任何一端下架都会隐藏这条版本关系并停用对应的版本链接；另一件独立在架作品原有的访问权限不变。下架也会隐藏该作品的词条标注、跨梗入口、改编记录并更新计数。恢复后按当前关系再显示。
- 只读接口：`GET /api/memes?q=关键词`、`GET /api/memes/{meme_id}`（作品、署名理由、同作品的其他词条、词条内改编），在架公共作品的 `GET /api/artifacts/{artifact_id}` 增加 `memes`、`versions`。已登记的文件经 `/media/{主作品编号}/versions/{来源编号}/{original|thumbnail|download}` 读取。
- 登录表单：`POST /memes`（`name`、`description`），`POST /memberships`（`meme_id`、`artifact_id`、可选 `reason`），`POST /memes/{meme_id}/works/{artifact_id}/remove`（仅撤回本人标注）。本机私藏、旧版私人文件及仅授权展示的作品不参与。

## 浏览自己的 Vault（可选）

先用普通模式注册个人 World 账号并停服，再双击 [Start World with Vault.cmd](<scripts/Start World with Vault.cmd>)。在本机终端输入刚注册的 **World 账号和密码**，密码输入不回显。浏览器中以同一账号登录，点击「Vault 只读」。不需输入 Vault 密码，也不要求 Vault 服务运行。

- 本次进程只授权该个人账号，拒绝上述两个演示账号。其他账号和访客无法查看列表和缩略图。下次普通启动自动关闭。此模式仅用于本人控制的电脑，由操作系统用户决定是否授权，不能当作多人共享主机隔离方案。
- 默认读取同级 `Meme Vault/data`，按作品分页（24 件/页），可跳页，组图横滑。只显示仓库编号、标题及现有缩略图，不读私人笔记或标签，不请求原图，不自动导入或公开，不能直接挂墙。无缩略图时不回退到原图。
- 如果 Vault 有 WAL、共享内存或事务日志，或读取时库发生变化，停止读取。请等待写入结束或正常关闭 Vault 后重试，不要手动删日志文件。
- `WORLD_VAULT_DIR` 是只读来源，`WORLD_DATA_DIR` 是 World 独立可写目录，切勿混用。参见[环境变量](config/world.env.example)、[复用与许可说明](docs/ENGINEERING_ASSESSMENT.md#L18-L25)。

## 手动启动和离线备份

在仓库根目录用 PowerShell（端口 8002 留给 Vault，启动器只监听 127.0.0.1）：

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r config/requirements.txt
.\.venv\Scripts\python.exe -m world
# 或先停止普通实例，再执行 .\.venv\Scripts\python.exe -m world --vault
```

停服后执行以下命令，按实际位置调整路径。目标父目录须存在，目标须为尚不存在的新目录，不会原地覆盖：

```powershell
New-Item -ItemType Directory -Force backups
.\.venv\Scripts\python.exe -m world.backup create data backups/snapshot-01
.\.venv\Scripts\python.exe -m world.backup restore backups/snapshot-01 backups/restored-01
$env:WORLD_DATA_DIR = 'backups/restored-01'
.\.venv\Scripts\python.exe -m world
```

备份含 World 数据库、密码哈希、私人记录及资源表引用的媒体（不含 Vault），不含可用登录会话。SHA-256 清单用于检测损坏，不提供加密或来源认证，请只恢复自己的可信备份并另存副本。验证结束后关闭这个终端即可恢复默认路径。

## 验证

```powershell
.\.venv\Scripts\python.exe -m pip install -r config/requirements-dev.txt
.\.venv\Scripts\python.exe -m pytest -q
```

三维和原三版的独立验收分别运行 `.\.venv\Scripts\python.exe scripts/accept_free.py`、`.\.venv\Scripts\python.exe scripts/accept_walk.py`，自动创建临时服务和合成图，不读取私人样本。

双账号浏览器复测使用自制素材和空 World 目录。运行服务前设 `$env:WORLD_DATA_DIR = '.runtime/visual-data'`（重跑请换新目录），用普通模式启动，另一窗口执行 `.\.venv\Scripts\python.exe scripts/accept_browser.py`。需要本机 Edge；截图写入 `.runtime/acceptance/`。完整范围见[验收报告](docs/ACCEPTANCE.md)。

[项目愿景](docs/VISION.md) · [领域模型](docs/DOMAIN_MODEL.md) · [路线图](docs/ROADMAP.md) · [原型任务](docs/GENESIS_TASK.md) · [工程资产评估](docs/ENGINEERING_ASSESSMENT.md) · [协作规则](AGENTS.md)
