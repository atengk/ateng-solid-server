# ADR-0022: 企业统一身份源扩展 (`ext-sso-server`) 三切片零私钥与 OIDC IdP 架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-15`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-ext-sso-server-{api,auth,storage}`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架裁剪与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P1) 总蓝图](../../../docs/specs/phase2-wave3-p1-extensions-blueprint.md) · [`Spec 9C` 详细实施规格](../../../docs/specs/phase2-wave3-spec9c-sso-server.md) · [P1-4 统一身份源三底座调研](../../../docs/specs/_research/phase2-wave3-p1-sso-server-foundations.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#254`（Spec 9C）](https://github.com/atengk/ateng-solid/issues/254) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`#232`](https://github.com/atengk/ateng-solid/issues/232) · [`#236`](https://github.com/atengk/ateng-solid/issues/236) · [`#237`](https://github.com/atengk/ateng-solid/issues/237) · [`atengk/ateng-boot#1235` (`B64`)](https://github.com/atengk/ateng-boot/issues/1235) · [`#1239` (`B68`)](https://github.com/atengk/ateng-boot/issues/1239) · [`#1241` (`B70`)](https://github.com/atengk/ateng-boot/issues/1241) · [`#1254` (`B71`)](https://github.com/atengk/ateng-boot/issues/1254) · [`atengk/ateng-cloud#222` (`C21`)](https://github.com/atengk/ateng-cloud/issues/222) · [`atengk/ateng-ui#403` (`U32`)](https://github.com/atengk/ateng-ui/issues/403) · [`#404` (`U33`)](https://github.com/atengk/ateng-ui/issues/404)

---

## 1. 背景与难以逆转的约束

在推进 Wave 3 (P1) 第三项扩展 **`ext-sso-server`**（企业统一身份源标准 OAuth 2.0 / OIDC 1.0 Core IdP）时，经对 `Sa-Token 1.46.0`（`sa-token-oauth2`）、`ateng-boot-oauth2-server`（`[B64]`）、`ateng-cloud-gateway`（`[C21]`）、`ateng-boot-web`、`ateng-solid-auth`/`system` 及双轨管理端源码的一手核查，识别出五项难以逆转的结构性约束：

1. **`sa-token-oauth2` 协议与签名算法缺口**：`sa-token-oauth2` 缺乏 PKCE `S256`、Discovery/JWKS/UserInfo/RP-Initiated Logout，将 OIDC `id_token` 绑定到非标 `"oidc"` Scope 且硬编码对称 `HS256`（与本仓 `ateng-boot-social` `OidcJwsVerifier` 拒绝对称签名直接冲突），其异常还被 `SaTokenExceptionHandler` 劫持为 HTTP `200`。新建纯 JDK 21 + Redis Lua 的 **`ateng-boot-oauth2-server`**（`[B64]`）并配合 `[B70]` 协议路径异常豁免，是唯一满足 RFC/OIDC 合规与零重型依赖的路径。
2. **`cloud-auth` 绝对零库与零私钥跨服红线**：`CloudAuthArchitectureGuardTest` 硬禁止 `cloud-auth` 依赖持久层与数据源；边缘协议节点若持有 JWK RSA 私钥或 `client_secret` 哈希副本，一旦被攻破将引发全局身份伪造。因此必须沿用三切片（`-api` / `-auth` / `-storage`）拓扑将私钥与密钥哈希永久锁死在 `storage` 进程内。
3. **纯 `localStorage` `satoken-admin` 引发的无 Cookie 授权桥接约束**：双轨管理端仅将 `satoken-admin` 存于 `localStorage` 通过 Axios 请求头传递，浏览器顶层跳转 `GET /oauth2/authorize` 与匿名 `/oauth2/logout` 均不携带登录态；这决定了 `/oauth2/authorize` 必须通过短时 `auth_req_id` 桥接至 SPA `/sso/consent`，并在 `prompt=login`/`max_age` 下执行 `REAUTH_REQUIRED` 显式重登、`prompt=none` 下返回 `login_required`（拒绝为兼容旧模式而引入高 CSRF 风险的 IdP Cookie 会话）。
4. **双态 CORS 模型不对称**：Cloud 态 `ateng-cloud-gateway` 已支持路径级响应式 `ReactiveCorsOriginProvider`（`[C21]`），而单体态 `ateng-boot-web` `DynamicCorsConfigurationSource` 依赖的 `CorsOriginProvider#isAllowed(origin)` 不接收路径参数；若将第三方 SPA 的 `allowed_origins` 混入单体全局 `CorsOriginProvider`，会把外部站点一并放行至 `/admin/**` 造成越界。
5. **跨租户身份强绑定、套餐门控与底座 `B71` 跨租户登出缺陷**：管理台支持平台超管切换 `X-Tenant-Id` 观察态，但 SSO 签发绝不能伪造目标租户身份；若将 `isTenantPackageGated()` 设为 `true`，未勾选 `61000` 菜单的普通租户员工将无法登录平台跨租户 SSO 应用；此外 `ateng-boot-oauth2-server` 现版 `VerifiedIdTokenHint` 未提取可选 `tenant_id` 声明，导致跨租户客户端匿名 `/oauth2/logout?id_token_hint=...` 回落使用 `targetClient.tenantId` 而漏吊销业务租户用户的令牌家族（已提单 `[B71]` [`#1254`](https://github.com/atengk/ateng-boot/issues/1254)）。

---

## 2. 核心架构决策

### 2.1 三切片零私钥跨服架构、单开关联动与三表模型

- **决策**：
  1. **三切片职责与零私钥跨服**：拆分为 **`ateng-solid-ext-sso-server-api`**（纯 `Serializable` 契约 `RemoteSsoServerRuntimeService`、`ExtSsoServerResultCode` `122001~122020`、`SolidExtSsoServerProperties` 与 `ExtSsoServerEnvironmentPostProcessor`）、**`ateng-solid-ext-sso-server-auth`**（`bootstrap` + `cloud-auth`，绝对零 DB/零私钥/零密钥哈希，承载全部 OAuth2/OIDC 协议端点、Redis 协议存储、授权确认接口及 Pub/Sub 热同步）与 **`ateng-solid-ext-sso-server-storage`**（`bootstrap` + `cloud-system`，承载 3 表 Flyway、进程内 RSA `RS256` 代签、PBKDF2 慢哈希核验、管理台与个人中心接口及 Redis 投影同步）。
  2. **单开关联动（`ExtSsoServerEnvironmentPostProcessor`）**：以 `addLast` 最低优先级将 `ateng.solid.ext.sso-server.enabled`（默认 `false`）联动推导至 `ateng.boot.oauth2.server.enabled`；启用态默认锁定 `include-user-claims-in-id-token=true`、`custom-scope-claims.openid=[tenant_id, tenant_code]`、`logout.revocation-scope=ALL_CLIENTS`、`satoken.login-type=admin` 与 `login-page-url`/`consent-page-url` 指向 `{adminOrigin}/sso/consent`。
  3. **独立双库 Flyway 与三表模型（顺位 `210`）**：
     - **`ext_sso_client`**（`BaseLogicEntity` + `@Version` + `TenantAware<Long>`）：因协议入口不含租户头，强设全局唯一键 `uk_sso_client_client_id_deleted (client_id, deleted)`；`CONFIDENTIAL` 客户端存 `ssosec_` 掩码与 `PasswordUtil.encode` 慢哈希（`$pbkdf2-sha256$...`），支持主副双密钥宽限轮换（`0/1h/6h/24h/72h`，默认 `24h`）与立即撤销；`PUBLIC` 客户端禁存密钥、强制 `none` 认证方式与 PKCE `S256`、禁 `client_credentials`；
     - **`ext_sso_jwk_key`**（平台 `tenant_id = 0` 全局托管，无软删 `BaseEntity` 保留审计历史）：`ACTIVE`（全库至多 1 把）/ `RETIRED_VERIFY_ONLY`（默认宽限 `7d`）/ `EXPIRED`，私钥 PEM 强制 `@FieldEncrypt(failOnDecryptError = true)` + `StrictEncryptTypeHandler`；首次缺失 `ACTIVE` 密钥经分布式锁自生 RSA-2048 并用 `[B68]` 计算 RFC 7638 `kid`；
     - **`ext_sso_user_consent`**（无软删物理表，唯一键 `uk_sso_consent_tenant_user_client (tenant_id, user_id, client_id)`）：增量授权对历史 `granted_scopes` 执行**并集合并**防误覆盖，撤销直接物理删行并级联吊销活跃令牌家族。
  4. **单菜单三段式权限种子（`61000 ~ 61007`）**：在 `1000 组织权限` 下挂载 `61000 统一身份源`（`/ext/sso-server`）及 7 个三段式按钮码：`ext:sso-server:{list,create,update,delete,rotate-secret,revoke-grant,rotate-key}`（仅 `61007 rotate-key` 为 `platform_only = 1`）。

### 2.2 多租户 `ownerTenantId` 强绑定与 `isTenantPackageGated = false`

- **决策**：
  1. **归属租户身份强绑定**：无论平台 `super_admin` 当前在管理台是否切换了 `X-Tenant-Id` 观察态，SSO 客户端准入校验、同意记录读写与签发的 `tenant_id`/`tenant_code` Claim 一律锁定登录会话真实归属租户（`ownerTenantId`）。
  2. **跨租户准入矩阵**：普通租户客户端（`tenant_id = T`）硬禁开启 `allow_cross_tenant`、仅允许 `ownerTenantId == T` 用户登录；平台客户端（`tenant_id = 0`）默认 `allow_cross_tenant = false`，开启后允许任意启用且未删除租户下的用户登录并签发其真实 `ownerTenantId`/`tenant_code`。
  3. **取消套餐个人侧门控**：对齐 `ext-auth-mfa`，`SolidExtensionDescriptor#isTenantPackageGated()` 返回 **`false`**，确保套餐未勾选 `61000` 后台管理台的普通租户员工仍可正常进入 `/sso/consent` 登录跨租户应用及在 `/profile` 撤销本人已授权应用（后台治理台仍严格受 `sys_menu` + 套餐 + `ext:sso-server:*` 约束）。

### 2.3 SPA `/sso/consent` 两阶段 `auth_req_id` 状态机

- **决策**：
  1. `GET /oauth2/authorize` 先严校 `client_id` 与零通配精确 `redirect_uri`，签发 `subjectId = null` 的一阶段 `auth_req_id (req1)` 并 302 跳转 `{adminOrigin}/sso/consent?auth_req_id=<req1>`；
  2. SPA 携 `satoken-admin` 调用 **`POST /admin/ext/sso-server/authorize/inspect`**（使用 `POST` 防浏览器预取误消费）；若 `req1` 命中 `prompt=login`（且当前会话 `authenticatedAt < req1.createdAt`）或超出 `max_age`，服务端**不消费 `req1`** 并返回 `REAUTH_REQUIRED`，前端清理本地会话跳 `/login?redirect=/sso/consent?auth_req_id=<req1>` 新鲜重登后回流；
  3. 校验通过后推进 `resumeAuthorization(req1)`：免同意/已记住同意直接返回 `REDIRECT`；需确认则返回 `CONSENT_REQUIRED` 与绑定了 `subjectId` 的二阶段 `req2`，前端 `router.replace` 替换 URL 中的 `auth_req_id=<req2>`，后续刷新对 `req2` 走只读 `getAuthorizationRequest` 保持幂等；
  4. **无 Cookie 显式边界**：`prompt=none` 一律按 OIDC 规范回跳 `error=login_required`，不支持隐藏 iframe 静默认证（维持 `X-Frame-Options: SAMEORIGIN`）。

### 2.4 `id_token` / `/oauth2/userinfo` Claims 策略与轻量取数契约

- **决策**：采用零改底座的 **方案 A**：开启 `include-user-claims-in-id-token = true` 并配置 `custom-scope-claims.openid = [tenant_id, tenant_code]`，同步收敛为标准 4 Scope（`openid`、`profile`、`email`、`phone`，不引入 `address` 与 `roles`，`email_verified`/`phone_number_verified` 不虚标 `true`）；在接入文档强推 RP 优先使用 `POST /oauth2/logout` 传 `id_token_hint` 避免 PII 落入 URL 访问日志。在 `ateng-solid-system-api` 新增轻量 `RemoteUserService#getOidcUserClaims(Long ownerTenantId, Long userId, boolean includeEmail, boolean includePhone)`（同步 `cloud-system` 1:1 Dubbo 门面），仅按已授权 Scope 解密联系字段且零部门/岗位冗余 JOIN。

### 2.5 跨切片实时 Pub/Sub、全链路单点登出与运行期 Fail-Closed 复核

- **决策**：
  1. **`AuthPostLogoutHook` 双域触发**：在 `ateng-solid-common/spi/auth` 新增 `AuthPostLogoutHook#afterLogout(Long ownerTenantId, Long userId, String reason)`，覆盖 `auth`（`AuthService#logout`、`OnlineSessionService#kickout`）与 `system`（`UserRelationSupport#evictAndLogoutAfterCommit`、`SysTenantService#kickoutSingleTenantSessions`）4 处全量注销/强退入口。
  2. **统一 Redis Pub/Sub 热同步**：`ext-sso-server-storage` 在客户端变更/停用/删除、JWK 轮换/退役、撤销同意/删人（`UserDeletedEvent`）及纯 `cloud-system` 壳触发 `AuthPostLogoutHook` 时，通过复用容器既有 `RedisMessageListenerContainer` 的频道 `solid:ext:sso-server:runtime-sync` 即时通知全部 `cloud-auth` 实例驱逐本地 `30s` 短缓存并级联吊销关联令牌家族。
  3. **RP-Initiated Logout 联动主会话与 `B71`**：`revocation-scope` 默认锁定 `ALL_CLIENTS`；仅当 `RS256` `id_token_hint` 验签通过时监听 `OAuth2LogoutEvent` 注销用户主会话（严禁凭裸 `client_id` 踢人防 DoS）。遵循底层零补丁红线，跨租户客户端漏吊销问题由上游修复单 `[B71]`（[`#1254`](https://github.com/atengk/ateng-boot/issues/1254)）根治，待其闭环刷新 `1.2.2-SNAPSHOT` 后推进编码。
  4. **运行期 Fail-Closed 复核**：`refresh_token`（含不含 `openid` 的纯 OAuth2 客户端）与 `/oauth2/userinfo` 均实时复核客户端启用态、用户启用未删态与归属租户可用性，失效即拒止并吊销令牌家族。

### 2.6 双态路径级动态 CORS 投影

- **决策**：`ext-sso-server-storage` 将全部启用中客户端的规范化 `allowed_origins` 并集投影至 Redis Set（`solid:ext:sso-server:cors:origins`，缺失时懒重建）：
  - **Cloud 态**：`ateng-solid-cloud-gateway` 在 `EXT:SSO_SERVER_CFG` 围栏内条件装配 `SsoServerGatewayCorsOriginProvider`（`[C21]`）：`/.well-known/{openid-configuration,jwks.json}` 返回 `publicReadOnly()`；`/oauth2/{token,userinfo,revoke}` 读 Redis Set（`allowCredentials=false`，未命中 Fail-Closed 403 且绝不退让 `globalcors`）；其余路径返回 `Mono.empty()` 零干扰 `/admin/**`；
  - **单体态**：`ext-sso-server-auth` 注册仅拦截 `/.well-known/{openid-configuration,jwks.json}` 与 `/oauth2/{token,userinfo,revoke}` 的高优先级路径级 `FilterRegistrationBean<CorsFilter>`，与 `ateng-boot-web` 既有 `/admin/**` CORS 彻底正交隔离。

### 2.7 默认寿命校准、`prod` Fail-Fast、审计脱敏与双轨前端极简收口

- **决策**：
  - 全局默认寿命：`auth_req_id 5m`、`code 60s`、`AT 1h`、`id_token 1h`、`RT 7d`、`maxLifetime 30d`、`jwks_cache_max_age 600s`；客户端可选覆写受 `60~86400s` / `300~7776000s` 防呆约束；数组上限 `redirect_uris`/`post_logout_redirect_uris`/`allowed_origins <= 20`、`allowed_scopes <= 30`；
  - `prod` 启用态实施 6 项启动期 Fail-Fast（缺 Redis、缺合法 `@FieldEncrypt` 密钥、非 HTTPS 静态 `issuer`、非 HTTPS `admin-frontend-origin`、启用 `allow-insecure-http-redirect`、启用 `jwk.auto-generate-dev-key`）；
  - `@OperateLog` 扩充 `clientSecret`/`secondarySecret`/`privateKeyPem`/`codeVerifier`/`idToken`/`idTokenHint`/`rawSecret`/`refreshToken`/`accessToken` 屏蔽清单；首期管理台写操作全部标 `@OperateLog`，暂不强绑 `AuditDiffService`；
  - 双轨前端保持极简三 Tab（不在 Tab 1 内嵌 PKCE 在线调试器），自研端复用 `[U32]`/`[U33]` 原语与 `<AtengCodeView>`，VBen 端零 `@atengk/*` 1:1 对称实现；同步解封双轨 `allowZeroMenuAuth: true` 三处门禁（仅限 `/sso/consent` 与 `/profile`）并在双轨 `/403` 零菜单态提供「个人中心」与「退出登录」双出口。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **OAuth2/OIDC 引擎** | 引入 `sa-token-oauth2` 并覆写全部内部 SPI | 缺 PKCE、HS256 硬编码、非标 `oidc` Scope 与异常包装冲突，魔改面达 80% 且与 `ateng-boot-social` 不互通 |
| **浏览器认证桥接** | 新增后端 `HttpOnly SameSite=Lax` IdP SSO Cookie 会话 | 引入双轨会话与 CSRF 攻击面，且无法天然复用管理端 SPA 登录页多方式与 P0 MFA 二阶段挑战 |
| **`id_token` 零 PII 定制** | 先改底座 `OAuth2IdTokenBuilder` 强制剥离 `email`/`phone` | 会增加跨底座改造周期；方案 A 零改底座且通过强推 `POST /oauth2/logout` 与 Scope 最小授权管控风险 |
| **单体态动态 CORS** | 将第三方 SPA `allowed_origins` 写入全局 `CorsOriginProvider` | `ateng-boot-web` `CorsOriginProvider#isAllowed` 不含路径参数，会把外部 SPA 域名一并放行至 `/admin/**` |
| **个人侧套餐门控** | 将 `isTenantPackageGated()` 设为 `true` | 阻断未购后台 `61000` 菜单的普通租户员工经 `/sso/consent` 登录平台跨租户 SSO 应用与自主撤权 |
| **管理台调试与审计集成** | Tab 1 内嵌交互式 PKCE 调试器 / 首期强绑 `AuditDiffService` | 调试器增大界面复杂度且已有 `U32` 原语供 E2E 与外部 RP 使用；首期聚焦 `@OperateLog`，保持与 `Spec 9B`「默认仅纳管 `system` 8 大治理域」一致 |

---

## 4. 关联后果与约束

1. **共享内核与系统域增量**：`ateng-solid-common` 新增 `AuthPostLogoutHook` 与 `AuthLogoutReasons`；`ateng-solid-system-api` 新增 `RemoteUserService#getOidcUserClaims` 与 `OidcUserClaimsDTO`（`cloud-system` 1:1 门面）；`auth` 与 `system` 4 处登出/强退入口触发 `AuthPostLogoutHook`。
2. **网关、裁剪与双轨前端**：`cloud-gateway` 新增 4 组精确路由（`wellknown`/`protocol` 进 `anonymous-only-paths` 并排除加解密/验签，`auth-admin` `order:-10`，`manage` `order:0`）与 `SsoServerGatewayCorsOriginProvider`；双轨管理端同步解封零菜单三处门禁并在 `/403` 补齐「个人中心」出口；`extensions-manifest.mjs` 纳管三切片 + 3 个可整文件裁剪 Cloud 桥接（零新增 `SHARED_FOUNDATION_ASSETS`）。
3. **底座前置与锁版门禁**：`B71`（[`#1254`](https://github.com/atengk/ateng-boot/issues/1254)，提交 `1ab2f20b`）已在 `ateng-boot dev` 闭环并通过隔离副本无痕刷新本地 `1.2.2-SNAPSHOT`，`Spec 9C` 编码前置已全部就绪；外部三底座源码保持绝对只读，合入 `main` 与正式发版前必须锁回三底座正式版本号。

---

## 5. 演进注记

### 2026-12-30 · 第五阶段 `Spec 13A` 修订（多端登出末会话护栏与受控自定义 Scheme 白名单）

1. **多端并存防误杀 SSO 与改密补钩**：保留 `AuthPostLogoutHook` 3 参 `@FunctionalInterface` 契约不动；对单令牌退出/单会话强退（`AuthService#logout`、`OnlineSessionService#kickout` 与个人设备自踢）增设末会话判定——仅当该账号在 `admin` 体系已无剩余活跃会话时才触发 `AuthPostLogoutHook` 级联吊销 OAuth2/OIDC 令牌家族；整账号强退入口维持无条件触发，并补齐 `ProfileService#updatePassword` 触发 `PASSWORD_RESET` 钩子。
2. **受控自定义 Scheme 白名单与 Cloud 动态 CORS 对称（`C27`）**：`SolidExtSsoServerProperties` 新增默认空集合 Fail-Closed 的 `allowedCustomSchemes`，非空且通过 RFC 3986 与 23 项危险协议黑名单校验时由 `ExtSsoServerEnvironmentPostProcessor` 自动联动开启底座 `ateng.boot.oauth2.server.allow-custom-scheme-redirect`；`SsoClientValidationSupport` 仅对 `PUBLIC`（强制 PKCE `S256`）客户端放行命中白名单的自定义 Scheme `redirect_uri` 及 `allowed_origins`；同步修复 `SsoServerGatewayCorsOriginProvider` 向 `GatewayCorsPolicy.builder()` 透传同一 `allowedCustomSchemes`，保证单体与 Cloud 网关 100% 对称。
