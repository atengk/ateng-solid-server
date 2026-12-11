# ateng-solid-ext-auth-mfa-storage

多因素认证凭据持久化、个人中心自助与管理台治理扩展切片（路由前缀 `/admin/ext/auth-mfa/personal/**` 与 `/admin/ext/auth-mfa/admin/**`，错误码段 `115000 ~ 115999`，Flyway 顺位 `140`，菜单号段 `54000 ~ 54002`），同时服务单体 `ateng-solid-bootstrap` 与微服务系统壳 `ateng-solid-cloud-system`。

## Language

**TOTP 绑定凭证 (TOTP Credential)**:
用户在 `ext_user_mfa` 中经 6 位确认码激活后持久化的多因素认证状态，包含严格加密且永不离开持久切片进程的 Base32 密钥及固化于绑定时刻的算法参数，以存在未删行唯一表示“已启用”。
_Avoid_: 使用 `status` 枚举列持久化“待激活”半绑定记录，或将存储层加密密钥/密文透传至认证进程解密

**一次性恢复码 (Recovery Code)**:
用户在无法访问手机认证器时使用的单次应急替代凭证，生成即以加盐慢哈希批量落库、仅在初始化或重生成瞬间向用户展示一次明文，核销遵循原子条件更新并随解绑、重生成、重置或删人同事务物理清除。
_Avoid_: 明文存库、允许同一恢复码重复核销，或允许未验证的短信/邮箱渠道替代恢复码

**个人中心二选一二次核验 (Personal Secondary Verification)**:
个人自助解绑与恢复码重生成前强制核验当前已绑定 TOTP 动态口令或登录密码（不可与防爆破校验混淆），并通过 `MfaSensitiveOpLimiter` 实施滑窗频控锁定；强制策略下禁止非免除态账号自助解绑，解绑或重生成均保留完整审计日志并脱敏敏感参数。
_Avoid_: 仅凭登录态直接解绑/重置恢复码，或在全员强制策略下允许自助退出合规态

**管理台台账重置与删人物理清理 (Admin Reset & User Deletion Cleanup)**:
管理台仅展示非敏感摘要台账并在租户作用域下提供管理员重置能力（严禁自重置与非超管越权重置平台超管），重置后同事务逻辑删除凭据、物理清除恢复码并按认证核能力强退目标用户全端会话；响应 `UserDeletedEvent` 同步清理孤儿 MFA 状态。
_Avoid_: 管理台返回任何密钥或恢复码信息、或用户注销删除后遗留可复用恢复码或防重放脏状态

## Boundaries

- **跨模块边界**：依赖 `ateng-solid-ext-auth-mfa-api` 与 `ateng-solid-system-api`（含 `RemoteUserPasswordVerifyService`、`RemoteUserSessionService`、`RemoteUserIdentityService`），不直接依赖 `ateng-solid-system` 与 `ateng-solid-ext-auth-mfa-auth`。
- **同库双生态迁移**：通过 `ExtAuthMfaStorageAutoConfiguration` 注册 `FlywayModuleRegistration`（`historyTable = flyway_schema_history_ext_auth_mfa`，`order = 140`），随 MySQL 与 PostgreSQL 双脚本创建 `ext_user_mfa`、`ext_user_mfa_recovery` 与 `54000 ~ 54002` 菜单种子。
