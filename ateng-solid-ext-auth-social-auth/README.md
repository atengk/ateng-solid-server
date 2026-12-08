# ateng-solid-ext-auth-social-auth 第三方社交登录协议切片

> 一句话定位：Wave 2 零自建数据库表、零 Flyway、零新增菜单种子的 OAuth2 / OIDC 社交登录扩展认证协议切片，依托 `ateng-boot-social`（含 `B50` 每次授权动态 `callbackRedirectUri` 覆写）统一适配企微/钉钉/飞书/微信开放平台/GitHub/Gitee/OIDC 七大平台，通过一次性双票据与 `AuthPostAuthenticateHook` 实名绑定闭环同源装配单体 `bootstrap` 与无库微服务认证壳 `cloud-auth`。

---

## 0. 对外契约、SPI 与能力全景速查矩阵

| 能力域 | 产物 / 入口 | 核心端点 / SPI / 配置键 | 核心输入 / 输出与边界约定 | 锚定验证测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 匿名授权与回调入口 | [`ExtAuthSocialController`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/controller/ExtAuthSocialController.java) | `POST /admin/ext/auth-social/authorize`<br/>`POST /admin/ext/auth-social/callback`<br/>`@Anonymous` + `@RateLimiter(LimitType.IP, 60/60s)` | 授权支持 `mode = "login"` \| `"bind"` 及精确白名单动态 `redirectUri`；回调严格消耗防伪 `state` 并分流 `LOGIN_READY` / `BIND_REQUIRED` / `BOUND` / `CANCELLED` | [`ExtAuthSocialLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthSocialLifecycleAndApiIntegrationTest.java)<br/>[`CloudAuthExtAuthSocialIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtAuthSocialIntegrationTest.java) |
| 社交直登授权策略 | [`SocialAuthGrantHandler`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/grant/SocialAuthGrantHandler.java) | `POST /admin/auth/login`<br/>`grantType = "social"` | 通过 `extras.ticket` 原子消费 `socialLoginTicket`（缺失或过期返 `113005`）；执行通道防爆破、复核用户启停与活跃绑定关系并 best-effort 刷新登录快照；审计成功文案 `"社交账号登录成功"` | [`SocialAuthServiceGrantAndHookTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/SocialAuthServiceGrantAndHookTest.java)<br/>[`ExtAuthSocialLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthSocialLifecycleAndApiIntegrationTest.java) |
| 实名核验绑定后置钩子 | [`SocialBindPostAuthenticateHook`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/hook/SocialBindPostAuthenticateHook.java) | `AuthPostAuthenticateHook` (`order = 0`)<br/>`extras.socialBindTicket` | 仅在主授权（`password` / `sms` / `email` 等）凭据核验通过后触发；严禁与 `grantType = "social"` 链式套娃；原子消费票据并校验 `tenantId` 一致性，发生抢绑 `113006` / 同渠道重复 `113007` 时原子阻断登录 | [`SocialAuthServiceGrantAndHookTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/SocialAuthServiceGrantAndHookTest.java) |
| 登录前零密钥元数据 | [`ExtAuthSocialAuthAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/autoconfigure/ExtAuthSocialAuthAutoConfiguration.java) | `GET /admin/auth/login-config`<br/>`SolidExtensionDescriptor` (`id = "auth-social"`) | 仅当总开关 `enabled=true` 且至少启用 1 个渠道时注册；按 `sort ASC, providerKey ASC` 仅输出 `{ providerKey, providerType, displayName, icon, sort }`，零 `clientId`/`clientSecret` 泄露 | [`ExtAuthSocialAuthAutoConfigurationTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/autoconfigure/ExtAuthSocialAuthAutoConfigurationTest.java) |
| 单源配置桥接与校验 | [`SolidSocialAppConfigProvider`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/config/SolidSocialAppConfigProvider.java)<br/>[`SocialRedirectOriginValidator`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/support/SocialRedirectOriginValidator.java) | `ateng.solid.ext.auth-social.*`<br/>`CALLBACK_PATH = "/auth/social/callback"` | 桥接上层单源配置到底座 `SocialAppConfigProvider`（消除双份维护）；强校 `redirectUri` 协议、路径与 Origin 精确白名单（`113003`）及 `postLoginRedirect` 站内相对路径 | [`SocialAuthServiceGrantAndHookTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/SocialAuthServiceGrantAndHookTest.java) |
| 7 平台外部身份归一 | [`SocialIdentityNormalizer`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/support/SocialIdentityNormalizer.java) | `normalize(providerKey, providerType, socialUser)` | 统一收敛企微 `corpid`、OIDC `iss`、飞书 `tenant_key`、钉钉/GitHub/Gitee/微信开放平台不可变主标识，过滤头像非 `http/https` 协议 | [`SocialSevenProvidersMockWebServerTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/SocialSevenProvidersMockWebServerTest.java) |
| 双票据分布式存储 | [`RedisSocialTicketStore`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/store/RedisSocialTicketStore.java)<br/>[`InMemorySocialTicketStore`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/store/InMemorySocialTicketStore.java) | `solid:ext:auth-social:login-ticket:`<br/>`solid:ext:auth-social:bind-ticket:` | 延迟探测 `StringRedisTemplate`；Redis 态经 Lua `GET + DEL` 原子一次性消费且异常严格 Fail-Closed 抛 `113010`；非生产无 Redis 自动降级有界内存存储 | [`SocialTicketStoreTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/store/SocialTicketStoreTest.java) |
| 生产 Fail-Fast 守卫 | [`ExtAuthSocialProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/auth/social/auth/guard/ExtAuthSocialProdFailFastGuard.java) | `prod` / `production` / `prod-*` / `prod_*` | 生产激活扩展时启动期 6 项熔断：禁内存票据/state 存储、禁空或通配符 Origin 白名单、缺模板/凭据、禁 OIDC HTTP、禁 `ignore-check-state`、禁底座 `auto-issue`/`controller.enabled` | [`ExtAuthSocialProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/guard/ExtAuthSocialProdFailFastGuardTest.java) |
| 网关与安全协同 | `ateng-solid-cloud-gateway`<br/>[`SolidSecurityWebMvcConfigurer`](../ateng-solid-security/src/main/java/io/github/atengk/solid/security/SolidSecurityWebMvcConfigurer.java) | 网关 `solid-ext-auth-social`<br/>白名单 `/authorize` & `/callback` | 网关路由 `order = 0`（`/bindings/**` 由 `order = -10` 路由截流送 `cloud-system` 且不进匿名白名单），匿名 `/authorize` & `/callback` 注入 `SA-SAME-TOKEN` 抵 `cloud-auth` | [`CloudGatewayExtAuthSocialContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthSocialContractTest.java)<br/>[`CloudGatewayExtAuthSocialRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthSocialRouteIntegrationTest.java) |

---

## 1. 模块定位与依赖边界

- **严格零持久层（零数据库、零 Flyway、零菜单）**：
  - 查阅 [`pom.xml`](./pom.xml) 可知，本切片仅依赖 `ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-auth-social-api`、`ateng-boot-social`、`ateng-boot-web`、`ateng-boot-satoken` 与可选 `ateng-boot-redis`；
  - 严禁依赖 `ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-system`、`ateng-solid-ext-auth-social-storage` 实现类、JDBC、MyBatis-Plus 或 Flyway（由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则与 [`CloudAuthArchitectureGuardTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthArchitectureGuardTest.java) 保障）；
  - 同源装配单体启动宿主 `ateng-solid-bootstrap` 与微服务无库认证壳 `ateng-solid-cloud-auth`（由 `EXT:AUTH_SOCIAL_*` 围栏管理）。

---

## 2. 核心流转架构

```mermaid
flowchart TD
    A["1. 前端申请跳转<br/>POST /admin/ext/auth-social/authorize<br/>(mode=login/bind, redirectUri, tenantCode)"] --> B["校验 Origin 白名单 (113003)<br/>lock mode/ownerTenantId/tenantId -> StateContext"]
    B --> C["SocialAuthTemplate + B50 动态回调<br/>重定向至第三方 OAuth2 / OIDC 授权页"]
    C --> D["2. 前端回调页 /auth/social/callback<br/>POST /admin/ext/auth-social/callback"]
    D --> E{"授权取消 error ?"}
    E -->|"是"| CANCEL["消费 state -> CANCELLED"]
    E -->|"否"| F["exchangeUser 换码 / OIDC RS256 验签<br/>+ SocialIdentityNormalizer 归一"]
    F --> G{"mode 分流?"}
    G -->|"mode = bind"| H["核验同人归属 (113009)<br/>调 RemoteSocialBindingService.bind -> BOUND"]
    G -->|"mode = login"| I{"findByIdentity 已绑定?"}
    I -->|"是"| LOGIN_READY["签发 60s socialLoginTicket -> LOGIN_READY<br/>前端续调 POST /admin/auth/login (grantType=social)"]
    I -->|"否"| BIND_REQ["签发 600s socialBindTicket -> BIND_REQUIRED<br/>存 sessionStorage 回 /login 叠层实名绑定"]
```

---

## 3. 核心能力领域

### 3.1 七大平台外部身份归一矩阵（`SocialIdentityNormalizer`）

| 平台协议 (`providerType`) | `externalScope` 归一化来源 | `externalUserId` 归一化优先级 | 关键设计原因 |
| :--- | :--- | :--- | :--- |
| `WECOM`（企业微信） | 必填 `tenantScopeId`（企业 `corpid`） | `providerUserId`（企业内成员 `userid`） | `userid` 仅在企业微信租户内唯一 |
| `DINGTALK`（钉钉） | 固定空串 `""` | `providerUserId` ➔ `unionId` ➔ `openId` | 防止运维增补 `corpId` 导致 `tenantScopeId` 漂移引发历史用户断绑 |
| `FEISHU`（飞书） | 可选 `tenantScopeId`（否则 `""`） | `providerUserId` ➔ `unionId` ➔ `openId` | 兼容多企业租户与单应用标识 |
| `WECHAT_OPEN`（微信开放平台） | 固定空串 `""` | **`unionId` 优先** ➔ `providerUserId` ➔ `openId` | 支持开放平台跨应用稳定联合标识 |
| `GITHUB` / `GITEE` | 固定空串 `""` | `providerUserId`（平台不可变数字 ID） | 避免第三方用户名改名导致账号漂移 |
| `OIDC`（标准协议） | 必填 `tenantScopeId`（签发方 `iss`） | `providerUserId`（主体 `sub`） | 严格区分同集群不同 OIDC IdP 的 `sub` 命名空间 |

### 3.2 双模式回调与防并发抢绑安全闭环

1. **`mode = "login"` 与多租户定界**：
   - 未登录态在授权发起时解析可用目标租户并写入不可篡改 `StateContext`（`tenantId` + `tenantCode`）；
   - 回调命中已绑定记录时签发一次性 `socialLoginTicket`（默认 `60s`，允许 `15 ~ 300s`），由前端 `SocialCallbackView` 即刻续调 `POST /admin/auth/login`（`grantType = "social"`, `extras: { ticket }`）换取 `satoken-admin` 会话；
   - 未命中绑定记录时签发一次性 `socialBindTicket`（默认 `600s`，允许 `60 ~ 1800s`），前端仅写入内存/`sessionStorage` 并回跳 `/login` 激活锁定租户覆盖层，**绝不通过 URL Query 或 `localStorage` 暴露**。
2. **首登实名核验后置绑定（`SocialBindPostAuthenticateHook`）**：
   - 支持与 `password`、`sms`、`email` 等任意合法后台主授权策略组合完成身份核验后绑定；
   - **主凭据失败保护**：主授权策略抛错时后置钩子不会触发，`socialBindTicket` 保留完整供用户纠错重试；
   - **主凭据通过后原子消费**：进入钩子即调用 `consumeBindTicket` 原子 `GET + DEL` 销毁票据（禁止与 `grantType = "social"` 套娃，发生租户不匹配 `113005`、抢绑 `113006` 或同渠道重复 `113007` 均在同一认证链路阻断会话签发）；
   - 同步将 `ticket`、`socialBindTicket` 纳入 `ateng.boot.web.operate-log.default-exclude-params`，防止票据进入审计明文。
3. **`mode = "bind"` 个人中心归属锁定**：
   - 强制要求已登录态且锁定当前账号真实归属租户 `ownerTenantId`（免疫平台超管跨租户观察态切换头 `X-Tenant-Id`），回调时二次核对 `(ownerTenantId, userId)` 匹配授权发起人（不符抛 `113009`）。

### 3.3 分布式 Redis Fail-Closed 与生产 6 项熔断守卫

- **延迟探测防误降级**：`ExtAuthSocialAuthAutoConfiguration#socialTicketStore` 在 `@Bean` 期探测 `StringRedisTemplate` 激活 `RedisSocialTicketStore`（`GET + DEL` Lua 原子消费），遇 Redis `DataAccessException` 一律 Fail-Closed 抛 `113010 SOCIAL_STORE_UNAVAILABLE`，严禁回落内存；同时 `ExtAuthSocialService` 包装 `SocialStateStore` 与 `SocialAuthTemplate` 底层 Redis 数据访问异常同步收敛为 `113010`。
- **生产 6 项熔断（`ExtAuthSocialProdFailFastGuard`）**：激活 `prod*` 且 `enabled = true` 时强阻断：
  1. 缺失 `StringRedisTemplate` 或票据/state 存储退化为单机内存实现；
  2. `allowed-redirect-origins` 为空、含 `*` 通配符或非合法 `http(s)://host[:port]`；
  3. 缺失 `SocialAuthTemplate`（未开 `ateng.boot.social.enabled=true`）；
  4. 已启用渠道缺失 `provider` / `client-id` / `client-secret`、企微缺失 `wecom.agent-id`、OIDC 缺失 `issuer-uri` 且未配齐四静态端点；
  5. 全局或渠道开启 OIDC 明文 HTTP（`allow-insecure-http=true`）；
  6. 任一渠道开启 `ignore-check-state=true`，或底座开启 `ateng.boot.social.session.auto-issue=true` / `ateng.boot.social.controller.enabled=true`。

---

## 4. 双态协同与非功能边界

- **Cloud 无密钥边界**：网关静态配置及 Nacos 模板挂载独立路由 `solid-ext-auth-social`（`order = 0`，`/admin/ext/auth-social/**` ➔ `lb://ateng-solid-cloud-auth`），并将 `/admin/ext/auth-social/authorize` 与 `/admin/ext/auth-social/callback` 纳入 `exclude-paths` 放行；`/admin/ext/auth-social/bindings/**` 由更高优先级 `order = -10` 路由转发至 `cloud-system`；认证壳 `cloud-auth` 独占全部 OAuth2/OIDC 凭据。
- **通道防爆破隔离**：`SocialAuthGrantHandler` 以 `social:<providerKey>:<externalUserId>` 隔离防爆破锁键并审计脱敏失败主体 `social:<providerKey>:<maskedId>`，与账密 `username` / OTP `otp:...` 锁空间物理隔离；控制器入口同步受 `@RateLimiter(limitType = LimitType.IP, count = 60, time = 60)` 限流保护。

---

## 5. 配置字典与关联文档

### 5.1 完整配置字典（`ateng.solid.ext.auth-social.*`）

> 敏感凭据一律通过 `${SOLID_*}` 或 `YOUR_*` 占位符注入本地未追踪 `application-local.yml` / 生产环境变量。

| 配置键 | 默认值 / 占位示例 | 说明与约束边界 |
| :--- | :--- | :--- |
| `enabled` | `${SOLID_EXT_AUTH_SOCIAL_ENABLED:false}` | 扩展总开关（关闭态零 Bean、零描述符，所有端点返 `404`） |
| `allowed-redirect-origins` | `[]`（如 `https://admin.example.com`） | 允许动态 `redirectUri` 的精确 `scheme://host[:port]` Origin 白名单（禁 `*`） |
| `login-ticket-expire-seconds` | `60` | 直登一次性票据有效期（秒，启动强校 `15 ~ 300`） |
| `bind-ticket-expire-seconds` | `600` | 首登绑定一次性票据有效期（秒，启动强校 `60 ~ 1800`） |
| `in-memory-max-entries` | `10000` | 非生产无 Redis 降级单机缓存条目上限（`>= 1`） |
| `reject-snapshot-user` | `true` | 全局是否拒绝第三方快照虚拟账号（`113012`） |
| `providers.<key>.enabled` | `false` | 单渠道开关（`<key>` 须满足 `^[a-z0-9][a-z0-9_-]*$` 且 `<= 64` 位） |
| `providers.<key>.provider` | `OIDC` / `GITHUB` / `GITEE` / `WECOM` / `DINGTALK` / `FEISHU` / `WECHAT_OPEN` | 底层平台协议枚举类型 |
| `providers.<key>.display-name` | 如 `GitHub` / `企业微信` | 前端登录按钮与个人中心展示文案 |
| `providers.<key>.icon` / `sort` | 协议小写 / `100` | 展示图标标识与排序权重 |
| `providers.<key>.client-id` / `client-secret` | `${SOLID_SOCIAL_*_CLIENT_ID}` / `${SOLID_SOCIAL_*_CLIENT_SECRET}` | 应用凭据（零硬编码，绝不出站 `login-config`） |
| `providers.<key>.redirect-uri` / `scopes` / `pkce` | `""` / `[]` / `null` | 静态兜底回调（支持动态 B50 覆写）、可选 Scope 与 PKCE 开关 |
| `providers.<key>.{wecom,dingtalk,github,gitee,oidc,proxy}` | 复用底座强类型嵌套配置 | 支持企微 `agent-id`、OIDC `issuer-uri` / 静态四端点 / 非生产 `allow-insecure-http`、代理等 |
| 联动底座总开关 `ateng.boot.social.enabled` | `${SOLID_SOCIAL_ENABLED:false}` | 默认跟随关闭，启用社交扩展时须显式设为 `true`（`auto-issue` 与内置控制器须保持 `false`） |

### 5.2 测试清单与关联文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 跨切片契约：[`ateng-solid-ext-auth-social-api`](../ateng-solid-ext-auth-social-api/README.md) · 存储切片：[`ateng-solid-ext-auth-social-storage`](../ateng-solid-ext-auth-social-storage/README.md)
- 架构决策记录：[`ADR-0015`](../docs/adr/0015-ext-auth-social-three-slice-and-identity-architecture.md)
- 配置模板：[`bootstrap application-local.example.yml`](../ateng-solid-bootstrap/src/main/resources/application-local.example.yml) · [`cloud-auth application-local.example.yml`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/main/resources/application-local.example.yml) · [`cloud-auth Nacos 模板`](../deploy/nacos/ateng-solid-cloud-auth.yaml) · [`gateway Nacos 模板`](../deploy/nacos/ateng-solid-cloud-gateway.yaml) · [`gateway 动态路由`](../deploy/nacos/gateway-routes.json)
- 单元测试与集成验收套件：
  - [`ExtAuthSocialAuthAutoConfigurationTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/autoconfigure/ExtAuthSocialAuthAutoConfigurationTest.java)
  - [`ExtAuthSocialProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/guard/ExtAuthSocialProdFailFastGuardTest.java)
  - [`SocialTicketStoreTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/store/SocialTicketStoreTest.java)
  - [`SocialAuthServiceGrantAndHookTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/SocialAuthServiceGrantAndHookTest.java)
  - [`SocialSevenProvidersMockWebServerTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/auth/SocialSevenProvidersMockWebServerTest.java)
  - [`ExtAuthSocialLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthSocialLifecycleAndApiIntegrationTest.java)
  - [`CloudAuthExtAuthSocialIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtAuthSocialIntegrationTest.java)
  - [`CloudGatewayExtAuthSocialContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthSocialContractTest.java)
  - [`CloudGatewayExtAuthSocialRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthSocialRouteIntegrationTest.java)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
