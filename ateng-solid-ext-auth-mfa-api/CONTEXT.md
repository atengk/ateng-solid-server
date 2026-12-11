# ateng-solid-ext-auth-mfa-api

多因素认证扩展纯契约边界模块（错误码段 `115000 ~ 115999`，配置前缀 `ateng.solid.ext.auth-mfa`），供无库认证协议切片（`ateng-solid-ext-auth-mfa-auth`）与有库持久化切片（`ateng-solid-ext-auth-mfa-storage`）解耦协同。仅依赖 `ateng-solid-common`，零数据库、零 Web 与零认证框架实现耦合。

## Language

**零密钥跨服契约 (Zero-Secret Remote Boundary)**:
以 `RemoteMfaCredentialService` 定义的 4 个细粒度远程动作契约（`getStatus`、`verifyTotp`、`verifyAndConsumeRecoveryCode`、`completeForcedSetup`），确保已落库 `totp_secret` 密文与恢复码慢哈希终身不跨出持久化切片进程边界，由持久化端就地核验并返回结构化结果（`MfaVerifyOutcomeDTO` / `CompleteForcedMfaSetupResultDTO`）。
_Avoid_: 在 RPC/Dubbo 接口暴露 `totpSecretCipher`、解密工具类或在无库认证节点缓存用户持久密钥

**全局 MFA 强制策略 (MfaEnforcePolicy)**:
由 `ateng.solid.ext.auth-mfa.enforce-policy` 声明的认证强制级别枚举，决定登录期二阶段挑战评估策略，并通过 `exempt-grant-types` 对特定一阶段主授权模式（如已配置豁免清单中的免挑战方式）放行。
_Avoid_: 硬编码特定登录模式豁免、或按租户套餐状态门控导致与全局强制策略相互死锁

**单开关联动收敛环境处理器 (ExtAuthMfaEnvironmentPostProcessor)**:
于 Spring `EnvironmentPostProcessor` 早期阶段将扩展总开关 `ateng.solid.ext.auth-mfa.enabled` 桥接至底座 `ateng.boot.mfa.enabled`（除非用户已显式配置 `ateng.boot.mfa.enabled` 或 `SOLID_EXT_AUTH_MFA_ENABLED`），避免底座自动装配在未启用扩展时无意激活。
_Avoid_: 跨服务开启不同配置状态的半装配部署（Cloud 生产由双切片 `FailFastGuard` 协同拦截）

## Boundaries

- **业务错误码（`ExtAuthMfaResultCode`）**：独占 `115001 ~ 115014`（号段 `115000 ~ 115999`），涵盖扩展未启用、挑战失效/自毁、动态码错误或同周期重放、恢复码无效、重复绑定/未绑定、绑定会话失效、强策禁自解绑、二次核验失败、管理台越权或自重置及频控锁定。
- **跨切片依赖**：仅依赖 `ateng-solid-common`；不依赖 `ateng-solid-system-api`、`ateng-boot-mfa` 或任何持久层模块。
