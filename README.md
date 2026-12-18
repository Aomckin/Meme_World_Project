# 迷因世界计划 · Meme World Project

迷因世界计划是 Meme Vault 同源而独立的孪生项目。Meme Vault 服务个人收藏，迷因世界把收藏延伸到可互访的展馆。收藏者可以保留私人记录，也可以挑选藏品、写下策展序言和铭牌，把作品装入画框并邀请他人参观。

Meme 是可演化的文化表达，Artifact 是具体藏品，Asset 是媒体资源，CollectionEntry 是自己的收藏记录，Exhibit 则承载作品在某场展览中的位置、画框和铭牌。上传、收藏、公开藏品与公开展览分别处理。公开展览只展示已获准公开的藏品，私人标签与描述留在各自收藏里。

## v0.0.1 本地原型

本轮验证私人上传、布展、观展和跨账号收藏。后端为 FastAPI + SQLite + Pillow，页面为 Jinja2 与 CSS，使用独立数据库及私有媒体目录。默认应用地址为 [127.0.0.1:8011](http://127.0.0.1:8011)。

在本仓库根目录使用 PowerShell 7 和 Python 3.11 或更高版本：

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe -m world
```

初次启动创建 `data/world.db` 和 `data/media/`，重启后继续使用已有数据。按 Ctrl+C 关闭前台进程。[环境变量示例](world.env.example)列出端口、数据目录和测试密码的覆盖方式，密码覆盖在数据库首次初始化时生效。启动器绑定 127.0.0.1，端口需避开 Vault 的 8002。

| 本地测试账号 | 密码 | 用途 |
| --- | --- | --- |
| `curator` | `gallery-a` | A，上传、整理藏品并策展 |
| `visitor` | `gallery-b` | B，观展并保存独立收藏 |

1. 用 A 登录，在「我的收藏」上传 PNG、JPEG 或 GIF。每张最多 8 MiB，单个账号最多上传 30 件。收藏及个人标签、描述默认私密。
2. 在「策展室」创建展览，从收藏挂上墙，调整顺序、画框和铭牌，打开私人预览。
3. 先在收藏页分别公开对应藏品，再在策展室公开展览。含私密展项时，系统会提示需要公开或移除的作品。
4. 用另一个浏览器会话登录 B，从「展览目录」观展，打开展品并加入收藏。B 可以编辑自己的私人记录。
5. 撤回展览会关闭访客入口。单独撤回藏品会隐藏公开展项，并阻止访客继续使用旧媒体链接。B 的收藏记录保留，会显示藏品已撤回。

## 个人展馆

首页「创建我的展馆」注册独立的本机账号，昵称随公开展览展示。注册后可编辑馆名、简介，在目录开放或关闭馆舍主页。主页只列出已公开的展览，关馆与撤展互不代替；私密草稿只在自己的策展室。旧库启动时增建展馆资料表，默认不开放主页。开发账号只用于演示，不要存入个人内容。

## 本机启动和离线备份

Windows 可双击 [Start World.cmd](<Start World.cmd>)，首次需 Python 3.11+ 和安装依赖所需的网络。窗口保持打开，访问 [本机展馆](http://127.0.0.1:8011)。

停服后在项目根目录执行，路径按实际数据位置调整。目标须为尚不存在的新目录，不会覆盖旧库：

```powershell
New-Item -ItemType Directory -Force backups
.\.venv\Scripts\python.exe -m world.backup create data backups/snapshot-01
.\.venv\Scripts\python.exe -m world.backup restore backups/snapshot-01 backups/restored-01
$env:WORLD_DATA_DIR = 'backups/restored-01'
.\.venv\Scripts\python.exe -m world
```

备份含 World 数据库、账号密码哈希、私人记录及资源表引用的媒体（不包含 Vault），不含可用登录会话。清单 SHA-256 用于校验损坏，不提供加密或来源认证，请只恢复自己的可信备份并另存副本。验证结束后关闭这个终端即可恢复默认路径。

## 测试与演示

```powershell
.\.venv\Scripts\python.exe -m pip install -r requirements-dev.txt
.\.venv\Scripts\python.exe -m pytest -q
```

[验收报告](ACCEPTANCE.md)记录两账号浏览器流程、独立重启及截图。演示素材由脚本在本地创作，再通过应用上传。若要从空 World 数据目录重跑可截图的流程，先在启动服务的 PowerShell 中设置 `$env:WORLD_DATA_DIR = '.runtime/visual-data'`，启动应用后在另一窗口执行 `.\.venv\Scripts\python.exe scripts/accept_browser.py`。脚本使用 Windows 上已安装的 Microsoft Edge。

此版本使用开发账号，当前支持一个展馆、二维展厅和单资源藏品。物理文件去重、正式注册、举报下架、备份恢复及公开部署仍属后续工作。首阶段在 **2027-05-31** 前交付由非创始人实际使用的可持续服务，具体范围见路线图。

## 项目依据

- [项目愿景](VISION.md)
- [领域模型](DOMAIN_MODEL.md)
- [初版路线图](ROADMAP.md)
- [本轮开发任务](GENESIS_TASK.md)
- [工程资产评估](ENGINEERING_ASSESSMENT.md)
- [协作规则](AGENTS.md)
