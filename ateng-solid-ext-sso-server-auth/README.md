# ateng-solid-ext-sso-server-auth 企业统一身份源无库协议切片

本模块是 `ext-sso-server`（OAuth 2.0 / OIDC 1.0 Core 企业统一身份源）的**绝对无数据库、零 ORM、零私密钥持久化运行时协议引擎切片**；负责依托底座 `ateng-boot-oauth2-server` 挂载 7 项标准协议端点，串联两阶段授权同意桥接接口（`/admin/ext/sso-server/authorize/{inspect,confirm}`）、方案 A Scope 声明裁剪、主后台登出联动与集群 Pub/Sub 缓存同步及单体路径级动态 CORS。

---

## 0. 对外契约与能力全景速查矩阵

| 能力维度 | 核心组件 | 挂载路径 / 职责 | 装配模式与隔离边界 | 对应测试锚点 |
| :--- | :--- | :--- | :--- | :--- |
| 底座 6 项 SPI 实现 | [`SolidSsoClientLoader`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/spi/SolidSsoClientLoader.java)<br/>[`SolidSsoConsentStore`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/spi/SolidSsoConsentStore.java)<br/>[`SolidSsoJwkSetProvider`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/spi/SolidSsoJwkSetProvider.java)<br/>[`SolidSsoJwsSigner`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/spi/SolidSsoJwsSigner.java)<br/>[`SolidSsoSubjectResolver`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/spi/SolidSsoSubjectResolver.java)<br/>[`SolidSsoUserClaimsProvider`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/spi/SolidSsoUserClaimsProvider.java) | 自动注入 `ateng-boot-oauth2-server`，零私钥委托 `RemoteSsoServerRuntimeService` 并严格按方案 A 裁剪 Claims | 依托 [`SsoAuthRuntimeCache`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/cache/SsoAuthRuntimeCache.java) 短期缓存脱敏客户端与 JWK 公钥集；绝不伪造 `*_verified=true` 或返回 `roles`/`permissions` | [`ExtSsoServerProtocolAndBridgeTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/auth/ExtSsoServerProtocolAndBridgeTest.java) |
| 标准 7 项协议端点 | 底座 `ateng-boot-oauth2-server` 自动装配端点（受 `@ConditionalOnProperty` 管控） | `GET /.well-known/openid-configuration`<br/>`GET /.well-known/jwks.json`<br/>`GET /oauth2/authorize`<br/>`POST /oauth2/token`<br/>`GET /oauth2/userinfo`<br/>`POST /oauth2/revoke`<br/>`GET /oauth2/logout` | 强约束授权码 + PKCE `S256`、`RS256` 签名 `id_token`（含 `at_hash`/`tenant_id`/`tenant_code`）、刷新令牌轮转、`revocation-scope=ALL_CLIENTS` 与 `logout-primary-session=false` | [`ExtSsoServerProtocolAndBridgeTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/auth/ExtSsoServerProtocolAndBridgeTest.java)<br/>[`CloudAuthExtSsoServerIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtSsoServerIntegrationTest.java) |
| 两阶段授权同意桥接 | [`SsoAuthorizeBridgeController`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/controller/SsoAuthorizeBridgeController.java)<br/>[`SsoAuthorizeBridgeService`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/service/SsoAuthorizeBridgeService.java) | `POST /admin/ext/sso-server/authorize/inspect`<br/>`POST /admin/ext/sso-server/authorize/confirm` | 与 SPA 全屏零菜单豁免页 `/sso/consent` 联动：运行期校验当前主体、客户端启停、跨租户限制（`122016`）、`prompt=login` 重认证时戳（`122019`）与已记忆同意自动放行 | [`ExtSsoServerProtocolAndBridgeTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/auth/ExtSsoServerProtocolAndBridgeTest.java) |
| 登出联动与同步订阅 | [`SsoAuthPostLogoutHook`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/listener/SsoAuthPostLogoutHook.java)<br/>[`SsoOAuth2LogoutEventListener`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/listener/SsoOAuth2LogoutEventListener.java)<br/>[`SsoRuntimeSyncSubscriber`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/listener/SsoRuntimeSyncSubscriber.java) | 响应主后台主动/强退登出、`OAuth2LogoutEvent` 审计写回，及 Redis Pub/Sub 集群事件热失效 | 订阅 `SsoRuntimeSyncEvent`（6 类事件），支持无 Redis 时静默降级并在集群模式下即时驱逐跨节点缓存与吊销受影响用户全部 OAuth2 会话 | [`ExtSsoServerProtocolAndBridgeTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/auth/ExtSsoServerProtocolAndBridgeTest.java) |
| 单体路径 CORS 与守卫 | [`SsoServerMonolithCorsConfiguration`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/autoconfigure/SsoServerMonolithCorsConfiguration.java)<br/>[`SsoServerMonolithCorsFilter`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/web/SsoServerMonolithCorsFilter.java)<br/>[`SsoRefreshTokenAvailabilityFilter`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/web/SsoRefreshTokenAvailabilityFilter.java)<br/>[`SsoLogoutHintContextFilter`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/web/SsoLogoutHintContextFilter.java)<br/>[`ExtSsoAuthProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/guard/ExtSsoAuthProdFailFastGuard.java) | 仅单体缺失网关 Bean 时激活单体动态 CORS 过滤器；全态校验 Refresh Token 主体活跃度、`logout` `id_token_hint` 审计上下文，及 `prod` 安全基线检查 | Cloud 下动态 CORS 由 [`SsoServerGatewayCorsOriginProvider`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/java/io/github/atengk/solid/cloud/gateway/config/SsoServerGatewayCorsOriginProvider.java) 托管，禁止单体过滤器在网关后重复叠加头 | [`ExtSsoServerProtocolAndBridgeTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/auth/ExtSsoServerProtocolAndBridgeTest.java)<br/>[`CloudGatewayExtSsoServerContractAndRouteTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtSsoServerContractAndRouteTest.java) |

---

## 1. 模块定位与依赖边界

- **无库协议纯度**：查阅 [`pom.xml`](./pom.xml) 可知，本模块仅依赖 `ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-sso-server-api` 及底座 `ateng-boot-oauth2-server` / `ateng-boot-web` / `ateng-boot-satoken`，**严禁依赖 MyBatis-Plus / Flyway / JDBC 与 `ateng-solid-ext-sso-server-storage`**；
- **双宿主对称消费**：
  - 单体模式挂载至 `ateng-solid-bootstrap`，本地自动装配直接发现存储切片中的 `RemoteSsoServerRuntimeServiceImpl`；
  - Cloud 微服务模式挂载至 `ateng-solid-cloud-auth`，经由 [`ExtSsoServerDubboReferenceConfiguration`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/main/java/io/github/atengk/solid/cloud/auth/config/ExtSsoServerDubboReferenceConfiguration.java) 以 `ReferenceBean<RemoteSsoServerRuntimeService>`（`check = false`）穿透至 `cloud-system`。

```mermaid
sequenceDiagram
    autonumber
    actor User as 零菜单/普通员工浏览器
    participant App as 第三方 OIDC RP
    participant Auth as cloud-auth / bootstrap<br/>(ext-sso-server-auth)
    participant SPA as 管理端前端 (/sso/consent)
    participant Sys as cloud-system / storage<br/>(RemoteSsoServerRuntimeService)

    App->>Auth: 1. GET /oauth2/authorize?client_id&code_challenge(S256)...
    Auth-->>User: 2. 302 跳转至 adminFrontendOrigin/sso/consent?auth_req_id=...
    User->>SPA: 3. 未登录先导流至 /login?redirect=/sso/consent?... (含可选 MFA TOTP)
    SPA->>Auth: 4. POST /admin/ext/sso-server/authorize/inspect
    Auth->>Sys: 5. 查脱敏客户端/用户同意/跨租户归属校验 (122016)
    alt 需要用户手动批准或强制 prompt=consent
        SPA-->>User: 6. 展示应用/账号/Scope (openid 不可取消，支持裁剪 email/phone)
        User->>SPA: 7. 点击批准/拒绝
    end
    SPA->>Auth: 8. POST /admin/ext/sso-server/authorize/confirm (生成授权码)
    Auth-->>SPA: 9. 返回带 code/state 或 error=access_denied 回调地址
    App->>Auth: 10. POST /oauth2/token (Basic/Post/PKCE code_verifier)
    Auth->>Sys: 11. 校验密钥宽限期 & 委托远程 RS256 JWS 签名 (私钥不出 storage)
    Auth-->>App: 12. 签发 access_token + refresh_token + id_token (含 at_hash/tenant_id)
```

---

## 2. 核心协议链路与关键设计

### 2.1 SPA 两阶段授权同意桥接（[`SsoAuthorizeBridgeService`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/service/SsoAuthorizeBridgeService.java)）

1. **`POST /admin/ext/sso-server/authorize/inspect`**：读取一次性 `auth_req_id`（严禁提前消费），联合当前登录主体检验客户端启用状态、跨租户规则、`prompt=login` 强制重认证时戳门槛，并在命中有效长期同意且非 `prompt=consent` / 必选重确认场景时直接返回 `REDIRECT`，否则返回待确认视图（含 `requestedScopes` 与 `rememberableScopes`）。
2. **`POST /admin/ext/sso-server/authorize/confirm`**：校验提交 Scope 子集（强制保留 `openid`），消费一次性 `auth_req_id` 并防并发重放（`122015`）；`approved=true` 时保存长期同意并生成授权码跳转 URL，`approved=false` 时回跳 `error=access_denied` + 原样 `state`。

### 2.2 过滤器协同与动态 CORS 收口

- [`ReplayableFormRequestWrapper`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/web/ReplayableFormRequestWrapper.java) 与 [`SsoRefreshTokenAvailabilityFilter`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/web/SsoRefreshTokenAvailabilityFilter.java)：在 `/oauth2/token` 执行 `refresh_token` 换票与 `/oauth2/userinfo` 调用前再次复核目标主体有效性（防禁用、删除或主会话/授权撤销后残余长期凭证继续使用）。
- [`SsoLogoutHintContextFilter`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/web/SsoLogoutHintContextFilter.java) 与 [`SsoOAuth2LogoutEventListener`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/listener/SsoOAuth2LogoutEventListener.java)：解析 `id_token_hint` 提取操作主体以保证 RP-Initiated Logout 触发标准化登录态撤销日志。
- [`SsoServerMonolithCorsFilter`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/web/SsoServerMonolithCorsFilter.java)：在单体形态为 `/.well-known/*` 提供 `*` 公开只读 CORS（绝不返回 `Access-Control-Allow-Credentials: true`），为 `/oauth2/token` 与 `/oauth2/userinfo` 按实时 Redis Set `solid:ext:sso-server:cors:origins` + 运行时聚合精准回显 `Access-Control-Allow-Origin` 与 `Vary: Origin`，并 Fail-Closed 返回 HTTP `403` 拒绝未授权 Origin。

---

## 3. 生产启动 Fail-Fast 守卫（[`ExtSsoAuthProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/sso/server/auth/guard/ExtSsoAuthProdFailFastGuard.java)）

在 `prod` Profile 下启动即熔断以下高危误配置（抛出异常 `122020`）：
- `ateng.solid.ext.sso-server.issuer` 为空、含尾部非法格式或非 `https://`（仅允许受控生产 TLS）；
- `ateng.solid.ext.sso-server.allow-insecure-http-redirect=true` 被误留在生产环境；
- `ateng.boot.oauth2.server.jwk.auto-generate-dev-key=true` 被误开启绕过持久化 JWK 管理。

---

## 4. 双态部署边界与已知限制

- **Cloud 网关职责切分**：Cloud 模式下，4 条标准路由（`solid-ext-sso-server-wellknown`、`solid-ext-sso-server-protocol`、`solid-ext-sso-server-auth-admin`、`solid-ext-sso-server-manage`）及 `C14 anonymous-only-paths` 清洗、`C21` 网关侧动态 CORS 均收敛于 `ateng-solid-cloud-gateway`；本切片与 `bootstrap`、`cloud-auth` 保持完全同源行为契约。
- **私钥零出域**：本模块不感知 JWK 私钥、不直接读写 MySQL 表，全部依赖均收敛于 `RemoteSsoServerRuntimeService`。

---

## 5. 自测验证与关联索引

### 5.1 已验证自动化测试矩阵

| 测试类 | 用例 / 覆盖范围 | 验证职责 |
| :--- | :--- | :--- |
| [`ExtSsoServerProtocolAndBridgeTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/auth/ExtSsoServerProtocolAndBridgeTest.java) | `shouldCompleteFullAuthorizationCodePkceFlowAndScopeFiltering`<br/>`shouldGuardLogoutWithoutHintAndRevokeOnHooksOrSyncEvents`<br/>`shouldIsolateMonolithCorsAndEnforceAuthProdGuards` | 覆盖 Discovery/JWKS/PKCE `S256`/两阶段同意桥接/Token/UserInfo Scope 严格裁剪、主退联动与 Pub/Sub 撤销、单体动态 CORS 放行/拦截与 `prod` Fail-Fast 守卫 |
| [`CloudAuthExtSsoServerIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtSsoServerIntegrationTest.java) | Cloud 认证壳集成验证 | 检验 `cloud-auth` 装配 `ext-sso-server-auth`、`RemoteSsoServerRuntimeService` 远程消费与零直连存储守卫 |
| [`CloudGatewayExtSsoServerContractAndRouteTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtSsoServerContractAndRouteTest.java) | Cloud 网关路由与 `C21` CORS 契约测试 | 验证 `/.well-known/*`、`/oauth2/*`、`/admin/ext/sso-server/*` 路由转发与动态 Origin 白名单 `403` 拦截 |

```bash
# 仅运行本协议引擎模块离线单测（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-sso-server-auth test -Dtest=ExtSsoServerProtocolAndBridgeTest -B -nsu
```

### 5.2 关联模块与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 纯契约切片：[`ateng-solid-ext-sso-server-api`](../ateng-solid-ext-sso-server-api/README.md)
- 持库治理切片：[`ateng-solid-ext-sso-server-storage`](../ateng-solid-ext-sso-server-storage/README.md)
- 架构决策记录：[`ADR-0022`](../docs/adr/0022-ext-sso-server-three-slice-and-oidc-idp-architecture.md)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
