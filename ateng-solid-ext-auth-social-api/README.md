# ateng-solid-ext-auth-social-api 社交登录跨切片纯契约模块

> 一句话定位：Wave 2 第三方社交登录扩展（`ext-auth-social`）的纯 Java 远程契约与错误码边界层，独占 `113001 ~ 113012` 业务错误码段，零 Spring Web / MyBatis-Plus / Redis / Dubbo 注解与 ORM Entity 依赖，为 `ext-auth-social-auth`（认证协议切片）与 `ext-auth-social-storage`（绑定持久化切片）在单体与微服务双态同源装配之间提供对称解耦契约。

---

## 0. 对外契约与能力全景速查矩阵

| 契约类别 | 产物 / 入口 | 方法签名 / 编码范围 | 核心输入 / 输出与边界约定 | 消费与验证锚点 |
| :--- | :--- | :--- | :--- | :--- |
| 远程社交绑定契约 | [`RemoteSocialBindingService`](./src/main/java/io/github/atengk/solid/ext/auth/social/api/service/RemoteSocialBindingService.java) | `findByIdentity` / `bind` / `touchLoginSnapshot` | 全部方法返回裸 DTO 或 `void`，异常直接抛 `BusinessException`（禁 `Result<T>` 包装）；显式入参 `tenantId` 定界 | [`SocialBindingStorageAndMigrationTest`](../ateng-solid-ext-auth-social-storage/src/test/java/io/github/atengk/solid/ext/auth/social/storage/SocialBindingStorageAndMigrationTest.java)<br/>[`CloudSystemExtAuthSocialEnabledIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtAuthSocialEnabledIntegrationTest.java) |
| 绑定摘要传输模型 | [`SocialBindingDTO`](./src/main/java/io/github/atengk/solid/ext/auth/social/api/dto/SocialBindingDTO.java) | `id`, `tenantId`, `userId`, `providerKey`, `providerType`, `externalScope`, `externalUserId`, ... | 严格剥离 OAuth `accessToken` / `refreshToken` / `idToken`、`rawAttributes` 与联系隐私（手机号/邮箱），支持 Java 序列化 | [`SocialBindingDTO`](./src/main/java/io/github/atengk/solid/ext/auth/social/api/dto/SocialBindingDTO.java) |
| 绑定写入命令 | [`BindSocialAccountCommand`](./src/main/java/io/github/atengk/solid/ext/auth/social/api/command/BindSocialAccountCommand.java) | `tenantId`, `userId`, `providerKey`, `providerType`, `externalScope`, `externalUserId`, ... | 原子创建或同人幂等刷新绑定记录；同外部身份跨人抢绑抛 `113006`，同渠道已绑其他外部身份抛 `113007` | [`SocialAuthServiceGrantAndHookTest`](../ateng-solid-ext-auth-social-auth/src/test/java/io/github/atengk/solid/ext/auth/social/auth/SocialAuthServiceGrantAndHookTest.java) |
| 直登快照刷新命令 | [`TouchSocialLoginCommand`](./src/main/java/io/github/atengk/solid/ext/auth/social/api/command/TouchSocialLoginCommand.java) | `tenantId`, `bindingId`, `externalUsername`, `externalNickname`, `externalAvatar`, `lastLoginTime` | 社交直登成功后 best-effort 刷新展示快照与最近登录时间，仅做局部轻量字段刷新不阻断登录主链路 | [`SocialAuthGrantHandler`](../ateng-solid-ext-auth-social-auth/src/main/java/io/github/atengk/solid/ext/auth/social/auth/grant/SocialAuthGrantHandler.java) |
| 专属业务错误码 | [`ExtAuthSocialResultCode`](./src/main/java/io/github/atengk/solid/ext/auth/social/api/result/ExtAuthSocialResultCode.java) | `113001 ~ 113012`（段范围 `113000 ~ 113999`） | 实现底座 `IResultCode`，统一覆盖开关关闭、渠道不可用、回调白名单、state/票据失效、抢绑/重复与存储 Fail-Closed | [`ExtAuthSocialResultCode`](./src/main/java/io/github/atengk/solid/ext/auth/social/api/result/ExtAuthSocialResultCode.java) |

---

## 1. 模块定位与依赖边界

- **极简纯 Java 编译边界**：
  - 查阅 [`pom.xml`](./pom.xml) 可知，本模块仅依赖共享原语模块 `ateng-solid-common` 与编译期可选 `lombok`；
  - 严禁引入 Spring Web / MVC、MyBatis-Plus、JDBC、Redis、Dubbo、Reactive、`Result<T>` 包装或 ORM Entity；
  - 由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则与上游共享核边界统一守卫。
- **单源双装配围栏定位**：
  - 认证协议层 `ateng-solid-ext-auth-social-auth`、持久化层 `ateng-solid-ext-auth-social-storage` 以及 Cloud 双壳 `ateng-solid-cloud-auth` / `ateng-solid-cloud-system` 均以本模块作为唯一语义对齐点，由 `EXT:AUTH_SOCIAL_*` 围栏托管。

---

## 2. 核心协作拓扑

```mermaid
flowchart LR
    API["ateng-solid-ext-auth-social-api<br/>RemoteSocialBindingService (3方法)<br/>ExtAuthSocialResultCode (113001~113012)<br/>DTO / Command"]
    AUTH["ateng-solid-ext-auth-social-auth<br/>授权 · 回调 · 直登与绑定钩子"]
    STORAGE["ateng-solid-ext-auth-social-storage<br/>ext_user_social 持久层 · /bindings"]
    CAUTH["ateng-solid-cloud-auth<br/>ExtAuthSocialDubboReferenceConfiguration"]
    CSYS["ateng-solid-cloud-system<br/>RemoteSocialBindingDubboFacade"]

    AUTH -->|编译期依赖| API
    STORAGE -->|实现契约| API
    AUTH -.->|"单体: Spring 本地 Bean 直调"| STORAGE
    CAUTH -.->|"@DubboReference (interface 注册)"| API
    CSYS -.->|"@DubboService (Triple 暴露)"| STORAGE
```

---

## 3. 核心契约详析

### 3.1 `RemoteSocialBindingService` 方法契约

1. **`findByIdentity(Long tenantId, String providerKey, String externalScope, String externalUserId)`**：
   - 在显式 `tenantId` 租户定界内，按 `(providerKey, externalScope, externalUserId)` 精确查询未逻辑删除（`deleted = 0`）的活跃绑定；无作用域平台约定传空串 `""`（传 `null` 亦归一化为空串），未命中返回 `null`。
2. **`bind(BindSocialAccountCommand command)`**：
   - 优先按外部身份三元组判重：若已被同租户同用户绑定则执行**幂等展示快照刷新**并保持原始 `boundTime`；若已被同租户其他用户绑定则抛出 `113006 SOCIAL_ACCOUNT_ALREADY_BOUND`；
   - 再按 `(tenantId, userId, providerKey)` 校验当前用户在本渠道是否已绑其他外部身份，冲突则抛出 `113007 SOCIAL_CHANNEL_ALREADY_BOUND`；
   - 数据库双联合唯一约束冲突时按索引名直译 `113006` / `113007`，绝不在异常中止事务内二次发起 SQL 探测。
3. **`touchLoginSnapshot(TouchSocialLoginCommand command)`**：
   - 社交直登验证通过后按 `(tenantId, bindingId)` 更新 `externalUsername`、`externalNickname`、`externalAvatar` 与 `lastLoginTime`；消费端按 best-effort 调用，不因快照写入异常阻断正常登录。

### 3.2 `SocialBindingDTO` / Command 零敏感字段原则

- `SocialBindingDTO`、`BindSocialAccountCommand` 与 `TouchSocialLoginCommand` 仅承载 `providerKey`、`providerType`、归一化身份标识（`externalScope`、`externalUserId`、`externalUnionId`、`externalOpenId`）与展示快照（`externalUsername`、`externalNickname`、`externalAvatar`、`boundTime`、`lastLoginTime`）；
- **物理缺席**任何 OAuth `accessToken` / `refreshToken` / `idToken`、第三方 `rawAttributes` 与手机号/邮箱等敏感 PII 字段，防止经 Dubbo Triple 跨壳透传或日志意外落盘；
- `externalAvatar` 仅保留清洗后的 `http://` / `https://` URL，截断上限 `512` 字符。

---

## 4. 双态消费与边界约束

- **单体壳（`ateng-solid-bootstrap`）**：`SocialBindingStorageService` 直接注册为容器 Bean 满足 `RemoteSocialBindingService`，零代理序列化开销。
- **微服务双壳（`ateng-solid-cloud-auth` ➔ `ateng-solid-cloud-system`）**：
  - `cloud-auth` 通过 [`ExtAuthSocialDubboReferenceConfiguration`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/main/java/io/github/atengk/solid/cloud/auth/config/ExtAuthSocialDubboReferenceConfiguration.java) 条件引入 `@DubboReference(check = false)`（零 OAuth 密钥跨壳）；
  - `cloud-system` 通过 [`RemoteSocialBindingDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteSocialBindingDubboFacade.java) 以 `@DubboService(interfaceClass = RemoteSocialBindingService.class)` 委托本地存储服务并保持系统壳零 `ateng-boot-social` 依赖。

---

## 5. 错误码附录与关联文档

### 5.1 专属业务错误码（`ExtAuthSocialResultCode`，`113001 ~ 113012`）

| 状态码 | 枚举常量 | 触发切片 | 默认提示文案 |
| :---: | :--- | :--- | :--- |
| `113001` | `SOCIAL_EXTENSION_DISABLED` | `auth` | `社交登录扩展未启用` |
| `113002` | `SOCIAL_PROVIDER_UNAVAILABLE` | `auth` | `当前社交登录渠道不可用` |
| `113003` | `SOCIAL_REDIRECT_URI_INVALID` | `auth` | `授权回调或回跳地址不合法` |
| `113004` | `SOCIAL_STATE_INVALID` | `auth` | `授权状态已过期或无效，请重新发起授权` |
| `113005` | `SOCIAL_TICKET_INVALID` | `auth` | `社交登录或绑定凭证已失效，请重新授权` |
| `113006` | `SOCIAL_ACCOUNT_ALREADY_BOUND` | `storage` | `该第三方账号已被其他后台账号绑定` |
| `113007` | `SOCIAL_CHANNEL_ALREADY_BOUND` | `storage` | `当前账号已绑定该渠道的其他第三方账号，请先解绑` |
| `113008` | `SOCIAL_BINDING_NOT_FOUND` | `storage` | `未找到对应的社交账号绑定记录` |
| `113009` | `SOCIAL_BIND_PRINCIPAL_MISMATCH` | `auth` | `绑定会话主体与授权发起人不匹配，请重新发起绑定` |
| `113010` | `SOCIAL_STORE_UNAVAILABLE` | `auth` | `社交认证状态服务暂时不可用，请稍后重试` |
| `113011` | `SOCIAL_EXCHANGE_FAILED` | `auth` | `第三方平台授权校验失败，请稍后重试` |
| `113012` | `SOCIAL_SNAPSHOT_USER_REJECTED` | `auth` | `当前为第三方快照虚拟账号，请完成完整授权后再试` |

### 5.2 关联模块、验证矩阵与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 协议切片文档：[`ateng-solid-ext-auth-social-auth`](../ateng-solid-ext-auth-social-auth/README.md)
- 存储切片文档：[`ateng-solid-ext-auth-social-storage`](../ateng-solid-ext-auth-social-storage/README.md)
- 架构决策记录：[`ADR-0015`](../docs/adr/0015-ext-auth-social-three-slice-and-identity-architecture.md)
- 联合验收测试（纯契约模块随下游消费切片与启动壳联合编译与测试）：
  - [`SocialAuthServiceGrantAndHookTest`](../ateng-solid-ext-auth-social-auth/src/test/java/io/github/atengk/solid/ext/auth/social/auth/SocialAuthServiceGrantAndHookTest.java)
  - [`SocialBindingStorageAndMigrationTest`](../ateng-solid-ext-auth-social-storage/src/test/java/io/github/atengk/solid/ext/auth/social/storage/SocialBindingStorageAndMigrationTest.java)
  - [`ExtAuthSocialLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthSocialLifecycleAndApiIntegrationTest.java)
  - [`CloudAuthExtAuthSocialIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtAuthSocialIntegrationTest.java)
  - [`CloudSystemExtAuthSocialEnabledIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtAuthSocialEnabledIntegrationTest.java)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
