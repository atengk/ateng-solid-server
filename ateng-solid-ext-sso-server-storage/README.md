# ateng-solid-ext-sso-server-storage 企业统一身份源持久化与治理切片

本模块是 `ext-sso-server`（OAuth 2.0 / OIDC 1.0 Core 企业统一身份源）的**持库持久化、RSA-2048 JWK 密钥托管及管理台/个人中心治理切片**；管理 `ext_sso_client`、`ext_sso_jwk_key`、`ext_sso_user_consent` 三张扩展表与 `61000 ~ 61007` 菜单权限种子，托管私钥静态 AES-256 加密落地与主副双密钥宽限期轮换，并向协议引擎提供 [`RemoteSsoServerRuntimeServiceImpl`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/service/RemoteSsoServerRuntimeServiceImpl.java) 实现。

---

## 0. 对外契约与能力全景速查矩阵

| 能力维度 | 核心组件 | 端点 / 实体 / 权限定位 | 核心机制与防泄漏约束 | 对应测试锚点 |
| :--- | :--- | :--- | :--- | :--- |
| 客户端全生命周期接口 | [`SsoClientController`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/controller/SsoClientController.java)<br/>[`SsoClientService`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/service/SsoClientService.java) | `/admin/ext/sso-server/clients/{page,{id},{id}/status,{id}/rotate-secret,{id}/revoke-secondary-secret}` | 覆盖 `ext:sso-server:{list,create,update,delete,rotate-secret}`；创建/轮换**仅返回一次 `plainSecret`**，DB 保存密码散列与掩码，支持 `0/1/6/24/72h` 宽限期双活与立即作废次密钥 | [`SsoServerControllersMockMvcTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerControllersMockMvcTest.java)<br/>[`SsoServerStorageH2AndServiceTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerStorageH2AndServiceTest.java) |
| 授权同意台账与强撤接口 | [`SsoGrantController`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/controller/SsoGrantController.java)<br/>[`SsoGrantService`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/service/SsoGrantService.java) | `GET /admin/ext/sso-server/grants/page`<br/>`DELETE /admin/ext/sso-server/grants/{id}` | 按 `ext:sso-server:{list,revoke-grant}` 守卫；管理员强撤授权同步触发 `SsoRuntimeSyncEvent` 即时注销下游令牌与会话 | [`SsoServerControllersMockMvcTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerControllersMockMvcTest.java) |
| 个人中心「已授权应用」自助撤权 | [`SsoPersonalGrantController`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/controller/SsoPersonalGrantController.java) | `GET /admin/ext/sso-server/personal/grants`<br/>`DELETE /admin/ext/sso-server/personal/grants/{id}` | **无需后台 RBAC 菜单权限（零菜单员工可直达）**；严格按 `tenantId + userId` 锁定归属防 IDOR，撤权仅销毁该应用 OAuth2 凭证而不登出主后台会话 | [`SsoServerControllersMockMvcTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerControllersMockMvcTest.java)<br/>[`SsoServerStorageH2AndServiceTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerStorageH2AndServiceTest.java) |
| 平台级 JWK 签名密钥治理 | [`SsoJwkKeyController`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/controller/SsoJwkKeyController.java)<br/>[`SsoJwkKeyService`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/service/SsoJwkKeyService.java) | `GET /admin/ext/sso-server/keys/overview` (`list`)<br/>`POST /admin/ext/sso-server/keys/rotate` (`rotate-key`)<br/>`POST /admin/ext/sso-server/keys/{id}/expire` (`rotate-key`) | **强平台隔离（`tenantId = 0` + `platform_only = 1` 种子 `61007`）**；AES-256 `StrictEncrypt` 密文落库，懒初始化分布式互斥锁防止并发首签产生多把活跃主密钥；禁止提前退役 `ACTIVE` 或唯一密钥（`122012`） | [`SsoServerStorageH2AndServiceTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerStorageH2AndServiceTest.java)<br/>[`SsoServerControllersMockMvcTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerControllersMockMvcTest.java) |
| 跨模块实时联动与投影 | [`SsoCorsOriginsProjector`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/service/SsoCorsOriginsProjector.java)<br/>[`SsoUserDeletedListener`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/listener/SsoUserDeletedListener.java)<br/>[`SsoStoragePostLogoutHook`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/listener/SsoStoragePostLogoutHook.java) | Redis `solid:ext:sso-server:cors:origins` Set 投影 + `UserDeletedEvent` & 主注销钩子 | 客户端新增/修改/启停/删除后同步全量活跃客户端合法源投影至 Redis；用户删除或主动/强退登出同步广播清空其历史 OAuth2 同意与令牌 | [`SsoServerStorageH2AndServiceTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerStorageH2AndServiceTest.java) |

---

## 1. 模块定位与双态宿主边界

- **严格分层持久化边界**：查阅 [`pom.xml`](./pom.xml) 可知，本模块依赖 `ateng-solid-ext-sso-server-api`、`ateng-solid-system-api` 及持久化组件，由 [`ExtSsoServerStorageAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/autoconfigure/ExtSsoServerStorageAutoConfiguration.java) 装配（`SSO_SERVER_FLYWAY_ORDER = DEFAULT_MODULE_ORDER + 110` 即 **`210`**）；
- **双宿主同源部署**：
  - 单体部署挂入 `ateng-solid-bootstrap`，与协议切片同 JVM 运行，经由 `ApplicationEventPublisher` 与同源方法调用协作；
  - Cloud 微服务模式挂入 `ateng-solid-cloud-system`，通过 [`RemoteSsoServerRuntimeDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteSsoServerRuntimeDubboFacade.java) 暴露 `@DubboService`，并由 Redis Pub/Sub（[`RedisSsoRuntimeSyncPublisher`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/support/RedisSsoRuntimeSyncPublisher.java)）跨越网关/系统服务节点广播缓存失效。

---

## 2. 数据库模型、Flyway 顺位与安全存储设计

### 2.1 双库 Flyway 脚本与独占三表拓扑

| 数据对象 | 双库脚本位置 | 多租户属性 (`TenantIgnore`) | 核心职责与敏感字段防泄密约束 |
| :--- | :--- | :--- | :--- |
| `ext_sso_client` | MySQL [`V1.0.0__ext_sso_server_init.sql`](./src/main/resources/db/migration/ext_sso_server/mysql/V1.0.0__ext_sso_server_init.sql)<br/>PG [`V1.0.0__ext_sso_server_init.sql`](./src/main/resources/db/migration/ext_sso_server/postgresql/V1.0.0__ext_sso_server_init.sql) | `tenant_id` 逻辑隔离（含 `allow_cross_tenant` 跨租户允许标志，仅平台视角 `0` 可开启） | 主副双密钥仅落密文哈希及脱敏掩码 (`secret_mask` / `secondary_secret_mask`)、支持 `secondary_secret_expire_time` 宽限计时与乐观锁 `version` |
| `ext_sso_jwk_key` | 同上 Flyway 顺位 `210`（`flyway_schema_history_ext_sso_server`） | **加入全局租户忽略白名单**（`TENANT_IGNORE_TABLES = Set.of("ext_sso_jwk_key")`） | 平台独占全局签名公钥/加密私钥（`private_key_pkcs8` 列启用 `StrictEncrypt` 密文落库），支持 `ACTIVE` -> `RETIRED_VERIFY_ONLY` -> `EXPIRED` 状态机 |
| `ext_sso_user_consent` | 同上 | `tenant_id + user_id + client_id` 唯一约束 | 记录用户已批准应用及最近授予 Scope 集合，支持单条个人自助撤权与管理员强制撤销 |
| 菜单权限种子 `61000 ~ 61007` | 同上脚本尾端幂等写入 `sys_menu` | `61000 ~ 61006` 对租户开放（`platform_only = 0`）；`61007`（`ext:sso-server:rotate-key`）**锁定 `platform_only = 1`** | 挂于 `1000` 系统管理目录；确保租户套餐仅能下发应用与授权治理权限，物理屏蔽密钥轮换权限 |

### 2.2 校验护栏与自适应分布式组件

- [`SsoClientValidationSupport`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/support/SsoClientValidationSupport.java)：校验客户端命名空间、`clientType` (`CONFIDENTIAL`/`PUBLIC`) 认证方式匹配、`redirectUris`/`postLogoutRedirectUris` 禁通配符/片段/`javascript:` 及非 `prod` HTTP 白名单策略、`allowedOrigins` 严禁带 path/query、`PUBLIC` 强开 `requirePkce=true` 及平台限定 `allowCrossTenant` 越权阻断（`122003 ~ 122006`）。
- 基础设施弹性切换：[`SsoJwkInitLock`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/support/SsoJwkInitLock.java) 与 [`SsoRuntimeSyncPublisher`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/support/SsoRuntimeSyncPublisher.java) 均按环境自适应注入（集群有 Redis/Redisson 时装配 `RedissonSsoJwkInitLock` 与 `RedisSsoRuntimeSyncPublisher`；无中间件单测/退化态回落为 `LocalSsoJwkInitLock` 与 `NoopSsoRuntimeSyncPublisher`）。

---

## 3. 生产启动 Fail-Fast 守卫（[`ExtSsoStorageProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/sso/server/storage/guard/ExtSsoStorageProdFailFastGuard.java)）

在 `prod` Profile 下启用扩展后，启动即验证 6 项生产强基线（违规即抛出 `122020` 阻断启动）：
- `ateng.boot.crypto.encryptor.aes.key` 与安全加密键未留空或默认弱口令；
- 生产环境启用分布式锁（禁止单机锁降级并发初始化 JWK 密钥）；
- CORS 与同步通道配置有效，避免节点间吊销通知静默丢失。

---

## 4. 自测验证与关联索引

### 4.1 已验证自动化测试矩阵

| 测试类 | 用例 / 方法 | 验证职责 |
| :--- | :--- | :--- |
| [`SsoServerStorageH2AndServiceTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerStorageH2AndServiceTest.java) | `shouldRegisterAutoConfigurationAndMigrateBothDialectsIdempotently`<br/>`shouldCreateConfidentialClientAndEnforceValidationRules`<br/>`shouldVerifyPrimaryAndUnexpiredSecondarySecret`<br/>`shouldAutoInitJwkSignVerifyRotateAndGuardPlatformOnly`<br/>`shouldMergeConsentsAndBroadcastOnDeleteOrLogout`<br/>`shouldFailFastOnAllSixProductionSecurityGuards` | 覆盖 MySQL + PostgreSQL 双 H2 Flyway 幂等迁移、客户端全规则拦截、主副双密钥宽限期核验与立即作废、JWK 惰性初始化/签名验签/轮换及平台越权阻断、`UserDeletedEvent`/登出联动同步及全部 6 项 `prod` Fail-Fast 守卫 |
| [`SsoServerControllersMockMvcTest`](./src/test/java/io/github/atengk/solid/ext/sso/server/storage/SsoServerControllersMockMvcTest.java) | `shouldRouteAllFourControllersCorrectly`<br/>`shouldCarrySecurityAndAuditAnnotationsWithoutSecretFields` | 验证 4 大控制器全路由分发与出参零明文密钥泄露，检查 `@SaCheckPermission`、`@OperateLog` 审计注解完整挂载 |
| [`RemoteSsoServerRuntimeDubboFacadeTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/RemoteSsoServerRuntimeDubboFacadeTest.java) | Cloud 系统壳 Dubbo 门面单测 | 验证扩展启用/停用双态下 `@DubboService` 委托与停用态受控拦截 |

```bash
# 运行本持库与控制器模块离线单测（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-sso-server-storage test -Dtest=SsoServerStorageH2AndServiceTest,SsoServerControllersMockMvcTest -B -nsu
```

### 4.2 关联模块与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 纯契约切片：[`ateng-solid-ext-sso-server-api`](../ateng-solid-ext-sso-server-api/README.md)
- 协议引擎切片：[`ateng-solid-ext-sso-server-auth`](../ateng-solid-ext-sso-server-auth/README.md)
- 架构决策记录：[`ADR-0022`](../docs/adr/0022-ext-sso-server-three-slice-and-oidc-idp-architecture.md)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
