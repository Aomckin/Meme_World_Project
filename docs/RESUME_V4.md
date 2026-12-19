### 迷因世界（Meme World）｜图片收藏与 3D 策展平台 · 个人项目
**技术栈**：Java 21、Spring Boot、Spring Security、MyBatis-Plus、MySQL、Redis、WebGL
- 通过 SHA-256 与唯一索引实现图片去重；本地双账号并发上传同图 20 次，仅生成 1 件藏品、2 条独立收藏记录。
- 使用 Redis + Lua 按账号限制上传频率，通过 MySQL 任务表异步生成缩略图，支持失败重试与超时接管。
- 接入朝汐 Agent，支持对话选图、局部换画与 3D 预览；通过幂等键和版本校验防止重复建展和覆盖人工修改。
