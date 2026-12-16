# 基于 OIDC 的单点登录与单点登出设计

日期：2026-12-16
状态：待评审

## 目标

将当前项目的用户体系开放为跨域、前端跳转方式的单点登录中心，供约 10 个各自拥有独立前后端和独立域名的业务系统接入，并支持单点登出：用户在任一业务系统退出后，所有业务系统的服务端会话立即失效。

## 为什么需要改造

当前登录是面向本系统前端的自定义 JWT 方案，不能直接作为 SSO：

- 只有 JSON 接口 `/login`，强制图形验证码，不支持浏览器重定向登录流。
- 没有 OAuth2/OIDC/SAML/CAS 等标准协议端点，外部系统无法完成授权码跳转、发现和验签。
- Token 用 `userId + SLAT` 对称密钥签发，无 JWKS；状态仅保存在 JVM 内存 `JwtSessionListener.TOKEN_MAP`，单用户单 token，多实例不可用，无 refresh token，登出也只删本机内存。
- 认证只认请求头 `token`，权限在 `UserRealm` 中硬编码。

现有用户数据（`TUser` 表，密码为 Shiro 格式哈希）和 `PasswordMatcher` 的校验能力需要作为新授权服务器的唯一认证源保留。

## 已选方案

在 `robot-web` 中内嵌标准 OIDC 授权服务器，业务系统作为 OIDC 客户端接入，登出采用 OIDC Back-Channel Logout。

考虑过但未选的方案：

- 自建轻量票据 SSO：改动小，但重定向白名单、一次性票据、防重放、刷新、登出通知等都要自行设计，长期维护成本高于标准协议。
- 独立部署 Keycloak：标准能力齐全，但需要单独运维并同步/迁移用户数据，项目本身仍要做客户端改造。

选择 OIDC 是因为 10 个业务系统都有独立后端，可以稳定采用 Authorization Code + PKCE（BFF 模式）和 Back-Channel Logout，且无需依赖第三方 Cookie，不受跨域 `SameSite` 限制影响。

## 范围

### 本期做

1. 在 `robot-web` 内嵌 Spring Security 7 / Spring Boot 4.2 的 OAuth2 Authorization Server，提供 OIDC 标准端点。
2. 复用现有 `TUser` 用户数据和密码校验逻辑提供登录认证；SSO 登录页支持图形验证码。
3. 业务系统客户端注册（10 个左右），按域名精确配置回调地址、登出后跳转地址、Back-Channel Logout 地址。
4. 中心登录会话使用独立 Redis DB 索引/实例（Spring Session Data Redis，仅 SSO 路径）共享；OAuth2 授权记录使用主写库 `writeDataSource` 的标准 JDBC 表（生产 MySQL）。
5. 单点登出：RP-Initiated Logout + Back-Channel Logout 通知所有相关业务系统，并吊销对应 refresh token / 授权记录。
6. 提供业务系统接入说明（OIDC 客户端配置、登录跳转、回调换 token、本地会话建立、Back-Channel Logout 接收端示例与校验规则）。
7. 自动化测试覆盖授权码+PKCE 登录、token 签发、登出广播、刷新与撤销。

### 本期不做

- SAML / CAS 协议。
- 将当前项目自身的前端从现有 `/login` + JWT 迁移到 OIDC（现有接口与前端保持兼容，后续可作为一个普通 RP 接入）。
- 客户端管理后台 UI（客户端配置由 SQL 种子脚本/运维维护，可后续扩展管理接口）。
- 管理员强制踢人页面、登录审计报表、多因素认证。强制登出后续可复用同一登出广播机制。
- 对已签发但未过期的无状态 access token 做实时吊销（通过短有效期与登出后 RP 销毁本地会话控制影响范围，见“约束与取舍”）。

## 总体架构

```
浏览器跨域跳转（各业务系统不同域名）
 ┌──────────┐   302 /oauth2/authorize   ┌──────────────────────────────┐
 │ 业务系统前端 │ ────────────────────────▶ │ robot-web 内嵌 OIDC Provider  │
 │ (RP 域名)  │ ◀──────────────────────── │  /oauth2/** /connect/**       │
 └────┬─────┘   302 带 code 回 redirect_uri │  /sso/**  /.well-known/**     │
      │ 同域接口/会话                         └───────┬──────────────┬───────┘
      ▼                                    登录认证 │              │ Redis
 ┌──────────┐  后端换 token（服务端到服务端）    ▼              ▼
 │ 业务系统后端 │ ◀───────────────────────── TUser/数据源   Session/Captcha
 │ (RP 后端) │  验签 JWKS、接收 logout_token  (JDBC 表)
 └──────────┘ ◀═════════════════════════════ 登出时向相关 RP 推送 logout_token
```

- 浏览器只与授权服务器做顶层重定向；授权服务器域名（建议 `https://sso.<主域名>` 或固定公网地址）作为 OIDC `issuer`，配置化且不随请求 Host 变化。
- 每个业务系统推荐 BFF 模式：浏览器在业务系统域名下持有该系统的 HttpOnly 会话 Cookie，业务系统后端保存 OIDC token；避免跨域前端直接持有 token 和 CORS 暴露。
- 不依赖前端 iframe 登出或第三方 Cookie；即使某业务系统前端是纯 SPA，其登出会话失效也由业务系统后端处理。

## 授权服务器设计

### 依赖与模块归属

- 在根 `pom.xml` 引入 `spring-boot-starter-oauth2-authorization-server`（Boot 4.2 对应 Spring Security 7 的授权服务器支持）和 `spring-session-data-redis`；实现开始时先确认依赖可用并与现有 Shiro 3.0.2 共存（如 boot starter 不可用，退回同主版本的 Spring Authorization Server 依赖，接口层设计不变）。
- 新增代码放在 `robot-web`（配置、Controller、安全过滤器）与 `robot-service`（客户端/会话/登出通知服务），复用 `robot-dao` 的 `TUserMapper`。保持模块边界与现有风格一致。

### 与现有 Shiro 的共存

- 现有 Shiro/自定义 JWT 链路只负责原有业务接口，不改动其行为。
- 新增的 Spring Security 过滤链通过 `securityMatcher` 只匹配认证中心路径：`/oauth2/**`、`/connect/**`、`/.well-known/**`、`/sso/**`、`/userinfo`。其他请求不被 Spring Security 处理，继续走 Shiro 和 `JwtAuthenticationInterceptor`。
- 将上述路径加入 `silence.interceptor.paths`（Shiro anon 放行列表）；`JwtAuthenticationInterceptor` 排除同一批路径。原有 `/login`、`/logout` 保持不变，SSO 登录页使用独立路径 `/sso/login`，避免冲突。
- 明确过滤链执行顺序（Spring Security 先于 Shiro 或只由 Security 处理匹配路径），并用测试验证旧接口仍由 Shiro 保护、新端点不会被 Shiro 的 `jwt` 过滤器拦截返回 AUTH_ERROR。
- 现有 `MyFilter` 为所有请求反射 Origin 并允许凭据，不能直接用于认证中心。认证中心路径的 CORS 收敛为显式白名单：`/.well-known/**`、`/oauth2/jwks` 允许公开 GET；`/oauth2/token` 等由业务后端服务端调用无需 CORS；登录页/登出接口不使用宽松 CORS。实现时确认 `MyFilter` 对认证中心路径的处理或跳过逻辑，避免对带 Cookie 的授权端点放开任意 Origin。

### 标准端点

使用 Spring Authorization Server 提供的默认端点并按需定制：

- `GET /.well-known/openid-configuration`、`GET /.well-known/oauth-authorization-server`：OIDC/OAuth2 发现文档，`issuer` 固定为配置的对外地址。
- `GET /oauth2/authorize`：Authorization Code + PKCE（强制 S256）。
- `POST /oauth2/token`：授权码换取 token、refresh token 刷新、`client_secret_basic` 认证。
- `POST /oauth2/revoke`：撤销 refresh token（供业务系统登出或主动解绑时调用，可选但保留标准端点）。
- `POST /oauth2/introspect`：可选，业务系统若需校验 opaque refresh token 时使用。
- `GET /oauth2/jwks`：暴露 RSA 公钥集。
- `GET /userinfo`：Bearer access token 校验并返回用户声明。
- `POST /connect/logout`（及必要时 `GET /connect/logout`）：RP-Initiated Logout。
- `GET /sso/login`、`POST /sso/login`、`GET /sso/captcha`：SSO 登录页、提交、验证码。

### 认证与登录页

- 登录页为授权服务器自带的独立页面（项目已有 FreeMarker 资源，可服务端渲染或静态页），只做账号密码 + 图形验证码，不依赖当前项目前端。
- 未登录访问 `/oauth2/authorize` 时重定向到 `/sso/login`，登录成功后继续原授权请求；支持授权确认页（首次授权时展示客户端名称与权限，10 个内部系统可配置为跳过确认，但需在第一阶段评审时定下默认值——本设计按“跳过确认，仅依赖已注册 client 白名单”处理，如需用户知情可启用默认 consent 页）。
- 验证码：复用 `ImageService.createImageWithVerifyCode` 生成逻辑；新增 `captchaId` 随机串，验证码答案与时间戳写入 Redis `sso:captcha:{captchaId}`（TTL 60 秒），校验后立即删除。登录页提交 `username/password/captchaId/captchaCode`。不沿用按 IP 存内存的 `HttpUtils.putImageCode`，避免 NAT 下冲突与多实例不可用。
- 密码校验：自定义 `UserDetailsService` 从 `TUserMapper` 按用户名读取用户与密码哈希；`PasswordEncoder` 适配 Shiro 的 `PasswordMatcher.getPasswordService().passwordsMatch(raw, encoded)`，与原 `/login` 使用同一套校验逻辑，不迁移、不重置现有密码。注意 `data.sql` 中存在非 `$shiro1$` 格式的旧哈希，若原登录流程本身无法校验这些账号，保持一致行为并在测试中使用 `admin` 的 `$shiro1$` 账号；不新增密码算法兼容逻辑，除非验证发现现有登录依赖它。
- 登录成功由 Spring Security 建立中心会话；会话 ID 即 OIDC `sid` 来源，写入 Spring Session Redis。会话策略：空闲 8 小时、绝对 24 小时（可配置），Cookie 名独立于现有应用（如 `SSO_SESSION`），`HttpOnly; Secure; SameSite=Lax`。
- Spring Session Redis 仅作用于 SSO 相关路径（`/sso/**`、`/oauth2/**`、`/connect/**`、`/userinfo`）：关闭 Spring Boot 对全局 `HttpSession` 的自动 Redis 会话替换，手动注册限定路径的 `SessionRepositoryFilter`（或等效作用域配置），确保现有 `/login` + JWT 流程继续使用 Tomcat HttpSession，`SessionListener` 等现有行为不受影响，也不强制现有 profile 配置 Redis。
- 登录失败返回统一错误信息与新的验证码，不暴露账号是否存在。

### Token 与用户声明

- 签名算法 RS256，使用外部持久化的 RSA 密钥对（PEM/JKS 文件路径或配置证书，不每次启动随机生成，避免重启后所有 token 失效）。JWKS 暴露当前公钥及 `kid`；预留多密钥配置以支持轮换。
- 声明映射：
  - `sub` = `TUser.ID`（稳定且不随用户名变化）
  - `preferred_username` = `USERNAME`
  - `name` = `NICKNAME`
  - `role_no` = `ROLE_NO`（自定义 claim，业务系统按需使用）
  - ID token 额外包含 `sid`、`aud`=client_id；access token `aud` 可为资源标识或用默认值，业务系统按 `iss`+签名+`exp` 校验即可。
  - `userinfo` 返回与 ID token 一致的用户基础声明，不返回密码、IP 等敏感字段。
- 有效期默认值（均可配置）：authorization code 5 分钟；access token 15 分钟；ID token 15 分钟；refresh token 空闲 8 小时 / 绝对 24 小时；refresh token 轮换开启且启用复用检测（检测到旧 refresh token 重放时吊销该授权）。

### 客户端注册

- 使用 Spring Authorization Server 标准 JDBC schema：`oauth2_registered_client`、`oauth2_authorization`、`oauth2_authorization_consent`，建表脚本放在 `robot-web/src/main/resources/db/sso/`，按项目现有数据库（生产为 MySQL，H2 用于测试）提供脚本。
- OAuth2 JDBC 仓库固定注入主写库 `writeDataSource`（`@Primary`），并绕过 `DynamicDataSource`/`DynamicDataSourceInterceptor` 的读写分离与轮询读逻辑，避免单次授权码和 refresh token 轮换因主从延迟被误判为无效或重放。
- 每个业务系统一条 `oauth2_registered_client` 记录：
  - `client_id`：业务系统编码；`client_secret`：随机强密钥，BCrypt 存储。
  - `redirect_uris`：精确完整 URL 列表，按环境注册（如 `https://app-a.example.com/sso/callback`），禁止通配符，生产要求 HTTPS（本地开发允许 `http://localhost`）。
  - `post_logout_redirect_uris`：精确列表。
  - `backchannel_logout_uri`：业务系统后端登出接收端点（如 `https://app-a.example.com/sso/backchannel-logout`）。
  - 授权类型 `authorization_code`、`refresh_token`；认证方式 `client_secret_basic`；强制 PKCE（S256）；scope `openid profile`。
  - 客户端级配置：access/refresh 有效期、ID Token 签名算法 RS256。
- 10 个业务系统的数据通过初始化 SQL 模板写入（参数化占位，逐系统填入），不提供管理后台。启动/测试时校验非法配置（重复 client_id、通配符回调、非 HTTPS 生产地址）并失败提示。

### 单点登出设计

采用 RP-Initiated Logout 发起 + Back-Channel Logout 通知：

1. **发起**：用户在任一业务系统点击退出，该业务系统前端（或后端重定向）跳转到授权服务器 `/connect/logout`，携带 `id_token_hint`、`client_id`、`post_logout_redirect_uri`（必须与注册值精确匹配）。授权服务器同时支持用户直接访问中心登出页发起全局登出。
2. **中心会话失效**：授权服务器校验请求、清除中心会话（Redis 中删除 Spring Session），使后续任何业务系统的 `/oauth2/authorize` 都必须重新登录。
3. **吊销授权**：按用户/会话删除或标记对应 `oauth2_authorization` 记录，使 refresh token 无法再换取新 token；同时从 Redis 维护的“会话-客户端”关系（见下）确定需要通知的业务系统。
4. **Back-Channel Logout 推送**：向该中心会话下曾授权过的每个业务系统的 `backchannel_logout_uri` 发送 HTTPS POST，表单参数 `logout_token` 为签名 JWT（RS256），包含：
   - `iss`（授权服务器 issuer）、`aud`（目标业务系统 client_id）、`iat`、`jti`、`sub`、`sid`
   - `events`：`{"http://schemas.openid.net/event/backchannel-logout":{}}`
   - 不含 `nonce`；短有效期（如 120 秒）。
   - 每个目标 5 秒超时、最多重试 2 次，异步并行发送；失败记录错误日志与指标，不阻塞浏览器登出跳转。失败的业务系统在下次 refresh 时会因授权被吊销得到 `invalid_grant`，从而主动清除本地会话作为兜底。
   - 通知范围通过 Redis `sso:session:{sid}:clients` 集合跟踪：每次授权码签发时把 client_id 加入该中心会话对应集合（TTL 对齐中心会话）；登出时遍历集合，对已注销或不可达的客户端记录日志。若集合缺失则退化为向所有配置了 `backchannel_logout_uri` 的客户端广播，保证不漏发。
5. **业务系统处理**：业务系统后端提供 `/sso/backchannel-logout`：用授权服务器 JWKS 验签，校验 `iss`、`aud` 等于自身 client_id、`events` 含 backchannel-logout、`iat` 在 2 分钟内、`jti` 未被重复使用；通过后销毁本系统该 `sub`/`sid` 对应的服务端会话（Cookie 由下次浏览器请求时因会话不存在返回 401 并清除，或前端在回到 `post_logout_redirect_uri` 后清理）。返回 200 空响应。接入文档给出 Spring Boot 示例代码与测试向量。
6. **浏览器跳转**：授权服务器向发起登出的业务系统返回 302 到其已注册的 `post_logout_redirect_uri`（无参则显示中心登出完成页）。其他仍打开的业务系统页面，在下一次接口请求时由其后端发现会话已失效而跳转登录；不采用 iframe 前端登出，避免跨域第三方 Cookie 被浏览器拦截。

登出幂等：重复收到同一 `logout_token` 或对不存在的会话登出均返回成功（`jti` 重放由接收方拒绝或幂等忽略，接入文档注明）。

### 会话与存储

- Redis（独立 DB 索引或独立实例）：
  - 现有 `DatabaseOperationService.loan306DayCut` / `loan306DayCutInit` 会执行 `keys("*")` 清空当前 Redis 库，SSO 数据不得与该库共用：通过独立配置项（如 `silence.sso.redis.database` / 独立 host 配置，环境变量覆盖）创建 SSO 专用 `RedisConnectionFactory` 与 `RedisTemplate`，不改变现有 `StringRedisTemplate` 和 `loan306DayCut` 的清理逻辑。
  - 中心登录会话（Spring Session Data Redis，指向 SSO 专用 Redis）。
  - `sso:captcha:{captchaId}`：登录验证码，TTL 60 秒，一次性。
  - `sso:session:{sid}:clients`：中心会话涉及的 client_id 集合，TTL 与中心会话一致。
- 关系型数据库：OAuth2 授权记录与客户端注册（Authorization Server JDBC 标准表），直接使用主写库 `writeDataSource` 的 `JdbcTemplate`，不走读写分离和动态数据源轮询；无需引入 JPA。生产建表脚本面向 MySQL。
- 多实例：会话、授权、密钥均共享/外部化；任一实例可处理登录回调、登出和 token 刷新。

## 对业务系统的接入契约（交付文档内容）

为 10 个业务系统提供一份接入指南，包含：

- 每个系统需要在授权服务器注册的 client_id、回调地址、登出地址清单模板。
- 前端跳转登录流程：业务系统前端在未登录时跳转业务系统后端 `/sso/login`，由其构造含 `state` 和 PKCE `code_verifier/challenge` 的 `/oauth2/authorize` 地址并 302 到授权服务器；回调 `/sso/callback` 由后端校验 `state`、用 `code + code_verifier` 换 token、验签 ID token、建立业务系统自己的会话 Cookie，再跳回业务页面。
- 普通业务接口使用业务系统本地会话，不直接依赖 access token；access token 仅用于服务端间调用或调用 `/userinfo`。
- 退出流程：业务系统 `/sso/logout` 清理本地会话并 302 到授权服务器 `/connect/logout` 携带 `id_token_hint` 等参数。
- Back-Channel Logout 接收端实现要求、验签与 `jti`/`iat` 校验、找不到会话也要返回 200。
- 可选：业务系统定时校验 refresh token，失败时清理本地会话。

## 约束与取舍

- **跨域与 Cookie**：授权服务器使用自己的域名和 `SameSite=Lax; Secure` 会话 Cookie，登录/登出都是顶层跳转；业务系统之间互不共享 Cookie。生产环境授权服务器和所有业务系统回调必须 HTTPS。
- **无状态 access token 的登出时效**：Back-Channel Logout 让业务系统立即销毁本地会话；若某系统直接拿 access token 调接口且不维护本地会话，token 最长在 15 分钟有效期内仍可用。这是 OIDC 常见取舍，通过短 TTL + 登出吊销 refresh token + 通知失败兜底控制，不引入每次请求中心 introspection 的性能与可用性耦合。
- **中心单点故障**：授权服务器需保证可用性；已登录业务系统的既有本地会话在授权服务器短暂不可用时仍可继续工作，只有重新登录和刷新 token 受影响。
- **现有自定义 JWT 保留**：不破坏机器人系统已有接口与前端。后续如需让机器人自身也接入 SSO，可作为第 11 个 RP 按同一接入文档改造。
- **密钥管理**：RSA 私钥不入库、不进 Git，通过部署路径/环境变量提供，启动时加载并校验；JWKS 缓存建议业务系统侧缓存 5～10 分钟并支持 `kid` 未知时刷新。

## 测试与验收

- 单元/集成测试（Spring Boot Test + MockMvc/真实端口，测试数据源 H2 或现有 profile，Redis 用嵌入式或测试容器，若环境不可用则以独立测试配置 + Mock 替代并说明）：
  1. OIDC 发现文档与 JWKS 可访问，issuer 与配置一致。
  2. 完整 Authorization Code + PKCE 流程：未登录重定向登录页 → 验证码校验（错误验证码拒绝、正确通过）→ 密码校验（错误密码拒绝、`admin` 正确密码通过）→ 回跳带 code → 换 token → ID token/access token 验签及 `sub/preferred_username/name/role_no/sid` 声明正确；不合规 redirect_uri 被拒绝。
  3. 刷新 token：轮换生效，旧 refresh token 重放被拒绝并吊销授权。
  4. 登出：调用 `/connect/logout` 后中心会话失效，配置的测试 RP 后端收到合法 `logout_token`（验签、aud、events、sid），该 RP 会话被销毁；授权记录/refresh token 失效；通知失败时浏览器仍完成跳转。
  5. 兼容性：原有受 Shiro 保护的接口无 token 仍返回原错误格式、带旧 token 正常访问；旧 `/login`、`/verifyCode` 行为不变。
- 验收：至少用 1 个独立域名的模拟业务系统（测试工程或本地不同端口模拟）走通登录跳转 → 回调 → 本地会话 → 在业务系统退出 → 中心会话失效且另一模拟系统的后端会话被登出通知清除；随后其余 9 个系统按接入文档配置接入。

## 实施顺序建议

1. 依赖引入、Spring Security 与 Shiro 隔离、发现端点与 JWKS、密钥加载。
2. 登录页 + 验证码 + 密码认证适配。
3. 客户端注册与授权码 + PKCE + token 签发。
4. Redis 会话、刷新 token、登出与 Back-Channel Logout 推送。
5. 模拟 RP 的集成测试与业务系统接入文档。
