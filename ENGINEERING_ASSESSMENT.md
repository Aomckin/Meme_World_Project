# 迷因世界计划 · 工程资产评估

> 2026-12-12 · Genesis 01 · v0.0.1 本地原型

World 与 Vault 独立维护和运行。本轮对照 Vault 源码 `1b33a1d11d5b` 做定向只读审查，现有两个本地文档修改保留。设计以 [创世任务书](GENESIS_TASK.md)和 v0.2 [领域模型](DOMAIN_MODEL.md)为准。

| Vault 资产与源码 | 复用结论 | 依据与风险 |
| --- | --- | --- |
| 分页算法 [`frontend/src/pagination.ts`](<../Meme Vault/frontend/src/pagination.ts>)、下载命名 [`app/utils/download_names.py`](<../Meme Vault/app/utils/download_names.py>) | 直接复用候选 | 无 Vault 运行时依赖。原型未用分页或归档，仅保留为后续候选。 |
| 图像处理 [`app/storage/image_storage.py`](<../Meme Vault/app/storage/image_storage.py>)、[存储测试](<../Meme Vault/tests/test_image_storage.py>) | 改造后复用 | 沿用 Pillow 内容识别、随机存储名、等比缩略图和 GIF 首帧思路，World 独立编写实现并添加像素和帧限制。Vault 的本地路径回退与删除规则依赖现有布局。 |
| 视觉交互 [`frontend/src/ui.ts`](<../Meme Vault/frontend/src/ui.ts>)、[`frontend/src/viewport-lifecycle.ts`](<../Meme Vault/frontend/src/viewport-lifecycle.ts>)、[主题预设](<../Meme Vault/app/vault_themes.py>) | 改造后复用候选 | 借鉴缩略图占位与层次感，图库卡片仍耦合 Vault 的资料库状态、仓库类型和媒体 URL。原型自行实现展厅墙面、画框和铭牌。 |
| 身份和资源读取 [`app/auth.py`](<../Meme Vault/app/auth.py>)、[`app/main.py`](<../Meme Vault/app/main.py>)、[`app/api/vaults.py`](<../Meme Vault/app/api/vaults.py>) | 重新实现 | Vault 会话主要保存进程内角色，共享密钥用于交换会话；媒体依赖角色、目录或仓库。World 用独立用户、数据库会话和逐藏品读权限。 |
| ORM、模型与文件边界 [`app/database.py`](<../Meme Vault/app/database.py>)、[`app/models/meme_image.py`](<../Meme Vault/app/models/meme_image.py>)、[`app/models/collection.py`](<../Meme Vault/app/models/collection.py>)、[`app/services/meme_service.py`](<../Meme Vault/app/services/meme_service.py>) | 重新实现 | Vault 的 `vault_id` 是资产分区，查重按仓库，Meme 删除会清理媒体。World 分开 Asset、Artifact、CollectionEntry、Exhibition 和 Exhibit，收藏移除或展览撤回保留媒体。 |
| 语义、导入、发布 [`app/services/semantic_index.py`](<../Meme Vault/app/services/semantic_index.py>)、[`app/services/import_job_service.py`](<../Meme Vault/app/services/import_job_service.py>)、[`app/services/publisher_service.py`](<../Meme Vault/app/services/publisher_service.py>) | 暂缓引入 | NumPy、外部 Provider、归档作业、发布插件和会话都超出本轮闭环。后续导入应有明确数据映射和用户授权。 |

Vault 根目录 [LICENSE](<../Meme Vault/LICENSE>) 声明 MIT。本轮借鉴技术思路和测试切面，World 的代码、视觉及演示图片独立编写或生成。后续复制源码时应记录文件和上游提交，并遵循版权与许可声明保留要求。随仓库素材与第三方插件的授权需单独核对。

## 原型决策

- 保留 Vault 熟悉的 FastAPI、Pillow 和 Pytest。本轮用 SQLite 标准库、Jinja2 表单与 CSS 减少初次启动依赖。此前评估提出的 PostgreSQL、Alembic、Vite 与对象存储仍可在多人线上需求出现时评估，本次本地技术选择依据 Genesis 01。
- 公开展览的入口和每个公开藏品各自拥有开关。藏品发布权暂由上传者持有。展览公开前校验所有展项，之后每次读取按最新权限过滤。原图与缩略图通过受控路由响应，动态页面和媒体禁用共享缓存。
- 撤回藏品后，访客保留个人收藏记录和已写描述，资源访问随公开授权撤回而停止。移除展项和撤回展览不更改藏品本身。该规则用于本地原型，长期授权及转载规则仍按领域文档处理。
- 资源独立存放，每次上传创建单独文件和缩略图，暂不做物理去重或自动回收。SQLite 事务包住数据库写入；对已知写入失败清理对应新文件。线上迁移需要独立验证备份恢复、容量和公开运营边界。
