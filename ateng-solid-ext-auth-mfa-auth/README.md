# ateng-solid-ext-auth-mfa-auth 多因素认证无库协议切片

> 一句话定位：Wave 3 P0 多因素认证扩展（`ext-auth-mfa`）的**无数据库认证协议层**（`extensionId = "auth-mfa"`，端点 `/admin/ext/auth-mfa/setup/init` 与二阶段 `grantType = "mfa"`），零 JDBC / MyBatis-Plus / Flyway 依赖，可同时装配单体 `ateng-solid-bootstrap` 与微服务无库认证壳 `ateng-solid-cloud-auth`，仅通过 `RemoteMfaCredentialService` 远程调用持久化切片实现双阶段认证闭环。

---

## 0. 对外契约与能力全景速查矩阵

| 协议 / 端口类型 | 核心实现类 | 路由 / 标识 / SPI | 核心行为与边界 | 单元测试锚点 |
| :--- | :--- | :--- | :--- | :--- |
| 登录前能力描述符 | [`ExtAuthMfaAuthAutoConfiguration#extAuthMfaDescriptor`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/autoconfigure/ExtAuthMfaAuthAutoConfiguration.java) | `extensionId = "auth-mfa"`<br/>`exposeBeforeLogin = true`<br/>`isTenantPackageGated = false` | 向 `/admin/auth/login-config` 曝光非敏感 `{enforcePolicy, totpDigits, totpPeriodSeconds}`；固定免租户套餐门控以防与强制策略死锁 | [`MfaAuthSliceUnitTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/auth/MfaAuthSliceUnitTest.java) |
| 二阶段挑战评估器 | [`MfaAuthChallengeEvaluator`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/evaluator/MfaAuthChallengeEvaluator.java) | `AuthChallengeEvaluator`<br/>`order = HIGHEST_PRECEDENCE + 100` | 一阶段主凭据通过后先核查 `mfa:<userId>` `101004` 锁，再依已绑定（`VERIFY`）或策略命中（`SETUP`）决定短路签发挑战并封存 `preservedExtras` | [`MfaAuthSliceUnitTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/auth/MfaAuthSliceUnitTest.java) |
| 强制首绑幂等端点 | [`ExtAuthMfaSetupController`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/controller/ExtAuthMfaSetupController.java)<br/>[`ExtAuthMfaSetupService`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/service/ExtAuthMfaSetupService.java) | `POST /admin/ext/auth-mfa/setup/init`<br/>`@Anonymous` · `@RateLimiter` IP 30/60s | 仅放行有效 `SETUP` 挑战令牌，检查 `mfa:<userId>` 锁后幂等读写暂存开户密钥与 `otpauth://totp/`，重复刷新密钥不漂移且确认前零落库 | [`MfaAuthSliceUnitTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/auth/MfaAuthSliceUnitTest.java)<br/>[`CloudGatewayExtAuthMfaContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthMfaContractTest.java) |
| 二阶段登录授权处理器 | [`MfaAuthGrantHandler`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/grant/MfaAuthGrantHandler.java) | `grantType = "mfa"`<br/>`isPrimaryLoginGrant = false` | 从 `/admin/auth/login-config` `enabledGrantTypes` 隐身；承接 `VERIFY`（`totp` / `recovery_code`）与 `SETUP` 首绑激活，原子防重放/防爆破并还原 `preservedExtras` | [`MfaAuthSliceUnitTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/auth/MfaAuthSliceUnitTest.java) |
| 挑战与开户暂存仓库 | [`MfaChallengeStore`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/store/MfaChallengeStore.java) | `solid:ext:auth-mfa:challenge:`<br/>`solid:ext:auth-mfa:setup-secret:` | 包装底座 `ChallengeTokenHelper` 单令牌试错上限（默认 5 次）原子自毁并联动删除首绑暂存密钥；Redis 异常严格 Fail-Closed | [`MfaAuthSliceUnitTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/auth/MfaAuthSliceUnitTest.java) |
| 生产启动 Fail-Fast 守卫 | [`ExtAuthMfaAuthProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/guard/ExtAuthMfaAuthProdFailFastGuard.java) | `SmartInitializingSingleton` | `prod*` 环境开启 `ext-auth-mfa` 时硬拦截缺少 `StringRedisTemplate`、缺失 `MfaTemplate`、非法签发方或越界挑战时长/重试次数 | [`ExtAuthMfaAuthProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/guard/ExtAuthMfaAuthProdFailFastGuard.java) |

---

## 1. 模块定位与依赖边界

- **无库零持久层认证切片**：
  - 查阅 [`pom.xml`](./pom.xml) 可知，本模块仅依赖 `ateng-solid-common`、`ateng-solid-ext-auth-mfa-api` 与 `ateng-boot-{web,satoken,mfa}`；
  - 严禁依赖 `mybatis-plus`、`spring-jdbc`、`flyway` 或直接引用 `ateng-solid-ext-auth-mfa-storage`，所有持久化核验、激活落库与防重放推进全部经 `RemoteMfaCredentialService` 远程接口委托至存储切片；
  - 受 `@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-mfa", name = "enabled", havingValue = "true")` 守卫，关闭态对系统容器零 Bean 注入、零描述符曝光。
- **双端与双态零差异装配**：
  - 单体模式直接引入 `ateng-solid-bootstrap`；Cloud 模式装配于 `ateng-solid-cloud-auth`，经 [`ExtAuthMfaDubboReferenceConfiguration`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/main/java/io/github/atengk/solid/cloud/auth/config/ExtAuthMfaDubboReferenceConfiguration.java) 以 Dubbo Triple 跨壳调用 `cloud-system`。

---

## 2. 二阶段挑战与回流认证时序

```mermaid
sequenceDiagram
    autonumber
    participant Client as 管理端 (admin-web / vben)
    participant Auth as mfa-auth 协议切片<br/>(bootstrap / cloud-auth)
    participant Store as MfaChallengeStore<br/>(Redis / Bounded Memory)
    participant Storage as mfa-storage 存储切片<br/>(Local / Dubbo Triple)

    Client->>Auth: POST /admin/auth/login (一阶段 password / sms / email / social)
    Auth->>Auth: 主授权 Handler 认证通过 ➔ 执行 MfaAuthChallengeEvaluator
    Auth->>Storage: getStatus(tenantId, userId)
    alt exempt-grant-types 命中 或 (未绑定且策略不强制)
        Auth-->>Client: 直接执行后置钩子并签发 satoken-admin
    else 已绑定 (VERIFY) 或 未绑定命中策略 (SETUP)
        Auth->>Store: createChallenge(payload{preservedExtras}, maxAttempts=5, ttl)
        Auth-->>Client: mfaRequired=true, mfaSetupRequired, mfaChallengeToken (零 tokenValue)
        opt mfaSetupRequired = true (SETUP)
            Client->>Auth: POST /admin/ext/auth-mfa/setup/init {challengeToken}
            Auth->>Store: getOrCreateSetupSecret(challengeToken, ...) [同令牌幂等]
            Auth-->>Client: MfaSetupInitVO {secret, otpauthUri, digits=6, period=30}
        end
        Client->>Auth: POST /admin/auth/login (grantType="mfa", {challengeToken, method, code})
        Auth->>Storage: verifyTotp / verifyAndConsumeRecoveryCode / completeForcedSetup
        alt 验码失败
            Auth->>Store: recordFailureAndConsumeIfExhausted (第5次自毁并清setup-secret)
            Auth->>Auth: recordLoginFailure(lockKey = "mfa:<userId>") (达上限锁 101004)
            Auth-->>Client: 115003 / 115004 / 115005 / 115002 / 101004
        else 验码通过
            Auth->>Store: consume(challengeToken) & deleteSetupSecret
            Auth->>Auth: clearLoginFailure("mfa:<userId>") & 还原 preservedExtras (如 socialBindTicket)
            Auth-->>Client: 触发后置钩子 ➔ 签发 satoken-admin (+ 仅 SETUP 一次性下发 mfaRecoveryCodes)
        end
    end
```

---

## 3. 核心协议与防绕过机制

### 3.1 `MfaChallengeStore` 与同令牌幂等暂存

- **双重前缀隔离**：
  - 挑战载荷：`solid:ext:auth-mfa:challenge:<challengeToken>`，托管单令牌试错计数上限；
  - 强制首绑未激活密钥：`solid:ext:auth-mfa:setup-secret:<challengeToken>`（[`MfaSetupSecretPayload`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/store/MfaSetupSecretPayload.java)），在 `challengeToken` 被主动消费、`SETUP` 第 5 次试错耗尽自毁或 TTL 到期时联动销毁，确保确认扫码前数据库无任何半绑定脏行；
- **防刷新密钥漂移**：同一 `challengeToken` 在前端重绘或断网重试多次请求 `POST /admin/ext/auth-mfa/setup/init` 时，`getOrCreateSetupSecret` 返回完全一致的 `secret` 与 `otpauthUri`（多租户下账户标签自动格式化为 `username@tenantCode`）。

### 3.2 双轨防爆破锁（`mfa:<userId>`）与一阶段重入截断

- `MfaAuthGrantHandler` 使用独立锁定键 `mfa:<userId>` 记录二阶段错码失败次数，**严禁与主账号账密通道互相覆盖或污染**；
- `MfaAuthChallengeEvaluator` 在签发新 `challengeToken` 前强制调用 `authKernelSupport.assertNotLocked(..., "mfa:" + userId, clientIp)`：即便攻击者在二阶段触发 `101004` 后再次用正确密码/OTP 重试一阶段登录试图刷新新令牌，也会在签发前被即刻拦截。

### 3.3 `preservedExtras` 跨阶段安全还原与不回滚原则

- 一阶段评估短路时，核心仅将经白名单校验的可安全恢复参数（如 `socialBindTicket`）写入 `MfaChallengePayload.preservedExtras`（**绝不封存明文 `password` 或 `captchaCode`**）；
- 二阶段 `MfaAuthGrantHandler` 核验通过并消费挑战后，通过认证会话元数据 `_mfaRecoveredExtras` 还原参数交由 `AuthService#login` 透传给后置钩子（如 `SocialBindPostAuthenticateHook`）完成社交首登绑定；
- 若后置钩子因社交抢绑冲突（`113006` / `113007`）抛异常阻断，**安全优先绝不回滚已消费的 MFA 挑战令牌与 TOTP 防重放水位**。

---

## 4. 生产 Fail-Fast 守卫与 Gateway 白名单约束

- [`ExtAuthMfaAuthProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/guard/ExtAuthMfaAuthProdFailFastGuard.java) 在 `prod` / `production` / `prod-*` / `prod_*` 环境开启扩展时执行 6 项硬检查（任一失败直接阻断启动）：
  1. 存在 `StringRedisTemplate`（禁止挑战退化为单机内存）；
  2. 存在 `MfaTemplate`（禁止覆盖关闭 `ateng.boot.mfa.enabled`）；
  3. `ateng.solid.ext.auth-mfa.issuer` 非空白、不含 `:` 与 ASCII 控制字符；
  4. `challengeExpireSeconds` 位于 `[60, 900]`；
  5. `setupChallengeExpireSeconds` 位于 `[120, 1800]`；
  6. `challengeMaxAttempts` 位于 `[3, 10]`。
- **Cloud 网关双路由拆分**：`solid-ext-auth-mfa-setup`（`/admin/ext/auth-mfa/setup/**`，`order = 0`）独占路由至 `cloud-auth` 并列入网关与认证中心唯一匿名白名单；其余 `/admin/ext/auth-mfa/{personal,admin}/**` 由 `solid-ext-auth-mfa-manage`（`order = -10`）转发 `cloud-system` 并保持全鉴权保护。

---

## 5. 测试覆盖与关联文档

### 5.1 离线单测与 Cloud 契约覆盖（`MfaAuthSliceUnitTest` 共 5 用例）

| 测试文件 | 覆盖范围与断言方法 | 验证边界 |
| :--- | :--- | :--- |
| [`MfaAuthSliceUnitTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/auth/MfaAuthSliceUnitTest.java) | `shouldSelfDestructOnMaxAttemptsAndFailClosedOnRedisError`<br/>`shouldEvaluateExemptionsLocksAndThreeEnforcePoliciesAccurately`<br/>`shouldHandleVerifyAndSetupGrantsWithLockAndExtraRecovery`<br/>`shouldRejectNonSetupTokenAndGuardProductionPreconditions`<br/>`shouldAutoConfigureConditionallyAndExposeLoginDescriptorWithoutTenantPackageGate` | 5 次自毁联动清密钥与 Redis Fail-Closed、三档策略与 `exempt-grant-types`、VERIFY/SETUP 闭环与 `115004`/`101004`/`preservedExtras`、`/setup/init` 非 SETUP 拒绝与 6 项生产守卫、开关停用零注入与免套餐门控描述符 |
| [`CloudAuthExtAuthMfaIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtAuthMfaIntegrationTest.java) | Cloud 认证壳集成验证 | `@DubboReference` 引进 `RemoteMfaCredentialService`、无库隔离、`SA-SAME-TOKEN` `403` 防穿透 |
| [`CloudGatewayExtAuthMfaContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthMfaContractTest.java) | Cloud 网关路由与白名单契约验证 | 仅 `/setup/**` 匿名放行，`/{personal,admin}/**` 匿名返 `401` |

### 5.2 关联模块与设计文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 纯契约模块：[`ateng-solid-ext-auth-mfa-api`](../ateng-solid-ext-auth-mfa-api/README.md)
- 持久化切片：[`ateng-solid-ext-auth-mfa-storage`](../ateng-solid-ext-auth-mfa-storage/README.md)
- 架构决策记录：[`ADR-0016`](../docs/adr/0016-ext-auth-mfa-challenge-seam-and-three-slice.md)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
