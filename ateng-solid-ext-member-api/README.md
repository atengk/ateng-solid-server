# ateng-solid-ext-member-api C 端会员底座跨切片纯契约模块

本模块是 `ext-member`（C 端会员底座与多端认证）在双态（单体 `bootstrap` 与分布式 `ateng-cloud`）共享业务内核下的**零密钥纯 Java 契约、属性、场景枚举、短信存储抽象与前置环境联动模块**；严禁引入 Spring Web、MyBatis-Plus、JDBC、Redis、Flyway、Dubbo 注解及 `ateng-boot-wechat-mp` 依赖，面向认证协议切片（`ext-member-auth`）、持库存储切片（`ext-member-storage`）与下游扩展（如 `ext-mall`）提供统一抽象边界。

---

## 0. 对外契约与能力全景速查矩阵

| 能力维度 | 核心类型 | 契约定位 / 键域 | 设计约束与安全红线 | 对应实现 / 测试锚点 |
| :--- | :--- | :--- | :--- | :--- |
| 认证委托远程契约 | [`RemoteMemberAuthService`](./src/main/java/io/github/atengk/solid/ext/member/api/service/RemoteMemberAuthService.java) | 5 个远程方法 | 物理隔离微信 `appSecret` 与瞬时 `session_key` 不跨服出境，面向无库 `ext-member-auth` 提供路由引导、微信/短信/模拟登录与停用号拦截 | [`RemoteMemberAuthServiceImpl`](../ateng-solid-ext-member-storage/src/main/java/io/github/atengk/solid/ext/member/storage/service/RemoteMemberAuthServiceImpl.java)<br/>[`RemoteMemberAuthDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteMemberAuthDubboFacade.java) |
| 只读会员查询契约 | [`RemoteMemberService`](./src/main/java/io/github/atengk/solid/ext/member/api/service/RemoteMemberService.java) | 4 个只读方法 | 面向下游商城与支付等扩展返回裸 DTO（严禁 `Result<T>` 或实体），支持批量防 N+1 查询与 OpenID 定向检索 | [`RemoteMemberServiceImpl`](../ateng-solid-ext-member-storage/src/main/java/io/github/atengk/solid/ext/member/storage/service/RemoteMemberServiceImpl.java)<br/>[`RemoteMemberDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteMemberDubboFacade.java) |
| 跨切片命令与零密钥 DTO | [`ResolveMemberBootConfigCommand`](./src/main/java/io/github/atengk/solid/ext/member/api/command/ResolveMemberBootConfigCommand.java)<br/>[`WechatMpLoginCommand`](./src/main/java/io/github/atengk/solid/ext/member/api/command/WechatMpLoginCommand.java)<br/>[`SmsMemberLoginCommand`](./src/main/java/io/github/atengk/solid/ext/member/api/command/SmsMemberLoginCommand.java)<br/>[`MockMemberLoginCommand`](./src/main/java/io/github/atengk/solid/ext/member/api/command/MockMemberLoginCommand.java)<br/>[`MemberBootConfigDTO`](./src/main/java/io/github/atengk/solid/ext/member/api/dto/MemberBootConfigDTO.java)<br/>[`MemberLoginResultDTO`](./src/main/java/io/github/atengk/solid/ext/member/api/dto/MemberLoginResultDTO.java)<br/>[`MemberSummaryDTO`](./src/main/java/io/github/atengk/solid/ext/member/api/dto/MemberSummaryDTO.java)<br/>[`MemberIdentityDTO`](./src/main/java/io/github/atengk/solid/ext/member/api/dto/MemberIdentityDTO.java) | 全员实现 `Serializable` | `jsCode`、`phoneCode` 等敏感字段禁止进入 `toString()` 明文；所有远程载荷严禁携带 `appSecret` 与 `session_key` | [`MemberApiContractUnitTest`](./src/test/java/io/github/atengk/solid/ext/member/api/MemberApiContractUnitTest.java) |
| 短信验证码抽象与键空间 | [`MemberSmsOtpStore`](./src/main/java/io/github/atengk/solid/ext/member/api/store/MemberSmsOtpStore.java)<br/>[`MemberSmsKeys`](./src/main/java/io/github/atengk/solid/ext/member/api/store/MemberSmsKeys.java)<br/>[`MemberSmsScene`](./src/main/java/io/github/atengk/solid/ext/member/api/enums/MemberSmsScene.java)<br/>[`MemberSmsVerifyStatus`](./src/main/java/io/github/atengk/solid/ext/member/api/enums/MemberSmsVerifyStatus.java) | 场景隔离键域 | 按租户、场景与手机号物理隔离验证码及冷却/限流计数，支持认证壳读写核销与存储壳只读共享 Redis 核销解耦 | [`MemberApiContractUnitTest`](./src/test/java/io/github/atengk/solid/ext/member/api/MemberApiContractUnitTest.java)<br/>[`MemberSmsOtpStoreTest`](../ateng-solid-ext-member-auth/src/test/java/io/github/atengk/solid/ext/member/auth/MemberSmsOtpStoreTest.java) |
| 强类型配置属性 | [`SolidExtMemberProperties`](./src/main/java/io/github/atengk/solid/ext/member/api/properties/SolidExtMemberProperties.java) | `ateng.solid.ext.member.*` | 定义总开关、模拟登录双锁、公开门店列表防枚举、7 天/`-1s` 长会话、短信频控水位与 2MB 头像字节上限 | [`MemberApiContractUnitTest`](./src/test/java/io/github/atengk/solid/ext/member/api/MemberApiContractUnitTest.java) |
| 微信与共享发信环境推导 | [`ExtMemberEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/member/api/env/ExtMemberEnvironmentPostProcessor.java) | `META-INF/spring.factories` | 压制 `ateng.boot.wechat.mp.enabled`（`matchIfMissing=true`）、锁定 `fallback-to-default=false` 与环境前缀 `token.key-prefix`，并与 `auth-otp` / `message` 执行 `ateng.boot.sms.enabled` 三方布尔 OR 推导 | [`ExtMemberEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/member/api/env/ExtMemberEnvironmentPostProcessorTest.java) |
| 专属业务错误码 | [`ExtMemberResultCode`](./src/main/java/io/github/atengk/solid/ext/member/api/result/ExtMemberResultCode.java) | `127001 ~ 127023`（段 `127000~127999`） | 实现 `IResultCode`，完整覆盖会员状态、手机号冲突、终端应用、微信接口、短信频控、模拟登录与公开列表门控 | [`ResultCodeSegmentTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ResultCodeSegmentTest.java) |

---

## 1. 模块定位与依赖边界

- **极简纯契约约束**：查阅 [`pom.xml`](./pom.xml) 可知，本模块受 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 33 守护，严禁依赖 `org.springframework.web`、`com.baomidou`、`org.springframework.data.redis`、`org.flywaydb`、`javax.sql`、`org.springframework.jdbc`、`jakarta.persistence`、`org.apache.dubbo`、Servlet API、`io.github.atengk.boot.wechat` 及任何其他业务扩展模块。

```mermaid
flowchart LR
    API["ateng-solid-ext-member-api<br/>(纯契约 · 属性 · 场景 · 环境推导 · 127xxx)"]
    AUTH["ateng-solid-ext-member-auth<br/>(无库认证切片 · /app/auth/**)"]
    STORAGE["ateng-solid-ext-member-storage<br/>(持库与微信托管 · /app/member & /admin/ext/member)"]
    CAUTH["ateng-solid-cloud-auth<br/>(ReferenceBean<RemoteMemberAuthService>)"]
    CSYS["ateng-solid-cloud-system<br/>(双 @DubboService 门面)"]

    AUTH -->|"消费认证契约与短信抽象"| API
    STORAGE -->|"实现双远程契约与只读存储"| API
    CAUTH -.->|"Dubbo 3 Triple 远程代理"| API
    CSYS -.->|"Dubbo 门面委托存储实现"| API
```

---

## 2. 核心配置属性与环境推导详解

### 2.1 [`SolidExtMemberProperties`](./src/main/java/io/github/atengk/solid/ext/member/api/properties/SolidExtMemberProperties.java) 属性矩阵（前缀 `ateng.solid.ext.member`）

| 属性路径 | 类型 | 默认值 | 说明与边界校验 |
| :--- | :--- | :--- | :--- |
| `enabled` | `boolean` | `false` | 扩展总开关（关闭时不挂载端点、迁移与微信客户端装配） |
| `mock-login-enabled` | `boolean` | `false` | 非生产环境模拟登录开关 |
| `allow-mock-in-prod` | `boolean` | `false` | 生产环境模拟登录熔断开关（生产须永久保持 `false`） |
| `allow-public-tenant-list` | `boolean` | `false` | 是否开放匿名 `GET /app/auth/tenants`（默认关闭防 SaaS 租户枚举） |
| `token-timeout` | `Duration` | `7d` | C 端 `satoken-app` 绝对有效期（必须为正数时长） |
| `active-timeout` | `Duration` | `-1s` | C 端静默冻结时间（负值归一化为 `-1` 永不冻结，依赖四壳 `sa-token.dynamic-active-timeout=true`） |
| `sms.enabled` | `boolean` | `false` | C 端短信验证码登录与绑号通道开关 |
| `sms.channel` / `sms.template-id` | `String` | `""` | 指定 `ateng-boot-sms` 渠道别名（留空回落默认渠道）与模板编码 |
| `sms.code-param-name` / `sms.expire-minutes-param-name` | `String` | `"code"` / `""` | 模板验证码参数名与可选过期分钟数参数名 |
| `sms.code-length` / `sms.expire-seconds` | `int` | `6` / `300` | 位数限定 `4~8`；有效秒数须大于 `0` |
| `sms.resend-cooldown-seconds` / `sms.max-verify-attempts` | `int` | `60` / `5` | 冷却秒数非负；最大试错次数 `>= 1` |
| `sms.dev-log-only` / `sms.in-memory-max-entries` | `boolean` / `int` | `false` / `10000` | 本地日志模拟开关（`prod` 熔断禁止）；内存降级容量 `>= 100` |
| `sms.rate-limit.*` | `int` | `5/10/30/100` | 手机号小时/日上限（`5/10`）、来源 IP 小时/日上限（`30/100`），日上限不得小于小时上限 |
| `avatar.max-size-bytes` | `long` | `2097152`（2MB） | 会员头像字节上限（必须大于 `0`） |

### 2.2 [`ExtMemberEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/member/api/env/ExtMemberEnvironmentPostProcessor.java) 联动规则

- **微信底座默认源**（`atengSolidExtMemberWechatDefaults`，`addLast` 最低优先级）：
  - `ateng.boot.wechat.mp.enabled = memberEnabled`（显式压制底座 `matchIfMissing = true`）；
  - `ateng.boot.wechat.mp.fallback-to-default = false`（禁止静默回落默认小程序凭证）；
  - `ateng.boot.wechat.mp.token.key-prefix = <redisKeyPrefix>wechat:mp:`（读取 `ateng.boot.redis.key-prefix` 或 `SOLID_REDIS_KEY_PREFIX`，默认 `solid:`）。
- **共享发信默认源**（`atengSolidSharedMessagingDefaults`，与 `ExtAuthOtpEnvironmentPostProcessor`、`ExtMessageEnvironmentPostProcessor` 对称）：
  - 以纯字符串键计算 `ateng.boot.sms.enabled = otpSmsOn || msgOn || memberSmsOn`，同时保留既有 `ext-message` 写入的附加默认键，零跨扩展编译依赖。

---

## 3. 专属业务错误码（[`ExtMemberResultCode`](./src/main/java/io/github/atengk/solid/ext/member/api/result/ExtMemberResultCode.java)，`127001 ~ 127023`）

| 枚举名 | 错误码 | 提示文案 |
| :--- | :--- | :--- |
| `MEMBER_NOT_FOUND` | `127001` | 会员档案不存在 |
| `MEMBER_DISABLED` | `127002` | 会员账号已被停用，请联系客服处理 |
| `PHONE_ALREADY_BOUND` | `127003` | 该手机号已被当前门店其他会员绑定 |
| `PHONE_INVALID` | `127004` | 手机号格式不合法 |
| `CLIENT_NOT_FOUND` | `127005` | 终端应用配置不存在 |
| `CLIENT_DISABLED` | `127006` | 终端应用已停用 |
| `CLIENT_APP_ID_DUPLICATE` | `127007` | 该渠道下的 AppID 已存在 |
| `CLIENT_TENANT_MISMATCH` | `127008` | 当前小程序与目标门店租户不匹配 |
| `CLIENT_PLATFORM_SHARED_FORBIDDEN` | `127009` | 仅平台租户允许开启跨租户共享 |
| `CLIENT_HAS_IDENTITIES` | `127010` | 该终端应用已绑定会员身份，禁止删除，请改为停用 |
| `CLIENT_SECRET_REQUIRED` | `127011` | 新建终端应用必须填写密钥配置 |
| `CLIENT_CONFIG_INVALID` | `127012` | 终端应用配置不合法 |
| `WECHAT_LOGIN_FAILED` | `127013` | 微信小程序登录凭证校验失败 |
| `WECHAT_PHONE_FAILED` | `127014` | 微信手机号获取失败或校验未通过 |
| `WECHAT_API_FAILED` | `127015` | 微信开放接口调用失败，请稍后重试 |
| `WECHAT_QRCODE_FAILED` | `127016` | 微信小程序码生成失败 |
| `SMS_CHANNEL_DISABLED` | `127017` | 短信验证通道未启用 |
| `SMS_CODE_INVALID` | `127018` | 短信验证码错误或已过期 |
| `SMS_RATE_LIMITED` | `127019` | 验证码发送过于频繁，请稍后重试 |
| `SMS_SEND_FAILED` | `127020` | 短信验证码发送失败，请稍后重试 |
| `MOCK_LOGIN_DISABLED` | `127021` | 模拟登录未启用或当前环境禁止使用 |
| `PUBLIC_TENANT_LIST_DISABLED` | `127022` | 公开门店列表查询未启用 |
| `EXTENSION_NOT_GRANTED` | `127023` | 当前门店未开通会员服务 |

---

## 4. 关键防御与边界

- **零密钥跨服防线**：`RemoteMemberAuthService` 与 `RemoteMemberService` 全部入参/出参 DTO 均不包含 `appSecret` 与 `session_key`，微信凭证交换与解密完全闭环在存储切片进程内。
- **底座错误码隔离**：`ext-member` 独占 `127000~127999`，与 `ateng-boot-wechat-mp` 底座码段 `70001~70999` 严禁交叉占用（由 `ResultCodeSegmentTest` 动态扫描校验）。
- **无耦合裁剪**：`ext-member` 被裁剪后，`auth-otp` 与 `message` 的环境处理器仍基于纯字符串键正常运行，共享底座 `sms-mail` 仅在三者全部裁出时归零净除。

---

## 5. 测试锚点与关联索引

### 5.1 自动化测试矩阵（注：按 `/implement-fast` 尚未运行测试运行器，待全量门禁执行）

| 测试类 | 测试方法 | 验证职责 |
| :--- | :--- | :--- |
| [`MemberApiContractUnitTest`](./src/test/java/io/github/atengk/solid/ext/member/api/MemberApiContractUnitTest.java) | `shouldValidatePropertiesDefaultsAndBounds`<br/>`shouldBuildCanonicalSmsKeysAndParseScenes`<br/>`shouldCoverResultCodesAndExcludeSensitiveFieldsFromToString` | 校验默认配置与参数边界、规范化短信键空间与场景枚举、23 项错误码完整性及敏感字段脱敏 |
| [`ExtMemberEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/member/api/env/ExtMemberEnvironmentPostProcessorTest.java) | `shouldRunRightAfterExtMessageProcessor`<br/>`shouldSuppressWechatAutoConfigWhenMemberDisabled`<br/>`shouldEnableWechatAndSmsAndRespectCustomRedisPrefix`<br/>`shouldPreserveExtMessageDefaultsAndRespectExplicitOverrides` | 校验执行顺序、关闭态压制 `ateng.boot.wechat.mp.enabled=false`、自定义 Redis 前缀透传与三方 OR 推导及高优先级覆写保留 |

```bash
# 仅运行本纯契约模块离线单测（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-member-api test -B -nsu
```

### 5.2 关联模块与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 无库认证切片：[`ateng-solid-ext-member-auth`](../ateng-solid-ext-member-auth/README.md)
- 持库与微信托管切片：[`ateng-solid-ext-member-storage`](../ateng-solid-ext-member-storage/README.md)
- 架构决策记录：[`ADR-0028`](../docs/adr/0028-ext-member-architecture.md)
- 后端总览与索引：[`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
