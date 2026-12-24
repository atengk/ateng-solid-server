# ateng-solid-ext-member-auth C 端会员无库认证切片

本模块是 `ext-member`（C 端会员底座与多端认证）的**无数据库、零 ORM、零微信密钥持久化认证协议切片**；负责挂载 `/app/auth/**` 全部 7 个 C 端认证端点、签发独立 `satoken-app` 长会话（默认 7 天、`-1s` 永不静默冻结）、承载短信验证码生成/限流/核销状态机，并在生产环境执行模拟登录双锁、Redis 强制装配与合规短信渠道 Fail-Fast 守卫。

---

## 0. 对外契约与能力全景速查矩阵

| 能力维度 | 核心组件 | 路径 / 职责 | 鉴权与隔离约束 | 对应测试锚点 |
| :--- | :--- | :--- | :--- | :--- |
| C 端认证 7 端点控制器 | [`MemberAuthController`](./src/main/java/io/github/atengk/solid/ext/member/auth/controller/MemberAuthController.java) | `GET /app/auth/boot-config`（`@Anonymous`）<br/>`GET /app/auth/tenants`（`@Anonymous`）<br/>`POST /app/auth/wx-mp/login`（`@Anonymous`）<br/>`POST /app/auth/sms/send`（`@Anonymous`）<br/>`POST /app/auth/sms/login`（`@Anonymous`）<br/>`POST /app/auth/mock/login`（`@Anonymous`）<br/>`POST /app/auth/logout`（`@SaCheckLogin(type="app")`） | 严禁类级标注 `@Anonymous`，每个端点必须显式声明 `@Anonymous` 或 `@SaCheckLogin`（`ArchitectureGuardTest` 规则 35）；仅当 `ateng.solid.ext.member.enabled=true` 时挂载 | [`CloudAuthExtMemberIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtMemberIntegrationTest.java)<br/>[`ExtMemberMonolithIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtMemberMonolithIntegrationTest.java) |
| 会话签发服务 | [`MemberSessionService`](./src/main/java/io/github/atengk/solid/ext/member/auth/service/MemberSessionService.java) | 签发 `loginType = "app"`（`satoken-app`）会话 | 写入 `token-timeout`（默认 `7d`）与 `active-timeout`（默认 `-1`）；跨网关生效依赖四壳 `sa-token.dynamic-active-timeout: true` | [`MemberAuthServiceAndGuardTest`](./src/test/java/io/github/atengk/solid/ext/member/auth/MemberAuthServiceAndGuardTest.java) |
| 短信发码与登录服务 | [`MemberSmsAuthService`](./src/main/java/io/github/atengk/solid/ext/member/auth/service/MemberSmsAuthService.java)<br/>[`MemberSmsSender`](./src/main/java/io/github/atengk/solid/ext/member/auth/sender/MemberSmsSender.java)<br/>[`AtengSmsTemplateMemberSmsSender`](./src/main/java/io/github/atengk/solid/ext/member/auth/sender/AtengSmsTemplateMemberSmsSender.java) | 前置停用号拦截、冷却与频控、验证码核销及发信失败回滚 | 非生产 `dev-log-only` 仅打印日志；发信失败回滚验证码但不退还频控配额防刷 | [`MemberAuthServiceAndGuardTest`](./src/test/java/io/github/atengk/solid/ext/member/auth/MemberAuthServiceAndGuardTest.java) |
| 短信验证码存储实现 | [`RedisMemberSmsOtpStore`](./src/main/java/io/github/atengk/solid/ext/member/auth/store/RedisMemberSmsOtpStore.java)<br/>[`InMemoryMemberSmsOtpStore`](./src/main/java/io/github/atengk/solid/ext/member/auth/store/InMemoryMemberSmsOtpStore.java) | 实现 `MemberSmsOtpStore` 接口 | 有 `StringRedisTemplate` 时优先走 Redis Lua 原子状态机并 Fail-Closed；无 Redis 离线态降级为有界内存 LRU 实现（默认 `10000` 条） | [`MemberSmsOtpStoreTest`](./src/test/java/io/github/atengk/solid/ext/member/auth/MemberSmsOtpStoreTest.java) |
| 生产启动 Fail-Fast 守卫 | [`ExtMemberAuthProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/member/auth/guard/ExtMemberAuthProdFailFastGuard.java) | `SmartInitializingSingleton` | `prod` 且启用态强校：模拟登录双锁死、必有 Redis 与禁内存实现、短信开启时禁 `dev-log-only`/`mock`/沙箱且必填 `template-id` | [`MemberAuthServiceAndGuardTest`](./src/test/java/io/github/atengk/solid/ext/member/auth/MemberAuthServiceAndGuardTest.java) |
| 自动装配入口 | [`ExtMemberAuthAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/member/auth/autoconfigure/ExtMemberAuthAutoConfiguration.java) | `@ConditionalOnProperty(prefix="ateng.solid.ext.member", name="enabled", havingValue="true")` | **不注册** `SolidExtensionDescriptor`（由 `ext-member-storage` 唯一注册，防单体双注册冲突） | [`CloudAuthExtMemberIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtMemberIntegrationTest.java) |

---

## 1. 模块定位与依赖边界

- **严格无库纯度**：查阅 [`pom.xml`](./pom.xml) 可知，本模块仅依赖 `ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-member-api` 及 Web/Sa-Token/可选 `ateng-boot-sms`；受 `ArchitectureGuardTest` 规则 34 与 `CloudAuthArchitectureGuardTest` 双重守护，**严禁依赖 ORM/JDBC/Flyway、`ateng-boot-wechat-mp` 与 `ateng-solid-ext-member-storage`**。
- **双宿主装配**：
  - 单体模式挂入 `ateng-solid-bootstrap`，进程内直连 `RemoteMemberAuthServiceImpl` 与 `RemoteTenantServiceImpl`；
  - Cloud 微服务模式挂入 `ateng-solid-cloud-auth`，经由 [`ExtMemberDubboReferenceConfiguration`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/main/java/io/github/atengk/solid/cloud/auth/config/ExtMemberDubboReferenceConfiguration.java) 以 Dubbo `ReferenceBean<RemoteMemberAuthService>`（`check = false`）远程委托至 `cloud-system`。

```mermaid
sequenceDiagram
    autonumber
    actor MP as 微信小程序 / H5
    participant GW as Cloud Gateway<br/>(solid-ext-member-app-auth)
    participant Auth as cloud-auth / bootstrap<br/>(ext-member-auth)
    participant Sys as cloud-system / storage<br/>(RemoteMemberAuthService)

    MP->>GW: POST /app/auth/wx-mp/login (X-Mp-App-Id, X-Tenant-Id)
    GW-->>Auth: 放行 6 项匿名认证路径 (C26 仅对 /app/** 透传 X-Tenant-Id)
    Auth->>Sys: 远程调用 loginByWechatMp (仅传 jsCode/phoneCode, 零密钥出境)
    Sys-->>Auth: 返回 MemberLoginResultDTO (tenantId, memberId, nickname...)
    Auth->>Auth: MemberSessionService 签发 satoken-app (7d / active=-1)
    Auth-->>MP: 返回 MemberLoginVO (token, memberInfo)
```

---

## 2. 生产启动 Fail-Fast 守卫细则

[`ExtMemberAuthProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/member/auth/guard/ExtMemberAuthProdFailFastGuard.java) 在 `prod`/`production`/`prod-*`/`prod_*` 且 `ateng.solid.ext.member.enabled=true` 时拦截以下高危状态（抛出 `IllegalStateException` 阻断启动）：

1. `mock-login-enabled` 或 `allow-mock-in-prod` 任一为 `true`；
2. 缺失 `StringRedisTemplate` 或回落为 `InMemoryMemberSmsOtpStore`；
3. 开启 `sms.enabled=true` 时，`sms.dev-log-only=true`、`sms.template-id` 为空、缺失 `SmsTemplate`、有效短信渠道为空或为 `mock`、`ateng.boot.sms.allow-mock-in-prod=true`，或 `ateng.boot.sms.sandbox.{enabled,log-only}` 任一为 `true`。

---

## 3. 边界与已知约束

- `POST /app/auth/logout` **不在**网关 `exclude-paths` 内（保持登录态鉴权），须携带有效 `satoken-app` 注销。
- 短信发送失败执行验证码回滚时**不退还**小时/日频控配额，避免攻击者利用上游异常无限触发短信网关调用。
- 在 `ext-member-auth` 中无法直接访问会员表，手机号停用前置校验通过 `RemoteMemberAuthService#isPhoneDisabled` 委托存储切片完成。

---

## 4. 测试锚点与关联索引

### 4.1 自动化测试矩阵（注：按 `/implement-fast` 尚未运行测试运行器，待全量门禁执行）

| 测试类 | 测试方法 | 验证职责 |
| :--- | :--- | :--- |
| [`MemberSmsOtpStoreTest`](./src/test/java/io/github/atengk/solid/ext/member/auth/MemberSmsOtpStoreTest.java) | `inMemoryShouldIsolateScenesTenantsAndConsumeOnce`<br/>`inMemoryShouldFreezeAfterMaxAttempts`<br/>`inMemoryRollbackShouldNotRefundRateLimitQuota`<br/>`inMemoryShouldEvictEldestBeyondMaxEntries`<br/>`redisStoreShouldMapLuaStatesAndFailClosed` | 覆盖场景/租户隔离、单次消费、试错冻结、失败回滚不退配额、LRU 淘汰与 Redis Lua Fail-Closed 映射 |
| [`MemberAuthServiceAndGuardTest`](./src/test/java/io/github/atengk/solid/ext/member/auth/MemberAuthServiceAndGuardTest.java) | `smsAuthServiceShouldEnforcePreconditions`<br/>`smsAuthServiceShouldHandleDevLogRollbackAndLogin`<br/>`prodFailFastGuardShouldCoverAllChecks` | 覆盖发码前置校验、`dev-log-only` 模拟/失败回滚/登录签发及全部生产 Fail-Fast 检查分支 |
| [`CloudAuthExtMemberIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtMemberIntegrationTest.java) | Cloud 认证壳装配验证 | 验证 `cloud-auth` 挂载、微信底座抑制、`EXT:MEMBER_CFG` 围栏与零存储依赖 |

```bash
# 仅运行本认证切片模块离线单测（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-member-auth test -B -nsu
```

### 4.2 关联模块与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 纯契约切片：[`ateng-solid-ext-member-api`](../ateng-solid-ext-member-api/README.md)
- 持库与微信托管切片：[`ateng-solid-ext-member-storage`](../ateng-solid-ext-member-storage/README.md)
- 架构决策记录：[`ADR-0028`](../docs/adr/0028-ext-member-architecture.md)
- 后端总览与索引：[`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
