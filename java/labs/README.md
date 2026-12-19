# 从一次贡献到一张缩略图：本机实验

目标是回答三个问题：谁能写、失败后谁来接、证据能说明什么。默认应用是 Spring Boot + MySQL + 私有目录；Redis 是可选项，Redisson 只在测试用。S3 和 RocketMQ 是两个独立 Maven 测试模块，不是另一个 World，不进入启动包。

## 从哪里开始

Windows、PowerShell 7、JDK 21。先看[运行说明](../README.md)。以下命令均从 **仓库根** 开始；前两项存储、消息实验不需要先启动应用或数据库，首次 Maven 下载较大。不要并行运行共用 MySQL 测试库的命令。

```powershell
# 独立实验；在 java 目录调用 Wrapper，-f 只选择对应测试模块
Push-Location java
try {
    .\mvnw.cmd -ntp -B -f labs/storage/pom.xml test
    if ($LASTEXITCODE) { throw 'S3 lab failed' }
    .\mvnw.cmd -ntp -B -f labs/messaging/pom.xml test
    if ($LASTEXITCODE) { throw 'MQ lab failed' }
} finally { Pop-Location }

# 主项目：真实隔离 MySQL、临时 Redis、HTTP 与 SQL；加 Edge 的命令见运行说明
pwsh -NoProfile -File java/verify.ps1
```

**主套件会清空专用 `world_java_test` 十一张实验表**，包括上次浏览器生成的样本。连接固定 `127.0.0.1:13317`，清理前断言库、端口和账号；不用正式数据，不要传入其他数据源。若只练性能，先在仓库根执行 `pwsh -NoProfile -File java/mysql-lab.ps1 status`，未运行时用 `start` 替代 `status`；仅当本次自己启动了实验库才在结束后用 `stop` 关闭。确认已就绪，再单独执行：

```powershell
Push-Location java
try {
    .\mvnw.cmd -ntp -B '-Dtest=BackendLabTest' '-Dworld.measure=true' test
    if ($LASTEXITCODE) { throw 'HTTP lab failed' }
    Import-Csv target/preview-samples.csv | Group-Object round | ForEach-Object {
        $us = @($_.Group | ForEach-Object { [int]$_.elapsed_us } | Sort-Object)
        'round={0} n={1} p50={2}us p95={3}us' -f $_.Name,$us.Count,$us[99],$us[189]
    }
} finally { Pop-Location }
```

## 白板一：哪些数据共享

```text
同一份原始字节 → asset(sha256) ── 1:1 ── artifact(id, active)
                                           ├─ (curator, id)  备注 A
                                           └─ (visitor, id)  备注 B
一次上传的重试 → upload_attempt(username, request_id) → 独占对象键
一项派生或回收 → media_job(kind, source_key) → attempt_no → 有效输出指针
```

[表结构](../src/main/resources/schema.sql)和[贡献事务](../src/main/java/world/Intake.java)。两人选择公开贡献才进入上图。文件内容相同不说明词义相同；个人移除删关系，不删公共原件。重放旧回执不能把用户已经移除的收藏重新创建出来。

## 白板二：失败发生在哪一步

```text
公开确认 → 额度 → 图像校验 → 事务 A 留下 WRITING → 事务外写文件 → 事务 B 核对并登记
           │                         │                           ├─ 成功但回包丢：同账号同请求号重查
           │                         └─ 失败或中断：到期认领 → 排队回收无引用文件
           └─ 超额 429 / 共享服务断连 503：不进入 A
后台：任务持久化 → 短事务领取 → 事务外计算 → 按状态和尝试号发布
                       └─ 旧执行者迟到：不能改新指针；核对引用后清理旧产物
读取：每个请求查在架状态 → 同 JVM 合并重叠读 → 可选 Redis → 私有文件
```

| 动手看哪里 | 先预测，再核对断言 | 不能据此声称 |
| --- | --- | --- |
| [并发与跨进程](../src/test/java/world/GalleryTest.java) | 20 个同图贡献只保留 1 份有效原件、1 件作品、2 条收藏。清理首次失败落库后强退，另一个 JVM 接管。 | 没产生暂存副本，或文件随事务自动回滚。 |
| [缩略图](../src/test/java/world/PreviewCacheTest.java) | 重叠读取只回源一次；失败不污染后续请求。大图不缓存；停 Redis 回源。热缓存下架 404 在主集成测试。 | 多实例全局只读一次，或缓存能替代授权。 |
| [共享额度与锁](../src/test/java/world/QuotaAndLockTest.java) | 两个连接池共享一个用户窗口；模拟 Redis 停机报 503。A 的固定租约到期，B 接管，A 解锁失败。 | 演练了自动续期、集群切换，或旧线程不再执行。 |
| [真实 HTTP 与 MySQL](../src/test/java/world/BackendLabTest.java) | 24 个同账号请求抢 6 个名额；核对响应、重试头、库内行数与另一个账号。 | 24 个用户、线上吞吐或抵挡上传带宽冲击。 |
| [S3 API](storage/src/test/java/world/lab/ObjectStorageTest.java) | AWS SDK v2 通过回环 HTTP 访问临时 S3Proxy，PUT/GET、重复 DELETE 后 404；先传第 2 片再传第 1 片，按编号及 ETag 合并，逐字节校验；取消后无未完成上传。 | 部署过 MinIO、使用过云账号，或主应用已支持断点续传。 |
| [线程池](messaging/src/test/java/world/lab/ThumbnailDispatchTest.java) | 2 线程、1 排队位，第 4 次提交同步拒绝。只有 I/O 异常最多尝试 3 次；重复计算不覆盖先发布结果。 | `CompletableFuture` 会持久化任务，或进程重启后还能去重。 |
| [RocketMQ](messaging/src/test/java/world/lab/RocketDeliveryTest.java) | 同一测试 JVM 内的真实 NameServer、单 Broker、生产者与消费者。发送成功，第一次完成后故意返回 `RECONSUME_LATER`，核对重投次数大于 0、按任务键只发布一份模拟结果。 | 真正断网、进程崩溃、多副本 HA、死信回放、Outbox 或恰好一次交付。 |

RocketMQ 5.5.1 仅用随机回环端口。为避免[默认复制监听器](https://github.com/apache/rocketmq/blob/rocketmq-all-5.5.1/store/src/main/java/org/apache/rocketmq/store/ha/DefaultHAService.java)，在测试类路径通过 [SPI](messaging/src/test/java/world/lab/SingleReplica.java) 停用复制，启动前断言已加载；Broker 本身仍负责收发与重试。显式设置协议版本，预建业务与消费组重试主题，等路由可见再发消息。Windows 的映射文件可能保持到测试 JVM 结束；消息实验日志和每轮独立数据都在该模块的 `target/`，进程退出后可用对应模块的 Maven `clean` 回收。不要对项目数据目录执行清理。

## 两个最容易说过头的数字

1. **8 与 519 是读取行数，不是加速倍数。** 7 条真实 HTTP 记录外插入 512 条合成尝试，8 条待回收。`state` 等值、`expires_at` 范围和排序吻合 `attempt_expiry`。对比 `IGNORE INDEX`，看 `java/target/expiry-plans.txt` 最底层实际行数。为减少副作用，比较的是回收查询的非锁定版，不测锁竞争。双连接实验另证 RC 下未提交时普通读可见旧状态、`FOR UPDATE SKIP LOCKED` 跳过；提交后同一观察事务读到新值。
2. **P95 是这一种读取的延迟，不是产品容量。** 同一 JVM 的客户端和服务端、HTTP/1.1 回环、8 个客户端线程、同一张 299 字节热缩略图，预热 40，随后 3×200；每次检查 200 和字节相同。CSV 是每个线程开始发送至收到完整响应的微秒数，不含线程池排队；排序后取第 100、190 项。每轮吞吐按该轮总耗时折算。没有关闭缓存的对照，不能推出 Redis 收益。见[本轮记录](../../docs/ACCEPTANCE.md)。

**自测**：关掉材料，先解释为什么上传流控失败拒绝、媒体缓存失败却回源；再画一个租约过期后仍能写文件的时间线，指出哪一条 SQL 拒绝了迟到发布。最后用自己的话决定哪三点值得放简历。
