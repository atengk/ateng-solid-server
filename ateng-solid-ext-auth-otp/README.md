# ateng-solid-ext-auth-otp 双通道验证码登录扩展模块

> 一句话定位：Wave 2 零数据库、零 Flyway 迁移、零菜单种子的可插拔双通道（短信 / 邮箱）一次性验证码登录扩展模块，独占业务错误码段 `112001 ~ 112009`，通过 `ateng-solid-common` 认证深接缝与 `ateng-solid-system-api` 按手机/邮箱租户定界契约协同工作，同源支持 `bootstrap` 单体壳与 `ateng-solid-cloud-auth` 微服务无库认证壳双态装配。

---

## 0. 对外契约、SPI 与能力全景速查矩阵

| 能力域 | 产物 / 入口 | 核心端点 / SPI / 配置键 | 核心输入 / 输出与边界约定 | 锚定验证测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 匿名发码端点 | [`ExtAuthOtpController`](./src/main/java/io/github/atengk/solid/ext/auth/otp/controller/ExtAuthOtpController.java) | `POST /admin/ext/auth-otp/send`<br/>`@Anonymous` + `@RateLimiter(LimitType.IP, 60/60s)` | 入参 `SendOtpRequest`（`channel`、`target`、`tenantCode`、`captchaKey`、`captchaCode`）；出参 `Result<SendOtpVO>`（`maskedTarget`、`expireSeconds`、`resendCooldownSeconds`，绝不回传验证码明文）；受 `enabled=true` 守卫 | [`ExtAuthOtpServiceAndGrantHandlerTest`](./src/test/java/io/github/atengk/solid/ext/auth/otp/service/ExtAuthOtpServiceAndGrantHandlerTest.java)<br/>[`ExtAuthOtpLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthOtpLifecycleAndApiIntegrationTest.java) |
| 统一登录核销策略 | [`SmsOtpAuthGrantHandler`](./src/main/java/io/github/atengk/solid/ext/auth/otp/grant/SmsOtpAuthGrantHandler.java)<br/>[`EmailOtpAuthGrantHandler`](./src/main/java/io/github/atengk/solid/ext/auth/otp/grant/EmailOtpAuthGrantHandler.java) | `POST /admin/auth/login`<br/>`grantType = "sms"` \| `"email"` | 通过 `AdminLoginRequest.extras` 读取 `{ target, code }`（缺失返回 `400`）；免二次图形验证码；成功写入真实 `sys_user.username` 与渠道审计文案，失败写入脱敏主体 `otp:<channel>:<maskedTarget>` | [`ExtAuthOtpServiceAndGrantHandlerTest`](./src/test/java/io/github/atengk/solid/ext/auth/otp/service/ExtAuthOtpServiceAndGrantHandlerTest.java)<br/>[`CloudAuthExtAuthOtpIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtAuthOtpIntegrationTest.java) |
| 登录前能力元数据 | [`ExtAuthOtpAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/auth/otp/autoconfigure/ExtAuthOtpAutoConfiguration.java) | `GET /admin/auth/login-config`<br/>`SolidExtensionDescriptor` (`id = "auth-otp"`) | 仅当总开关 `enabled=true` 且至少启用 `sms` 或 `email` 之一时注册；`exposeBeforeLogin=true`、`monolithOnlyForFrontend=false`、`tenantPackageGated=false`；暴露 `{ smsEnabled, emailEnabled, resendCooldownSeconds, codeLength }` | [`ExtAuthOtpLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthOtpLifecycleAndApiIntegrationTest.java)<br/>[`CloudAuthExtAuthOtpIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtAuthOtpIntegrationTest.java) |
| 三维验证码存储 | [`OtpCodeStore`](./src/main/java/io/github/atengk/solid/ext/auth/otp/store/OtpCodeStore.java)<br/>[`RedisOtpCodeStore`](./src/main/java/io/github/atengk/solid/ext/auth/otp/store/RedisOtpCodeStore.java)<br/>[`InMemoryOtpCodeStore`](./src/main/java/io/github/atengk/solid/ext/auth/otp/store/InMemoryOtpCodeStore.java) | Key 前缀 `solid:ext:auth-otp:`<br/>`in-memory-max-entries` | 按 `(tenantId, channel, target)` 三维隔离；Redis 态依赖 4 条 Lua 脚本原子检限、写码、局部回滚与核销删码，异常严格 Fail-Closed 抛 `112009`；无 Redis 时非生产自动降级为有界内存存储 | [`RedisOtpCodeStoreTest`](./src/test/java/io/github/atengk/solid/ext/auth/otp/store/RedisOtpCodeStoreTest.java)<br/>[`InMemoryOtpCodeStoreTest`](./src/test/java/io/github/atengk/solid/ext/auth/otp/store/InMemoryOtpCodeStoreTest.java) |
| 弱注入双通道发信 | [`SmsOtpChannelSender`](./src/main/java/io/github/atengk/solid/ext/auth/otp/sender/SmsOtpChannelSender.java)<br/>[`EmailOtpChannelSender`](./src/main/java/io/github/atengk/solid/ext/auth/otp/sender/EmailOtpChannelSender.java) | `ObjectProvider<SmsTemplate>`<br/>`ObjectProvider<MailTemplate>`<br/>`ateng.solid.ext.auth-otp.{sms,email}.*` | 仅消费纯发信能力不耦合 `SmsVerifyCodeTemplate`；邮件同步调用 `sendHtml(...)` 并对 `brandName` 执行 HTML 实体转义；非生产允许开启 `email.dev-log-only`；发信异常统一回滚码与冷却并抛 `112007` | [`OtpChannelSendersTest`](./src/test/java/io/github/atengk/solid/ext/auth/otp/sender/OtpChannelSendersTest.java) |
| 冷却异常结构透传 | [`OtpCooldownException`](./src/main/java/io/github/atengk/solid/ext/auth/otp/exception/OtpCooldownException.java)<br/>[`ExtAuthOtpExceptionCustomizer`](./src/main/java/io/github/atengk/solid/ext/auth/otp/exception/ExtAuthOtpExceptionCustomizer.java) | `112005 OTP_SEND_COOLDOWN`<br/>`Result<OtpCooldownDetailVO>` | 冷却拦截返回 `code = 112005` 且 `data.retryAfterSeconds` 为 JSON 数值类型（`>= 1`），供前端刷新恢复倒计时 | [`ExtAuthOtpLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAuthOtpLifecycleAndApiIntegrationTest.java) |
| 生产 Fail-Fast 守卫 | [`ExtAuthOtpProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/auth/otp/guard/ExtAuthOtpProdFailFastGuard.java) | `prod` / `production` / `prod-*` / `prod_*` | 生产激活扩展时启动期校验 6 项红线：缺失 `StringRedisTemplate`、缺 `SmsTemplate`、短信渠道为空或 `"mock"`、短信 `sandbox.enabled=true` 或缺 `template-id`、开启 `email.dev-log-only`、缺 `MailTemplate` | [`ExtAuthOtpProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/auth/otp/guard/ExtAuthOtpProdFailFastGuardTest.java) |
| 网关与安全白名单 | `ateng-solid-cloud-gateway`<br/>[`SolidSecurityWebMvcConfigurer`](../ateng-solid-security/src/main/java/io/github/atengk/solid/security/SolidSecurityWebMvcConfigurer.java) | 路由 `solid-ext-auth-otp`<br/>白名单 `/admin/ext/auth-otp/send` | 网关将 `/admin/ext/auth-otp/**` 转发至 `lb://ateng-solid-cloud-auth`，边缘与共享安全拦截器仅精准放行 `/admin/ext/auth-otp/send`，其余子路径保持强鉴权 | [`CloudGatewayExtAuthOtpContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthOtpContractTest.java)<br/>[`CloudGatewayExtAuthOtpRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAuthOtpRouteIntegrationTest.java)<br/>[`SolidSecuritySpiTest`](../ateng-solid-security/src/test/java/io/github/atengk/solid/security/SolidSecuritySpiTest.java) |

---

## 1. 模块定位与依赖边界

- **严格编译隔离（零库无持久层）**：
  - 本模块仅向内依赖 `ateng-solid-common`、`ateng-solid-system-api`、`ateng-boot-web`、`ateng-boot-satoken`、`ateng-boot-sms`、`ateng-boot-mail` 与可选 `ateng-boot-redis`；
  - 严禁依赖 `ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-system`、MyBatis-Plus、JDBC、Flyway 或 Cloud/Dubbo/Reactive 组件（由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 13、15、16、18 硬守卫）。
  - **零表、零 Flyway、零菜单种子**：完全复用 `sys_user` 确定性加密手机号/邮箱索引与 `AuthKernelSupport` / `RemoteUserService` 共享契约，不引入任何后台菜单或额外业务表。
- **双态同源装配与围栏裁剪**：
  - 同时挂载于单体启动宿主 [`ateng-solid-bootstrap`](../ateng-solid-bootstrap/pom.xml) 与无数据库微服务认证壳 [`ateng-solid-cloud-auth`](../ateng-solid-cloud/ateng-solid-cloud-auth/pom.xml)（天然满足 [`CloudAuthArchitectureGuardTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthArchitectureGuardTest.java) 零持久层规范）；
  - 全部依赖与配置块均使用 `EXT:AUTH_OTP_DEP` 与 `EXT:AUTH_OTP_CFG` 围栏标记托管。

---

## 2. 核心流转架构

### 2.1 匿名发码 9 步串行防线（`POST /admin/ext/auth-otp/send`）

```mermaid
flowchart TD
    S1["1. 校验总开关与通道子开关 (112001)"] --> S2["2. OtpTargetNormalizer 校验与归一 target (112002)"]
    S2 --> S3["3. AuthKernelSupport.resolveAvailableTenant (101005)"]
    S3 --> S4["4. AuthKernelSupport.assertNotLocked: otp:&lt;channel&gt;:&lt;target&gt; (101004)"]
    S4 --> S5["5. AuthKernelSupport.verifyCaptchaIfEnabled 前移消费 (101001)"]
    S5 --> S6["6. OtpCodeStore 检查重发冷却 (112005) 与目标/IP 配额 (112006)"]
    S6 --> S7{"7. TenantContextHolder 定界调 RemoteUserService<br/>查询正常在职账号?"}
    S7 -->|"是"| S8["8. SecureRandom 制码 + OtpCodeStore.issueCode"]
    S8 --> S9["9. 同步调 OtpChannelSender 发信<br/>(失败回滚码与冷却, 保留配额, 抛 112007)"]
    S7 -->|"否且 hide=true"| S10["recordSilentSend 写冷却 + 扣配额 (不落码/不发信)<br/>输出脱敏 WARN 日志, 返回同口径 SendOtpVO"]
    S7 -->|"否且 hide=false"| S11["未绑定抛 112008 / 停用抛 101003"]
```

### 2.2 统一核销登录 6 步链路（`POST /admin/auth/login`）

```mermaid
flowchart LR
    V1["1. 提取 extras.target / code<br/>(缺失抛 400, 校验 target 112002)"] --> V2["2. 解析可用租户 (101005)"]
    V2 --> V3["3. 通道隔离主体键前置检锁 (101004)"]
    V3 --> V4["4. OtpCodeStore.verifyAndConsume<br/>(匹配删码 / 错则计失败触发 112003, 112004, 101004)"]
    V4 --> V5["5. 复核 RemoteUserService 用户存在且未停用<br/>(停用抛 101003, 已删码防重放)"]
    V5 --> V6["6. 清理该通道失败计数<br/>返回 AuthenticatedPrincipal 交 AuthService 签发令牌"]
```

---

## 3. 核心能力领域（配置 · 调用 · 边界闭环）

### 3.1 双层开关联动与登录前元数据

1. **双层默认关闭配置（YAML `EXT:AUTH_OTP_CFG` 围栏）**：

```yaml
ateng:
  boot:
    # 非侵入式默认关闭底座 SMS，避免仅引入扩展即默认激活 Mock 短信Provider
    sms:
      enabled: ${SOLID_SMS_ENABLED:false}
  solid:
    ext:
      auth-otp:
        # 扩展总开关与两个子通道默认全关闭
        enabled: ${SOLID_EXT_AUTH_OTP_ENABLED:false}
        sms:
          enabled: ${SOLID_EXT_AUTH_OTP_SMS_ENABLED:false}
        email:
          enabled: ${SOLID_EXT_AUTH_OTP_EMAIL_ENABLED:false}
```

2. **登录前配置响应（仅在 `enabled=true` 且至少启用一个子通道时暴露 `"auth-otp"`）**：

```json
{
  "code": 200,
  "msg": "操作成功",
  "data": {
    "tenantEnabled": false,
    "captchaEnabled": true,
    "enabledGrantTypes": ["password", "sms", "email"],
    "loginExtensions": [
      {
        "id": "auth-otp",
        "metadata": {
          "smsEnabled": true,
          "emailEnabled": true,
          "resendCooldownSeconds": 60,
          "codeLength": 6
        }
      }
    ]
  }
}
```

3. **边界与防御**：
   - 当 `enabled=false` 时，`ExtAuthOtpController`、`OtpCodeStore`、`ExtAuthOtpService` 与 `AuthGrantHandler` 均不装配，访问 `/admin/ext/auth-otp/send` 返回 `404`；
   - 当仅开总开关而 `sms.enabled=false && email.enabled=false` 时，不注册 `SolidExtensionDescriptor` 且 `loginExtensions` 不含 `"auth-otp"`，调用 `/send` 返回 `112001`。

### 3.2 三维一次性验证码存储（Redis Lua 与有界降级）

1. **存储参数配置与键空间约定**：

```yaml
ateng:
  solid:
    ext:
      auth-otp:
        code-length: 6               # 随机数字位数（4 ~ 8）
        expire-seconds: 300          # 单码有效时长（60 ~ 1800 秒）
        resend-cooldown-seconds: 60  # 重发冷却期（10 ~ 600 秒）
        max-verify-attempts: 5       # 单码最大试错次数（1 ~ 20）
        in-memory-max-entries: 10000 # 无 Redis 降级存储上限
        rate-limit:
          target-per-hour: 5         # 同租户同通道同目标每小时上限
          target-per-day: 10         # 同租户同通道同目标每天上限
          ip-per-hour: 30            # 单客户端 IP 每小时宽松上限
          ip-per-day: 100            # 单客户端 IP 每天宽松上限
```

   - Redis 键模型（前缀 `solid:ext:auth-otp:`）：
     - 验证码主体（Hash）：`solid:ext:auth-otp:code:{tenantId}:{channel}:{target}`（含 `code`、`remainingAttempts`、`frozen`）；
     - 重发冷却标记（String）：`solid:ext:auth-otp:cooldown:{tenantId}:{channel}:{target}`；
     - 目标小时 / 天计数（String）：`solid:ext:auth-otp:rate:target:{h|d}:{tenantId}:{channel}:{target}`；
     - 客户端 IP 小时 / 天计数（String）：`solid:ext:auth-otp:rate:ip:{h|d}:{ip}`。
2. **原子核销脚本行为（`VERIFY_CONSUME_SCRIPT`）**：
   - 缺失/过期返回 `MISSING`（业务映射 `112003`）；已冻结返回 `FROZEN`（业务映射 `112004`）；
   - 比对成功在 Lua 内立即执行 `DEL` 并返回 `CONSUMED`（并发重放必被后续拦截为 `MISSING`）；
   - 错误则原子执行 `HINCRBY remainingAttempts -1`，若归零则写入 `HSET frozen "1"` 并返回 `FROZEN`。
3. **边界与防御**：
   - **延迟探测防误降级**：`ExtAuthOtpAutoConfiguration#otpCodeStore` 在 `@Bean` 实例化阶段通过 `BeanFactory.getBeanProvider(...)` 延迟获取 `StringRedisTemplate`（不使用类级别 `@ConditionalOnBean`，规避主启动类 `@ComponentScan` 提前解析条件导致误降级 `InMemoryOtpCodeStore`），并在启动日志输出 `INFO`（已激活分布式 Redis Lua 存储）或 `WARN`（降级单机内存存储）；
   - **Redis 异常严格 Fail-Closed**：启用 `RedisOtpCodeStore` 时任何 `DataAccessException` 或空脚本响应均抛出 `112009 OTP_STORE_UNAVAILABLE`，严禁回落内存；
   - **重发覆写复位**：冷却期过后再次发码会 `DEL + HSET` 覆盖旧码、重置 `remainingAttempts` 与 `frozen="0"`；
   - **局部回滚保配额**：`rollbackIssuedCode` 仅当现有码值等于本次写入值时删除 `code` 与 `cooldown` 键，绝不退还已消耗的小时/天配额。

### 3.3 匿名发码（`/admin/ext/auth-otp/send`）、防枚举与冷却透传

1. **发码配置开关**：

```yaml
ateng:
  solid:
    ext:
      auth-otp:
        # true：账号不存在或停用时照常写 60s 冷却与频控但不发信，返回同口径 SendOtpVO
        # false：不存在明确返回 112008，停用明确返回 101003
        hide-account-not-found: ${SOLID_EXT_AUTH_OTP_HIDE_NOT_FOUND:true}
```

2. **请求与典型响应（脱敏回显与结构化冷却 `112005`）**：

```json
// 请求体 POST /admin/ext/auth-otp/send
{
  "channel": "email",
  "target": "ops@example.com",
  "tenantCode": "000000",
  "captchaKey": "8b6f2a3e7f1a4d5c9a1b2c3d4e5f6a7b",
  "captchaCode": "4729"
}
```

```json
// 正常响应 Result<SendOtpVO>（绝不返回验证码明文或是否存在标记）
{
  "code": 200,
  "msg": "操作成功",
  "data": {
    "maskedTarget": "o***@example.com",
    "expireSeconds": 300,
    "resendCooldownSeconds": 60
  }
}
```

```json
// 冷却期拒绝 Result<OtpCooldownDetailVO>
{
  "code": 112005,
  "msg": "验证码发送过于频繁，请 54 秒后再试",
  "data": {
    "retryAfterSeconds": 54
  }
}
```

3. **边界与防御**：
   - 图形验证码校验前移于冷却和配额校验之前，并与 IP/账号锁检验解耦；
   - 客户端在发码入口触发 `OTP_TARGET_INVALID`（`112002`）前不会查询用户库或扣配额；
   - 目标或客户端 IP 若已处于 `101004` 防爆破锁定时，在步骤 4 立即阻断发码。

### 3.4 统一登录核销与通道隔离防爆破（`/admin/auth/login`）

1. **操作日志脱敏排参对齐**：

```yaml
# bootstrap / cloud-auth application.yml
ateng:
  boot:
    web:
      operate-log:
        default-exclude-params:
          - extras
          - code
          - otpCode
```

2. **统一登录报文与成功响应**：

```json
// 请求体 POST /admin/auth/login（无需再次提交 captchaKey / captchaCode）
{
  "tenantCode": "000000",
  "grantType": "sms",
  "extras": {
    "target": "13800138000",
    "code": "492817"
  }
}
```

```json
// 成功响应 Result<AdminLoginVO>
{
  "code": 200,
  "msg": "操作成功",
  "data": {
    "tokenName": "satoken-admin",
    "tokenValue": "example-opaque-session-token",
    "expireIn": 86400,
    "tenantId": "0",
    "tenantName": "平台默认租户"
  }
}
```

3. **边界与防御**：
   - **双层锁隔离**：通道失败计数以 `"otp:" + channel + ":" + normalizedTarget` 为主体键写入 `AuthKernelSupport`，跨重发累计达全局阈值触发 `LoginLockedException`（`101004`）后同步阻断 `/send` 与 `/login`，但绝不误锁同一用户的账号密码（`username`）登录；
   - **停用后手消费原则**：发码后若用户被管理员停用，核销阶段先原子删除 OTP 再抛出 `101003`，杜绝停用期间仍可持原验证码试探。
   - **审计口径对齐**：登录成功写入 `sys_user.username` 配合 `"短信验证码登录成功"` / `"邮箱验证码登录成功"` 描述；登录失败写入 `"otp:<channel>:<maskedTarget>"`，零明文手机号/邮箱落地审计表。

### 3.5 弱注入通道发信与生产 6 项 Fail-Fast 守卫

1. **双通道发送与非生产日志开关配置**：

```yaml
ateng:
  solid:
    ext:
      auth-otp:
        sms:
          enabled: true
          channel: ${SOLID_EXT_AUTH_OTP_SMS_CHANNEL:aliyun}
          template-id: ${SOLID_EXT_AUTH_OTP_SMS_TEMPLATE_ID:SMS_123456789}
          code-param-name: code
          expire-minutes-param-name: ""
        email:
          enabled: true
          account: ${SOLID_EXT_AUTH_OTP_EMAIL_ACCOUNT:}
          subject: 登录验证码
          brand-name: Ateng Solid
          # 仅非生产环境调试允许置 true；激活 prod* Profile 开启将直接阻断启动
          dev-log-only: false
```

2. **通道适配器实现要点**：
   - `SmsOtpChannelSender` 使用 `ObjectProvider<SmsTemplate>`，构造 `SmsRequest` 标记 `.urgent(true).skipRateLimit(true)`，仅使用纯发信链路；
   - `EmailOtpChannelSender` 使用 `ObjectProvider<MailTemplate>` 同步调用 `sendHtml(...)`（禁止 `*AfterCommit`），静态 HTML 模板仅允许拼入经过 `HtmlUtils.htmlEscape(brandName)` 转义的品牌名、数字验证码及有效分钟数。
3. **生产 6 项启动期阻断边界（`ExtAuthOtpProdFailFastGuard`）**：
   - 当激活 `prod`、`production`、`prod-*` 或 `prod_*` 且 `enabled=true` 时，任一不合规即刻抛 `IllegalStateException` 中止启动：
     1. 缺失 `StringRedisTemplate` 或实际装配的 `OtpCodeStore` Bean 为单机内存降级实现 `InMemoryOtpCodeStore`（严防单机内存孤岛）；
     2. `sms.enabled=true` 且缺失 `SmsTemplate` Bean；
     3. `sms.enabled=true` 且生效渠道（优先 `sms.channel`，否则回落 `SmsProperties.defaultChannel`）为空或等于 `"mock"`；
     4. `sms.enabled=true` 且开启短信测试沙箱 `ateng.boot.sms.sandbox.enabled=true` 或 `sms.template-id` 为空；
     5. `email.enabled=true` 且 `email.dev-log-only=true`；
     6. `email.enabled=true` 且缺失 `MailTemplate` Bean。

### 3.6 Cloud 无库认证壳装配与网关独立白名单

1. **网关静态配置、Nacos 模板与动态路由三处同源定义**：

```yaml
# ateng-solid-cloud-gateway application.yml / deploy/nacos/ateng-solid-cloud-gateway.yaml
spring:
  cloud:
    gateway:
      routes:
        # === EXT:AUTH_OTP_CFG:START ===
        - id: solid-ext-auth-otp
          uri: lb://ateng-solid-cloud-auth
          order: 0
          predicates:
            - Path=/admin/ext/auth-otp/**
        # === EXT:AUTH_OTP_CFG:END ===

ateng:
  cloud:
    gateway:
      security:
        exclude-paths:
          - /admin/auth/login-config
          - /admin/auth/captcha
          - /admin/auth/login
          - /storage/local/download
          # === EXT:AUTH_OTP_CFG:START ===
          - /admin/ext/auth-otp/send
          # === EXT:AUTH_OTP_CFG:END ===
```

2. **Cloud 壳协同结果**：
   - `ateng-solid-cloud-auth` 启动即在本进程挂载 `SolidExtensionDescriptor("auth-otp")` 与 `Sms/EmailOtpAuthGrantHandler`，`GET /admin/auth/login-config` 零跨服 RPC 返回扩展元数据；
   - 发码与登录阶段通过 `RemoteUserService#getAuthUserByPhone` / `getAuthUserByEmail` 经 Dubbo Triple 跨壳精确查询单租户用户（无新增跨服发信 Dubbo 接口）；
   - 未登录访问 `/admin/ext/auth-otp/send` 由网关精确白名单与 `SolidSecurityWebMvcConfigurer` 同步放行并注入 `SA-SAME-TOKEN`；非 `/send` 子路径未携带 `satoken-admin` 令牌仍由网关拦截返回 HTTP `401`。

---

## 4. 扩展点与非功能防线

- **核心 SPI 复用**：
  - 实现 [`AuthGrantHandler`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/auth/AuthGrantHandler.java)（`sms` / `email`），复用 [`AuthKernelSupport`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/auth/AuthKernelSupport.java) 完成租户校验、图形码消费与防爆破锁定；
  - 支持上层自由注册任意有序 [`AuthPostAuthenticateHook`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/auth/AuthPostAuthenticateHook.java) 在核销 OTP 后执行二次前置检查。
- **并发与安全防御**：
  - 验证码核销与写码冷却检查均在单个 Redis Lua 脚本或同步临界区内完成，防止同一验证码被并发请求重复消费（防重放双花）；
  - 禁止在 HTTP 响应、WARN/ERROR 日志或登录失败审计记录中打印明文验证码与完整手机号/邮箱。

---

## 5. 完整配置清单、错误码与关联文档

### 5.1 配置字典（`ateng.solid.ext.auth-otp.*`）

| 配置键 | 默认值 | 说明与约束边界 |
| :--- | :---: | :--- |
| `enabled` | `false` | 扩展总开关（对应 `SOLID_EXT_AUTH_OTP_ENABLED`） |
| `code-length` | `6` | 随机数字验证码位数（启动校验 `4 ~ 8`） |
| `expire-seconds` | `300` | 单条验证码有效期（秒，启动校验 `60 ~ 1800`） |
| `resend-cooldown-seconds` | `60` | 同一三维作用域重发冷却秒数（启动校验 `10 ~ 600`） |
| `max-verify-attempts` | `5` | 单条验证码最大试错次数，归零后冻结本码（启动校验 `1 ~ 20`） |
| `hide-account-not-found` | `true` | 防枚举开关：为 `true` 时未绑定/停用账号静默写冷却但不发信 |
| `in-memory-max-entries` | `10000` | 无 Redis 降级存储条目上限（`>= 1`） |
| `rate-limit.target-per-hour` | `5` | 同租户同通道同目标每小时发送上限（`<= 0` 表示不限制） |
| `rate-limit.target-per-day` | `10` | 同租户同通道同目标每天发送上限（`<= 0` 表示不限制） |
| `rate-limit.ip-per-hour` | `30` | 单客户端 IP 每小时发送上限（`<= 0` 表示不限制） |
| `rate-limit.ip-per-day` | `100` | 单客户端 IP 每天发送上限（`<= 0` 表示不限制） |
| `sms.enabled` | `false` | 短信登录子开关（对应 `SOLID_EXT_AUTH_OTP_SMS_ENABLED`） |
| `sms.channel` | `""` | 指定 `ateng-boot-sms` 渠道别名，留空走 `default-channel` |
| `sms.template-id` | `""` | 短信模板编码（`prod` 启用短信通道时必填） |
| `sms.code-param-name` | `code` | 短信模板中承载验证码的参数键名 |
| `sms.expire-minutes-param-name` | `""` | 可选有效分钟数模板参数键名 |
| `email.enabled` | `false` | 邮箱登录子开关（对应 `SOLID_EXT_AUTH_OTP_EMAIL_ENABLED`） |
| `email.account` | `""` | 指定 `ateng-boot-mail` 多账号别名，留空走默认账号 |
| `email.subject` | `登录验证码` | 验证码邮件主题 |
| `email.brand-name` | `Ateng Solid` | 邮件正文中展示的品牌名称（自动 HTML 实体转义） |
| `email.dev-log-only` | `false` | 非生产环境日志模拟开关（`prod` 开启阻断启动） |

### 5.2 专属业务错误码附录（`ExtAuthOtpResultCode`，`112001 ~ 112009`）

| 状态码 | 枚举常量 | HTTP 行为 / 扩展负载 | 默认提示文案 |
| :---: | :--- | :--- | :--- |
| `112001` | `OTP_CHANNEL_DISABLED` | 扩展或指定子通道未开启 | `当前验证码登录通道未启用` |
| `112002` | `OTP_TARGET_INVALID` | 目标格式或长度非法 | `手机号或邮箱格式不正确` |
| `112003` | `OTP_CODE_INVALID` | 验证码空、错误、过期或目标账号失效 | `验证码错误或已过期，请核对后重试` |
| `112004` | `OTP_CODE_FROZEN` | 单码试错次数耗尽冻结 | `当前验证码错误次数过多已失效，请重新获取` |
| `112005` | `OTP_SEND_COOLDOWN` | `data = { retryAfterSeconds }` | `验证码发送过于频繁，请 %d 秒后再试` |
| `112006` | `OTP_RATE_LIMIT_EXCEEDED` | 命中目标或 IP 小时/天限额 | `验证码请求次数已达上限，请稍后再试` |
| `112007` | `OTP_DELIVERY_FAILED` | 外发通道失败或缺失（已回滚码与冷却） | `验证码发送失败，请稍后重试或联系管理员` |
| `112008` | `OTP_ACCOUNT_NOT_FOUND` | 仅关闭防枚举时目标账号不存在 | `该手机号或邮箱未绑定可用后台账号` |
| `112009` | `OTP_STORE_UNAVAILABLE` | 启用 Redis 态访问异常（Fail-Closed） | `验证码服务暂时不可用，请稍后重试` |

### 5.3 关联文档与模板

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 架构决策记录：[`ADR-0013`](../docs/adr/0013-auth-kernel-seam-and-ext-auth-otp-store.md)
- 单体配置模板：[`application-local.example.yml`](../ateng-solid-bootstrap/src/main/resources/application-local.example.yml)
- 微服务认证壳模板：[`application-local.example.yml`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/main/resources/application-local.example.yml) · [`application-cloud-local.example.yml`](../ateng-solid-cloud/application-cloud-local.example.yml)
- Nacos 配置与动态路由模板：[`ateng-solid-cloud-auth.yaml`](../deploy/nacos/ateng-solid-cloud-auth.yaml) · [`ateng-solid-cloud-gateway.yaml`](../deploy/nacos/ateng-solid-cloud-gateway.yaml) · [`gateway-routes.json`](../deploy/nacos/gateway-routes.json)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
