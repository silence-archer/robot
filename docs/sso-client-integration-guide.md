# 业务系统接入 OIDC 单点登录接入指南

日期：2026-12-16
适用服务：`robot-web` 内嵌 OIDC 授权服务器
适用范围：接入本 SSO 的约 10 个跨域业务系统（推荐 BFF 模式：业务系统后端作为 OIDC RP）

本文档描述业务系统接入所需的客户端注册参数、登录/回调/刷新/登出流程、Back-Channel Logout 接收端参考实现、`logout_token` 校验规则与常见问题排查。除特别说明外，文中的默认值均与 `robot-web/src/main/resources/application.yml` 和 `SsoProperties` 一致。

## 0. 快速参考

### 0.1 授权服务器端点

`issuer` 由配置 `silence.sso.issuer` 固定指定，不随请求 `Host` 变化；本地/测试默认 `http://localhost:18002`，生产应为 HTTPS 地址，例如 `https://sso.example.com`。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/.well-known/openid-configuration` | OIDC 发现文档（`issuer`、各端点、`jwks_uri` 等） |
| GET | `/.well-known/oauth-authorization-server` | OAuth2 授权服务器元数据 |
| GET | `/oauth2/authorize` | 授权码 + PKCE（强制 S256）授权端点 |
| POST | `/oauth2/token` | 令牌端点，支持 `authorization_code` 与 `refresh_token`，认证方式 `client_secret_basic` |
| POST | `/oauth2/revoke` | 令牌撤销端点 |
| POST | `/oauth2/introspect` | 令牌内省端点 |
| GET | `/oauth2/jwks` | JWKS 公钥集（RS256 验签公钥） |
| GET | `/userinfo` | UserInfo 端点，`Authorization: Bearer <access_token>` |
| GET / POST | `/connect/logout` | OIDC RP-Initiated Logout（浏览器通常用 GET 跳转；SAS 同时支持 POST 表单） |
| GET / POST | `/sso/login` | 授权服务器登录页/登录表单（`POST` 需 CSRF 与验证码） |
| GET | `/sso/captcha` | 登录图形验证码（返回 `captchaId`、`imageDataUrl`） |
| GET | `/sso/logout` | 授权服务器中心登出入口（清理中心会话后固定 302 到 `/sso/login?logout=1`） |

> 业务系统自有的 `/sso/login`、`/sso/callback`、`/sso/logout`、`/sso/backchannel-logout` 是业务系统自己域名下的路由（建议路径），与授权服务器 `/sso/**` 不是同一个站点。业务系统会话 Cookie 请使用独立名称，避免与 `SSO_SESSION` 冲突（Cookie 不按端口隔离，`localhost` 不同端口也会共享同名 Cookie）。

### 0.2 关键配置项与默认值

| 配置项（`silence.sso.*`） | 环境变量 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `issuer` | `SSO_ISSUER` | `http://localhost:18002` | 对外 issuer，固定不随 Host 变化；生产为 HTTPS |
| `session-store` | `SSO_SESSION_STORE` | `redis` | `redis` 或测试用 `memory` |
| `captcha-ttl` | `SSO_CAPTCHA_TTL` | `60s` | 图形验证码有效期，一次性消费 |
| `session.cookie-name` | `SSO_SESSION_COOKIE_NAME` | `SSO_SESSION` | 中心会话 Cookie 名 |
| `session.cookie-secure` | `SSO_SESSION_COOKIE_SECURE` | `false` | 生产环境必须设为 `true` |
| `session.idle-timeout` | `SSO_SESSION_IDLE_TIMEOUT` | `8h` | 中心会话空闲超时 |
| `session.absolute-timeout` | `SSO_SESSION_ABSOLUTE_TIMEOUT` | `24h` | 中心会话绝对超时 |
| `redis.host` | `SSO_REDIS_HOST` | `localhost` | SSO 专用 Redis 主机 |
| `redis.port` | `SSO_REDIS_PORT` | `6379` | SSO 专用 Redis 端口 |
| `redis.password` | `SSO_REDIS_PASSWORD` | 空 | SSO 专用 Redis 密码 |
| `redis.database` | `SSO_REDIS_DATABASE` | `1` | SSO 专用 Redis DB 索引（独立于业务默认库，避免 `keys("*")` 清理影响） |
| `key.key-id` | `SSO_KEY_ID` | 空（必须配置） | JWKS `kid`，签名 JWT 头部 `kid` 与之一致 |
| `key.private-key-path` | `SSO_KEY_PRIVATE_KEY_PATH` | 空（必须配置） | RSA 私钥 PEM 路径（PKCS#8，`BEGIN PRIVATE KEY`） |
| `key.public-key-path` | `SSO_KEY_PUBLIC_KEY_PATH` | 空（必须配置） | RSA 公钥 PEM 路径（X.509，`BEGIN PUBLIC KEY`） |
| `logout.token-validity` | `SSO_LOGOUT_TOKEN_VALIDITY` | `120s` | `logout_token` 有效期（`exp = iat + 120s`） |
| `logout.timeout` | `SSO_LOGOUT_TIMEOUT` | `5s` | 单个 Back-Channel Logout 目标请求超时 |
| `logout.max-retries` | `SSO_LOGOUT_MAX_RETRIES` | `2` | 非 2xx/传输失败后的最大重试次数（总尝试次数 `1 + 2 = 3`） |
| `refresh.absolute-timeout` | `SSO_REFRESH_ABSOLUTE_TIMEOUT` | `24h` | refresh token 授权绝对有效期 |

会话 Cookie 固定属性：`HttpOnly`、`SameSite=Lax`、`Path=/`，`Secure` 由 `silence.sso.session.cookie-secure` 控制（默认 `false`，生产必须 `true`）。Spring Session 过滤器与 Cookie 仅作用于 `/sso/*`、`/oauth2/*`、`/connect/*`、`/userinfo`；现有旧链路（`/login`、`/verifyCode` 等）仍使用 Tomcat `JSESSIONID`，不受 `SSO_SESSION` 影响。

默认令牌有效期（注册模板 `seed-client-template.sql` 中配置；中心会话见上表）：

| 令牌 | 默认有效期 |
| --- | --- |
| authorization code | 5 分钟（`PT5M`），一次性使用 |
| access token | 15 分钟（`PT15M`） |
| ID token | 15 分钟（`PT15M`） |
| refresh token | 空闲 8 小时（`PT8H`）/ 绝对 24 小时（`SSO_REFRESH_ABSOLUTE_TIMEOUT`） |
| `logout_token` | 120 秒（`iat` 到 `exp`） |

SSO 专用 Redis 键（由 `RedisSsoStore` 统一管理）：`sso:captcha:{captchaId}`、`sso:session:{sid}:clients`、`sso:session:{sid}:authorizations`，以及 refresh token 轮换/重放检测键 `sso:refresh:used:{tokenHash}`、`sso:refresh:issued:{authorizationId}`（`tokenHash` 为令牌摘要，不保存明文令牌）。

---

## 1. 客户端注册参数与 `seed-client-template.sql` 使用说明

### 1.1 客户端参数表

每个业务系统在 `oauth2_registered_client` 表注册一条记录，推荐一个业务系统使用一个 `client_id`，按环境拆分配置。以下参数必须与注册值逐字一致：

| 参数/表列 | 值/格式 | 说明 |
| --- | --- | --- |
| `id` / `client_id` | 业务系统编码，如 `app-a` | 唯一；启动时检测重复 `client_id`，重复会启动失败 |
| `client_secret` | `{bcrypt}$2a$10$...` | 强随机密钥的 BCrypt 哈希，必须带 `{bcrypt}` 前缀；**不要**保存明文 |
| `client_name` | 显示名称，如 `业务系统 A` | 登录确认/日志展示用 |
| `client_authentication_methods` | `client_secret_basic` | 业务系统后端用 HTTP Basic 调 `/oauth2/token` |
| `authorization_grant_types` | `authorization_code,refresh_token` | 仅授权码与刷新令牌 |
| `redirect_uris` | 精确完整回调 URL，如 `https://app-a.example.com/sso/callback` | 精确匹配，**禁止通配符**；生产必须 HTTPS，仅 `http://localhost`/`http://127.0.0.1` 本地 issuer 允许 HTTP；多个地址用逗号分隔 |
| `post_logout_redirect_uris` | 精确登出后跳转 URL，如 `https://app-a.example.com/` | 精确匹配，禁止通配符；同上 HTTPS 要求 |
| `scopes` | `openid,profile` | 必须包含 `openid` |
| `client_settings` | JSON，见下方说明 | 必须启用 PKCE，跳过确认页，可配置 Back-Channel Logout 地址 |
| `token_settings` | JSON，见下方说明 | RS256、access `PT15M`、refresh `PT8H`、code `PT5M`、关闭 refresh 复用 |

`client_settings` 关键键值：

| 设置键 | 值 | 说明 |
| --- | --- | --- |
| `settings.client.require-proof-key` | `true` | 强制 PKCE；授权服务器要求 `code_challenge_method=S256`，缺失或 `plain` 会被拒绝 |
| `settings.client.require-authorization-consent` | `false` | 跳过授权确认页（依赖 client 白名单） |
| `settings.client.backchannel-logout-uri` | 业务系统后端接收 URL，如 `https://app-a.example.com/sso/backchannel-logout` | 单点登出时授权服务器异步 POST `logout_token` 的地址；配置了才会收到推送，建议必填 |

`token_settings` 关键键值：`settings.token.id-token-signature-algorithm` = RS256；`settings.token.access-token-time-to-live` = `PT15M`；`settings.token.refresh-token-time-to-live` = `PT8H`；`settings.token.authorization-code-time-to-live` = `PT5M`；`settings.token.reuse-refresh-tokens` = `false`（每次刷新轮换 refresh token，旧 token 重放会吊销整条授权）；`settings.token.access-token-format` = `self-contained`。

启动校验（`SsoClientValidator`，任一不满足将启动失败并输出包含 `client_id` 与字段名的明确错误）：

- 存在重复 `client_id`；
- 未启用 PKCE（`client_settings.isRequireProofKey` / `settings.client.require-proof-key` 不为 `true`）；
- `scopes` 未包含 `openid`；
- `authorization_grant_types` 未同时包含 `authorization_code` 与 `refresh_token`；
- 任一 `redirect_uri`、`post_logout_redirect_uri`、`backchannel_logout_uri` 含 `*` 通配符；
- `issuer` 不是本地地址（非 `http://localhost` / `http://127.0.0.1`）时，上述任一 URI 的协议不是 HTTPS（协议判断大小写不敏感，如 `HTTPS://...` 视为 HTTPS；无法解析的畸形 URI 同样校验失败）。

### 1.2 表结构与初始化脚本

授权服务器使用 Spring Authorization Server 标准 JDBC 表：`oauth2_registered_client`、`oauth2_authorization`、`oauth2_authorization_consent`，固定读写主写库 `writeDataSource`。

- MySQL 生产建表脚本：`robot-web/src/main/resources/db/sso/schema-mysql.sql`（脚本头部要求 MySQL JDBC URL 增加 `preserveInstants=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`，避免授权记录时间偏差；本仓库 `application-mysql.yml` 的写库/读库 URL 已按此配置，自建环境请保持一致）。
- H2 测试建表脚本：`robot-web/src/main/resources/db/sso/schema-h2.sql`。
- 客户端注册模板：`robot-web/src/main/resources/db/sso/seed-client-template.sql`。

### 1.3 `seed-client-template.sql` 使用说明

1. 为每个业务系统复制模板中的 `INSERT` 语句，逐个替换占位符：
   - `${CLIENT_ID}`：业务系统编码（同时作为 `id` 与 `client_id`）；
   - `${CLIENT_SECRET_BCRYPT}`：带 `{bcrypt}` 前缀的 BCrypt 哈希；
   - `${CLIENT_NAME}`：显示名称；
   - `${REDIRECT_URI}`：精确回调地址；
   - `${POST_LOGOUT_REDIRECT_URI}`：精确登出后跳转地址；
   - `${BACKCHANNEL_LOGOUT_URI}`：后端 Back-Channel Logout 接收地址（如暂不接单点登出推送可为空字符串，但不推荐；一旦配置需为授权服务器可达的地址）。
2. 生成 BCrypt 哈希并拼接 `{bcrypt}` 前缀（示例）：

```java
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

String rawSecret = "替换为强随机密钥";
String stored = "{bcrypt}" + new BCryptPasswordEncoder().encode(rawSecret);
// 将 stored 填入 ${CLIENT_SECRET_BCRYPT}
```

3. 执行生成后的 `INSERT` 到主写库；`seed-client-template.sql` 中 `client_settings`/`token_settings` 的 `@class` 字段是 Spring Authorization Server JDBC 反序列化所需的固定结构，**不要删除或改写**，只替换 `${...}` 占位符。
4. 重启 `robot-web` 触发启动校验。若配置了通配符、非 HTTPS 生产地址、重复 `client_id`、未启用 PKCE、缺少 `openid` scope 或缺少 `authorization_code`/`refresh_token` 授权类型，应用会启动失败并在日志中给出具体 `client_id`、字段名与非法值。
5. 建议生产密钥使用 URL 安全的随机字符集（如 `[A-Za-z0-9_-]`，长度 ≥ 32），避免 HTTP Basic 中特殊字符的表单编码歧义。

注册完成后，业务系统可通过 `GET ${issuer}/.well-known/openid-configuration` 确认端点，通过 `GET ${issuer}/oauth2/jwks` 获取验签公钥（响应 `kid` 应与 `SSO_KEY_ID` 一致）。

---

## 2. 登录流程

采用 Authorization Code + PKCE（S256）+ BFF 模式：浏览器只做顶层重定向，`client_secret`、`code_verifier`、token 均保存在业务系统后端。

```
浏览器                    业务系统后端(RP)                 授权服务器(issuer)
  |                           |                                |
  |-- GET /sso/login -------->|                                |
  |                           | 生成 state + code_verifier      |
  |                           | code_challenge=S256(verifier)  |
  |<-- 302 /oauth2/authorize?response_type=code&... -----------|
  |----------------------------------------------------------->|
  |                           |   未登录: 302 /sso/login        |
  |<-- 302 /sso/login ----------------------------------------|
  |-- GET /sso/login (登录页 + 验证码 + CSRF) ---------------->|
  |-- POST /sso/login (username,password,captchaId,captchaCode,_csrf) ->|
  |<-- 302 回到 /oauth2/authorize -----------------------------|
  |-- GET /oauth2/authorize (已登录，跳过确认页) ------------->|
  |<-- 302 redirect_uri?code=...&state=... --------------------|
  |-- GET /sso/callback?code=...&state=... -->|               |
  |                           | 校验 state，服务端 POST /oauth2/token
  |                           | (Basic client_id:client_secret, code, code_verifier, redirect_uri)
  |                           |<-------------------------------|
  |                           | 用 JWKS 验签 ID token，建立本地 HttpOnly 会话
  |<-- 302 回前端页面 ---------|                                |
```

步骤说明：

1. 业务系统前端发现未登录时，浏览器跳转到业务系统后端 `GET /sso/login`（可带登录成功后的前端目标地址参数，需校验只允许站内相对路径）。
2. 业务系统后端生成高熵随机 `state` 与 PKCE `code_verifier`（建议 43~128 个 unreserved 字符），计算 `code_challenge = BASE64URL-NoPadding(SHA-256(ASCII(code_verifier)))`。将 `state`、`code_verifier`、原始目标地址存入短时有效的 HttpOnly Cookie 或服务端临时会话（建议 5~10 分钟）。
3. 业务系统后端 302 跳转到授权服务器：

```
${issuer}/oauth2/authorize
  ?response_type=code
  &client_id=${clientId}
  &redirect_uri=${urlencode(已注册的精确 redirect_uri)}
  &scope=openid%20profile
  &state=${state}
  &code_challenge=${code_challenge}
  &code_challenge_method=S256
```

4. 授权服务器处理：
   - 未登录（且 `Accept: text/html`）时 302 到 `/sso/login`，登录成功后通过保存的请求回到原 `/oauth2/authorize`；
   - 登录页从 `GET /sso/captcha` 获取 `captchaId` 与 `imageDataUrl`（PNG data URL，验证码答案 60 秒有效且一次性消费），表单提交到 `POST /sso/login`，字段为 `username`、`password`、`captchaCode`、`captchaId`、`_csrf`（隐藏字段由 `GET /sso/login` 页面输出，必须使用当前会话的 token）；
   - 登录失败（账号不存在、密码错误、验证码错误/过期）统一返回 `error` 页面提示，不区分具体原因；
   - 校验通过后因 `settings.client.require-authorization-consent=false` 跳过确认页，302 回 `redirect_uri` 并携带一次性 `code` 与原始 `state`；authorization code 默认 5 分钟有效；
   - 未注册的 `redirect_uri` 返回 400，且不会重定向到该外部地址；`redirect_uri` 精确匹配（协议、域名、端口、路径、查询串、末尾斜杠都要一致）；
   - 缺少 PKCE、`code_challenge_method=plain` 等不符合 S256 要求的授权请求会被重定向回已注册 `redirect_uri`，带 `error=invalid_request&state=...`，不签发 `code`。
5. 业务系统后端在回调端点（示例路径 `/sso/callback`）：
   - 校验回调 `state` 与之前保存的 `state` 一致并使用常量时间比较，随后立即删除（一次性，防 CSRF/重放）；不一致返回 400；
   - 从回调参数取 `code`，在服务端调用令牌端点：

```http
POST ${issuer}/oauth2/token
Authorization: Basic base64(client_id:client_secret)   // client_secret_basic
Content-Type: application/x-www-form-urlencoded

grant_type=authorization_code
&code=${code}
&redirect_uri=${与授权请求完全一致的 redirect_uri}
&code_verifier=${步骤 2 保存的 code_verifier}
```

   成功响应示例（`access_token`、`id_token` 为 JWT，`token_type=Bearer`，`expires_in=900`，并返回 `refresh_token` 与 `scope`）：

```json
{
  "access_token": "eyJraWQiOiJzc28ta2V5LTEi...",
  "token_type": "Bearer",
  "expires_in": 900,
  "refresh_token": "…",
  "id_token": "eyJraWQiOiJzc28ta2V5LTEi...",
  "scope": "openid profile"
}
```

6. 业务系统后端使用授权服务器 JWKS（`GET ${issuer}/oauth2/jwks`）验证 `id_token`：
   - 头部 `alg` 必须是 `RS256`，根据 `kid` 选择对应 RSA 公钥验签（不要信任未验证的 `alg`，拒绝 `none`/对称算法）；
   - 校验 `iss` 严格等于配置的 `issuer`；
   - 校验 `aud` 包含本系统 `client_id`；
   - 校验 `exp`/`iat`（允许小范围时钟偏差），建议同时校验 `nonce`（如登录请求使用了 `nonce`；本授权服务器支持标准流程，登录接入可不使用 `nonce`）；
   - 校验签名与声明通过后读取用户声明：
     - `sub` = `TUser.ID`（稳定唯一标识，不随用户名变化）
     - `preferred_username` = `TUser.USERNAME`
     - `name` = `TUser.NICKNAME`
     - `role_no` = `TUser.ROLE_NO`
     - `sid` = 中心会话标识（值为原始 `SSO_SESSION` 会话 ID 的 SHA-256 Base64URL 无填充哈希；与 Back-Channel Logout `logout_token` 的 `sid` 完全一致）
   - access token 与 `/userinfo` 返回同一组 `sub/preferred_username/name/role_no`，不包含密码、IP 等敏感信息；业务系统只信任验签后的声明，不要仅凭 access token 字符串内容做权限判断。
7. 建立业务系统本地会话：登录成功后**更换新的本地会话 ID**（防会话固定），将 `sub/preferred_username/name/role_no`、`sid`，以及**最新**的 `id_token` 等存入服务端会话。必须保存每次 token/refresh 响应中最新返回的 `id_token` 并在刷新时同步更新；仅保存 `sub`/`sid` 不足以发起 `/connect/logout`，后续登出必须以最新 `id_token` 作为 `id_token_hint`。向浏览器下发业务系统自己的 HttpOnly 会话 Cookie（生产 `Secure`，建议 `SameSite=Lax`，独立 Cookie 名称）。不要将 `client_secret`、refresh token 返回给浏览器；access token/refresh token 保存在服务端（如加密存储），不要放入 URL、localStorage 或日志。最后 302 回业务前端目标页面。

---

## 3. 本地会话使用、access token 与 refresh token

### 3.1 普通业务接口使用本地会话

- 业务系统自身的业务接口只依赖业务系统本地 HttpOnly 会话 Cookie 判断登录状态，不要求每个请求携带 access token，也不直接依赖授权服务器可用性。
- 会话中保存 `sub`、`preferred_username`、`name`、`role_no`、`sid`、登录时间，以及服务端持有的**最新** `id_token`/`refresh_token`（每次刷新后两者都必须更新，最新 `id_token` 用于后续登出）。
- 本地会话也应设置合理空闲/绝对超时，并与中心会话超时（空闲 8h / 绝对 24h）协调。

### 3.2 access token 的用途

- access token 默认有效期 15 分钟（`expires_in=900`），**仅用于服务端到服务端调用**或调用授权服务器 `GET /userinfo`：

```http
GET ${issuer}/userinfo
Authorization: Bearer ${access_token}
```

`/userinfo` 返回与 ID token/access token 一致的用户基础声明（`sub`、`preferred_username`、`name`、`role_no`），不返回密码、IP 等字段。

- 不要将 access token 作为业务接口的浏览器 Cookie，也不要暴露给浏览器前端 JS；浏览器只持有业务系统本地会话 Cookie。
- 授权服务器无状态 access token 在登出后最长仍可能在剩余有效期内被使用（最多约 15 分钟）；通过短有效期、登出时吊销授权/refresh token、以及 Back-Channel Logout 立即销毁本地会话控制影响。

### 3.3 refresh token 轮换与失败兜底

- refresh token 空闲有效期 8 小时、绝对有效期 24 小时（`silence.sso.refresh.absolute-timeout` / `SSO_REFRESH_ABSOLUTE_TIMEOUT` 可配置）；启用轮换（`settings.token.reuse-refresh-tokens=false`），每次刷新都会返回新的 `refresh_token` 与新的 `id_token`，旧 refresh token 立即失效，授权记录中保存的 ID token 也会被替换为最新值。
- 刷新请求（服务端调用）：

```http
POST ${issuer}/oauth2/token
Authorization: Basic base64(client_id:client_secret)
Content-Type: application/x-www-form-urlencoded

grant_type=refresh_token
&refresh_token=${当前保存的 refresh_token}
```

  成功响应会返回新的 `access_token`、`refresh_token` 与新的 `id_token`。业务系统必须在本地会话中**原子替换**为新 refresh token，**并同时把保存的 `id_token` 原子更新为本次响应中的最新 `id_token`**，避免并发刷新导致旧 token 被再次使用，或登出时仍传入已被替换的旧 ID token（旧 ID token 会被判定为 `invalid_token`，导致登出静默失效）。

- 重放检测：如果一个已被使用过的旧 refresh token 再次被提交，授权服务器会返回 `400 application/json {"error":"invalid_grant"}`，并**删除整条授权记录**（其最新 refresh token 也随即失效）。超出绝对有效期（默认 24 小时）的 refresh token 同样返回 `invalid_grant` 并删除授权。
- 失败兜底：刷新返回 `invalid_grant`（或其他刷新失败，如授权已被中心登出吊销、refresh token 过期/重放、`invalid_client` 等）时，业务系统必须：
  1. 立即销毁本地服务端会话并清除业务会话 Cookie；
  2. 使当前浏览器会话失效，后续业务接口返回未登录（API 返回 401 或页面 302 到业务 `/sso/login` 重新走 SSO 登录）；
  3. 记录日志便于排查，但不要无限重试同一个 refresh token。
- 若业务系统不主动定时刷新，可依赖 access token 过期后调用 `/userinfo` 返回 401，再尝试刷新；刷新失败同样按上述兜底清理本地会话。用户在任意系统登出后，中心会吊销授权，其他系统在下次刷新时会收到 `invalid_grant` 并清理本地会话。

---

## 4. 单点登出流程

采用 RP-Initiated Logout 发起 + Back-Channel Logout 通知：业务系统负责清本地会话并跳转授权服务器；授权服务器清理中心会话、吊销授权并异步通知该中心会话关联过的所有业务系统。

### 4.1 业务系统发起登出

1. 用户在业务系统点击退出，浏览器访问业务系统 `GET /sso/logout`：
   - 业务系统销毁本地服务端会话、清除业务会话 Cookie；
   - 取出**最新保存的** `id_token`（登录响应或最近一次 refresh 响应返回的 `id_token`；每次刷新后必须更新存储，不能使用登录时的旧值）以及可选的 `state` 随机值；
   - 302 到授权服务器：

```
${issuer}/connect/logout
  ?id_token_hint=${urlencode(最新保存的 ID token)}
  &client_id=${urlencode(client_id)}
  &post_logout_redirect_uri=${urlencode(已注册的精确 post_logout_redirect_uri)}
  &state=${urlencode(可选 state)}
```

   参数要求：
   - `id_token_hint`：必需，必须是**最新**的 ID token（登录响应或最近一次 refresh 响应返回的那一个）；授权服务器按授权记录中保存的 `oidc_id_token_value` 精确查找，每次刷新都会替换为新的 ID token，旧 ID token 会被判定为 `invalid_token`，无法完成中心登出与 Back-Channel Logout；
   - `client_id`：建议必传，与 ID token 的 `aud` 必须一致；
   - `post_logout_redirect_uri`：可选但推荐传；提供时必须与注册的 `post_logout_redirect_uris` 中某一项**精确匹配**，否则返回 400 且不重定向；省略或为空时仅在 `id_token_hint` 有效的前提下完成中心登出并 302 到 `/sso/login?logout=1`（不会跳转到旧 Shiro 链路），建议始终显式传递已注册地址；
   - `state`：可选，授权服务器会原样附加到最终重定向地址。

业务后端示例（使用 `request.getSession(false)` 避免在登出端点创建新会话，并处理会话或 `idToken` 缺失的情况）：

```java
@GetMapping("/sso/logout")
public ResponseEntity<Void> logout(HttpServletRequest request) {
    HttpSession session = request.getSession(false);
    if (session == null) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/sso/login"))
                .build();
    }
    String idToken = (String) session.getAttribute("ID_TOKEN");
    // 1) 清理业务本地会话与本地 sid 索引；真实项目还应清除业务会话 Cookie
    localSubSessions.invalidateBySessionId(session.getId());
    session.invalidate();

    if (idToken == null || idToken.isBlank()) {
        // 缺少最新 id_token 时无法构造 /connect/logout；本地会话已清理，直接回到业务登录入口
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/sso/login"))
                .build();
    }
    String state = UUID.randomUUID().toString();
    String redirect = UriComponentsBuilder.fromUriString(issuer + "/connect/logout")
            .queryParam("id_token_hint", idToken)
            .queryParam("client_id", clientId)
            .queryParam("post_logout_redirect_uri", postLogoutRedirectUri)
            .queryParam("state", state)
            .encode()
            .build()
            .toUriString();
    return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(redirect)).build();
}
```

### 4.2 授权服务器处理

1. 校验登出请求：`id_token_hint` 必须与授权记录中当前保存的（最新）ID token 精确匹配且授权未失效、`client_id` 与 ID token 一致；若提供了 `post_logout_redirect_uri`，必须精确匹配注册值，未注册/外部地址返回 400，不会重定向到外部地址，也不会使当前中心会话失效。缺少 `post_logout_redirect_uri` 时仅在 `id_token_hint` 有效时允许，成功登出后 302 到 `/sso/login?logout=1`。
2. 使中心会话失效：删除该会话在 Spring Session / Redis 中的中心会话数据（`SSO_SESSION` 失效）；之后任何业务系统访问 `/oauth2/authorize` 都会重新跳转 `/sso/login`。
3. 吊销授权：按会话关联的 `oauth2_authorization` 记录删除授权（`sso:session:{sid}:authorizations`），该会话签发的 refresh token 全部失效，后续刷新返回 `invalid_grant`。
4. Back-Channel Logout 通知：根据 `sso:session:{sid}:clients` 找到该中心会话曾授权过的客户端，对所有配置了 `settings.client.backchannel-logout-uri` 的目标**异步并行**发送通知（虚拟线程执行器），不阻塞浏览器跳转：
   - 方法：`POST`，`Content-Type: application/x-www-form-urlencoded`，表单参数 `logout_token=<签名 JWT>`；
   - 每个目标单次请求超时默认 5 秒（`silence.sso.logout.timeout` / `SSO_LOGOUT_TIMEOUT`）；
   - 非 2xx 或传输失败最多重试 2 次（`silence.sso.logout.max-retries` / `SSO_LOGOUT_MAX_RETRIES`），即总尝试次数 3 次；
   - 单个目标失败仅记录错误日志，不影响其他目标，也不改变浏览器重定向结果；
   - 若会话关联客户端集合缺失（如历史/异常数据），会退化为向**所有**配置了 `backchannel_logout_uri` 的客户端广播，确保不漏发；
   - 若某业务系统通知失败，其本地会话未被销毁时，下次刷新 token 会因授权已吊销收到 `invalid_grant`，应主动清理本地会话作为兜底。
5. 浏览器跳转：校验与处理后，若提供了 `post_logout_redirect_uri`，302 到该地址，若携带 `state` 则附加 `state` 参数；若未提供或为空字符串，302 到授权服务器 `/sso/login?logout=1`（登录页显示“已退出登录”），不会跳转到旧 Shiro 处理的 `/`。业务系统落地页返回已登出提示。

### 4.3 重复登出与中心 `/sso/logout`

- 重复调用 `/connect/logout`（例如用户刷新登出地址或重复点击）：首次登出后授权记录已删除，再次携带同一 `id_token_hint` 时 SAS 判定 `invalid_token`；若请求同时提供了已注册 `client_id` 与精确匹配的 `post_logout_redirect_uri`，`SsoLogoutEndpointFailureHandler` 会按幂等登出返回 302 到该 `post_logout_redirect_uri`（保留 `state`）。缺少 `id_token_hint`、`client_id` 或 `post_logout_redirect_uri` 不匹配时保持 400，绝不重定向到未注册地址。
- 使用被替换的旧 `id_token_hint` 登出（例如 refresh 后仍传入登录时的 ID token）：SAS 同样判定 `invalid_token`。若同时提供了已注册 `client_id` 与精确匹配的 `post_logout_redirect_uri`，也会走上述幂等回退返回 302 到该地址（保留 `state`），但**不会**吊销授权、不会使中心会话失效、也不会发送 Back-Channel Logout；授权服务器会记录 WARN 日志（包含 `client_id` 与 ID token 的 SHA-256 非可逆指纹前缀和长度，不输出完整 JWT）便于排查。因此业务系统必须在每次刷新后更新保存的 `id_token`，并用最新 `id_token` 发起登出。
- 授权服务器中心入口 `GET /sso/logout`：已认证且存在中心会话时执行同样的授权吊销、会话数据删除、Back-Channel Logout 通知并使中心会话失效，随后固定 302 到 `/sso/login?logout=1`；未登录或重复访问同样幂等 302 到 `/sso/login?logout=1`。业务系统通常使用 `/connect/logout` 发起携带 `id_token_hint` 的 RP 登出，`/sso/logout` 用于中心登录页/管理入口。

---

## 5. Back-Channel Logout 接收端 Spring Boot 示例

业务系统后端提供接收端点（示例路径 `/sso/backchannel-logout`），必须满足：

- 接收 `POST`，`Content-Type: application/x-www-form-urlencoded`，读取表单参数 `logout_token`；
- 从授权服务器 JWKS（`${issuer}/oauth2/jwks`）验签（RS256）；
- 校验 `iss`、`aud`、`events`、`iat`（2 分钟窗口）、`jti` 去重、无 `nonce`；
- 根据 `sid` / `sub` 销毁本地会话；
- 即使找不到对应本地会话也返回 `200 OK` 空响应；
- 无效 token/参数返回 `400`；不要要求用户登录会话或 CSRF token。

> 依赖：Spring Boot 3 可使用 `spring-boot-starter-oauth2-resource-server`，Spring Boot 4 可使用 `spring-boot-starter-security-oauth2-resource-server`；或直接引入 `spring-security-oauth2-jose`（含 Nimbus JOSE JWT）。以下示例使用 Spring Security 的 `NimbusJwtDecoder`，适用于 Spring Security 6/7。

### 5.1 校验器与 `JwtDecoder` 配置

```java
package com.example.sso;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Configuration
public class BackChannelLogoutConfig {

    @Bean
    public JwtDecoder logoutTokenDecoder(@Value("${sso.issuer}") String issuer,
                                         @Value("${sso.client-id}") String clientId) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSetUri(issuer + "/oauth2/jwks")
                .jwsAlgorithm(SignatureAlgorithm.RS256) // 仅接受 RS256
                .build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(Duration.ofMinutes(2)), // exp/nbf 校验（允许时钟偏差）
                new JwtIssuerValidator(issuer),                    // iss 必须完全一致
                new BackChannelLogoutClaimsValidator(clientId)));
        return decoder;
    }

    static final class BackChannelLogoutClaimsValidator implements OAuth2TokenValidator<Jwt> {

        static final String BACKCHANNEL_LOGOUT_EVENT =
                "http://schemas.openid.net/event/backchannel-logout";
        private static final Duration IAT_WINDOW = Duration.ofMinutes(2);

        private final String clientId;

        BackChannelLogoutClaimsValidator(String clientId) {
            this.clientId = clientId;
        }

        @Override
        public OAuth2TokenValidatorResult validate(Jwt jwt) {
            List<OAuth2Error> errors = new ArrayList<>();
            List<String> audience = jwt.getAudience();
            if (audience == null || !audience.contains(clientId)) {
                errors.add(new OAuth2Error("invalid_token", "aud 未包含本系统 client_id", null));
            }
            Object events = jwt.getClaim("events");
            if (!(events instanceof Map<?, ?> eventMap)
                    || !(eventMap.get(BACKCHANNEL_LOGOUT_EVENT) instanceof Map<?, ?>)) {
                errors.add(new OAuth2Error("invalid_token",
                        "events 缺少 backchannel-logout 事件", null));
            }
            if (jwt.hasClaim("nonce")) {
                errors.add(new OAuth2Error("invalid_token", "logout_token 不得包含 nonce", null));
            }
            Instant issuedAt = jwt.getIssuedAt();
            if (issuedAt == null
                    || Duration.between(issuedAt, Instant.now()).abs().compareTo(IAT_WINDOW) > 0) {
                errors.add(new OAuth2Error("invalid_token", "iat 缺失或不在 2 分钟窗口内", null));
            }
            if (!StringUtils.hasText(jwt.getId())) {
                errors.add(new OAuth2Error("invalid_token", "jti 缺失", null));
            }
            if (!StringUtils.hasText(jwt.getSubject())
                    && !StringUtils.hasText(jwt.getClaimAsString("sid"))) {
                errors.add(new OAuth2Error("invalid_token", "sub 与 sid 至少需要一个", null));
            }
            return errors.isEmpty()
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(errors);
        }
    }
}
```

说明：

- `BackChannelLogoutService` 注入的 `JwtDecoder` 请指向 5.1 的 `logoutTokenDecoder`（若应用内还有其它 `JwtDecoder` Bean，请加 `@Qualifier` 区分）。
- `NimbusJwtDecoder.withJwkSetUri(...)` 默认通过 Nimbus `RemoteJWKSet` 缓存公钥；建议在业务系统侧对 JWKS 做 5~10 分钟缓存，并支持遇到未知 `kid` 时刷新一次（SAS 轮换密钥时 `kid` 会变化）。
- 验签公钥只从配置的 `issuer` 对应的 JWKS 地址解析（通过 `issuer` 的 `/.well-known/openid-configuration` 发现 `jwks_uri`，或直接使用 `${issuer}/oauth2/jwks`）；绝不跟随 JWT 头部中的 `jku`、`x5u`、`jwk` 等自带地址或内嵌公钥。
- `JwtTimestampValidator(Duration.ofMinutes(2))` 校验 `exp`/`nbf`；`iat` 的 2 分钟窗口由 `BackChannelLogoutClaimsValidator` 显式校验（要求 `iat` 必填且与当前时间差绝对值 ≤ 2 分钟）。

### 5.2 `jti` 去重、按 `sub`/`sid` 销毁本地会话

以下代码按职责拆分到各自 `.java` 文件；`JtiReplayCache`、`LocalSessionStore`、`InMemoryLocalSessionStore` 可按需设为 `public` 并放入独立文件。

```java
package com.example.sso;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Service
public class BackChannelLogoutService {

    private final JwtDecoder logoutTokenDecoder;
    private final JtiReplayCache jtiReplayCache;
    private final LocalSessionStore localSessions;

    public BackChannelLogoutService(JwtDecoder logoutTokenDecoder,
                                    JtiReplayCache jtiReplayCache,
                                    LocalSessionStore localSessions) {
        this.logoutTokenDecoder = logoutTokenDecoder;
        this.jtiReplayCache = jtiReplayCache;
        this.localSessions = localSessions;
    }

    public void handle(String logoutToken) {
        Assert.hasText(logoutToken, "logout_token 不能为空");
        // 1) 验签 + 校验 iss/aud/events/iat/jti/nonce；失败会抛出 JwtException
        Jwt jwt = logoutTokenDecoder.decode(logoutToken);
        // 2) jti 去重：同一 jti 重复投递视为成功（幂等），不重复执行销毁
        if (!jtiReplayCache.firstSeen(jwt.getId())) {
            return;
        }
        // 3) 按 sid 与 sub 销毁本地会话；找不到也正常返回（上层返回 200 空响应）
        String sid = jwt.getClaimAsString("sid");
        String sub = jwt.getSubject();
        if (StringUtils.hasText(sid)) {
            localSessions.removeBySid(sid);
        }
        if (StringUtils.hasText(sub)) {
            localSessions.removeBySub(sub);
        }
    }
}

@Component
class JtiReplayCache {

    private static final Duration TTL = Duration.ofMinutes(10); // 大于 logout_token 的 120s 有效期

    private final ConcurrentMap<String, Instant> seen = new ConcurrentHashMap<>();

    /** 首次见到该 jti 返回 true；重复 jti 返回 false。 */
    public boolean firstSeen(String jti) {
        Instant now = Instant.now();
        seen.entrySet().removeIf(entry -> entry.getValue().isBefore(now));
        return seen.putIfAbsent(jti, now.plus(TTL)) == null;
    }
}

public interface LocalSessionStore {

    /** 销毁业务系统中 sid（ID token 的 sid 声明）对应的本地会话。 */
    void removeBySid(String sid);

    /** 销毁业务系统中 sub（TUser.ID）对应的本地会话。 */
    void removeBySub(String sub);
}

@Component
class InMemoryLocalSessionStore implements LocalSessionStore {

    private final ConcurrentMap<String, LocalSession> sessions = new ConcurrentHashMap<>();

    public void register(String localSessionId, String sub, String sid) {
        sessions.put(localSessionId, new LocalSession(localSessionId, sub, sid));
    }

    public void invalidate(String localSessionId) {
        sessions.remove(localSessionId);
    }

    @Override
    public void removeBySid(String sid) {
        sessions.values().removeIf(session -> sid.equals(session.sid()));
    }

    @Override
    public void removeBySub(String sub) {
        sessions.values().removeIf(session -> sub.equals(session.sub()));
    }

    private record LocalSession(String localSessionId, String sub, String sid) { }
}
```

生产实现提示：

- 多实例部署时 `JtiReplayCache` 必须改为共享存储（如 Redis `SET sso:logout:jti:{jti} 1 NX EX 600` 原子去重，或数据库唯一键），不能只使用 JVM 内存；`LocalSessionStore` 应操作业务系统真实的会话存储（如 Spring Session Redis/JDBC），并同时清理该会话对应的 Cookie 映射/在线会话索引。
- 业务系统用 `sub` 建立“用户到全部本地会话”的索引，用 `sid` 建立“中心会话到本地会话”的索引；同时提供索引可避免漏清同一用户的多个本地会话。登录时务必将 ID token 的 `sid` 保存到本地会话供索引使用。
- 若同一用户在一个业务系统有多个本地会话，Back-Channel Logout 的 `sub` + `sid` 应清理与该中心会话相关的本地会话；`sid` 精确匹配优先，`sub` 作为兜底。

### 5.3 接收控制器与安全配置

```java
package com.example.sso;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BackChannelLogoutController {

    private final BackChannelLogoutService logoutService;

    public BackChannelLogoutController(BackChannelLogoutService logoutService) {
        this.logoutService = logoutService;
    }

    @PostMapping(path = "/sso/backchannel-logout",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> receive(@RequestParam("logout_token") String logoutToken) {
        try {
            logoutService.handle(logoutToken);
            // 处理成功，或本地已无对应会话：一律返回 200 空响应
            return ResponseEntity.ok().build();
        } catch (JwtException | IllegalArgumentException ex) {
            // 验签/声明校验失败：返回 400，不返回敏感错误细节
            return ResponseEntity.badRequest().build();
        }
    }
}
```

如果业务系统也启用了 Spring Security，需要允许该端点匿名访问并忽略 CSRF（它不使用浏览器会话 Cookie，而是用签名 `logout_token` 认证）：

```java
http
    .authorizeHttpRequests(auth -> auth
        .requestMatchers("/sso/backchannel-logout").permitAll()
        .anyRequest().authenticated())
    .csrf(csrf -> csrf.ignoringRequestMatchers("/sso/backchannel-logout"));
```

应答约定：

- 验签或声明校验通过：返回 `200 OK`、空响应体（无论是否找到对应本地会话）；
- `logout_token` 缺失/非表单提交/签名不合法/声明校验失败：返回 `400 Bad Request`（不要 302 登录页，也不要 500）；
- 重复 `jti`：视为幂等成功，返回 `200 OK` 空响应，不重复执行副作用；
- 不要在处理日志中打印完整 `logout_token` 或用户敏感信息。

---

## 6. `logout_token` 校验规则、测试向量与常见错误排查

### 6.1 `logout_token` 结构与校验规则

授权服务器签发的 `logout_token` 为 RS256 签名的 JWT：

- 头部：`{"alg":"RS256","kid":"<SSO_KEY_ID>"}`（仅包含签名算法与密钥 ID；如未来实现增加 `typ` 也不应强制要求，接收端以 `alg` 与 `kid` 为准）；
- 载荷声明：

| 声明 | 必须 | 说明 |
| --- | --- | --- |
| `iss` | 是 | 授权服务器 issuer，必须与业务系统配置的 issuer 完全一致（含协议、主机、端口，无多余末尾斜杠） |
| `aud` | 是 | 字符串数组，仅包含目标业务系统 `client_id`；接收端要求包含自身 `client_id`（建议只允许自身 `client_id`） |
| `iat` | 是 | 签发时间（秒）；校验当前时间与 `iat` 的差值绝对值 ≤ 2 分钟（120 秒） |
| `exp` | 是 | 过期时间，默认 `exp = iat + 120s`（由 `silence.sso.logout.token-validity` / `SSO_LOGOUT_TOKEN_VALIDITY` 配置）；必须未过期（允许合理时钟偏差） |
| `jti` | 是 | 唯一令牌 ID（UUID 字符串）；必须非空，并按 `jti` 去重防重放 |
| `events` | 是 | 必须为 JSON 对象且包含键 `http://schemas.openid.net/event/backchannel-logout`，其值为 JSON 对象（本实现为 `{}`） |
| `sub` | 至少一个 | 用户唯一标识 `TUser.ID`；与 `sid` 至少提供一个（本实现通常同时包含） |
| `sid` | 至少一个 | 中心会话标识，与登录时 ID token 的 `sid` 完全一致（原始 `SSO_SESSION` ID 的 SHA-256 Base64URL 无填充哈希） |
| `nonce` | **禁止出现** | `logout_token` 中不得包含 `nonce` 声明；接收端校验发现 `nonce` 应拒绝 |

接收端校验顺序建议（全部通过才执行会话销毁）：

1. HTTP 层：`POST`、`application/x-www-form-urlencoded`、存在非空 `logout_token` 参数；
2. 签名层：仅允许 `alg=RS256`，按 `kid` 从配置 issuer 的 `/.well-known/openid-configuration` → `jwks_uri`（`/oauth2/jwks`）获取公钥验签；拒绝 `alg=none`、HS256 等，拒绝未知/不匹配 `kid`（可刷新一次 JWKS 重试）；
3. 声明层：`iss` 精确匹配、`aud` 包含当前 `client_id`、`events` 含 backchannel-logout 事件且值为对象、不存在 `nonce`、`iat` 在 ±2 分钟窗口且 `exp` 未过期、`jti` 非空、`sub` 与 `sid` 至少一个非空；
4. 重放层：`jti` 首次出现才继续；重复 `jti` 直接返回 `200 OK`（幂等忽略）；
5. 会话层：按 `sid` 与 `sub` 销毁本地会话（精确匹配 ID token 的 `sid` 优先，`sub` 兜底）；未找到会话仍返回 `200 OK` 空响应。

### 6.2 测试向量示例

以下为**解码后的声明示例**（实际传输为 `base64url(header).base64url(payload).signature` 的紧凑 JWT，签名需由授权服务器私钥生成，接收端用 JWKS 对应 `kid` 公钥验签，不能跳过签名校验）：

正向向量（有效，预期：验签通过 → 接受 → 销毁 `sid`/`sub` 对应本地会话并返回 200 空响应）：

Header：

```json
{
  "alg": "RS256",
  "kid": "sso-key-1"
}
```

Payload：

```json
{
  "iss": "http://localhost:18002",
  "aud": ["app-a"],
  "sub": "100000",
  "sid": "6fTgUJ-ShtNpX7c68Q36ba0V1Vqvxr3OkDcNCgsC14I",
  "iat": 1790000000,
  "exp": 1790000120,
  "jti": "8f14e45f-ceea-4e7a-9c1d-2b7c1e9a0f11",
  "events": {
    "http://schemas.openid.net/event/backchannel-logout": {}
  }
}
```

向量说明：

- `sid` 示例值由原始中心会话 ID `example-raw-session-id` 计算：`BASE64URL-NoPadding(SHA-256(ASCII("example-raw-session-id"))) = "6fTgUJ-ShtNpX7c68Q36ba0V1Vqvxr3OkDcNCgsC14I"`。业务系统本地会话中保存登录时 ID token 的 `sid`，用相同的 `sid` 匹配销毁；无需也不应尝试从 `SSO_SESSION` Cookie 直接推导（Cookie 值为 Base64 编码的原始会话 ID）。
- `iat`/`exp`/`jti` 随实际签发变化；`exp - iat = 120` 秒为默认有效期（`SSO_LOGOUT_TOKEN_VALIDITY=120s`）。`jti` 每次签发唯一。
- 本地联调可直接访问 `GET ${issuer}/.well-known/openid-configuration` 与 `GET ${issuer}/oauth2/jwks`，确认 `issuer`、`jwks_uri`、`kid` 一致；用真实登录登出流程捕获接收端收到的 `logout_token` 做回归测试。

负向校验向量（预期结果）：

| 用例 | 构造方式 | 预期 |
| --- | --- | --- |
| 有效 token | 上述正向向量（有效签名、当前 `iat`、`aud` 含自身 `client_id`） | 验签/校验通过；销毁匹配的本地会话；HTTP 200 空响应 |
| 本地无对应会话 | 有效 token，但系统内无该 `sid`/`sub` 会话 | HTTP 200 空响应（幂等，不报错） |
| 重复投递 | 同一 `jti` 的 token 再次 POST | HTTP 200 空响应；不重复执行销毁 |
| 签名错误/篡改载荷 | 修改 payload 或签名、或使用非授权服务器私钥签名 | HTTP 400；不销毁任何会话 |
| 算法错误 | `alg` 为 `none`/`HS256`，或 `kid` 未知且刷新 JWKS 后仍无匹配 | HTTP 400；不销毁会话 |
| issuer 不匹配 | `iss` 改为其他地址（含尾部斜杠不一致） | HTTP 400 |
| audience 不匹配 | `aud` 为 `["app-b"]` 或缺少自身 `client_id` | HTTP 400 |
| events 缺失/错误 | 无 `events`、事件键拼写错误、事件值不是对象 | HTTP 400 |
| 含 nonce | payload 增加 `nonce` 字段 | HTTP 400 |
| iat 过期/超前 | `iat` 早于当前时间 121 秒以上，或超前当前时间 121 秒以上；`iat` 缺失 | HTTP 400 |
| 缺少 jti | 无 `jti` 或 `jti` 为空字符串 | HTTP 400 |
| 缺少 sub 和 sid | 两者均缺失/为空 | HTTP 400 |
| 缺少 logout_token 参数 | 表单无 `logout_token` 或空值 | HTTP 400（Spring `@RequestParam` 缺失默认 400） |
| 错误 Content-Type/方法 | `application/json` 或 `GET` 请求 | HTTP 400/405/415；不销毁会话 |

### 6.3 常见错误排查表

| 现象/错误 | 可能原因 | 处理方式 |
| --- | --- | --- |
| 刷新 token 返回 `400 {"error":"invalid_grant"}` | refresh token 已被使用过（轮换后旧 token 重放，整条授权已被吊销）；refresh token 超过空闲 8 小时或绝对 24 小时（`SSO_REFRESH_ABSOLUTE_TIMEOUT`）；中心已登出导致授权被删除；token 对应授权已失效 | 不要重试旧 refresh token；业务系统立即清理本地会话并跳转 `/sso/login` 重新登录；确保每次刷新后原子替换保存的新 refresh token 并同步更新保存的最新 `id_token`，避免并发刷新使用同一个旧 token |
| 授权码换 token 返回 `invalid_grant` | 授权码超过 5 分钟、被重复使用、随请求的 `redirect_uri` 与授权请求不一致、`code_verifier` 与授权请求的 `code_challenge` 不匹配，或 code 已因安全策略失效 | 重新发起完整授权流程；核对授权与换 token 两处 `redirect_uri` 完全一致；核对保存的 `code_verifier` 未重新生成且 URL 编码正确；授权码只使用一次 |
| 客户端认证失败 `invalid_client` | `client_secret` 明文与数据库中 BCrypt 哈希不匹配；数据库保存的是裸 BCrypt 哈希但缺少 `{bcrypt}` 前缀；HTTP Basic 编码错误（`client_id:client_secret` 先按 RFC 6749 §2.3.1 表单编码再 Base64，或使用了非 URL-safe 字符的密钥）；`client_authentication_methods` 不是 `client_secret_basic` | 服务端使用 `DelegatingPasswordEncoder` 按前缀选择编码器，数据库值必须是 `"{bcrypt}" + new BCryptPasswordEncoder().encode(raw)` 的形式（即 `{bcrypt}$2a$...`）；若自行用裸 `BCryptPasswordEncoder` 校验，必须先去掉存储值的 `{bcrypt}` 前缀再调用 `matches(raw, hashWithoutPrefix)`，不要直接对带前缀字符串调用 `matches`；使用 URL-safe 密钥；确认 Authorization 头为 `Basic base64(client_id:client_secret)` |
| 授权端点返回 400 或重定向 `error=invalid_request`，提示 `redirect_uri` 不匹配 | `redirect_uri` 未注册、多了/少了末尾斜杠、域名/端口/协议不一致、包含未注册查询参数、使用通配符（启动校验已拒绝）；请求未按注册值精确 URL 编码 | 严格使用注册值逐字符匹配，授权请求、token 请求两处保持一致；检查 `post_logout_redirect_uri` 同理；查看启动日志确认无通配符/非 HTTPS 配置 |
| PKCE 校验失败 | 授权请求缺少 `code_challenge`/`code_challenge_method`，或方法为 `plain`（授权服务器强制 S256）；`code_challenge` 不是 `BASE64URL(SHA-256(code_verifier))` 且无填充；`code_verifier` 长度不足 43 或含非法字符；回调换 token 与授权请求使用了不同 verifier | 始终使用 `code_challenge_method=S256`；在业务后端生成并保存 43~128 位高熵 verifier，授权与换 token 使用同一个值；确认 `code_challenge` 为无 `=` 填充的 Base64URL；更新 `state` 存储时不要覆盖 verifier |
| 登录/登出后 Cookie 丢失或跨站未携带 | 生产使用 HTTP 而 Cookie 设为 `Secure`；或 `SSO_SESSION` 的 `Secure=false` 在 HTTPS 生产存在安全风险；反向代理后协议/域名不一致；`SameSite=Lax` 下通过跨站 POST 或 iframe 发起 `/connect/logout` 不携带 Cookie；浏览器阻止第三方 Cookie | 生产必须 HTTPS，`SSO_SESSION_COOKIE_SECURE=true`（`SSO_SESSION_COOKIE_SECURE` 环境变量）；确认 `silence.sso.issuer` 为对外 HTTPS 地址且代理正确转发 Host/协议；登出使用顶层浏览器跳转（`GET /connect/logout`），不要用跨站 POST/iframe；业务系统会话 Cookie 使用独立名称、`HttpOnly; Secure; SameSite=Lax`；本地开发生效的 `cookie-secure=false` 仅用于 `http://localhost` |
| 收到 `logout_token` 但验签失败 `invalid_token` / 找不到公钥 | `SSO_KEY_ID` 与 JWKS `kid` 不一致或未配置密钥导致签名密钥变化；业务系统配置的 `issuer` 与授权服务器不一致（如本地 `http://localhost:18002` 与生产地址混用）；JWKS 缓存未刷新或网络不通；使用了错误算法（非 RS256） | 检查启动配置 `SSO_KEY_ID`、`SSO_KEY_PRIVATE_KEY_PATH`、`SSO_KEY_PUBLIC_KEY_PATH`（均不可为空，PEM 必须为 PKCS#8 私钥与 X.509 公钥且匹配）；确认 `GET ${issuer}/.well-known/openid-configuration` 的 `issuer` 与 `jwks_uri`；在浏览器/curl 访问 JWKS 确认 `kid`；业务系统遇到未知 `kid` 刷新 JWKS（建议缓存 5~10 分钟） |
| `logout_token` 校验 `iat` 失败 / 偶发 400 | 授权服务器与业务服务器时钟不同步（`iat` 窗口为 ±2 分钟，默认 token 有效期 120 秒）；接收端使用过小的固定窗口；token 排队/重试延迟过长 | 所有服务器启用 NTP 校时；接收端 `iat` 允许 2 分钟偏差（与本文示例一致）；确认 `SSO_LOGOUT_TOKEN_VALIDITY` 未被调得过小；通知重试总次数 3 次、单次超时 5 秒，不应造成分钟级阻塞 |
| 已登出但仍能刷新或访问 | 业务系统未实现 `invalid_grant` 兜底清理本地会话；收到 Back-Channel Logout 后未销毁本地会话；`jti` 去重缓存误判或 `sid` 未按 ID token 的 `sid` 保存；授权服务器通知失败（目标超时/5xx）且无兜底 | 检查业务系统刷新失败分支是否立即清本地会话；确认本地会话保存并索引了 ID token 的 `sid` 与 `sub`；查看授权服务器日志中 Back-Channel Logout 失败目标（超时 5s、重试 2 次）；确保 `backchannel_logout_uri` 从授权服务器可达且返回 2xx（接收端无会话也返回 200 空响应）；注意 access token 为无状态令牌，登出后剩余有效期（最长 15 分钟）内仍可能被直接携带使用，业务接口应以本地会话为准 |
| 业务系统 `/verifyCode` 或旧接口异常 | 误将业务旧接口改造成依赖 `SSO_SESSION`；或在同域下业务会话 Cookie 与 `SSO_SESSION` 冲突 | 旧链路继续使用原有 Tomcat `JSESSIONID`，不要读取/依赖 `SSO_SESSION`；SSO 路径（`/sso/**`、`/oauth2/**`、`/connect/**`、`/userinfo`、`/.well-known/**`）已在旧 Shiro/拦截器匿名放行列表中，不应被 Shiro `jwt` 过滤器拦截为旧版 `AUTH_ERROR`；业务系统 Cookie 使用独立名称 |
