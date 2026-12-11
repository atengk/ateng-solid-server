# ateng-solid-ext-auth-mfa-auth

无库多因素认证协议切片（端点前缀 `/admin/ext/auth-mfa/setup/**`，扩展标识 `auth-mfa`，无数据库、无 MyBatis 与 Flyway 依赖），同时服务单体 `ateng-solid-bootstrap` 与微服务无库认证壳 `ateng-solid-cloud-auth`。仅通过 `RemoteMfaCredentialService` 消费持久化切片能力。

## Language

**强制首绑态 (Forced MFA Setup)**:
当用户命中 `enforce-policy` 全局强制多因素认证策略但尚未存在有效绑定凭证时触发的特殊二阶段挑战形态，允许用户在不持有正式会话的前提下基于挑战令牌原地完成扫码绑定、领取一次性恢复码并合流签发管理端会话。
_Avoid_: 允许未绑定用户先拿正式令牌再引导去个人中心（绕过策略），或直接阻断报错造成无解死锁

**同时间步防重放 (Step Replay Guard)**:
记录用户最近一次成功核销的 TOTP 30 秒时间步高水位，拒绝同一时间周期内相同动态口令在容差窗口期内被二次消费的分布式防护机制。
_Avoid_: 允许同一组 6 位 TOTP 验证码在 30 秒有效期内被截获后二次重放登录

**双阶段互斥挑战状态机 (Two-Stage Mutually Exclusive Challenge)**:
由 `MfaChallengeStore` 维护的短时随机高熵挑战令牌（区分 `VERIFY` 与 `SETUP` 两阶段互斥标记与独立 TTL）；完成消费采用单次原子读取销毁，连续验码失败达到 `challenge-max-attempts` 时原子删除挑战与关联临时密钥并联动认证核 `101004` IP/账号防爆破。
_Avoid_: 允许 `SETUP` 挑战直接走验证码核销接口、跳过失败次数自毁限制，或未消费挑战即可重入签发会话

**无库登录前暴露与匿名限流端点 (Stateless Pre-Login & Setup Init)**:
通过 `SolidExtensionDescriptor`（`extensionId = "auth-mfa"`、`exposeBeforeLogin = true`，固定免租户套餐门控）仅暴露非敏感的 `enforcePolicy`、`totpDigits`、`totpPeriodSeconds`；匿名 `POST /admin/ext/auth-mfa/setup/init` 按客户端 IP 限流并严格校验 `SETUP` 阶段挑战归属与锁定状态后幂等签发临时 `otpauth://` 开户载荷。
_Avoid_: 在登录前元数据暴露任何密钥或策略细节、将 `auth-mfa` 纳入租户套餐开闭开关，或将匿名首绑初始化端点路由错配到系统服务

## Boundaries

- **挂载与路由（Cloud 双薄桥接）**：
  - `ateng-solid-cloud-auth` 挂载本切片与 `ExtAuthMfaDubboReferenceConfiguration`（`RemoteMfaCredentialService` 引用设置 `check = false, timeout = 3000, retries = 0`）。
  - Gateway 拆分双路由：`solid-ext-auth-mfa-manage`（`order = -10`）将 `/admin/ext/auth-mfa/{personal,admin}/**` 转发 `cloud-system`；`solid-ext-auth-mfa-setup`（`order = 0`）将 `/admin/ext/auth-mfa/setup/**` 转发 `cloud-auth` 并单独列入匿名白名单。
- **生产强守卫与脱敏**：`ExtAuthMfaAuthProdFailFastGuard` 在 `prod` 强制要求 Redis 挑战存储、合法 `issuer` 与参数边界及可用的 `RemoteMfaCredentialService`；全链路配置屏蔽 `challengeToken`、`mfaChallengeToken`、`totpCode`、`recoveryCode`、`totpSecret`、`verifyCode` 参数入审计日志。
