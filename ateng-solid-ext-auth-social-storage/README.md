# ateng-solid-ext-auth-social-storage 社交账号绑定持久层与管理切片

> 一句话定位：Wave 2 第三方社交账号绑定持久层与个人自助管理切片，独占 `ext_user_social` 最小化 19 列模型表与独立 MySQL/PostgreSQL 双库 Flyway 模块（`ext_auth_social`，顺位 `130`），提供锁定本人真实归属租户 `ownerTenantId` 的 `/admin/ext/auth-social/bindings/**` 自助管理接口、零冗余 SQL 冲突翻译与同事务 `UserDeletedEvent` 自动解绑清理，同源装配单体 `bootstrap` 与系统数据壳 `cloud-system`。

---

## 0. 对外契约、SPI 与能力全景速查矩阵

| 能力域 | 产物 / 入口 | 核心端点 / SPI / 数据库对象 | 核心输入 / 输出与边界约定 | 锚定验证测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 个人绑定管理端 | [`SocialBindingController`](./src/main/java/io/github/atengk/solid/ext/auth/social/storage/controller/SocialBindingController.java) | `GET /admin/ext/auth-social/bindings`<br/>`DELETE /admin/ext/auth-social/bindings/{providerKey}`<br/>`@SaCheckLogin` | 强制登录态且始终按 `ownerTenantId` + 当前 `userId` 操作；无绑定返回空列表 `[]`；解绑挂 `@OperateLog(module = "社交账号绑定", type = DELETE)` 且支持已停用历史渠道自解绑 | [`ExtAuthSocialLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthSocialLifecycleAndApiIntegrationTest.java)<br/>[`CloudSystemExtAuthSocialEnabledIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtAuthSocialEnabledIntegrationTest.java) |
| 归属租户锁定支撑 | [`SocialBindingPersonalAccessSupport`](./src/main/java/io/github/atengk/solid/ext/auth/social/storage/support/SocialBindingPersonalAccessSupport.java) | `requireAuthenticatedOwner()` | 严格读取登录主体真实归属租户 `ownerTenantId` 与 `userId`，彻底免疫平台超级管理员 `X-Tenant-Id` 跨租户观察态切换头污染 | [`SocialBindingStorageAndMigrationTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/storage/SocialBindingStorageAndMigrationTest.java)<br/>[`ExtAuthSocialLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthSocialLifecycleAndApiIntegrationTest.java) |
| 持久层核心服务 | [`SocialBindingStorageService`](./src/main/java/io/github/atengk/solid/ext/auth/social/storage/service/SocialBindingStorageService.java) | 实现 `RemoteSocialBindingService`<br/>`listMyBindings` / `unbindMyBinding` / `deleteBindingsForDeletedUsers` | 同租户双唯一校验（抢绑 `113006` / 同渠道冲突 `113007`）；同人同身份幂等刷新展示快照并保持 `boundTime`；按索引名直译并发 `DuplicateKeyException` | [`SocialBindingStorageAndMigrationTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/storage/SocialBindingStorageAndMigrationTest.java) |
| 同库用户删联动清理 | [`SocialBindingUserDeletedListener`](./src/main/java/io/github/atengk/solid/ext/auth/social/storage/listener/SocialBindingUserDeletedListener.java) | `@EventListener`<br/>`UserDeletedEvent` | 响应 `system` 领域事件在同一物理事务内原子逻辑软删（`deleted = id`）已删用户的绑定记录，释放外部身份三元组供重新绑定 | [`SocialBindingStorageAndMigrationTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/storage/SocialBindingStorageAndMigrationTest.java)<br/>[`ExtAuthSocialLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthSocialLifecycleAndApiIntegrationTest.java) |
| 双库独立 Flyway 模型 | [`ExtUserSocial`](./src/main/java/io/github/atengk/solid/ext/auth/social/storage/entity/ExtUserSocial.java)<br/>[`ExtAuthSocialStorageAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/auth/social/storage/autoconfigure/ExtAuthSocialStorageAutoConfiguration.java) | 表 `ext_user_social`（19 列）<br/>历史表 `flyway_schema_history_ext_auth_social` | 双联合唯一索引防跨人/同渠道冲突；严格零 `access_token` / `refresh_token` / `id_token` / `raw_attributes` / 手机邮箱列；零 `sys_menu` 种子 | [`SocialBindingStorageAndMigrationTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/storage/SocialBindingStorageAndMigrationTest.java)<br/>[`CloudSystemExtAuthSocialAssemblyIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtAuthSocialAssemblyIntegrationTest.java) |
| Cloud 数据壳与网关路线 | [`RemoteSocialBindingDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteSocialBindingDubboFacade.java)<br/>`ateng-solid-cloud-gateway` | `@DubboService(interfaceClass = RemoteSocialBindingService.class)`<br/>网关 `solid-ext-auth-social-bindings` (`order = -10`) | 网关高优先级截流 `/admin/ext/auth-social/bindings/**` 送 `cloud-system` 并保持匿名拦截 `401`；`cloud-system` 零 `ateng-boot-social` 与零 OAuth 密钥依赖 | [`CloudSystemExtAuthSocialAssemblyIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtAuthSocialAssemblyIntegrationTest.java)<br/>[`CloudGatewayExtAuthSocialRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthSocialRouteIntegrationTest.java) |

---

## 1. 模块定位与依赖边界

- **严禁 OAuth2 依赖与密钥混入系统壳**：
  - 查阅 [`pom.xml`](./pom.xml) 可知，本切片仅依赖 `ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-auth-social-api`、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-satoken` 与可选 `ateng-boot-flyway`；
  - 严禁依赖 `ateng-boot-social`、`ateng-solid-ext-auth-social-auth` 或直接引入 `ateng-solid-system` / `ateng-solid-auth`（由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 与 [`CloudSystemArchitectureGuardTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemArchitectureGuardTest.java) 双重守卫）；
  - 微服务模式下随系统壳 [`ateng-solid-cloud-system`](../ateng-solid-cloud/ateng-solid-cloud-system/pom.xml) 部署，使系统数据库保持纯净，完全不持有任何 OAuth `clientSecret` 或回调配置清单。

---

## 2. 核心流转与存储架构

```mermaid
flowchart TB
    GW["cloud-gateway (:28100)<br/>route order=-10: /admin/ext/auth-social/bindings/**<br/>(未进匿名白名单 -> 匿名 401)"] -->|SA-SAME-TOKEN| CTRL["SocialBindingController<br/>GET / & DELETE /{providerKey}"]
    CAUTH["cloud-auth / auth 协议切片"] -->|"单体直调 或 Dubbo Triple"| FACADE["RemoteSocialBindingDubboFacade<br/>@DubboService (仅 Cloud 启用时装配)"]
    CTRL -->|"ownerTenantId 锁定"| SVC["SocialBindingStorageService"]
    FACADE --> SVC
    SYS["system 用户删除事务"] -->|"发布 UserDeletedEvent"| LISTENER["SocialBindingUserDeletedListener"]
    LISTENER -->|"同物理事务原子软删"| SVC
    SVC --> DB[("ext_user_social (19列)<br/>双联合唯一索引 · deleted 回填主键")]
```

---

## 3. 核心能力领域

### 3.1 `ext_user_social` 最小化建模与 MySQL / PostgreSQL 双库迁移

1. **Flyway 双模块隔离注册**：[`ExtAuthSocialStorageAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/auth/social/storage/autoconfigure/ExtAuthSocialStorageAutoConfiguration.java) 在 `ateng.solid.ext.auth-social.enabled=true` 时注册独立 `FlywayModuleRegistration`：
   - 模块名：`ext_auth_social`（对应历史表 `flyway_schema_history_ext_auth_social`，由公共约定自动纳入多租户豁免清单；执行顺位 `AUTH_SOCIAL_FLYWAY_ORDER = 130`）；
   - 脚本路径：`db/migration/ext_auth_social/{vendor}/`，双一等公民脚本各自完整自洽：
     - MySQL：[`mysql/V1.0.0__ext_auth_social_init.sql`](./src/main/resources/db/migration/ext_auth_social/mysql/V1.0.0__ext_auth_social_init.sql)
     - PostgreSQL：[`postgresql/V1.0.0__ext_auth_social_init.sql`](./src/main/resources/db/migration/ext_auth_social/postgresql/V1.0.0__ext_auth_social_init.sql)
2. **严格 19 列最小化表结构与双唯一索引**：
   - 列清单：`id`、`tenant_id`、`user_id`、`provider_key`、`provider_type`、`external_scope`、`external_user_id`、`external_union_id`、`external_open_id`、`external_username`、`external_nickname`、`external_avatar`、`bound_time`、`last_login_time`、`create_by`、`create_time`、`update_by`、`update_time`、`deleted`；
   - 双联合唯一索引：
     - `uk_ext_user_social_identity_deleted (tenant_id, provider_key, external_scope, external_user_id, deleted)`：确保同一租户下相同外部身份同一时刻仅归属一个本地用户；
     - `uk_ext_user_social_user_provider_deleted (tenant_id, user_id, provider_key, deleted)`：确保同一用户在同渠道配置实例下至多绑定一个活跃外部身份；
   - **逻辑删除防重建碰撞**：继承逻辑删除语义（未删除 `deleted = 0`，解绑或用户删除后由 `@TableLogic(value = "0", delval = "id")` 回填主键 ID），释放唯一索引槽位以支持解绑或用户删除后的自由重绑；
   - **零隐私/零令牌存储**：数据库列物理不包含任何 OAuth `access_token`、`refresh_token`、`id_token`、`raw_attributes` 或第三方邮箱/手机号，外部头像在入库前经 `sanitizeAvatarUrl` 强制过滤为 `http(s)://`（超长截断 `512` 字符）。

### 3.2 个人中心归属锁定、历史渠道自解绑与并发冲突直译

1. **归属租户强制锁定（`ownerTenantId`）**：
   - `SocialBindingController` 所有接口经 `SocialBindingPersonalAccessSupport#requireAuthenticatedOwner()` 读取登录主体真实归属租户 `ownerTenantId` 与 `userId`，并在服务内层显式包裹 `TenantContextHolder.runWithTenant(ownerTenantId, ...)` 执行；
   - 平台超级管理员即使顶栏已切换至任意子租户处于“跨租户观察态”，打开个人中心仍仅查看并管理本人归属平台租户 `0` 的社交绑定，绝不误查或误解绑子租户账号绑定。
2. **停用渠道自解绑兼容性**：
   - `SocialBindingStorageService#unbindMyBinding` 不强校验 `providerKey` 当前是否在协议层配置中启用，确保运维停用某旧渠道后，个人中心仍可将历史绑定列归类为“渠道已停用 · 仅支持解绑”并正常完成 `DELETE` 清理（未命中活跃记录返 `113008`）。
3. **并发唯一冲突无额外 SQL 翻译**：
   - 高并发抢绑或并发重复绑定触发 `DuplicateKeyException` 时，PostgreSQL 与某些事务管理器已将当前事务标记为 rollback-only，严禁再发查询 SQL；`translateDuplicateBindingException` 直接检索异常链中的唯一索引名（`uk_ext_user_social_user_provider_deleted` ➔ `113007`，`uk_ext_user_social_identity_deleted` ➔ `113006`）精准翻译抛出。

### 3.3 同库同事务 `UserDeletedEvent` 自动清理

- 单体 `bootstrap` 与微服务 `cloud-system` 中，`sys_user` 与 `ext_user_social` 均同属一个进程、一个数据源与同一物理事务边界；
- 当管理员软删用户时，`system` 发布 `UserDeletedEvent(tenantId, userIds)`，[`SocialBindingUserDeletedListener`](./src/main/java/io/github/atengk/solid/ext/auth/social/storage/listener/SocialBindingUserDeletedListener.java) 在同一本地事务内原子软删关联绑定记录；用户删除回滚时绑定删除一并回滚，且删除后原外部身份可立刻被其他本地账号绑定。

---

## 4. 非功能与双态装配边界

- **关闭态零污染**：仅当 `ateng.solid.ext.auth-social.enabled=true` 时注册自动配置、`@MapperScan`、`SocialBindingController` 与 `extAuthSocialFlywayRegistration`；关闭态不执行建表、不暴露 `/admin/ext/auth-social/bindings/**`（返回 `404`）、Cloud 网关与 `cloud-system` 零 `RemoteSocialBindingDubboFacade` 装配（即使携带合法超管令牌亦不受理）。
- **字段防注入与截断**：所有写入字段均经过长度裁剪（`external_scope <= 255`，外部 ID 类 `<= 191`，展示昵称/登录名 `<= 128`，安全头像 `<= 512`）及空白控制字符过滤。

---

## 5. 测试清单与关联文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 跨切片契约：[`ateng-solid-ext-auth-social-api`](../ateng-solid-ext-auth-social-api/README.md) · 协议切片文档：[`ateng-solid-ext-auth-social-auth`](../ateng-solid-ext-auth-social-auth/README.md)
- 架构决策记录：[`ADR-0015`](../docs/adr/0015-ext-auth-social-three-slice-and-identity-architecture.md)
- 测试与双态装配验证矩阵：
  - [`SocialBindingStorageAndMigrationTest`](./src/test/java/io/github/atengk/solid/ext/auth/social/storage/SocialBindingStorageAndMigrationTest.java)（MySQL/PostgreSQL 双模建表、双唯一约束、幂等刷新、`ownerTenantId` 隔离、`UserDeletedEvent` 级联软删及删后重绑）
  - [`ExtAuthSocialLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthSocialLifecycleAndApiIntegrationTest.java)（单体关闭态 `404` 与全生命周期集成测试）
  - [`CloudSystemExtAuthSocialAssemblyIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtAuthSocialAssemblyIntegrationTest.java)（系统壳关闭态零组件/零门面与无 `ateng-boot-social` 守卫）
  - [`CloudSystemExtAuthSocialEnabledIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtAuthSocialEnabledIntegrationTest.java)（系统壳开启态 Dubbo 门面、Flyway 独立迁移与绑定控制器接口测试）
  - [`CloudGatewayExtAuthSocialRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthSocialRouteIntegrationTest.java)（网关 `order = -10` `/bindings/**` 路由优先级与匿名拦截 `401` 验证）
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
