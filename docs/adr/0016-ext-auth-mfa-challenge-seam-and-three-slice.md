# ADR-0016: 多因素认证扩展 (`ext-auth-mfa`) 二阶段挑战深接缝、三切片零密钥出库与强制首绑闭环架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-11`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-ext-auth-mfa-api`、`ateng-solid-ext-auth-mfa-auth`、`ateng-solid-ext-auth-mfa-storage`、`ateng-solid-bootstrap`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [`ADR-0013`（认证共享内核深接缝）](./0013-auth-kernel-seam-and-ext-auth-otp-store.md) · [`ADR-0015`（社交登录三切片与身份归一决策）](./0015-ext-auth-social-three-slice-and-identity-architecture.md) · [`phase2-wave3-spec8a-auth-mfa.md`](../../../docs/specs/phase2-wave3-spec8a-auth-mfa.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#198`](https://github.com/atengk/ateng-solid/issues/198) · [`atengk/ateng-boot#1218` (`B51`)](https://github.com/atengk/ateng-boot/issues/1218) · [`atengk/ateng-boot#1220` (`B53`)](https://github.com/atengk/ateng-boot/issues/1220) · [`atengk/ateng-boot#1221` (`B54`)](https://github.com/atengk/ateng-boot/issues/1221) · [`atengk/ateng-boot#1228` (`B61`)](https://github.com/atengk/ateng-boot/issues/1228) · [`atengk/ateng-ui#395` (`U24`)](https://github.com/atengk/ateng-ui/issues/395) · [`atengk/ateng-ui#396` (`U25`)](https://github.com/atengk/ateng-ui/issues/396)

---

## 1. 背景与难以逆转的约束

在设计 Wave 3 (P0) 首项扩展 `ext-auth-mfa`（RFC 6238 TOTP 多因素认证与一次性恢复码）时，源码与架构守卫交叉核查暴露出四类具有长期结构性影响的耦合张力，若沿用直觉拼装方案将破坏登录安全不变量、产生死锁或违背微服务边界：

1. **登录二阶段挑战短路 vs `postAuthenticateHooks` 副作用与失败审计误记**：
   - `AuthService#login` 当前执行链为 `handler.authenticate(command)` ➔ 循环执行 `postAuthenticateHooks` ➔ `issueAdminSession` ➔ 成功审计，且 `catch (RuntimeException)` 会把任何中断异常当作登录失败写进 `sys_login_log`；
   - 若将 MFA 校验塞进 `AuthPostAuthenticateHook`，一方面未过 MFA 即已先执行完前置钩子（如 `SocialBindPostAuthenticateHook` 会提前消费 `socialBindTicket` 并写库绑定社交账号），另一方面抛出拦截异常还会被误记为登录失败审计。若改用登录后 `Sa-Token SafeMode` 弥补，则已签发出的 `satoken-admin` 令牌可在受保护路由或跨模块读取阶段形成旁路窗口。
2. **强制策略（`enforce-policy`）首次绑定防死锁与恢复码防吞**：
   - 当配置开启 `SUPER_ADMIN_ONLY` 或 `ALL_USERS` 强制 MFA 时，尚未绑定 MFA 的用户既无法拿正式会话进入个人中心完成绑定，又不能允许其“不设密码/无验证直接放行”。若确认绑定后直接签发 `satoken-admin` 并按现有前端 `useLoginAuth` 立即跳转工作台，用户刚拿到的一次性 8 组恢复码将被瞬时吞掉。
3. **`cloud-auth` 绝对无库红线 vs `totp_secret` 零跨服出库**：
   - `CloudAuthArchitectureGuardTest` 严禁 `ateng-solid-cloud-auth` 依赖任何 JDBC、MyBatis-Plus、Flyway 或 `Mapper`，因此 `ext-auth-mfa` 必须延用 `ext-auth-social` 的 `{api,auth,storage}` 三切片拓扑；
   - 若直接照搬传统“认证服务从存储服务拉回加密 `totp_secret` 并在 `auth` 侧解密验码”的思路，将会导致持久化加密密钥（`SOLID_CRYPTO_SECRET_KEY`）与真实 TOTP 种子被迫越过进程与 RPC 边界传播。
4. **多租户套餐门禁、跨模块零 JOIN 与高敏操作留在线冲突**：
   - `ExtensionCapabilityService` 会按租户套餐过滤 `isTenantPackageGated=true` 的扩展，而 `enforce-policy` 可能面向全平台强制；若受套餐门禁拦截，将出现“登录强制 MFA 却在个人中心隐藏 MFA 页签”的冲突；
   - `ArchitectureGuardTest` Rule 18 与 [`CONTEXT-MAP.md`](../../CONTEXT-MAP.md) 严禁 `ext..` 依赖 `system` 实现或 SQL JOIN `sys_user`；同时，个人中心自助重生成恢复码若与改密一样立即踢出当前会话，也会让用户无法安全保存刚生成的新恢复码。

---

## 2. 核心架构决策

### 2.1 `AuthChallengeEvaluator` 前置挑战接缝、`AdminLoginVO` 增量协议与 `preservedExtras` 透传

- **决策**：
  1. **挑战评估前置于 `postAuthenticateHooks`**：在 `ateng-solid-common` 新增 `AuthChallengeEvaluator`、`AuthChallengeContext` 与 `AuthChallengeDecision` SPI；`AuthService#login` 在主策略 `handler.authenticate(command)` 成功之后、**执行 `postAuthenticateHooks` 与 `issueAdminSession` 之前**依次调用已装配的 `AuthChallengeEvaluator`；
  2. **HTTP `200` 结构化挑战态（零异常旁路）**：当任一 `AuthChallengeEvaluator` 返回 `challengeRequired = true` 时，`AuthService#login` 跳过 `postAuthenticateHooks`、跳过 `issueAdminSession` 且不写失败审计日志，直接通过 `AdminLoginVO` 增量字段（`mfaRequired=true`、`mfaSetupRequired`、`mfaChallengeToken`、`mfaMethods`、`mfaChallengeExpireSeconds`，`tokenValue` 为空）以标准 HTTP `200` 返回；
  3. **二阶段统一合流与 `preservedExtras` 无耦合透传**：`AuthGrantHandler` 新增 `default boolean isPrimaryLoginGrant() { return true; }`，`MfaAuthGrantHandler`（`grantType = "mfa"`）覆写返回 `false` 从而不污染 `GET /admin/auth/login-config` 一阶段页签列表；所有一阶段进入挑战前请求携带的非敏感透传上下文键值（如 `socialBindTicket`）由内核挑战上下文白名单封存在挑战载荷中，二阶段 `MfaAuthGrantHandler` 核验通过并消费挑战令牌后由内核还原回 `AuthGrantCommand.extras`，再统一进入唯一 `postAuthenticateHooks ➔ issueAdminSession ➔ 登录成功审计` 主干；
  4. **后置钩子失败不回滚安全水位**：若二阶段 MFA 核验已成功但随后的 `postAuthenticateHooks`（例如 `SocialBindPostAuthenticateHook` 遇 `113006`/`113007` 冲突）阻断登录，**安全优先不回滚已消费的 MFA 挑战令牌与 TOTP 同时间步防重放高水位**。

### 2.2 强制首绑（`SETUP` 态）防死锁与一次性恢复码防丢闭环

- **决策**：
  1. **同令牌幂等开户初始化**：命中强制策略却未绑定 MFA 的用户收到 `mfaRequired = true, mfaSetupRequired = true, mfaChallengeToken` 后，前端调用唯一匿名挑战端点 `POST /admin/ext/auth-mfa/setup/init`（网关 `solid-ext-auth-mfa-setup` ➔ `cloud-auth` 放行），`auth` 侧按同一 `SETUP` 挑战令牌在 Redis 内**幂等**生成并暂存开户 `totpSecret`（同 TTL `10m`），避免用户重复刷新二维码导致手机认证器刚刚导入的密钥作废；
  2. **一步完成绑定 + 签发 + 原地拦截确认恢复码**：用户扫码后提交 6 位确认码至 `POST /admin/auth/login`（`grantType = "mfa"`、`extras = { challengeToken, code, method: "totp" }`），服务端校验通过后原子落库 `ext_user_mfa` 与 8 组恢复码慢哈希并签发 `satoken-admin`，在 `AdminLoginVO.mfaRecoveryCodes` 中**一次性**返回 8 组明文恢复码；双轨管理端收到 `tokenValue` 且 `mfaRecoveryCodes` 非空时，**暂不立即执行路由跳转工作台**，先原地切换至恢复码保存确认态，待用户点击“我已妥善保存，进入工作台”后才调用 `finalizeAuthenticatedLogin` 跳转。

### 2.3 三切片物理边界、`storage` 进程内零密钥跨服核验与双表精简建模

- **决策**：
  1. **三切片与双 Cloud 薄桥接**：遵循 `ADR-0015` 范式拆分为 `ateng-solid-ext-auth-mfa-{api,auth,storage}`（统一根包 `io.github.atengk.solid.ext.auth.mfa.{api,auth,storage}`），在 `cloud-auth` 与 `cloud-system` 分别配置可整文件裁剪的 `ExtAuthMfaDubboReferenceConfiguration` 与 `RemoteMfaCredentialDubboFacade`（通过 `ObjectProvider<RemoteMfaCredentialService>` 弱注入，遇跨壳单边配置漂移立即抛出 `115001`）；
  2. **已落库密钥终身不出 `storage` 进程**：`RemoteMfaCredentialService` 收口为 4 个方法（`getStatus`、`verifyTotp`、`verifyAndConsumeRecoveryCode`、`completeForcedSetup`），**彻底剥离已存 `totp_secret` 与恢复码哈希出接口边界**；登录态的 TOTP 核验与防重放、以及恢复码核销全部直接在 `storage` 进程内就地完成；仅在强制首绑 `completeForcedSetup` 提交瞬间，由 `auth` 侧将尚未激活入库的临时开户密钥交 `storage` 原子验码并加密持久化；
  3. **`StrictEncryptTypeHandler` 防密文退化与表字段极简锁定**：
     - `ext_user_mfa` 取消冗余 `status` 列，库中存在 `deleted = 0` 行即唯一表示“已启用 MFA”，解绑或管理员重置即逻辑删除该行并同事务物理删除 `ext_user_mfa_recovery` 全部关联行及清理 `MfaTemplate` 防重放高水位；响应 `UserDeletedEvent` 同库事务自动清理；
     - `totp_secret` 使用底座 `B61` **`@FieldEncrypt(failOnDecryptError = true)` + `StrictEncryptTypeHandler`**，密钥错配立即抛出异常阻断，绝不静默返回密文；行内同时固化创建时生效的 `totp_algorithm`、`totp_digits`、`totp_period`，确保未来调整全局参数不破坏存量认证器；
     - `issuer` 默认 `"Ateng Solid"`，`otpauth://totp/{issuer}:{account}` 在多租户下采用 `username@tenantCode`（单租户 `username`）防同库多租户认证器条目互相覆盖；
     - `ext_user_mfa_recovery` 核销走带条件原子更新 `UPDATE ext_user_mfa_recovery SET used = 1, used_time = ? WHERE id = ? AND tenant_id = ? AND user_id = ? AND used = 0`，影响行数 `0` 直接判并发双花失败。

### 2.4 双轨防爆破锁定、单开关自动联动与 `prod` 双切片守卫

- **决策**：
  1. **挑战自毁 + `mfa:<userId>` 防爆破双轨并轨**：在 `auth` 侧同时装配底座 `B54` `ChallengeTokenHelper`（单令牌 `VERIFY` `5m` / `SETUP` `10m`、`maxAttempts = 5` Lua 原子自毁）与 `AuthKernelSupport` 独立通道锁键 **`mfa:<userId>`**（与账密/OTP 隔离但共享客户端 IP 熔断）；每次验证失败同时递增两处计数，达账户/IP 锁阈值直抛 `101004` `LoginLockedException`，仅单令牌满 5 次销毁抛 `115002`，从根源封堵“重复一阶段登录刷新挑战令牌无限暴力穷举 TOTP”旁路；
  2. **单开关自动联动底座**：通过 `ExtAuthMfaEnvironmentPostProcessor` 仅当 `ateng.solid.ext.auth-mfa.enabled=true` 时以低优先级默认源联动开启 `ateng.boot.mfa.enabled=true`（扩展关闭时零干预下游 `biz-*`）；双切片分别装配 `ExtAuthMfaAuthProdFailFastGuard` 与 `ExtAuthMfaStorageProdFailFastGuard`，确保 `prod` 环境绝不退化为内存存储或缺少合法加密密钥。

### 2.5 多租户治理边界、管理台零 JOIN 台账与双轨前端 `login-challenge` 壳位

- **决策**：
  1. **`isTenantPackageGated() = false` 正交解耦**：确保启用 MFA 扩展后，登录挑战与个人中心 `profile-tab` 对全租户可用，避免与 `ALL_USERS` 强制策略产生死锁冲突；同时 `1000 系统管理` 下的 `54000 多因素认证`（`54000~54002`）继续受标准 `sys_menu` RBAC 与租户套餐菜单裁剪管控；
  2. **管理台已启用 MFA 台账视角 + 禁止自重置**：`54000` 列表直接以 `ext_user_mfa` 为主表按 `effectiveTenantId` 分页，批量经 `RemoteRecipientService#listUsersByIds` 回填账号/昵称/部门、经 `listActiveUserOptions` 支持有界关键字过滤，严格零跨模块 SQL JOIN；重置操作经 `RemotePermissionService#getRoleKeysByUserId` 阻止非超管越权重置 `super_admin`，禁止在管理台重置本人（引导走个人中心），落库后调用 `LoginHelper.logoutByLoginType` 强退目标用户全部在线会话；
  3. **个人中心高敏操作保留当前会话**：解绑与重生成恢复码支持“当前 TOTP 码”或“当前登录密码”二选一核验并受频控防爆破保护（命中强制策略禁止自助解绑），操作成功后保留本人当前会话在线，确保用户完整抄录新恢复码；
  4. **双轨前端新增第 5 核心壳位 `login-challenge`**：自研端与 VBen 端同步扩展 `SOLID_SLOT_TARGETS`（及插槽模式解析钩子 `useExtensionSlots` / `use-extension-slots`）支持 `login-challenge`，使登录页在不静态导入 `modules/ext-auth-mfa`、且保留顶部呼吸带锁定横幅与 `AdminProfileVO` 精简结构的前提下，对称承载验证码/恢复码切换、强制首绑扫码与恢复码保存确认流。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **登录期二阶段中断** | 仅在 `AuthPostAuthenticateHook` 抛出特殊业务码，或改用 `Sa-Token SafeMode` | 前者污染失败审计且导致前置钩子提前触发副作用；后者需先签发主令牌，存在跨端未完成 MFA 即持有有效会话的风险 |
| **强制首绑恢复码交付** | 新增 `POST /setup/confirm` 返回一次性 `finishToken`，确认后二次换票登录 | 引入额外的第三类临时票据与重放清理状态机，且仍需处理前端刷新吞票边界 |
| **跨切片 TOTP 验码位置** | 由 `cloud-auth` 经 Dubbo 拉回密文 `totp_secret` 并在 `cloud-auth` 解密验码 | 导致持久化加密密钥（`SOLID_CRYPTO_SECRET_KEY`）与真实用户密钥越过网络边界传播至认证壳 |
| **`ext_user_mfa` 状态设计** | 增加 `status`（`0` 待绑定 / `1` 已启用 / `2` 停用）枚举列 | 产生未完成绑定占坑脏行与状态漂移，取消冗余列并以“存在即启用、暂存放 Redis”使唯一索引语义零歧义 |
| **管理台 `54000` 列表** | 展示当前租户全量用户（含未绑定用户）并支持按绑定状态筛选 | 在严禁跨模块 SQL JOIN 与 `system-api` 零膨胀约束下，无法高效对“未绑定补集”执行分页检索 |
| **多租户套餐门禁** | `SolidExtensionDescriptor#isTenantPackageGated()` 返回 `true` | 一旦租户套餐未勾选 `54000` 菜单而平台开了 `ALL_USERS` 强制 MFA，将导致该租户用户既被强制又看不见个人中心页签 |
| **前端挑战载体** | 在 `login-extra` 中使用 Modal 弹窗或各端硬编码分支 | Modal 会遮挡宿主顶部 `101004` 锁定横幅；硬编码违反 `ext=off` 零耦合与 `--mode full` 零残留裁剪规范 |

---

## 4. 关联后果与约束

1. **对共享内核与现有模块**：`ateng-solid-common` 新增 `AuthChallengeEvaluator` 家族与 `AuthGrantHandler#isPrimaryLoginGrant()` 默认方法对所有现有授权模式（`password` / `ext-auth-otp` / `ext-auth-social`）100% 向后兼容；`AdminLoginVO` 增量字段默认 `false`/`null`/`[]` 不影响 `ext=off` 及既有登录契约。
2. **对底座联调与 `main` 锁版门禁**：`Spec 8A` 依赖上游 `ateng-boot` `B51`/`B53`/`B54`/`B61`（已合入 `dev` 并刷新本地 `1.2.2-SNAPSHOT`）与 `ateng-ui` `U24`/`U25`（已合入 `dev` 并刷新本地 Yalc）；`ateng-solid-admin-web-vben` 严守 [根仓 ADR-0010](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) 零引入 `@atengk/*`，直接复用内置 `antdv-next` `InputOTP` / `QRCode`。`dev` 分支允许携带联调版本推进全量编码与测试，合入 `main` 与发版前必须锁回底座正式版本。
3. **对脚手架物理裁剪**：三切片、2 个 Cloud 薄桥接、双路由、`AUTH_MFA_*` 围栏、双前端 `modules/ext-auth-mfa/` 目录及自研端按需接入的 `@atengk/barcode-vue` 依赖均纳入 `scripts/customize/extensions-manifest.mjs` 声明，保障 `--mode full` 下零残留净除。
