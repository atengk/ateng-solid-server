# ateng-solid-ext-auth-social-storage

第三方社交账号绑定持久化与个人自助管理切片（路由 `/admin/ext/auth-social/bindings/**`，独立 Flyway `ext_auth_social` / `flyway_schema_history_ext_auth_social` 顺位 `130`，零 `sys_menu` 种子），在单体 `bootstrap` 与微服务系统壳 `cloud-system` 中同源装配，严禁引入 `ateng-boot-social` 或 OAuth2 应用密钥。

## Language

**外部身份三元组 (External Identity Tuple)**:
在 `ext_user_social` 表上以 `(tenant_id, provider_key, external_scope, external_user_id, deleted)` 与 `(tenant_id, user_id, provider_key, deleted)` 双联合唯一索引共同保障的同租户幂等与独占约束；并发冲突依据约束名直译 `113006` / `113007` 防中止事务失败。
_Avoid_: 在异常捕获后的中止事务内再次执行 SQL 探测冲突原因，或持久化第三方令牌、`rawAttributes` 与联系隐私字段

**零密钥绑定视图 (Secret-Free Binding View)**:
微服务架构下 `cloud-system` 完全不持有任何 OAuth2 `clientSecret` 或渠道清单，本切片仅维护 `ext_user_social` 真实归属租户绑定记录并暴露受 `@SaCheckLogin` 保护且强制锁定 `ownerTenantId` 的 `/bindings` 查询与自解绑端点。
_Avoid_: 将 OAuth2 应用密钥双写复制到 `cloud-system`，或受超级管理员跨租户观察态请求头影响误操作他人绑定记录

**同库删除事件联删 (In-Transaction User Deletion Cascade)**:
响应系统共享内核 `UserDeletedEvent(tenantId, userIds)` 在同进程同一物理事务内自动逻辑软删已删后台账号对应的社交绑定，零跨服 RPC、零分布式事务并释放外部身份占坑。
_Avoid_: 由 `system` 模块反向依赖扩展表做级联删除，或在个人中心提供管理员代解绑后门
