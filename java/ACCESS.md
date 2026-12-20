# 独立内测馆 · 可选私网 HTTPS

默认仍是本机 HTTP。**只有已初始化的独立内测馆**可选用私网直连；不是公网部署，也不会把演示馆、恢复副本、私人试展或 Vault 开放给其他设备。普通开馆不需要证书。

## 开馆前

1. 按[内测馆说明](README.md#独立内测馆)准备独立馆员、数据库和可启动版本。先停掉同一内测馆的其他进程。HTTPS 不建表、不迁移数据。
2. 选择这台电脑上已经分配的一个 IPv4。允许 `10.0.0.0/8`、`172.16.0.0/12`、`192.168.0.0/16` 或 `100.64.0.0/10`。`127.0.0.1` 只供单机演练。不要用 `0.0.0.0`、公网地址、主机名、IPv6 或网段表达式。
3. 准备保存在仓库外、仅开馆人可读的 PKCS12 文件。只含一把私钥，私钥与密钥库使用同一非空口令。服务器证书必须在有效期内，**IP 类型的 SAN** 包含上一步的地址，仅有 CN 或 DNS 名不够。受邀设备须能验证签发链及该地址；不要忽略浏览器证书警告。测试自签证书仅用于隔离演练，不要分发私钥、P12 或口令。
4. 只在已限定参与者的可信私网使用。地址范围不代表对方身份，`100.64.0.0/10` 也不自动提供专网。服务不配置防火墙、路由、端口映射、代理或系统信任库；不要为访问展馆开放数据库端口。

## 启动与访问

在仓库根目录执行。把示例地址和**证书完整路径**换成实际值：

```powershell
pwsh -NoProfile -File java/pilot.ps1 start -Address 192.168.1.25 -Certificate 'D:\Private\pilot.p12'
```

按启动器提示输入证书口令，不把口令写进命令、脚本或长期环境变量。使用 `https://192.168.1.25:18014/` 访问，地址须与启动时一致。只绑定该地址，不额外开 HTTP 端口。地址或证书变更后需重新启动并核对证书。

- 登录馆员账号，在「馆藏管理 → 会员邀请」签发一次性邀请码，私下交给受邀者。受邀者在入口点「我有邀请码」，用独立密码注册普通账号。从首页注册后进入自己的未开放展馆。已有明确目的地时，登录或注册后继续访问原展馆、展览或漫游链接，仍须满足当前开放条件。展墙和展馆上的复制按钮只提供访问地址，不提供注册资格。**不要把密码或邀请码写在链接里。**
- 匿名访问首页、`/index.html` 或 `/walk.html` 只看到登录页。匿名接口仅允许 `GET /api/gallery-mode` 探测和 `POST /api/login`、`POST /api/register`；世界大厅、随机逛展、藏品档案、馆藏、展览、展馆、原图、缩略图和下载均须登录。馆主工作台和私人感想仅限对应会员本人。会话失效后刷新原地址重新登录。
- 登录后仍按原有账号和展项权限读取。私网模式不提供 Agent 接口、委托授权和私人试展，`GET /study/status` 登录后只返回 `available: false`。从 HTTP 换到 HTTPS 或更换地址后，浏览器本机私藏不会自动迁移；服务端独立内测馆仍是同一座馆。

## 启动器与 Java 的约定

[启动器](pilot.ps1)只向 Java 子进程提供 `SERVER_SSL_KEY_STORE`（本地文件的绝对 `file:` URI）和 `SERVER_SSL_KEY_STORE_PASSWORD`。不要附加其他 Spring 连接或代理配置。[启动检查](src/main/java/world/PilotAccess.java)在 Tomcat 监听前校验实际地址、端口、SSL、会话及证书。

| 项目 | 私网 HTTPS 必需配置 |
| --- | --- |
| 模式 | `world.access.https=true`、`world.mode=pilot`、`world.recovery` 为空，不带启动邀请或试展票据。`WORLD_ACCESS_HTTPS` 未设置或为 `false` 时仅允许 `127.0.0.1` HTTP。 |
| 监听 | `server.address` 是选定的 IPv4，`server.port=18014`，`server.ssl.enabled=true`、`server.ssl.key-store-type=PKCS12`，根路径直连，不启用转发头处理。 |
| 会话 | `server.servlet.session.cookie.name=WORLD_PILOT_SESSION`、`server.servlet.session.cookie.secure=true`、`SameSite=Strict`；只使用 HttpOnly Cookie。 |
| 数据 | `spring.datasource.url=jdbc:mysql://127.0.0.1:13319/world_java_pilot?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`，`spring.sql.init.mode=never`，不启用 Redis 或共享配额。 |

[请求过滤器](src/main/java/world/PilotGate.java)检查直连来源和实际 HTTPS 状态，不采信代理头。未登录请求馆藏数据返回 `401`，不允许的来源或已禁用的功能返回 `403`。`GET /api/gallery-mode` 返回 `pilot: true` 只说明进入了内测模式，不证明其他设备可达或证书链受信。

## 隔离验收

[自动测试](src/test/java/world/PilotAccessTest.java)用模拟请求、模拟容器配置和 JDK `keytool` 在临时目录生成的自签证书，不启动服务或访问真实馆藏。部署前另在独立演练馆用 `127.0.0.1` 和匹配的测试证书核对 HTTPS 握手、登录、邀请注册、原漫游链接、退出后重新登录及账号权限。回环演练不等于跨设备验收；实际接入前还需在受邀设备确认网络可达、浏览器信任和登录后的媒体显示。
