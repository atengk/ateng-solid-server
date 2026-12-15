# ateng-solid-ext-sso-server-api 企业统一身份源跨切片纯契约模块

本模块是 `ext-sso-server`（OAuth 2.0 / OIDC 1.0 Core 企业统一身份源）在双态（单体 `bootstrap` 与分布式 `ateng-cloud`）共享业务内核下的**纯契约、配置属性、单开关联动与错误码接口模块**；模块绝对零 Web、零 ORM/Flyway、零 Redis 客户端与零私密钥字段传递，向认证协议切片（`ext-sso-server-auth`）与持库存储切片（`ext-sso-server-storage`）提供统一抽象契约。

---

## 0. 对外契约与能力全景速查矩阵

| 能力维度 | 核心类型 | 契约定位 / 键域 | 设计约束与安全红线 | 对应实现 / 测试锚点 |
| :--- | :--- | :--- | :--- | :--- |
| 跨切片零私钥运行时契约 | [`RemoteSsoServerRuntimeService`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/service/RemoteSsoServerRuntimeService.java) | 9 个 `Serializable` 远程方法 | 严格仅传输脱敏客户端元数据、授权宽限比对委托结果、JWK 公钥集与远程签名摘要；**严禁私密钥密文、客户端哈希与 PKCE 私钥跨进程出域** | [`RemoteSsoServerRuntimeDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteSsoServerRuntimeDubboFacade.java)<br/>[`ExtSsoServerApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/api/ExtSsoServerApiAndEnvTest.java) |
| 跨切片可序列化 DTO | [`SsoClientRuntimeDTO`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/dto/SsoClientRuntimeDTO.java)<br/>[`SsoConsentRuntimeDTO`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/dto/SsoConsentRuntimeDTO.java)<br/>[`SsoJwkPublicDTO`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/dto/SsoJwkPublicDTO.java) | 全员实现 `Serializable` | 全员标注安全 `serialVersionUID`，仅暴露标准运行时运行必需字段（公钥仅含 `kid`/`kty`/`use`/`alg`/`n`/`e` 与状态时间窗口），杜绝敏感凭据字段进入日志或跨服载荷 | [`ExtSsoServerApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/api/ExtSsoServerApiAndEnvTest.java) |
| 扩展统一配置属性 | [`SolidExtSsoServerProperties`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/properties/SolidExtSsoServerProperties.java) | `ateng.solid.ext.sso-server.*` | 定义总开关、`issuer`、`adminFrontendOrigin`（默认 `http://localhost:28000`）、非加密回跳豁免开关、密钥宽限期、运行时缓存 TTL 与 Redis 键名/通道常量 | [`ExtSsoServerApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/api/ExtSsoServerApiAndEnvTest.java) |
| 单开关联动与底座抑制桥接 | [`ExtSsoServerEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/env/ExtSsoServerEnvironmentPostProcessor.java) | `META-INF/spring.factories` | 停用态压制 `ateng.boot.oauth2.server.enabled=false`；启用态以 `addLast` 最低优先级兜底注入底座 TTL、PKCE `S256`、`revocation-scope=ALL_CLIENTS` 与 `logout-primary-session=false` | [`ExtSsoServerApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/api/ExtSsoServerApiAndEnvTest.java) |
| 集群异步热同步事件 | [`SsoRuntimeSyncEvent`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/event/SsoRuntimeSyncEvent.java) | 6 类 `Type` + Redis Pub/Sub 通道 | 覆蓋 `CLIENT_EVICT` / `CLIENT_REVOKE` / `JWK_EVICT` / `CORS_REFRESH` / `SUBJECT_REVOKE` / `CONSENT_REVOKE`，保障多节点运行时缓存与有效授权实时同步 | [`SsoRuntimeSyncSubscriber`](../ateng-solid-ext-sso-server-auth/src/main/java/io/github/atengk/solid/ext/sso/server/auth/listener/SsoRuntimeSyncSubscriber.java) |
| 专属业务错误码段 | [`ExtSsoServerResultCode`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/result/ExtSsoServerResultCode.java) | `122001 ~ 122020`（段 `122000~122999`） | 实现底座 `IResultCode`，统一覆盖客户端校验、密钥轮换、JWK 治理、授权请求/同意桥接、跨租户与生产基线熔断 | [`ExtSsoServerApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/api/ExtSsoServerApiAndEnvTest.java) |

---

## 1. 模块定位与依赖边界

- **极简纯契约约束**：
  - 查阅 [`pom.xml`](./pom.xml) 可知，本模块仅依赖共享原语模块 `ateng-solid-common` 与 Spring Boot（`@ConfigurationProperties` / `EnvironmentPostProcessor`），**严禁引入 Spring Web / MyBatis-Plus / JDBC / Redis / Dubbo 注解依赖**；
  - 本模块由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 与各 Cloud 壳守卫共同约束模块依赖方向，保证扩展被裁剪后共享内核零残留。

```mermaid
flowchart LR
    API["ateng-solid-ext-sso-server-api<br/>(纯契约 · 属性 · 事件 · 错误码 · 零私钥 DTO)"]
    AUTH["ateng-solid-ext-sso-server-auth<br/>(协议引擎 · 两阶段同意桥接 · 消费侧)"]
    STORAGE["ateng-solid-ext-sso-server-storage<br/>(持库治理 · JWK 托管 · 实现侧)"]
    CAUTH["ateng-solid-cloud-auth<br/>(ReferenceBean<RemoteSsoServerRuntimeService>)"]
    CSYS["ateng-solid-cloud-system<br/>(@DubboService RemoteSsoServerRuntimeDubboFacade)"]

    AUTH -->|"调用运行时契约 & 监听 SsoRuntimeSyncEvent"| API
    STORAGE -->|"实现 9 方法 & 发布 SsoRuntimeSyncEvent"| API
    CAUTH -.->|"Dubbo 3 Triple 远程代理"| API
    CSYS -.->|"Dubbo 门面委托存储实现"| API
```

---

## 2. 核心契约、配置属性与单开关联动详解

### 2.1 [`RemoteSsoServerRuntimeService`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/service/RemoteSsoServerRuntimeService.java) 跨切片九方法契约

1. `findClientRuntimeByClientId(String clientId)`：按逻辑 `clientId` 加载客户端脱敏运行时配置（含允许回调、CORS 源、Scope、TTL 等）。
2. `verifyClientSecret(String clientId, String rawSecret)`：在存储切片侧完成密码散列与主副双密钥宽限期校验（不把 `secretHash` 传出存储域）。
3. `findUserConsent(Long tenantId, Long userId, String clientId)` / `saveOrMergeUserConsent(Long tenantId, Long userId, String clientId, Set<String> scopes)` / `revokeUserConsent(Long tenantId, Long userId, String clientId)`：查询、幂等合并与撤销用户长期已授权应用同意记录。
4. `listPublicJwks()`：返回有效 `ACTIVE` 与宽限期 `RETIRED_VERIFY_ONLY` 公钥集合（严禁含私钥字段）。
5. `getActiveJwkKeyMeta()`：返回当前活跃主签名密钥元数据（仅公钥与 `kid`/`alg`/`status`）。
6. `signJwsPayload(String signingInputBase64Url, String requestedKid)`：在存储切片解密托管私钥并完成 `RS256` PKCS#1 v1.5 签名后返回 Base64URL 签名段，**JWK 私钥永远不离开存储切片 JVM 进程**。
7. `resolveSubjectClaims(Long tenantId, Long userId, Set<String> scopes)` / 科目状态核验委托：协同构建 OIDC UserInfo 与 `id_token` 声明（底层严格遵守方案 A，不回传角色权限列表、不虚标 `*_verified=true`）。

### 2.2 [`SolidExtSsoServerProperties`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/properties/SolidExtSsoServerProperties.java) 属性矩阵（前缀 `ateng.solid.ext.sso-server`）

| 属性名 | 类型 | 默认值 / 常量 | 职责说明 |
| :--- | :--- | :--- | :--- |
| `enabled` | `boolean` | `false` | 统一身份源功能总开关（未显式开启时自动压制底座协议引擎挂载） |
| `issuer` | `String` | — | OIDC 权威发行方基地址（自动裁剪尾部 `/`） |
| `adminFrontendOrigin` | `String` | `http://localhost:28000` | SPA 授权确认页承载前端原点（自动裁剪尾部 `/`） |
| `allowInsecureHttpRedirect` | `boolean` | `false` | 非加密 `http://` 回调/原点豁免开关（`prod` 下 Fail-Fast 严禁开启） |
| `jwkRetireGraceDuration` | `Duration` | `7d` | JWK 密钥轮换后旧公钥留在 JWKS 供旧 `id_token` 验签的宽限保留时长 |
| `defaultSecretGraceHours` | `int` | `24` | 机密客户端密钥轮换默认宽限小时数 |
| `runtimeCacheTtl` | `Duration` | `30s` | 协议引擎本地客户端与公钥集运行时缓存过期时长 |
| `corsOriginsRedisKey` | `String` | `solid:ext:sso-server:cors:origins` | 动态 CORS 白名单投影 Redis Set 键名 |
| `runtimeSyncChannel` | `String` | `solid:ext:sso-server:runtime-sync` | 集群节点运行时事件同步 Redis Pub/Sub 通道名 |
| `jwkInitLockKey` | `String` | `solid:ext:sso-server:jwk:init-lock` | 平台 JWK 首启懒初始化分布式互斥锁键名 |

### 2.3 [`ExtSsoServerEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/env/ExtSsoServerEnvironmentPostProcessor.java) 单开关联动规则

- 停用态（`ateng.solid.ext.sso-server.enabled != true`）：注入最高优先压制项 `ateng.boot.oauth2.server.enabled=false`，确保关闭态纯内核零协议端点与零定时任务副作用；
- 启用态（`ateng.solid.ext.sso-server.enabled == true`）：以 `addLast` 最低优先级向 `atengSolidExtSsoServerDefaults` 属性源注入校准后的底座默认参数（授权码 TTL `5m` / 访问令牌 `1h` / ID Token `1h` / 刷新令牌 `7d` / 同意记录 `30d` / 授权请求 `600s`、`revocation-scope=ALL_CLIENTS`、`logout-primary-session=false`、`satoken.login-type=admin`、`jwk.auto-generate-dev-key=false`、`store.redis-key-prefix=solid:ext:sso-server:` 及 `custom-scope-claims.openid=[tenant_id, tenant_code]`）。

---

## 3. 专属业务错误码（[`ExtSsoServerResultCode`](./src/main/java/io/github/atengk/solid/ext/sso/server/api/result/ExtSsoServerResultCode.java)，`122001 ~ 122020`）

| 枚举名 | 错误码 | 说明 |
| :--- | :--- | :--- |
| `CLIENT_NOT_FOUND` | `122001` | 客户端应用不存在或已归档 |
| `CLIENT_ID_DUPLICATE` | `122002` | 客户端标识（`clientId`）已存在 |
| `CLIENT_CONFIG_INVALID` | `122003` | 客户端类型、认证方式或授权类型配置不合法 |
| `CLIENT_REDIRECT_URI_INVALID` | `122004` | 回调地址（`redirectUri` / `postLogoutRedirectUri`）格式非法或含违禁协议/通配符/片段 |
| `CLIENT_ORIGIN_INVALID` | `122005` | 跨域来源白名单（`allowedOrigins`）格式非法 |
| `CLIENT_CROSS_TENANT_FORBIDDEN` | `122006` | 非平台侧配置跨租户允许开关或越权操作他租户客户端被拒 |
| `CLIENT_DISABLED` | `122007` | 目标客户端已被停用 |
| `SECRET_ROTATE_NOT_SUPPORTED` | `122008` | 公共客户端（`PUBLIC`）不支持轮换或吊销密钥 |
| `SECRET_GRACE_HOURS_INVALID` | `122009` | 密钥轮换宽限小时数不在允许挡位内 |
| `JWK_KEY_NOT_FOUND` | `122010` | 目标 JWK 密钥记录不存在 |
| `JWK_KEY_PLATFORM_ONLY` | `122011` | 非平台（`tenantId != 0`）尝试执行签名密钥治理操作 |
| `JWK_KEY_STATE_INVALID` | `122012` | 活跃主密钥或唯一可用密钥禁止提前退役或状态流转冲突 |
| `JWK_SIGN_FAILED` | `122013` | JWK 密钥托管签名或公钥推导失败 |
| `CONSENT_NOT_FOUND` | `122014` | 对应授权同意记录不存在 |
| `AUTH_REQUEST_INVALID` | `122015` | 授权请求不存在、已过期或已单次消费失效 |
| `AUTH_CLIENT_TENANT_DENIED` | `122016` | 用户所属租户与客户端租户归属不匹配且未开启跨租户允许 |
| `AUTH_SUBJECT_MISMATCH` | `122017` | 授权确认提交主体与原始发起主体或强制重认证状态不匹配 |
| `AUTH_SCOPE_INVALID` | `122018` | 请求或批准的 Scope 超出客户端白名单或缺失必需 `openid` |
| `AUTH_REAUTH_REQUIRED` | `122019` | `prompt=login` 要求重新执行主登录认证 |
| `PROD_SECURITY_CONFIG_INVALID` | `122020` | 生产环境统一身份源关键安全配置校验失败（Fail-Fast 阻断启动） |

---

## 4. 关键防御与已知边界

- **配置篡改防线**：当 `enabled=false` 时强制覆盖并抑制 `ateng.boot.oauth2.server.enabled=false`；开启时仅以最低优先级 `addLast` 补全默认值，不抢占显式外部配置。
- **跨切片零密钥传播防线**：所有 DTO 仅传公钥、掩码提示与状态标志；签名操作始终通过 `RemoteSsoServerRuntimeService#signJwsPayload` 委托至存储切片完成。
- **边界声明**：本模块不包含任何数据库方言依赖或 HTTP Filter，实际协议端点挂载与数据落库分别由 [`ateng-solid-ext-sso-server-auth`](../ateng-solid-ext-sso-server-auth/README.md) 与 [`ateng-solid-ext-sso-server-storage`](../ateng-solid-ext-sso-server-storage/README.md) 承载。

---

## 5. 自测验证与关联索引

### 5.1 已验证自动化测试矩阵

| 测试类 | 用例 | 验证职责 |
| :--- | :--- | :--- |
| [`ExtSsoServerApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/api/ExtSsoServerApiAndEnvTest.java) | `shouldDisableFoundationWhenExtDisabled`<br/>`shouldInjectCalibratedDefaultsWhenEnabledWithAddLastPrecedence`<br/>`shouldDeclareResultCodeRange`<br/>`shouldKeepAllDtosSerializableAndZeroSecret`<br/>`shouldTrimOriginAndIssuerSlashes` | 验证 `enabled=false` 底座压制、`enabled=true` `addLast` 优先级校准、`122001~122020` 号段完整唯一、全部跨进程 DTO 可序列化与零密钥泄露、`issuer` / `adminFrontendOrigin` 尾斜杠规整 |

```bash
# 仅运行本纯契约模块离线单测（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-sso-server-api test -Dtest=ExtSsoServerApiAndEnvTest -B -nsu
```

### 5.2 关联模块与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 协议引擎切片：[`ateng-solid-ext-sso-server-auth`](../ateng-solid-ext-sso-server-auth/README.md)
- 持库治理切片：[`ateng-solid-ext-sso-server-storage`](../ateng-solid-ext-sso-server-storage/README.md)
- 架构决策记录：[`ADR-0022`](../docs/adr/0022-ext-sso-server-three-slice-and-oidc-idp-architecture.md)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
