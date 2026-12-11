# ateng-solid-ext-auth-mfa-api 多因素认证跨切片纯契约模块

> 一句话定位：Wave 3 P0 多因素认证扩展（`ext-auth-mfa`）的纯 Java 远程契约、配置属性与环境桥接层，独占 `115000 ~ 115999` 业务错误码段，零 Spring Web / MyBatis-Plus / Redis / Dubbo 注解与 ORM Entity 依赖，为无库认证切片（`ateng-solid-ext-auth-mfa-auth`）与持久化切片（`ateng-solid-ext-auth-mfa-storage`）在单体与微服务双态同源装配间提供对称解耦契约。

---

## 0. 对外契约与能力全景速查矩阵

| 契约类别 | 产物 / 入口 | 方法签名 / 枚举 / 键值范围 | 核心输入 / 输出与边界约定 | 消费与验证锚点 |
| :--- | :--- | :--- | :--- | :--- |
| 远程 MFA 凭据契约 | [`RemoteMfaCredentialService`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/service/RemoteMfaCredentialService.java) | `getStatus` / `verifyTotp` / `verifyAndConsumeRecoveryCode` / `completeForcedSetup` | 返回裸 DTO，异常由调用方统一转为挑战计数与 `101004` 锁；严禁 `totp_secret` 密文与恢复码哈希跨进程外泄 | [`ExtAuthMfaApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/api/ExtAuthMfaApiAndEnvTest.java)<br/>[`MfaStorageAndMigrationTest`](../ateng-solid-ext-auth-mfa-storage/src/test/java/io/github/atengk/solid/ext/auth/mfa/storage/MfaStorageAndMigrationTest.java) |
| 跨切片校验与首绑指令 | [`VerifyTotpCommand`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/command/VerifyTotpCommand.java)<br/>[`VerifyRecoveryCodeCommand`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/command/VerifyRecoveryCodeCommand.java)<br/>[`CompleteForcedMfaSetupCommand`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/command/CompleteForcedMfaSetupCommand.java) | 显式 `tenantId` + `userId` + 动态口令/恢复码/未激活首绑密钥 | 全员实现 `Serializable` 并标注 Lombok `@ToString(exclude = ...)` 脱敏，杜绝密钥、动态码与恢复码明文进入日志 | [`MfaAuthGrantHandler`](../ateng-solid-ext-auth-mfa-auth/src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/grant/MfaAuthGrantHandler.java) |
| 状态与结构化结果 DTO | [`MfaUserStatusDTO`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/dto/MfaUserStatusDTO.java)<br/>[`MfaVerifyOutcomeDTO`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/dto/MfaVerifyOutcomeDTO.java)<br/>[`CompleteForcedMfaSetupResultDTO`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/dto/CompleteForcedMfaSetupResultDTO.java) | `enabled`/`boundTime`/`remainingRecoveryCodes`<br/>`verified`/`failureCode` | 二阶段验码失败时返回结构化 `MfaVerifyFailureCode` 而非直接抛错，避免 Dubbo 异常堆栈干扰认证域统一自毁与锁计数 | [`ExtAuthMfaApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/api/ExtAuthMfaApiAndEnvTest.java) |
| 策略与失败原因枚举 | [`MfaEnforcePolicy`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/enums/MfaEnforcePolicy.java)<br/>[`MfaVerifyFailureCode`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/enums/MfaVerifyFailureCode.java) | `OPTIONAL` / `SUPER_ADMIN_ONLY` / `ALL_USERS`<br/>`NONE` ~ `RECOVERY_CODE_INVALID` | `MfaEnforcePolicy#isEnforcedForRoles` 判断 `super_admin` 或全员强制态；失败枚举精确对应 `115003`/`115004`/`115005` 及 Fail-Closed | [`MfaAuthChallengeEvaluator`](../ateng-solid-ext-auth-mfa-auth/src/main/java/io/github/atengk/solid/ext/auth/mfa/auth/evaluator/MfaAuthChallengeEvaluator.java) |
| 单开关联动配置与环境处理器 | [`SolidExtAuthMfaProperties`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/properties/SolidExtAuthMfaProperties.java)<br/>[`ExtAuthMfaEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/env/ExtAuthMfaEnvironmentPostProcessor.java) | 前缀 `ateng.solid.ext.auth-mfa`<br/>`addLast` 兜底 `ateng.boot.mfa.enabled=true` & `replay.key-prefix=solid:mfa:replay:` | 仅扩展开启时向环境末尾注入底座启用标志；关闭态保持零干扰，允许二开业务模块 `biz-*` 独立装配 `ateng-boot-mfa` | [`META-INF/spring.factories`](./src/main/resources/META-INF/spring.factories)<br/>[`ExtAuthMfaApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/api/ExtAuthMfaApiAndEnvTest.java) |
| 专属业务错误码 | [`ExtAuthMfaResultCode`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/result/ExtAuthMfaResultCode.java) | `115001 ~ 115014`（14 项，段 `115000 ~ 115999`） | 实现底座 `IResultCode`，覆盖开关关闭、挑战失效、错码/重放、恢复码无效、绑定冲突、禁自助解绑、管理台自重置/超管保护与敏感频控 | [`ExtAuthMfaResultCode`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/result/ExtAuthMfaResultCode.java) |

---

## 1. 模块定位与依赖边界

- **极简纯 Java 编译边界**：
  - 查阅 [`pom.xml`](./pom.xml) 可知，本模块仅依赖共享原语模块 `ateng-solid-common` 与 Spring Boot（`@ConfigurationProperties` / `EnvironmentPostProcessor`）；
  - 严禁引入 Spring Web / MVC、MyBatis-Plus、JDBC、Redis、Dubbo、Reactive、`Result<T>` 包装或 ORM Entity；
  - 由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 19 条共享核守卫规则统一守护。
- **双切片语义锚点定位**：
  - 认证协议切片 `ateng-solid-ext-auth-mfa-auth`、持久化切片 `ateng-solid-ext-auth-mfa-storage` 以及 Cloud 双壳 `ateng-solid-cloud-auth` / `ateng-solid-cloud-system` 均以本模块作为唯一契约边界，由定制清单 `AUTH_MFA_*` 围栏统一托管。

---

## 2. 核心协作拓扑

```mermaid
flowchart LR
    API["ateng-solid-ext-auth-mfa-api<br/>RemoteMfaCredentialService (4方法)<br/>ExtAuthMfaResultCode (115001~115014)<br/>SolidExtAuthMfaProperties + EnvironmentPostProcessor"]
    AUTH["ateng-solid-ext-auth-mfa-auth<br/>MfaAuthChallengeEvaluator · MfaAuthGrantHandler<br/>POST /admin/ext/auth-mfa/setup/init"]
    STORAGE["ateng-solid-ext-auth-mfa-storage<br/>ext_user_mfa(_recovery) 持久层<br/>/personal/** · /admin/**"]
    CAUTH["ateng-solid-cloud-auth<br/>ExtAuthMfaDubboReferenceConfiguration"]
    CSYS["ateng-solid-cloud-system<br/>RemoteMfaCredentialDubboFacade"]

    AUTH -->|编译期依赖| API
    STORAGE -->|实现契约| API
    AUTH -.->|"单体: Spring 本地 Bean 直调"| STORAGE
    CAUTH -.->|"@DubboReference (interface 注册)"| API
    CSYS -.->|"@DubboService (Triple 暴露)"| STORAGE
```

---

## 3. 核心契约与配置详析

### 3.1 `RemoteMfaCredentialService` 跨切片四方法契约

1. **`getStatus(Long tenantId, Long userId)`**：
   - 在显式 `tenantId` 租户定界内查询用户是否存在 `deleted = 0` 的 `ext_user_mfa` 记录，未启用时固定返回 `MfaUserStatusDTO.disabled()`（绝不返回 `null`）；仅输出 `enabled`、`boundTime` 与 `remainingRecoveryCodes`，零密钥或哈希透出。
2. **`verifyTotp(VerifyTotpCommand command)`**：
   - 在持久化切片就地解密 `totp_secret`、调用底座 `MfaTemplate` 按固化参数核验 TOTP 并推进防重放高水位与刷新 `last_verified_time`；返回 `MfaVerifyOutcomeDTO`（含 `verified`、`failureCode` 与 `remainingRecoveryCodes`）。
3. **`verifyAndConsumeRecoveryCode(VerifyRecoveryCodeCommand command)`**：
   - 在持久化切片就地对 `ext_user_mfa_recovery` 未核销行逐条匹配慢哈希并执行单次条件更新（`used = 0 -> 1`）防止并发双花；匹配失败返回 `MfaVerifyFailureCode.RECOVERY_CODE_INVALID`。
4. **`completeForcedSetup(CompleteForcedMfaSetupCommand command)`**：
   - 仅用于 `ALL_USERS` / `SUPER_ADMIN_ONLY` 强制首绑阶段：就地用传入未激活 `totpSecret` 验码并抢占防重放高水位，成功后同事务加密写入 `ext_user_mfa` 并签发 8 组一次性恢复码，在 [`CompleteForcedMfaSetupResultDTO`](./src/main/java/io/github/atengk/solid/ext/auth/mfa/api/dto/CompleteForcedMfaSetupResultDTO.java) 仅返回这一次明文列表。

### 3.2 `SolidExtAuthMfaProperties` 全量配置项 (`ateng.solid.ext.auth-mfa`)

| 属性键名 | 类型 / 默认值 | 说明与约束边界 |
| :--- | :--- | :--- |
| `enabled` | `boolean` / `false` | 扩展总开关；开启时由 `ExtAuthMfaEnvironmentPostProcessor` 兜底联动 `ateng.boot.mfa.enabled=true` |
| `enforcePolicy` | `MfaEnforcePolicy` / `OPTIONAL` | 全局策略：`OPTIONAL`（用户自愿）、`SUPER_ADMIN_ONLY`（仅强管 `super_admin`）、`ALL_USERS`（全员强制首绑，禁自助解绑） |
| `exemptGrantTypes` | `List<String>` / `[]` | 豁免二阶段 MFA 挑战的一阶段主授权模式编码列表（大小写不敏感匹配） |
| `issuer` | `String` / `"Ateng Solid"` | TOTP `otpauth://` 签发方名称，`requireValidIssuer()` 严格禁止冒号 `:` 与 ASCII 控制字符 |
| `challengeExpireSeconds` | `int` / `300` | `VERIFY` 挑战令牌有效期秒数，生产守卫强约束 `[60, 900]` |
| `setupChallengeExpireSeconds` | `int` / `600` | `SETUP` 强制首绑与个人中心绑定令牌有效期秒数，生产守卫强约束 `[120, 1800]` |
| `challengeMaxAttempts` | `int` / `5` | 单挑战/绑定令牌最大允许失败次数，生产守卫强约束 `[3, 10]` |
| `inMemoryMaxEntries` | `int` / `10000` | 非生产无 Redis 时单机挑战与绑定令牌有界容量上限 |
| `sensitiveOpMaxAttempts` | `int` / `5` | 个人中心解绑或重生成恢复码在滑窗内最大允许核验失败次数 |
| `sensitiveOpLockSeconds` | `int` / `900` | 个人中心高敏操作试错超限锁定秒数（15 分钟） |

### 3.3 `ExtAuthMfaEnvironmentPostProcessor` 单开关联动桥接

- 注册于 [`META-INF/spring.factories`](./src/main/resources/META-INF/spring.factories)，执行顺序 `Ordered.LOWEST_PRECEDENCE - 20`；
- 仅当 `ateng.solid.ext.auth-mfa.enabled=true` 时向 `ConfigurableEnvironment.getPropertySources().addLast(...)` 追加属性源 `atengSolidExtAuthMfaDefaults`，注入 `ateng.boot.mfa.enabled=true` 与 `ateng.boot.mfa.replay.key-prefix=solid:mfa:replay:`（最低优先级允许 YAML 或环境变量显式覆盖底座细节）；
- 当扩展关闭或未配置时完全不插入属性源，确保下游二开模块（`biz-*`）可独立装配 `ateng-boot-mfa`。

---

## 4. 双态消费与边界约束

- **单体壳（`ateng-solid-bootstrap`）**：`MfaCredentialStorageService` 直接注册为容器 Bean 满足 `RemoteMfaCredentialService`，零代理序列化开销。
- **微服务双壳（`ateng-solid-cloud-auth` ➔ `ateng-solid-cloud-system`）**：
  - `cloud-auth` 通过 [`ExtAuthMfaDubboReferenceConfiguration`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/main/java/io/github/atengk/solid/cloud/auth/config/ExtAuthMfaDubboReferenceConfiguration.java) 注册 `ReferenceBean<RemoteMfaCredentialService>`（`check = false`）；
  - `cloud-system` 通过 [`RemoteMfaCredentialDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteMfaCredentialDubboFacade.java) 以 `@DubboService` 委托本地存储实现，未开启扩展时抛出 `115001`。

---

## 5. 错误码附录与关联文档

### 5.1 专属业务错误码（`ExtAuthMfaResultCode`，`115001 ~ 115014`）

| 状态码 | 枚举常量 | 触发切片 | 默认提示文案 |
| :---: | :--- | :--- | :--- |
| `115001` | `MFA_EXTENSION_DISABLED` | `api` / `auth` / `cloud-system` | `多因素认证服务未启用` |
| `115002` | `MFA_CHALLENGE_INVALID` | `auth` | `多因素认证挑战已失效或过期，请重新登录` |
| `115003` | `MFA_TOTP_CODE_INVALID` | `auth` / `storage` | `动态验证码错误或已过期` |
| `115004` | `MFA_TOTP_CODE_REPLAYED` | `auth` | `当前周期验证码已使用，请等待下一个动态码` |
| `115005` | `MFA_RECOVERY_CODE_INVALID` | `auth` | `恢复码无效或已被使用` |
| `115006` | `MFA_ALREADY_BOUND` | `storage` | `当前账号已启用多因素认证，请勿重复绑定` |
| `115007` | `MFA_NOT_BOUND` | `storage` | `当前账号尚未启用多因素认证` |
| `115008` | `MFA_BIND_SESSION_INVALID` | `storage` | `绑定会话已失效，请重新获取二维码` |
| `115009` | `MFA_SELF_UNBIND_FORBIDDEN` | `storage` | `当前安全策略要求强制开启多因素认证，禁止自助解绑` |
| `115010` | `MFA_SECONDARY_VERIFY_FAILED` | `storage` | `二次安全验证未通过，请核对后重试` |
| `115011` | `MFA_ADMIN_SELF_RESET_FORBIDDEN` | `storage` | `不能在管理台重置本人多因素认证，请前往个人中心操作` |
| `115012` | `MFA_ADMIN_RESET_SUPER_ADMIN_FORBIDDEN` | `storage` | `无权重置平台超级管理员的多因素认证` |
| `115013` | `MFA_TARGET_USER_NOT_FOUND` | `storage` | `目标用户不存在或不在当前租户作用域内` |
| `115014` | `MFA_SENSITIVE_OP_LOCKED` | `storage` | `安全校验失败次数过多，请稍后再试` |

### 5.2 离线单测覆盖（`ExtAuthMfaApiAndEnvTest` 共 4 用例）

| 测试文件 | 覆盖范围与断言方法 | 验证边界 |
| :--- | :--- | :--- |
| [`ExtAuthMfaApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/auth/mfa/api/ExtAuthMfaApiAndEnvTest.java) | `shouldStayWithinDesignatedErrorCodeSegment`<br/>`shouldImplementSerializableAndMaskSensitiveFieldsInToString`<br/>`shouldEvaluateEnforcePolicyAndValidateIssuer`<br/>`shouldLinkBootMfaOnlyWhenEnabledAndAvoidSuppressingDownstreamWhenDisabled` | `115000~115999` 唯一非空校验、`toString()` 零密钥/恢复码泄露、三档策略角色判定、单开关环境处理器 `addLast` 优先级隔离 |

### 5.3 关联模块与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 认证协议切片：[`ateng-solid-ext-auth-mfa-auth`](../ateng-solid-ext-auth-mfa-auth/README.md)
- 持久化切片：[`ateng-solid-ext-auth-mfa-storage`](../ateng-solid-ext-auth-mfa-storage/README.md)
- 架构决策记录：[`ADR-0016`](../docs/adr/0016-ext-auth-mfa-challenge-seam-and-three-slice.md)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
