# 迷因世界计划 · Meme World Project

**v0.0.3 · Windows 本机 3D 展馆初版**。收藏作品、布置有独立铭牌的展览，走进其他账号开放的展馆。默认以天光馆、自由行走和原位近看作为 3D 观展入口，保留绿绸馆与旧三版。World 的账号、数据库、媒体和会话都与 Meme Vault 独立。

## 自由 3D 试展（Gallery Lab）

**这台电脑已有样本，直接双击 [Gallery Lab.cmd](<Gallery Lab.cmd>)**。会在本机随机端口启动独立试展并请求浏览器打开；若未自动打开，复制终端显示的临时地址。无需登录或先启动 World、Vault。不要转发该地址；关闭标签页不会停服，在启动窗口按 Ctrl+C 结束。

- 默认进入白色「天光馆 3D」，30 件分挂在三间相连的展室。顶部换到「绿绸馆 3D」，同组作品改为错层挂画，可以绕到双面展墙背后，穿过门洞进入红色邻室。[两馆与近看实景（自制画作）](acceptance/free-museums.jpg)。两馆均需 WebGL 2，推荐本机 Edge。无需下载模型、引擎或纹理。
- **桌面 FPS**：在 3D 馆单击空白处或按 H，隐藏界面并请求浏览器锁定鼠标。如果提示请允许。直接移动鼠标环顾，不用按住；用屏幕中心的小点对准作品后单击近看。近看时会释放鼠标，退后再恢复环顾。按 H 或 Esc 退出 FPS，恢复普通指针。浏览器拒绝锁定时只能在窗口内移动环顾；切回普通界面后可直接点画或操作菜单。
- **漫游手感**：按 H 或 Esc 退出 FPS，点右上角滑杆按钮或底部馆号。移动速度、鼠标灵敏度可分别调到 25%–200%，每档 5%。「恢复默认」将两项还原为 100%，不改变站位或画幅。移速适用于行走、加速、摇杆、升降和滚轮；灵敏度只调 FPS 鼠标环顾。两馆共用设置，浏览器允许本地存储时刷新同一地址仍生效。Gallery Lab 重启可能换端口，换端口后需重新设置。
- **行走**：WASD 移动，按住 Shift 加速，滚轮小步前后移动，Q 降 E 升，R 回入口。方向键也能行走和转向。触屏用左下摇杆、右侧 ± 及滑动环顾。右上小地图标出位置和朝向。F 全屏。
- **看画**：点画移动到框前，保留墙面和铭牌，← → 看相邻展项；再点画面或按 Esc 退后。同馆返回先前机位，跨馆后退至新馆入口。底部馆号可跳馆，PageUp / PageDown 换馆。画幅可试调 75%–100%，更换布局会重置机位，不改策展记录。
- [原三版（自制画作）](acceptance/gallery-lab.jpg) 仍可从顶部切换，窄屏横滑选择。沿墙拖动或滚轮、方向键移动，点门换厅，支持每厅 2、4、6 件。点画改为放大场景，不再自动打开信息窗。
- 私人试展是用户授权的一次性快照：240 张 Vault 缩略图，默认每馆 30 件，共 8 组。采用本地序号，不带真实标题、标签、描述或原图，近看也只是放大缩略图。样本保存在 `.runtime/private-walk/`，**不加密**，与源库后续变动无关，不进 Git 或 World 备份。仅在自己控制的电脑使用；任何能读该目录的人都能看到图片。停服后移除这个目录即可清除本机试展样本。
- 换机器时需先安装下文运行依赖。只有在明确授权且确实要重新抽样时才运行 `.\.venv\Scripts\python.exe -m world.preview --sample`，来源同 `WORLD_VAULT_DIR`，不会覆盖现有样本。普通启动试展不访问 Vault。

**在 World 中使用**：打开有作品的展览或「私人预览」→「入馆漫游」。使用该展览有权展示的作品和铭牌，近看访问受控原图，可进入藏品详情。原平面页面保留；试展样本不会混入正式展览。

## 第一次运行 World

1. 双击 [Start World.cmd](<Start World.cmd>)，保持窗口打开，浏览器访问 [127.0.0.1:8011](http://127.0.0.1:8011)。需要 Python 3.11+；缺少环境时会创建 `.venv` 并安装依赖，需要联网。
2. 首页选择「创建我的展馆」，设定账号、馆长昵称和至少 10 位密码。没有密码找回功能。展馆默认私密，勾选开放后才在目录出现。关馆不等于撤展；馆名和昵称随公开展览展示。
3. 「我的收藏」上传 PNG/JPEG/GIF，每件最多 8 MiB，每个账号累计限上传 30 件。选择「贡献给公共馆藏」或「上传到私人收藏」。前者立即公开原图、标题及贡献者昵称，交由服务端管理；后者仅本人可见。搜索词会出现在本机浏览器历史，勿在共享浏览器输入敏感内容。
4. 「策展室」创建私密展览，按列表顺序勾选多件作品挂墙，编辑铭牌、画框和顺序。每个表单单独保存，请先保存当前编辑再排序或跳转。私人预览不改变公开状态。
5. 公开展览不会自动公开私人藏品。可在「我的收藏」选择「转为公共馆藏 → 确认贡献」，或者从展览移除不能公开的展项。首页「公共馆藏」可直接查阅与收藏已入藏作品，不必先挂进展览。公共内容无需登录即可查看原图和下载，登录后可加入收藏；私人标签和笔记不对外展示。
6. 按 Ctrl+C 停止。重启继续使用 `data/world.db` 与 `data/media/`。重要旧库建议先按下文备份。新版启动时新增馆藏登记表及收藏访问视图，不自动将旧作品转成贡献。不要用旧程序操作已升级的库。

仅用于本机演示：预置账号 `curator` / `gallery-a` 和 `visitor` / `gallery-b`，已有库可能在初始化时改过密码。不要将私人内容放进演示账号。当前没有邀请制、线上举报审核、外网限流或物理去重，请勿转发端口或投入公网使用。

## 馆藏管理与权限

- `POST /collection/upload` 以 `destination=public` 明确贡献，`private` 或旧客户端没有传值时只存私人收藏。已上传的作品可由上传者向 `POST /collection/{entry_id}/contribute` 提交 `artifact_id` 及 `confirm=contribute`。个人移除收藏只清除自己的记录及相应展项，不撤回公共馆藏，不删除其他人的收藏或媒体。无人收藏的馆藏仍能在 `/holdings` 和 `/api/holdings` 找到。按藏品编号倒序每批 30 件，使用 `next_before` 作为下一批的 `before`。
- 私人藏品允许本人下载和私展，禁止跨账号访问、收藏及公开布展。移除后本人旧链接也失效，物理文件清理未实现。旧版已经公开但未贡献的作品仍按原授权可读、可撤回；上传者移除这类旧收藏也会撤回公开。它们不进公共目录，除非明确贡献。
- 仅由受信任的服务端操作者执行下列命令，目录换成实际 World 数据目录，`42` 换成公共藏品编号（不是个人收藏编号）。下架后目录、展览、检索、原图、缩略图、下载均不再提供该作品，贡献者也不能自行恢复；保留各人笔记和展项。恢复会使已有公开展项重新可见。已下载的副本不能追回。

```powershell
.\.venv\Scripts\python.exe -m world.holdings suspend data 42
.\.venv\Scripts\python.exe -m world.holdings restore data 42
```

## 浏览自己的 Vault（可选）

先用普通模式注册个人 World 账号并停服，再双击 [Start World with Vault.cmd](<Start World with Vault.cmd>)。在本机终端输入刚注册的 **World 账号和密码**，密码输入不回显。浏览器中以同一账号登录，点击「Vault 只读」。不需输入 Vault 密码，也不要求 Vault 服务运行。

- 本次进程只授权该个人账号，拒绝上述两个演示账号。其他账号和访客无法查看列表和缩略图。下次普通启动自动关闭。此模式仅用于本人控制的电脑，由操作系统用户决定是否授权，不能当作多人共享主机隔离方案。
- 默认读取同级 `Meme Vault/data`，按作品分页（24 件/页），可跳页，组图横滑。只显示仓库编号、标题及现有缩略图，不读私人笔记或标签，不请求原图，不自动导入或公开，不能直接挂墙。无缩略图时不回退到原图。
- 如果 Vault 有 WAL、共享内存或事务日志，或读取时库发生变化，停止读取。请等待写入结束或正常关闭 Vault 后重试，不要手动删日志文件。
- `WORLD_VAULT_DIR` 是只读来源，`WORLD_DATA_DIR` 是 World 独立可写目录，切勿混用。参见[环境变量](world.env.example)、[复用与许可说明](ENGINEERING_ASSESSMENT.md#L18-L25)。

## 手动启动和离线备份

在仓库根目录用 PowerShell（端口 8002 留给 Vault，启动器只监听 127.0.0.1）：

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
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
.\.venv\Scripts\python.exe -m pip install -r requirements-dev.txt
.\.venv\Scripts\python.exe -m pytest -q
```

三维和原三版的独立验收分别运行 `.\.venv\Scripts\python.exe scripts/accept_free.py`、`.\.venv\Scripts\python.exe scripts/accept_walk.py`，自动创建临时服务和合成图，不读取私人样本。

双账号浏览器复测使用自制素材和空 World 目录。运行服务前设 `$env:WORLD_DATA_DIR = '.runtime/visual-data'`（重跑请换新目录），用普通模式启动，另一窗口执行 `.\.venv\Scripts\python.exe scripts/accept_browser.py`。需要本机 Edge；截图写入 `.runtime/acceptance/`。完整范围见[验收报告](ACCEPTANCE.md)。

[项目愿景](VISION.md) · [领域模型](DOMAIN_MODEL.md) · [路线图](ROADMAP.md) · [原型任务](GENESIS_TASK.md) · [工程资产评估](ENGINEERING_ASSESSMENT.md) · [协作规则](AGENTS.md)
