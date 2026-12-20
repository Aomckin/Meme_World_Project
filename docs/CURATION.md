# Meme World × 朝汐 · 私人策展 1.0

**分工**：人说想看什么、核对结果并决定是否公开；朝汐看授权文字，选作品、排顺序、写展名和铭牌；Java 验证权限并保存；浏览器用真实展览数据渲染 3D 馆。没有把模型生成的 JSON 当成已经办好的展览。

## 从两句话开始

> 我授权你用我的 Meme World 收藏创建一个私人展览草稿。用三幅画依次讲等末班车的疲惫、看落日、到家的安心。请拟好展名、序言、画框和简短铭牌，实际保存后给我完整的三维预览链接。

> 请修改刚才的 Meme World 私人草稿。第二幅换成雨中等车那张，这一幅改成黑框并重写一句铭牌。其他作品、顺序、展名、序言全部原样保留。我授权你保存到原稿，给我完整可点击的三维预览链接。

1. 打开[普通展馆](<../Start Java World.cmd>)，用普通演示账号登录。只用自制且有权公开的图片，先收藏或明确贡献。账号密码公开，不能用来保管敏感资料。**私人试展的 200 件不是这里的候选。**
2. 「我的收藏 → 整理台 → 策展资料」或点图放大后的「策展资料」可填写描述、场景和情绪，例如「猫在月台等末班车，车还没来 / 晚归 / 疲惫」。图名明确时也可以不填。朝汐不看像素，不能从一个无意义的文件名猜出画面；候选不足时让它换词、翻页或向你确认。
3. 「主题展览 → 朝汐策展」先读范围。默认只读；要办展需勾选可写，再勾选知情同意并签发。**可读取这个账号全部在架收藏的标题、尺寸、策展资料，以及本人私人展览的展名、序言、展项、铭牌、画框和顺序**，相关文字可能进入所选模型、朝汐的会话或工具记录。不会发送图片字节、私人备注、私人感想、文件路径、私人试展或 Vault 数据。授权不是只给当前选中的几件。
4. 在可信的朝汐源码目录，退出原有 Core（包括托盘），用 PowerShell 7 **在新会话中**执行下段。输入提示出现时才粘贴一次性显示的令牌；不要粘到聊天、脚本、网址或命令行参数里。下例启动已有 Web 入口，不改写长期配置。令牌在运行时仍属于敏感信息，仅向可信的本机进程提供，复制后注意清除剪贴板。

```powershell
$env:ZHAOXI_TOOL_MEME_WORLD_ENABLED = 'true'
$env:ZHAOXI_TOOL_MEME_WORLD_WRITE_ENABLED = 'true'  # 只读时改为 false
# 仅用于这次多步演示，给选图、确认后再次核对及回复留足轮次；不更改持久配置
$env:ZHAOXI_STANDARD_MODEL_ROUND_LIMIT = '7'
$env:ZHAOXI_STANDARD_TOOL_ROUND_LIMIT = '6'
$env:ZHAOXI_REQUEST_TIMEOUT_SECONDS = '110'
try {
    $env:ZHAOXI_TOOL_MEME_WORLD_TOKEN = Read-Host 'World 临时令牌' -MaskInput
    & .\.venv\Scripts\python.exe main.py --web
} finally {
    Remove-Item Env:ZHAOXI_TOOL_MEME_WORLD_TOKEN -ErrorAction SilentlyContinue
    Remove-Item Env:ZHAOXI_TOOL_MEME_WORLD_WRITE_ENABLED,Env:ZHAOXI_TOOL_MEME_WORLD_ENABLED -ErrorAction SilentlyContinue
    Remove-Item Env:ZHAOXI_STANDARD_MODEL_ROUND_LIMIT,Env:ZHAOXI_STANDARD_TOOL_ROUND_LIMIT,Env:ZHAOXI_REQUEST_TIMEOUT_SECONDS -ErrorAction SilentlyContinue
}
```

5. 在朝汐 Web 的工具管理里展开 `meme_world`，为已启用的 `meme_world_read`、`meme_world_create`、`meme_world_update` **分别**勾选「每轮携带」，保留「写入前确认」。这项设置使确认后续跑的模型也能看到读取工具，演示后可还原。工具在受信对话之外可能显示为「依赖不可用」，这是身份检查，不代表 World 离线。用本机 Owner 私聊提出需求；每次写入先核对 Core 确认提示。工具包默认禁用，只接受本机受信私聊，不开放给 QQ 或后台活动。**用登录了同一账号的浏览器**打开回复中的 `http://127.0.0.1:8012/walk.html?exhibition=…`，授权令牌不会出现在链接里。部分聊天界面（含当前朝汐 Web）只显示纯文本，可复制地址，或在 World 的「主题展览」点刷新，再点相应草稿的「三维预览」。若回复不完整，应先看已有草稿，不要重复新建。
6. 回到二维展墙核对文字。模型可能把策展资料改写成铭牌，**公开前逐项检查**。只有本人能在网页上明确公开。用完到原面板撤销。令牌有效 60 分钟，重签、撤销、到期或 World 重启后失效；关面板或退出登录不撤销。撤销阻止后续请求，不中断已受理的请求，也不能收回已发送的文字。重新签发需给朝汐进程换令牌。

## 一次对话真正做了什么

```text
浏览器会员 ──单独授权──→ World（只保留授权摘要）
      │                       ↑ 回环 HTTP，独立权限
      └─本机交给工具进程─→ 朝汐工具包 ←→ 朝汐 Core / 模型（只看业务数据）
                            │
              查询候选 → 确认写入 → 校验方案 → 提交事务 → 按 ID 回读核实
                                                           │
同账号浏览器 ←── 无凭据的 3D 预览地址 ←─────────────────────┘
```

- [授权控制](../java/src/main/java/world/CurationAccess.java)与[独立安全链](../java/src/main/java/world/AgentSecurity.java)：每位普通会员一份授权，进程内只存摘要、所有者、权限和截止时间。`/api/agent/**` 只接受 Bearer，不接受 Cookie；其余接口不识别这个授权。不能指定用户名，不能贡献、删除、发布、撤展、开馆或管理。普通公共资源原有的匿名访问规则不因委托而改变。
- [文字召回与私人草稿](../java/src/main/java/world/AgentCuration.java)：`meme_world_read` 的 `search/inspect/list/get` 分别访问 `GET /api/agent/collection`、`/collection/{id}`、`/exhibitions`、`/exhibitions/{id}`（后三项同前缀）。按 `limit=1..30`、`offset` 分页，结果带 `hasMore`。`q` 最多 100 字、8 个空白分隔的词，任一子串命中即可；空查询可浏览全部。语义选择由模型完成，**不是向量检索或自动识图**。
- `meme_world_create` 在工具端组装 `title,intro,items`，每项 `artifactId,caption,frame`；`meme_world_update` 先读取原稿，按 `expectedVersion`、从 1 开始且不可重复的 `position` 合并 `changes`，只改标题或序言时传 `changes=[]`。两者先把完整方案送 `POST /api/agent/exhibitions/validate`。前者再以 POST 新建，后者 PATCH 指定原稿，只传变更；写入事务重复校验，避免预检后状态过期。每展 1–30 件、不重复、必须本人收藏且在架。画框 `walnut/ivory/black`。
- [展览事务](../java/src/main/java/world/Exhibitions.java)与[关联表](../java/src/main/resources/schema.sql)：`curation_hint` 关联个人收藏，`exhibition_revision` 缺行按第 1 版；旧展览不用批量改写。网页保存、公开、撤展和 Agent 修改都核对读取版本，取消收藏导致展项移除也推进版本。局部修改在锁定原展后合并，再在同一事务重写展项。网页冲突保留输入，主动重新加载才丢弃。下架导致展项缺失时，Agent 不会按缩短后的墙面猜位置。
- `curation_request` 以账号和 UUID 为键，保存操作及参数指纹、展览号和提交版本。同键同参返回原回执，不再修改，异参拒绝，失败回滚。工具按任务生成稳定请求号，网络故障只原样重发一次；跨任务重试要复用原非敏感 `requestKey`。**不是任意两次自然语言请求自动去重**。写后还要 GET 比对私密性、版本、展名、序言和全部展项，包含未修改位置；不能因收到 200 就宣称保存成功。

| 结果 | 应对 |
| --- | --- |
| 401 / 403 | 在网页核对授权是否过期、是否只读，以及朝汐进程开关；不要将口令或令牌告诉模型。 |
| `ARTIFACT_UNAVAILABLE` / `INVALID_INPUT` | 未执行才可纠正参数。按不可用 ID 重新搜候选，选不准应澄清。 |
| `VERSION_CONFLICT` / `INCOMPLETE_DRAFT` | 重新读取并核对；有下架或空墙先在网页处理，不自动把旧修改套到新版本。 |
| `IDEMPOTENCY_CONFLICT` / `unknown_outcome` | 先查私展列表和原稿；禁止换键重建或猜测写入成功。 |

## 独立验收

从 World 根目录运行，两个命令任选其一。**都会重置 `world_java_test`，不能并行**。仅使用 `127.0.0.1:18012` 和 Java 绘制的 5 张合成图，结束关闭测试服务，不向普通展馆植入种子。完整命令见 [Java 运行说明](../java/README.md)，结果见[验收记录](ACCEPTANCE.md)。

```powershell
# 不接模型；用测试 HTTP 客户端模拟调用方，完整验证授权、保存、冲突和浏览器
pwsh -NoProfile -File java/verify.ps1 -Curation
# 仅在明确同意产生模型用量时，传入可信朝汐源码目录，使用其本机虚拟环境和模型配置
pwsh -NoProfile -File java/verify.ps1 -LiveZhaoXi '..\..\朝汐ZhaoXi'
```

[浏览器验收](../java/labs/browser/src/test/java/world/CurationBrowserTest.java)通过标准输入仅把本轮短期授权和合成图 ID 交给朝汐侧的 `tools/meme_world_tool/live_acceptance.py`。后者校验合成数据，使用独立临时会话、真实模型与权限执行器，自动批准两次已核对的测试操作。不是日常启动器，不会为用户的日常对话自动确认。World 主应用不依赖 Python，朝汐包在朝汐仓库独立维护。
