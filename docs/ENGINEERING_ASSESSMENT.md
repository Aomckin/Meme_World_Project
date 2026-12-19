# 迷因世界计划 · 工程资产评估

## 2026-12-19 · 当前工程边界

[Java 单体](../java/README.md)是唯一运行和开发入口。直接迁入自制的 WebGL 与沿墙展厅模块；前端用相同的展览详情、展项顺序、画框、独立铭牌和媒体权限。开放个人展馆只聚合已公开展览。保留旧 MIT 来源说明，不继续维护旧服务、脚本或 SQLite 业务库。原型参照：`git show 61eabd6:README.md`。

[离线取样](../java/src/test/java/world/VaultSampleExport.java)只在指定测试类并显式授权时访问同级 Vault。只读 SQLite 默认仓索引，校验原图字节、摘要、解码和比例。SQLite 驱动限测试作用域。试展读取独立快照，不实时查询 Vault，不导入 MySQL。启动授权绑定一个浏览器会话，不是本机文件加密；限制与实测见[验收记录](ACCEPTANCE.md)。

## 以下为阶段决策，按当时版本保留

> 2026-12-12 · Genesis 01 · v0.0.1 本地原型

World 与 Vault 独立维护和运行。本轮对照 Vault 源码 `1b33a1d11d5b` 做定向只读审查，现有两个本地文档修改保留。设计以 [创世任务书](GENESIS_TASK.md)和 v0.2 [领域模型](DOMAIN_MODEL.md)为准。

| Vault 资产与源码 | 复用结论 | 依据与风险 |
| --- | --- | --- |
| 分页算法 [`frontend/src/pagination.ts`](<../../Meme Vault/frontend/src/pagination.ts>)、下载命名 [`app/utils/download_names.py`](<../../Meme Vault/app/utils/download_names.py>) | 直接复用候选 | 无 Vault 运行时依赖。原型未用分页或归档，仅保留为后续候选。 |
| 图像处理 [`app/storage/image_storage.py`](<../../Meme Vault/app/storage/image_storage.py>)、[存储测试](<../../Meme Vault/tests/test_image_storage.py>) | 改造后复用 | 沿用 Pillow 内容识别、随机存储名、等比缩略图和 GIF 首帧思路，World 独立编写实现并添加像素和帧限制。Vault 的本地路径回退与删除规则依赖现有布局。 |
| 视觉交互 [`frontend/src/ui.ts`](<../../Meme Vault/frontend/src/ui.ts>)、[`frontend/src/viewport-lifecycle.ts`](<../../Meme Vault/frontend/src/viewport-lifecycle.ts>)、[主题预设](<../../Meme Vault/app/vault_themes.py>) | 改造后复用候选 | 借鉴缩略图占位与层次感，图库卡片仍耦合 Vault 的资料库状态、仓库类型和媒体 URL。原型自行实现展厅墙面、画框和铭牌。 |
| 身份和资源读取 [`app/auth.py`](<../../Meme Vault/app/auth.py>)、[`app/main.py`](<../../Meme Vault/app/main.py>)、[`app/api/vaults.py`](<../../Meme Vault/app/api/vaults.py>) | 重新实现 | Vault 会话主要保存进程内角色，共享密钥用于交换会话；媒体依赖角色、目录或仓库。World 用独立用户、数据库会话和逐藏品读权限。 |
| ORM、模型与文件边界 [`app/database.py`](<../../Meme Vault/app/database.py>)、[`app/models/meme_image.py`](<../../Meme Vault/app/models/meme_image.py>)、[`app/models/collection.py`](<../../Meme Vault/app/models/collection.py>)、[`app/services/meme_service.py`](<../../Meme Vault/app/services/meme_service.py>) | 重新实现 | Vault 的 `vault_id` 是资产分区，查重按仓库，Meme 删除会清理媒体。World 分开 Asset、Artifact、CollectionEntry、Exhibition 和 Exhibit，收藏移除或展览撤回保留媒体。 |
| 语义、导入、发布 [`app/services/semantic_index.py`](<../../Meme Vault/app/services/semantic_index.py>)、[`app/services/import_job_service.py`](<../../Meme Vault/app/services/import_job_service.py>)、[`app/services/publisher_service.py`](<../../Meme Vault/app/services/publisher_service.py>) | 暂缓引入 | NumPy、外部 Provider、归档作业、发布插件和会话都超出本轮闭环。后续导入应有明确数据映射和用户授权。 |

Vault 根目录 [LICENSE](<../../Meme Vault/LICENSE>) 声明 MIT。本轮借鉴技术思路和测试切面，World 的代码、视觉及演示图片独立编写或生成。后续复制源码时应记录文件和上游提交，并遵循版权与许可声明保留要求。随仓库素材与第三方插件的授权需单独核对。

## Vault 只读桥接（2026-12-18）

- World 保持自己的 SQLite 与媒体目录，不接入 Vault 数据库写入、公开分享、导入或会话。
- 首版桥接只在 `python -m world --vault` 启动进程开启，由启动者现场验证一个已注册个人 World 账号；默认不启用，curator/visitor 演示账号不接受。该账号获得全部 Vault 仓库的本机只读标题和缩略图访问，其他 World 账号与访客在 API 和缩略图路由均被拦截。
- Vault 查询经 `mode=ro&immutable=1`、`query_only` 和文件快照前后检查；有 WAL/事务日志时拒绝读取，避免绕过未提交 WAL 看旧库。legacy 与 `data/vaults/{slug}` 缩略图路径只接受 Vault 生成格式名并限制在原生缩略图根目录，不提供 Vault 原图。
- 经授权只读核验 Vault 正式库必要表结构和计数，不读取真实标题、图片、标签、描述。测试构造虚构双仓和自制缩略图，正式图像呈现未验收。
- 复用来源：Meme Vault `1b33a1d11d5bd86e8779cb4d368a08ffa4603da9`（[MIT 许可](VAULT-LICENSE.txt)）。从 `app/utils/download_names.py` 选取单张下载命名函数用于 World 原图下载；`frontend/src/pagination.ts` 页码窗口算法改写为 Python 服务端渲染；对照 `app/storage/vault_storage.py` 分仓路径规则独立实现只读适配，不实例化会自动建目录的 Vault 存储类。

## 2026-12-19 · Java 后端已回到主线

[启动与状态图](../java/README.md) · [验收](ACCEPTANCE.md)。`be09f2e` 将 Java 模块合入原项目，保留 Python/SQLite 原型，不迁移正式数据。下文 SQLite 规则只适用于原型。Java 使用 MySQL 唯一约束仲裁同图、持久化任务负责补偿，代价是可能短暂写入冗余文件、稍后才能看到缩略图。默认本机账号额度，可选 Redis/Lua 共享限流。可见性仍查 MySQL；Redis 缓存只省小图读取，同 JVM 并发读取可以共享结果。锁、S3 与消费模型实验不进入默认服务。

## 2026-12-19 · 本机私藏与公共查重

- 原生 IndexedDB 保存本机私藏，使用 Blob URL 预览与导出，不使用服务器私密上传作为降级路径；浏览器配置、站点来源及账号共同限定正常界面可见范围。仅用户明确贡献时发送原件和标题。它是缓存，不是加密仓库或服务端备份。
- 公共贡献在 SQLite 写事务内按服务端算出的原始字节 SHA-256 查重，先匹配、再检查新上传额度并写媒体。新贡献复用已有公共作品；旧版已存在的独立编号不追溯合并。管理权归服务端，不随个人收藏移除。
- 复用 Pillow 与既有缩略图生成 16×16 颜色样本，只在上架公共馆藏间提示相近作品。小库逐个比较，GIF 仅看首帧；相似度不等于同一作品。不同版本或改编关系由登录者署名标注，不能变更作品本身。

## 2026-12-19 · 迷因词典与文件版本

- 继续使用 SQLite，无新依赖。`memes` 保存独立词义；`meme_memberships` 的联合主键为词条、公共作品、标注者。页面和 API 都通过 `public_memberships` 读取可见标注，按作品编号去重。作品的其他词条和词条内的改编只查询显式关系，不做传递推断。目录按名称或释义检索，暂不分页，适用于本机小库。
- `artifact_versions` 引用既有媒体编号，关联由服务端确认。`available_versions` 同时过滤主作品和文件来源的在架状态，列表和文件读取共用该视图。保留原文件与编号，解除只移除映射；不把候选关系升级成不可逆的作品合并。
- 初始化仅增补结构，不改历史作品身份或从旧关系推断新事实。离线备份识别当前结构和此前四种结构，恢复后由应用初始化补齐缺失的表与视图。

## 原型决策（Genesis 01 历史记录，以下为当时的实现）

- 保留 Vault 熟悉的 FastAPI、Pillow 和 Pytest。本轮用 SQLite 标准库、Jinja2 表单与 CSS 减少初次启动依赖。此前评估提出的 PostgreSQL、Alembic、Vite 与对象存储仍可在多人线上需求出现时评估，本次本地技术选择依据 Genesis 01。
- 公开展览的入口和每个公开藏品各自拥有开关。藏品发布权暂由上传者持有。展览公开前校验所有展项，之后每次读取按最新权限过滤。原图与缩略图通过受控路由响应，动态页面和媒体禁用共享缓存。
- 撤回藏品后，访客保留个人收藏记录和已写描述，资源访问随公开授权撤回而停止。移除展项和撤回展览不更改藏品本身。该规则用于本地原型，长期授权及转载规则仍按领域文档处理。
- 资源独立存放，每次上传创建单独文件和缩略图，暂不做物理去重或自动回收。SQLite 事务包住数据库写入；对已知写入失败清理对应新文件。线上迁移需要独立验证备份恢复、容量和公开运营边界。
