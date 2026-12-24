# ateng-solid-ext-member-auth 领域词汇表

本模块承载 `ext-member` 面向 C 端消费者的无库认证协议引擎（`/app/auth/**`）与独立 `satoken-app` 会话生命周期管理。

## 核心术语

- **C 端独立会话体系（`satoken-app` / `loginType = "app"`）**：与管理端 `satoken-admin` 物理隔离的独立认证域；默认绝对有效期 `7d`、静默冻结时间 `-1s`（永不冻结），依赖四壳开启 `sa-token.dynamic-active-timeout: true` 实现跨网关异构长会话。
- **匿名认证白名单（Exact 6 Anonymous Paths）**：`/app/auth/{boot-config,tenants,wx-mp/login,sms/send,sms/login,mock/login}` 六项路径显式标注 `@Anonymous` 并入网关 `exclude-paths`；`/app/auth/logout` 保留 `@SaCheckLogin(type = "app")` 登录态校验。
- **失败不退配额（No-Refund Rate Limit Rollback）**：短信验证码发送下游失败时仅清理本次验证码条目允许重试，绝不退还手机号/IP 小时与日频控计数，防止异常通道被放大滥刷。
- **Fail-Closed 验证码核销**：Redis 异常或 Lua 返回异常状态时统一拒止校验，不静默放行或退化为内存放行。
