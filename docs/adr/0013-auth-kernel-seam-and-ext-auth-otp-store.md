# ADR-0013: 认证共享内核深接缝下沉与验证码登录扩展 (`ext-auth-otp`) 自建存储决策

- **状态**：`Accepted`
- **日期**：`2026-12-07`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-auth`、`ateng-solid-system-api`、`ateng-solid-ext-auth-otp`、`ateng-solid-bootstrap`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [`phase2-wave2-spec7a-auth-seam-and-otp.md`](../../../docs/specs/phase2-wave2-spec7a-auth-seam-and-otp.md) · [`atengk/ateng-boot#1208` (`B45`)](https://github.com/atengk/ateng-boot/issues/1208) · [`atengk/ateng-boot#1209` (`B46`)](https://github.com/atengk/ateng-boot/issues/1209)

---

## 1. 背景与难以逆转的约束

在引入 Wave 2 多方式认证（`ext-auth-otp` 短信/邮箱验证码登录及后续 `ext-auth-social` 社交登录）时，遇到两类跨模块与跨底座的结构性冲突，若仅按表面直觉处理会造成架构规则退化或安全/兼容性债务：

1. **认证扩展与内核实现模块的双向隔离矛盾**：`ArchitectureGuardTest` 规则 18 严禁 `ext..` 包依赖 `auth..` 实现模块，而 `ateng-solid-common` 亦严禁反向依赖 `ateng-solid-system-api`（`TenantAuthDTO` 位于 `system-api`）。但 OTP 发码与社交授权发起均需复用认证域已有的租户可用性解析、图形验证码核验、IP/账号防爆破锁定（`101004` 异常格式）及登录成功后的账号绑定拦截；同时原有 `AuthService#buildGrantCommand` 把 HTTP 请求头 `X-Tenant-Id` 混入 `AuthGrantCommand.extras` Map，在开放客户端 `AdminLoginRequest.extras` 透传后会产生 Body 覆盖请求头的注入风险；
2. **看似“底座已有 `SmsVerifyCodeTemplate` 却自建 `OtpCodeStore`”的反直觉权衡**：一手源码核查确认 `ateng-boot-sms` 的 `SmsVerifyCodeTemplate` 存在无 `tenantId` 维键、客户端 IP 与单手机号共用极严频控阈值（`5/时、10/天` 极易触发企业 NAT 出口误伤）、无邮箱承载能力以及默认 `default-channel="mock"` 且 `ProductionSanityChecker` 零巡检（已提单 `B45`）四重边界限制；同时 `ateng-boot-mail` 存在仅开 `sandbox.log-only=true` 且无真实账号时抛 `MAIL_ACCOUNT_NOT_FOUND` 的缺陷（已提单 `B46`）。

---

## 2. 核心架构决策

### 2.1 认证内核深接缝下沉至 `common` 与 `tenantIdHeader` 物理隔离

- **决策**：
  1. **纯 Java SPI 下沉至 `ateng-solid-common`**：新增不可变值对象 `ResolvedAuthTenant(tenantId, tenantCode, tenantName)`、接口 `AuthKernelSupport`（由 `ateng-solid-auth` 实现，暴露纯参数方法并在未达锁阈值时返回剩余重试次数，触发锁定时直接抛 `101004`）及顺序化钩子 `AuthPostAuthenticateHook`；并将 `LoginLockedException` 下沉至 `ateng-solid-common`（`AuthExceptionCustomizer` 保留在 `ateng-solid-auth` 统一序列化 `Result<LoginLockDetailVO>`）；
  2. **`tenantIdHeader` 独立字段化**：将 `X-Tenant-Id` 从 `AuthGrantCommand.extras` 拆出升格为 `AuthGrantCommand` 独立强类型字段，与客户端提交的 `AdminLoginRequest.extras` 物理隔离，并排除日志序列化与操作日志入参录制；
  3. **密码校验下沉保底与钩子原子阻断语义**：`AdminLoginRequest` 移除 `username`/`password` 字段级 `@NotBlank`，由 `PasswordAuthGrantHandler` 在最前校验并在缺失时继续抛出 `400 BAD_REQUEST`（保持 100% 向后兼容）；`AuthPostAuthenticateHook` 在 `authenticate()` 之后、签发 `satoken-admin` 之前依次执行，任一钩子抛出异常即原子阻断令牌签发并记录失败审计，**不回滚**已在 `authenticate()` 中核销的一次性 OTP。

### 2.2 `ext-auth-otp` 自建 `OtpCodeStore`、弱注入纯发信底座与双层防呆

- **决策**：
  1. **自建领域内聚 `OtpCodeStore`**：围绕 `(tenantId, channel, target)` 三维隔离重构 Redis Hash + 独立冷却键 + 独立目标/IP 分级计数 + 单条 Lua 原子核销脚本（并在非 `prod` 无 Redis 时降级有界内存实现；Redis 启用态异常严格 Fail-Closed 抛 `112009`）；`SmsOtpChannelSender` 与 `EmailOtpChannelSender` 仅通过 `ObjectProvider<SmsTemplate>` / `ObjectProvider<MailTemplate>` 弱注入复用底座纯发信能力，完全不耦合 `SmsVerifyCodeTemplate`；
  2. **静默防枚举写冷却与通道隔离锁键**：`hide-account-not-found=true` 时对不存在/停用目标不落有效码、不发信，但照常写入 `60s` 冷却与目标/IP 频控计数消除侧信道；防爆破主体键固定为 `otp:<channel>:<normalizedTarget>` 与账密用户名物理隔离，且发码入口前置检查锁态；
  3. **非侵入式 SMS 默认关 + 邮件受控 `dev-log-only` + `prod` Fail-Fast**：不在 `ext-auth-otp` 中用高优先级 `EnvironmentPostProcessor` 锁死 `ateng.boot.sms.enabled=false`（保护下游 `biz-*` 业务独立开启短信能力），改为在 `EXT:AUTH_OTP_CFG` YAML 围栏声明可覆盖默认值 `` `${SOLID_SMS_ENABLED:false}` ``；为度过 `B46` 修复发版窗口提供默认关闭的 `email.dev-log-only` 非生产日志开关，并在 `prod` Profile 启用 `auth-otp` 时对缺 Redis、短信 `mock`/沙箱/缺模板、以及邮件 `dev-log-only=true`/缺 `MailTemplate` 执行启动期 Fail-Fast 阻断。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **扩展复用认证能力** | 放宽 `ArchitectureGuardTest` 规则 18 允许 `ext-auth-*` 直接依赖 `ateng-solid-auth` 实现 | 破坏核心单向依赖拓扑，使后续独立认证模块与扩展之间形成实现类强耦合 |
| **租户返回模型** | 在 `ateng-solid-common` 直接引用 `system-api` 的 `TenantAuthDTO` | 违反 `common` 零上层模块依赖硬红线，导致模块依赖成环 |
| **Hooks 失败回滚** | `AuthPostAuthenticateHook` 失败后反向恢复已消费的 OTP 验证码 | 引入跨扩展补偿状态机复杂度且违背“一次一密使用即作废”安全原则 |
| **验证码存储与限流** | 直接复用 `ateng-boot-sms` 的 `SmsVerifyCodeTemplate` 并在邮箱路径借壳传参 | 缺乏 `tenantId` 隔离且 NAT IP 误伤严重，等待并强依赖底座大改会不必要阻塞 `Spec 7A` 推进，亦污染短信指标语义 |
| **短信默认开关抑制** | 编写高优先级 `EnvironmentPostProcessor` 强制压低 `ateng.boot.sms.enabled=false` | 会连带压死下游二开业务模块（`biz-*`）在未开启 `auth-otp` 时独立启用底座短信的能力 |

---

## 4. 关联后果与约束

1. **对通用编码与底座协同**：`ateng-solid-common` 新增的 `AuthKernelSupport`、`AuthPostAuthenticateHook`、`ResolvedAuthTenant` 与 `LoginLockedException` 成为后续 `Spec 7C`（`ext-auth-social`）及远期多端扩展（`/app/**`、`/portal/**`）复用的唯一稳定认证内核契约；待上游 `B45` / `B46` 在 `ateng-boot` 正式发版锁版后，可平滑评估是否移除非生产 `email.dev-log-only` 过渡开关。
2. **对前端与脚手架裁剪**：双轨前端通过第 4 核心壳位 `login-tab` 与受控 `slotProps` 接入 `ext-auth-otp`；`ateng-solid-ext-auth-otp` 连同网关路由 `solid-ext-auth-otp`、白名单 `/admin/ext/auth-otp/send` 与 `AUTH_OTP_*` 围栏全部纳入 `extensions-manifest.mjs`，支持 `customize.sh --mode full` 零残留净除。
