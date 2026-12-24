# ateng-solid-ext-member-storage C 端会员持久层、微信托管与治理切片

本模块是 `ext-member`（C 端会员底座与多端认证）的**持库持久化、微信小程序动态配置托管、C 端个人中心（5 端点）与后台治理台（14 端点）切片**；托管双库 Flyway 顺位 `260` 的 3 张租户隔离表与 `66000 ~ 66205` 菜单权限种子，唯一注册 `SolidExtensionDescriptor(id = "member", isTenantPackageGated = true)`，并向内实现 [`RemoteMemberAuthServiceImpl`](./src/main/java/io/github/atengk/solid/ext/member/storage/service/RemoteMemberAuthServiceImpl.java) 与 [`RemoteMemberServiceImpl`](./src/main/java/io/github/atengk/solid/ext/member/storage/service/RemoteMemberServiceImpl.java)。

---

## 0. 对外契约与能力全景速查矩阵

| 能力维度 | 核心组件 | 路径 / 权限 / 契约 | 安全与隔离约束 | 对应测试锚点 |
| :--- | :--- | :--- | :--- | :--- |
| C 端个人中心（5 端点） | [`MemberProfileController`](./src/main/java/io/github/atengk/solid/ext/member/storage/controller/MemberProfileController.java)<br/>[`MemberProfileService`](./src/main/java/io/github/atengk/solid/ext/member/storage/service/MemberProfileService.java) | `GET /app/member/profile`<br/>`PUT /app/member/profile`<br/>`POST /app/member/avatar`<br/>`POST /app/member/bind-wx-phone`<br/>`POST /app/member/bind-phone` | 类级强制 `@SaCheckLogin(type = "app")`，严禁标注 `@Anonymous`；头像上传走独立 `MemberAvatarStorageHelper`（魔数/2MB/事务外上传/失败补偿/外链直通）；自助绑号冲突固定返回 `127003` 不合并账号 | [`MemberProfileAndAvatarTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/MemberProfileAndAvatarTest.java) |
| 后台会员管理（5 端点） | [`MemberAdminController`](./src/main/java/io/github/atengk/solid/ext/member/storage/controller/MemberAdminController.java)<br/>[`MemberAdminService`](./src/main/java/io/github/atengk/solid/ext/member/storage/service/MemberAdminService.java) | `GET /admin/ext/member/users/page` (`user:list`)<br/>`GET /admin/ext/member/users/{id}` (`user:query`)<br/>`PUT /admin/ext/member/users/{id}` (`user:update`)<br/>`PUT /admin/ext/member/users/{id}/status` (`user:update`)<br/>`POST /admin/ext/member/users/{id}/kickout` (`user:kickout`) | 手机号列采用确定性密文加密（仅支持精确检索）；停用与强退均调用 `kickoutByLoginType("app", tenantId + ":" + memberId)` 精准踢出全部 C 端会话而不影响管理端 | [`MemberAdminAndClientControllerTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/MemberAdminAndClientControllerTest.java) |
| 终端应用治理（9 端点） | [`MemberClientAdminController`](./src/main/java/io/github/atengk/solid/ext/member/storage/controller/MemberClientAdminController.java)<br/>[`MemberClientAdminService`](./src/main/java/io/github/atengk/solid/ext/member/storage/service/MemberClientAdminService.java) | `GET /admin/ext/member/clients/page` (`client:list`)<br/>`GET /admin/ext/member/clients/{id}` (`client:list`)<br/>`POST /admin/ext/member/clients` (`client:create`)<br/>`PUT /admin/ext/member/clients/{id}` (`client:update`)<br/>`DELETE /admin/ext/member/clients/{id}` (`client:delete`)<br/>`PUT /admin/ext/member/clients/{id}/status` (`client:update`)<br/>`PUT /admin/ext/member/clients/{id}/default` (`client:update`)<br/>`POST /admin/ext/member/clients/{id}/probe` (`client:probe`)<br/>`POST /admin/ext/member/clients/{id}/qrcode` (`client:qrcode`, `image/png`) | `secret_config_json` 严格加密落库且编辑留空不覆盖、仅出参不可逆脱敏快照 `secretMasked`；仅平台租户 `0` 可开启 `platform_shared = 1`；存在已绑定身份禁删（`127010`）；配置变更联动微信缓存热驱逐；小程序码以 `image/png` 二进制流回传 | [`MemberAdminAndClientControllerTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/MemberAdminAndClientControllerTest.java)<br/>[`DbWechatMpConfigProviderAndHttpMockTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/DbWechatMpConfigProviderAndHttpMockTest.java) |
| 微信动态配置与异常翻译 | [`DbWechatMpConfigProvider`](./src/main/java/io/github/atengk/solid/ext/member/storage/provider/DbWechatMpConfigProvider.java)<br/>[`MemberWechatEvictSupport`](./src/main/java/io/github/atengk/solid/ext/member/storage/support/MemberWechatEvictSupport.java)<br/>[`MemberWechatExceptionTranslator`](./src/main/java/io/github/atengk/solid/ext/member/storage/support/MemberWechatExceptionTranslator.java) | 实现 `WechatMpConfigProvider` | 按 `(WECHAT_MP, appId)` 从 DB 解密加载运行配置，变更后即时驱逐 `WechatMpTemplate` 缓存，底座 `70xxx` 微信异常统一映射至 `127013 ~ 127016` | [`DbWechatMpConfigProviderAndHttpMockTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/DbWechatMpConfigProviderAndHttpMockTest.java) |
| 无感租户路由与核销协同 | [`MemberTenantRouteResolver`](./src/main/java/io/github/atengk/solid/ext/member/storage/support/MemberTenantRouteResolver.java)<br/>[`RedisReadOnlyMemberSmsOtpStore`](./src/main/java/io/github/atengk/solid/ext/member/storage/support/RedisReadOnlyMemberSmsOtpStore.java)<br/>[`MemberAvatarStorageHelper`](./src/main/java/io/github/atengk/solid/ext/member/storage/support/MemberAvatarStorageHelper.java)<br/>[`MemberAvatarUrlResolver`](./src/main/java/io/github/atengk/solid/ext/member/storage/support/MemberAvatarUrlResolver.java)<br/>[`MemberCryptoSupport`](./src/main/java/io/github/atengk/solid/ext/member/storage/support/MemberCryptoSupport.java) | 路由真值表 + 只读共享 Redis 短信核销 + 头像私有存储 | Cloud 微服务态 `cloud-system` 无 `ext-member-auth` 时自动装配 `RedisReadOnlyMemberSmsOtpStore` 支撑 `/app/member/bind-phone`；核心服务/支撑包严禁依赖 Servlet API（规则 34） | [`RemoteMemberAuthAndRoutingTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/RemoteMemberAuthAndRoutingTest.java)<br/>[`MemberProfileAndAvatarTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/MemberProfileAndAvatarTest.java) |
| 生产启动 Fail-Fast 守卫 | [`ExtMemberStorageProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/member/storage/guard/ExtMemberStorageProdFailFastGuard.java) | `SmartInitializingSingleton` | `prod` 且启用态强校加密主密钥（非空、非占位符、16/24/32 字节 UTF-8 或 Base64）与 `StringRedisTemplate` 已装配 | [`ExtMemberStorageProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/ExtMemberStorageProdFailFastGuardTest.java) |

---

## 1. 模块定位与双态宿主边界

- **唯一描述符与自动装配**：[`ExtMemberStorageAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/member/storage/autoconfigure/ExtMemberStorageAutoConfiguration.java) 在 `AtengWechatMpAutoConfiguration` 之前、`MybatisPlusAutoConfiguration` 与 `ExtMemberAuthAutoConfiguration` 之后装配，注册独立 Flyway 模块 `ext_member`（顺位 `260`）并唯一注册 `SolidExtensionDescriptor(id = "member", exposeBeforeLogin = false, isMonolithOnlyForFrontend = false, isTenantPackageGated = true)`。
- **双宿主部署**：
  - 单体部署挂入 `ateng-solid-bootstrap`，直接共享认证切片注册的 `MemberSmsOtpStore` Bean；
  - Cloud 微服务部署挂入 `ateng-solid-cloud-system`，暴露 [`RemoteMemberAuthDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteMemberAuthDubboFacade.java) 与 [`RemoteMemberDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteMemberDubboFacade.java) 两个薄 `@DubboService` 门面，并自动装配 `RedisReadOnlyMemberSmsOtpStore` 供自助绑号核销验证码。

---

## 2. 数据库模型、Flyway 顺位与菜单权限种子

### 2.1 双库 Flyway 脚本与独占三表（顺位 `260`）

| 物理表 | 双库迁移脚本 | 唯一约束 / 软删策略 | 加密与安全边界 |
| :--- | :--- | :--- | :--- |
| `ext_member_user` | MySQL [`V1.0.0__ext_member_init.sql`](./src/main/resources/db/migration/ext_member/mysql/V1.0.0__ext_member_init.sql)<br/>PG [`V1.0.0__ext_member_init.sql`](./src/main/resources/db/migration/ext_member/postgresql/V1.0.0__ext_member_init.sql) | `uk_ext_mem_user_no (member_no)`、`uk_ext_mem_user_phone_del (tenant_id, phone, deleted)`（逻辑删除，允许多条 `phone = NULL`） | 与 `sys_user` 物理隔离；`phone` 使用 `DeterministicEncryptTypeHandler` 确定性密文支持精确检索与防同租户重号 |
| `ext_member_identity` | 同上 | `uk_ext_mem_id_open (tenant_id, channel_type, app_id, open_id)`（**无软删物理表**） | 记录外部渠道绑定（`WECHAT_MP`/`WECHAT_APP`/`APPLE`/`ALIPAY_MP`），**严禁存储 `session_key`** |
| `ext_member_client` | 同上 | `uk_ext_mem_cli_ch_app_del (channel_type, app_id, deleted)`（全局未删唯一，带乐观锁 `version`） | `secret_config_json` 严格加密、`secret_masked` 不可逆掩码、`platform_shared=1` 仅限平台租户 `0`、有绑定禁删 |

### 2.2 菜单与按钮权限种子（`66000 ~ 66205`，全量 `platform_only = 0`）

- 目录与页面：`66000` 会员中心（`/ext/member`）、`66100` 会员管理（`/ext/member/users`，`ext:member:user:list`）、`66200` 终端应用配置（`/ext/member/clients`，`ext:member:client:list`）；
- 按钮权限：`66101` `user:query`、`66102` `user:update`、`66103` `user:kickout`、`66201` `client:create`、`66202` `client:update`、`66203` `client:delete`、`66204` `client:probe`、`66205` `client:qrcode`。

---

## 3. 核心协同与防御设计

- **独立/平台聚合路由真值表（[`MemberTenantRouteResolver`](./src/main/java/io/github/atengk/solid/ext/member/storage/support/MemberTenantRouteResolver.java)）**：单租户收敛 `tenantId = 0`；多租户依据 `X-Mp-App-Id` 查询 `ext_member_client` 并检验应用停用态、独立小程序防串租户（`127008`）、平台聚合态切目标租户与套餐是否开通 `member` 扩展（`127023`）。
- **独立头像守卫（[`MemberAvatarStorageHelper`](./src/main/java/io/github/atengk/solid/ext/member/storage/support/MemberAvatarStorageHelper.java)）**：与 `ext-file` 零耦合；仅允许 `jpg`/`jpeg`/`png`/`webp` 魔数强校与 `2MB` 默认上限，事务外私有上传并在写库失败时静默补偿删除，提交后清理旧本系统对象键（自动跳过外部 HTTPS 直链）。

---

## 4. 测试锚点与关联索引

### 4.1 自动化测试矩阵（注：按 `/implement-fast` 尚未运行测试运行器，待全量门禁执行）

| 测试类 | 测试方法 | 验证职责 |
| :--- | :--- | :--- |
| [`ExtMemberFlywayDualDbMigrationTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/ExtMemberFlywayDualDbMigrationTest.java) | `shouldMigrateIdempotentlyOnH2MysqlMode`<br/>`shouldMigrateIdempotentlyOnH2PostgresqlMode` | H2 MySQL 与 PostgreSQL 双模迁移幂等性、3 表与 12 条种子、多条 `phone = NULL` 不撞唯一约束 |
| [`DbWechatMpConfigProviderAndHttpMockTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/DbWechatMpConfigProviderAndHttpMockTest.java) | `shouldRunEndToEndWithLocalMockWechatServer` | 基于本地 HTTP Mock 闭环验证微信 `stable_token`、`code2Session`、`getPhoneNumber`、小程序码与缓存热驱逐 |
| [`RemoteMemberAuthAndRoutingTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/RemoteMemberAuthAndRoutingTest.java) | `shouldResolveAllRoutingTruthTableBranches`<br/>`shouldRejectPhoneBindConflictWithoutMerge`<br/>`shouldBatchQueryMembersAndFindOpenId` | 覆盖全部路由真值表分支、绑号冲突 `127003` 不合并、批量会员查询与 OpenID 定向检索 |
| [`MemberProfileAndAvatarTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/MemberProfileAndAvatarTest.java) | `avatarHelperShouldGuardAndSkipExternalDelete`<br/>`profileServiceShouldMaskPhoneGuardAvatarAndCompensate`<br/>`readOnlyRedisStoreShouldVerifyAndBlockWrites` | 覆盖头像魔数/大小/外链直通/失败补偿、手机号脱敏与只读 Redis 核销禁写 |
| [`MemberAdminAndClientControllerTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/MemberAdminAndClientControllerTest.java) | `shouldProtectAll14AdminEndpointsWithPermissionsAndZeroAnonymous`<br/>`shouldKickoutAllAppSessionsOnDisableOrKickout`<br/>`shouldEnforceClientGovernanceRulesProbeAndQrCodeStream` | 覆盖后台 14 端点权限注解零匿名、停用强退 `app` 会话、终端应用治理规则/探活/PNG 流 |
| [`ExtMemberStorageProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/member/storage/ExtMemberStorageProdFailFastGuardTest.java) | `shouldSkipWhenDisabledOrNonProd`<br/>`shouldFailFastOnInvalidKeyOrMissingRedisInProd` | 覆盖关闭/非生产豁免及生产无效加密密钥/占位符/缺失 Redis 启动熔断 |
| [`RemoteMemberDubboFacadesTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/RemoteMemberDubboFacadesTest.java) | Cloud 系统壳双 Dubbo 门面单测 | 验证 `cloud-system` 双门面委托与 `EXT:MEMBER_CFG` 围栏模板 |

```bash
# 仅运行本存储与治理模块离线单测（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-member-storage test -B -nsu
```

### 4.2 关联模块与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 纯契约切片：[`ateng-solid-ext-member-api`](../ateng-solid-ext-member-api/README.md)
- 无库认证切片：[`ateng-solid-ext-member-auth`](../ateng-solid-ext-member-auth/README.md)
- 架构决策记录：[`ADR-0028`](../docs/adr/0028-ext-member-architecture.md)
- 后端总览与索引：[`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
