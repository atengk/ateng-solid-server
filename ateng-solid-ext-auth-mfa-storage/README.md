# ateng-solid-ext-auth-mfa-storage 多因素认证持久化与治理切片

> 一句话定位：Wave 3 P0 多因素认证扩展（`ext-auth-mfa`）的**持久化、个人中心自助治理与管理台紧急重置切片**（`/admin/ext/auth-mfa/personal/**`、`/admin/ext/auth-mfa/admin/**`、菜单 `54000~54002`、独立双库 Flyway `ext_auth_mfa`），兼任单体 `ateng-solid-bootstrap` 与微服务系统壳 `ateng-solid-cloud-system` 同源复用宿主，严守密文/慢哈希终身不离进程边界。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 / 端点 | 方法 / 路由 | 鉴权与审计约束 | 核心语义与安全边界 | 持久化 / 测试锚点 |
| :--- | :--- | :--- | :--- | :--- |
| 个人中心 MFA 自助接口 | `GET /admin/ext/auth-mfa/personal/status`<br/>`POST /admin/ext/auth-mfa/personal/bind/init`<br/>`POST /admin/ext/auth-mfa/personal/bind/confirm`<br/>`POST /admin/ext/auth-mfa/personal/unbind`<br/>`POST /admin/ext/auth-mfa/personal/recovery-codes/regenerate` | `@SaCheckLogin`<br/>confirm(`INSERT`)/unbind(`DELETE`)/regenerate(`UPDATE`) `@OperateLog` | 始终锁定登录主体真实 `ownerTenantId`（免疫超管跨租户观察态）；两步绑码激活前零 DB 半绑定行；解绑/重生成强制 TOTP 或密码二选一核验且均**保留当前会话在线** | [`MfaPersonalController`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/controller/MfaPersonalController.java)<br/>[`MfaPersonalService`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/service/MfaPersonalService.java) |
| 管理台 MFA 台账与重置接口 | `GET /admin/ext/auth-mfa/admin/policy`<br/>`GET /admin/ext/auth-mfa/admin/page`<br/>`POST /admin/ext/auth-mfa/admin/{userId}/reset` | `@SaCheckPermission("ext:auth-mfa:list" \| "ext:auth-mfa:reset")`<br/>reset `UPDATE` `@OperateLog` | 以 `ext_user_mfa` 为主表在工作租户内分页并经 `RemoteRecipientService` 补齐用户摘要；严禁自重置（`115011`）、非平台超管严禁重置超管（`115012`）；重置后强退目标用户全端会话 | [`MfaAdminController`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/controller/MfaAdminController.java)<br/>[`MfaAdminService`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/service/MfaAdminService.java) |
| 远程凭据就地核验与落库 | `RemoteMfaCredentialService`<br/>（[`MfaCredentialStorageService`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/service/MfaCredentialStorageService.java)） | 单体直接注入<br/>Cloud 经 `RemoteMfaCredentialDubboFacade` 暴露 | 解密 `StrictEncryptTypeHandler` 随机 IV `totp_secret`、推进 `tenantId:userId` 分布式防重放高水位、CAS 单次核销恢复码、或原子完成强制首绑落库 | [`RemoteMfaCredentialDubboFacadeTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/RemoteMfaCredentialDubboFacadeTest.java) |
| 删用户同库级联清理 | `MfaUserDeletedListener` (`@EventListener UserDeletedEvent`) | 同步事务一致 | 响应批量软删用户事件，在同一物理事务与工作租户隔离内逻辑删除 `ext_user_mfa`、物理删除 `ext_user_mfa_recovery` 并清理防重放状态 | [`MfaUserDeletedListener`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/listener/MfaUserDeletedListener.java) |
| 独立双库 Flyway 与菜单种子 | `ExtAuthMfaStorageAutoConfiguration` | `order = DEFAULT_MODULE_ORDER + 40` | 注册 `flyway_schema_history_ext_auth_mfa`（自动免租户过滤），MySQL / PostgreSQL 双方言创建 `ext_user_mfa`、`ext_user_mfa_recovery` 与 `54000~54002` 菜单种子 | [`ExtAuthMfaStorageAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/autoconfigure/ExtAuthMfaStorageAutoConfiguration.java) |

---

## 1. 模块定位与双态宿主边界

- **同源兼容单体与 Cloud 系统壳**：
  - 查阅 [`pom.xml`](./pom.xml) 可知，本模块仅依赖 `ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-auth-mfa-api` 与 `ateng-boot-{web,mybatis-plus,flyway,satoken,mfa}`；
  - 严禁依赖 `ateng-solid-system` 内部实现、禁止跨模块 SQL JOIN `sys_user`、禁止引入 Cloud/Dubbo/Reactive 依赖；所有用户信息补齐一律通过 `RemoteUserService` / `RemotePermissionService` / `RemoteRecipientService` 完成。
- **零密钥离进程铁律**：
  - `ext_user_mfa.totp_secret` 由底座 `StrictEncryptTypeHandler`（`@FieldEncrypt(failOnDecryptError = true)`）透明加密持久化，**终身不离开 `ext-auth-mfa-storage` 所属进程**；管理台视图对象与 `MfaUserStatusDTO` 物理不设密钥与哈希字段。

---

## 2. 数据库模型、Flyway 顺位与安全存储设计

### 2.1 实体与双库 Flyway 脚本拓扑

| 资产 | 载体 / 标识 | 列设计 / 索引 / 顺位 | 语义说明 |
| :--- | :--- | :--- | :--- |
| 用户 TOTP 凭据表 | `ext_user_mfa` ([`ExtUserMfa`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/entity/ExtUserMfa.java)) | `id`, `tenant_id`, `user_id`, `totp_secret`, `totp_algorithm`, `totp_digits`, `totp_period`, `bound_time`, `last_verified_time`, `recovery_regenerated_time`, audit fields, `deleted BIGINT`<br/>唯一索引 `uk_ext_user_mfa_user_deleted(tenant_id, user_id, deleted)` | 表内存在 `deleted = 0` 行即唯一代表用户已开启 MFA；固化算法/位数/周期防止修改全局默认值影响历史已绑定认证器 |
| 一次性应急恢复码表 | `ext_user_mfa_recovery` ([`ExtUserMfaRecovery`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/entity/ExtUserMfaRecovery.java)) | `id`, `tenant_id`, `user_id`, `code_hash` (`PBKDF2-HMAC-SHA256`), `used` (`0`/`1`), `used_time`, `create_time`<br/>普通索引 `idx_ext_mfa_rec_user_used(tenant_id, user_id, used)` | 无逻辑删除列，重生成/解绑/管理台重置/删用户直接物理清除并重新签发；核销采用条件更新 CAS `WHERE id = ? AND used = 0` 防并发双花 |
| 双数据库迁移脚本 | [`mysql/V1.0.0__ext_auth_mfa_init.sql`](./src/main/resources/db/migration/ext_auth_mfa/mysql/V1.0.0__ext_auth_mfa_init.sql)<br/>[`postgresql/V1.0.0__ext_auth_mfa_init.sql`](./src/main/resources/db/migration/ext_auth_mfa/postgresql/V1.0.0__ext_auth_mfa_init.sql) | `AUTH_MFA_FLYWAY_ORDER = DEFAULT_MODULE_ORDER + 40`<br/>历史表 `flyway_schema_history_ext_auth_mfa` | 受 `ateng.solid.ext.auth-mfa.enabled=true` 控制动态装配；幂等插入菜单 `54000`（多因素认证 `/ext/auth-mfa`）、按钮 `54001`（`ext:auth-mfa:list`）与 `54002`（`ext:auth-mfa:reset`） |

### 2.2 临时会话与滑窗限流器

- **[`MfaBindSessionStore`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/support/MfaBindSessionStore.java)**：缓存前缀 `solid:ext:auth-mfa:bind:`，托管个人中心扫码两步激活暂存会话（默认 5 次试错自毁，确认前库表零脏行）；
- **[`MfaSensitiveOpLimiter`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/support/MfaSensitiveOpLimiter.java)**：缓存前缀 `solid:ext:auth-mfa:sensitive-op:`，针对个人中心自助解绑与恢复码重生成按 `tenantId:userId` 维度执行滑窗计数（默认 5 次失败锁定 900 秒返回 `115014`），在生产 Redis 异常时 Fail-Closed 拒止放行。

---

## 3. 核心业务规则与安全护栏

1. **双视角租户边界隔离（[`MfaStorageAccessSupport`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/support/MfaStorageAccessSupport.java)）**：
   - `/personal/**` 一律从已认证会话 `LoginHelper.getTenantId("admin")` 解析真实归属租户 `ownerTenantId`（免疫平台超管在顶栏切换观察租户发来的 `X-Tenant-Id`）；
   - `/admin/**` 按当前有效工作租户 `TenantContextHolder` 查询与重置，单租户下 `otpauth://` 账户格式化为 `username`，多租户下格式化为 `username@tenantCode`。
2. **个人自助解绑与策略冲突防护**：
   - `enforcePolicy` 为 `ALL_USERS` 或 `SUPER_ADMIN_ONLY`（且当前主体含 `super_admin` 角色）时，`PersonalMfaStatusVO.canSelfUnbind=false`，调用 `/personal/unbind` 抛出 `115009 MFA_SELF_UNBIND_FORBIDDEN`；
   - 解绑或重生成恢复码成功后仅物理操作 MFA 凭据与恢复码表，**不销毁当前 `satoken-admin` 在线会话**。
3. **管理台紧急重置保护与会话强退**：
   - 禁止通过 `/admin/{userId}/reset` 自重置本人 MFA（抛 `115011`）；非平台超级管理员禁止重置平台超级管理员的 MFA（抛 `115012`）；
   - 目标用户不在当前工作租户或未启用 MFA 时分别抛 `115013` / `115007`；
   - 重置完成后调用 `LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE, LoginHelper.buildCompositeLoginId(effectiveTenantId, userId))` 即刻强退目标用户全部在线会话。

---

## 4. 生产启动 Fail-Fast 守卫 (`ExtAuthMfaStorageProdFailFastGuard`)

[`ExtAuthMfaStorageProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/storage/guard/ExtAuthMfaStorageProdFailFastGuard.java) 在 `prod*` 环境开启扩展时强阻断以下不安全装配：
1. 缺少 `StringRedisTemplate`（禁止防重放与绑定会话退化为单机内存）；
2. 缺少 `MfaTemplate`（禁止覆盖关闭 `ateng.boot.mfa.enabled`）；
3. 容器内 `MfaReplayGuard` 非 `RedisMfaReplayGuard` 实例；
4. `ateng.boot.mfa.replay.failure-policy` 非 `FAIL_CLOSED`；
5. `ateng.boot.mybatis-plus.crypto.secret-key` 为空、含占位符或解码后非 `16`/`24`/`32` 字节，或 `issuer` 格式非法。

---

## 5. 测试覆盖与关联文档

### 5.1 单元测试、迁移验证与 Cloud 门面测试（`MfaStorageAndMigrationTest` 共 6 用例）

| 测试文件 | 覆盖范围与断言方法 | 验证边界 |
| :--- | :--- | :--- |
| [`MfaStorageAndMigrationTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/storage/MfaStorageAndMigrationTest.java) | `shouldMigrateMysqlAndPostgresqlSchemasAndSeedMenusIdempotently`<br/>`shouldFailFastWhenStrictEncryptDecryptionKeyMismatches`<br/>`shouldEnforceTotpVerificationRecoveryCasAndDuplicateConstraint`<br/>`shouldIsolateOwnerTenantEnforcePolicyAndRateLimitInPersonalService`<br/>`shouldProtectAdminResetAndCascadeDeleteOnUserDeletedEvent`<br/>`shouldFailFastOnInsecureProductionConfigurationInStorageGuard` | MySQL/PG 双模 H2 迁移与 `54000~54002` 幂等种子、`StrictEncrypt` 密钥错配 Fail-Fast、TOTP 与恢复码 CAS/唯一冲突、个人中心 `ownerTenantId` 锁/二选一核验/强制策略/频控、管理台 `115011`/`115012`/重置强退/`UserDeletedEvent` 同库联删与 `prod` 守卫 |
| [`RemoteMfaCredentialDubboFacadeTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/RemoteMfaCredentialDubboFacadeTest.java) | Cloud 系统壳 `@DubboService` 门面测试 | 验证 `@DubboService` 1:1 参数透传与扩展关闭时抛 `115001` |

### 5.2 关联模块与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 纯契约模块：[`ateng-solid-ext-auth-mfa-api`](../ateng-solid-ext-auth-mfa-api/README.md)
- 认证协议切片：[`ateng-solid-ext-auth-mfa-auth`](../ateng-solid-ext-auth-mfa-auth/README.md)
- 架构决策记录：[`ADR-0016`](../docs/adr/0016-ext-auth-mfa-challenge-seam-and-three-slice.md)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
