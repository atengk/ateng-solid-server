# ADR-0017: 对外开放平台与出站 Webhook 扩展 (`ext-open-platform`) 架构与安全边界决策

- **状态**：`Accepted`
- **日期**：`2026-12-12`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-ext-open-platform`（拟建）、`ateng-solid-ext-openapi`、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P0) 总蓝图](../../../docs/specs/phase2-wave3-p0-extensions-blueprint.md) · [`Spec 8B` 详细实施规格](../../../docs/specs/phase2-wave3-spec8b-open-platform.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`atengk/ateng-solid#198`](https://github.com/atengk/ateng-solid/issues/198) · [`atengk/ateng-boot#1219` (`B52`)](https://github.com/atengk/ateng-boot/issues/1219) · [`atengk/ateng-boot#1220` (`B53`)](https://github.com/atengk/ateng-boot/issues/1220) · [`atengk/ateng-boot#1222` (`B55`)](https://github.com/atengk/ateng-boot/issues/1222) · [`atengk/ateng-boot#1223` (`B56`)](https://github.com/atengk/ateng-boot/issues/1223) · [`atengk/ateng-boot#1228` (`B61`)](https://github.com/atengk/ateng-boot/issues/1228) · [`atengk/ateng-cloud#215` (`C14`)](https://github.com/atengk/ateng-cloud/issues/215) · [`atengk/ateng-cloud#216` (`C15`)](https://github.com/atengk/ateng-cloud/issues/216)

---

## 1. 背景与难以逆转的约束

在收敛 Wave 3 (P0) 第二项扩展（原规划暂用名 `ext-open`，承担外部系统调用 `/open/**` 开放 API 与向外部回调出站 Webhook 的双工能力）时，经过多轮域名审视与源码实证核查，暴露出五类需要长期固化的结构性张力：

1. **命名歧义与 `OpenApi*` 污染风险**：Wave 1 已落地 [`ateng-solid-ext-openapi`](../../ateng-solid-ext-openapi/CONTEXT.md)（专职 OpenAPI 3.0 / Swagger 开发期接口文档开关），若新扩展命名为 `ext-open` 且使用 `OpenApi*` 类名/路由名，将导致与 `ExtOpenApi*` 在源码检索、网关路由与开发者心智上长期混淆。
2. **入站与出站能力合分、以及路径级 Fail-Closed 边界**：开放 API 与 Webhook 同属外部生态集成（共享合作方主体、多租户防线与密钥治理），拆分为两个独立扩展将引入跨扩展强耦合或号段膨胀；同时若入站 `/open/**` 仅依靠方法级 `@ApiSign` AOP，新接口漏标注解将直接 Fail-Open 裸奔，且与 [`ArchitectureGuardTest`](../../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 13 的 `@SaCheck*` / `@Anonymous` 强制要求产生协同约束。
3. **多租户隔离与 `TenantAvailabilityInterceptor` 盲区**：[`SolidSecurityWebMvcConfigurer`](../../ateng-solid-security/src/main/java/io/github/atengk/solid/security/SolidSecurityWebMvcConfigurer.java) 仅拦截 `/admin/**`，不会自动校验 `/open/**` 目标租户是否启用；同时网关 `SaTokenGatewayFilter` 的常规 `exclude-paths` 若被顺带携带 `satoken-admin` Cookie/Token 访问 `/open/**` 会向后注入管理端身份与 `X-Tenant-Id`。
4. **双密钥平滑轮换、二次明文泄露与大报文 OOM 风险**：合作方轮换 `AppSecret` 或 `WebhookSecret` 需要零停机宽限期，且不能留下任何二次解密接口，也必须在集群多节点缓存间即时失效；入站计算 `BodySha256` 若对请求体无界缓存则易引发堆内存溢出。
5. **Webhook 归属关系、异步事务一致性、宕机卡死与公网扫描打爆库风险**：若强制 Webhook 绑定 App 且删 App 级联删订阅会误中断业务回调；若在数据库事务回滚前发出首推会产生幽灵回调；若重试任务被宕机节点锁死在 `RETRYING` 态将永久丢失补偿；若熔断期间全量写入跳过日志或对未知 `AppKey` 扫描请求全量落表，将迅速打爆审计日志表。

---

## 2. 核心架构决策

### 2.1 扩展正式定名 `ext-open-platform` 与双向合一单模块拓扑

- **决策**：
  1. **彻底术语区隔**：Spec 8B 扩展正式定名为 **`ext-open-platform`**（扩展 ID `"open-platform"`、模块 `ateng-solid-ext-open-platform`、根包 `io.github.atengk.solid.ext.open.platform`、配置 `ateng.solid.ext.open-platform.*`、管理接口 `/admin/ext/open-platform/**`、网关路由 `solid-ext-open-platform-admin` 与 `solid-ext-open-platform-ingress`）；全仓严禁在新扩展内部与 SPI 中出现 `OpenApi*` 命名（统一使用 `OpenPlatform*`、`OpenApp*`、`OpenWebhook*`），仅对外调用入口前缀保持短路径 **`/open/**`**；已有 `ext-openapi` 保持不变并在词汇表显式声明边界隔离。
  2. **双向合一 + 双态单模块装配**：将入站开放 API 与出站 Webhook 收口于单一模块 `ateng-solid-ext-open-platform`，在单体态挂载 `bootstrap`、在 Cloud 态挂载 **`ateng-solid-cloud-system`**（零 `cloud-auth` 切片、零新增 Dubbo Facade）；独立 Flyway 注册遵循 `ExtensionFlywayConventions` 使用模块名 **`ext_open_platform`**（历史表 `flyway_schema_history_ext_open_platform`，顺位 `150`），4 张业务表维持简洁命名：**`ext_open_app`**、**`ext_open_webhook`**、**`ext_open_call_log`**、**`ext_open_webhook_log`**。

### 2.2 路径级 Fail-Closed 入站守卫、HMAC-SHA256 收敛与双层动态限流

- **决策**：
  1. **路径级 `Filter` + 强制 Scope 拦截器**：由 `OpenPlatformAuthFilter` 统一覆盖 `/open/**`（配套有界请求体缓存包装器，默认上限 `1MB` 防 OOM），单源复用 `ateng-boot-web` `SignCanonicalUtil`、`IdempotentKeyStore`（Redis Nonce 严格 **Fail-Closed**，禁用静默放行）与常量时间校验；目标处理器须同时标注 `@Anonymous`（满足 `ArchitectureGuardTest` 规则 13，避免触发管理端 `satoken-admin` 会话拦截）与 `@OpenPlatformScope`（由 `OpenPlatformScopeInterceptor` 强制校验，**缺失 Scope 注解或权限不匹配一律 Fail-Closed 拒止 `403`**，并增补 ArchUnit 守卫校验 `/open/**` 控制器方法必含 `@OpenPlatformScope`）。
  2. **首期协议收敛**：入站验签首期统一收敛为 **HMAC-SHA256（对称 `AppSecret` 主副双密钥轮换）单向请求验签**，请求头采用 `X-App-Key`、`X-Timestamp`、`X-Nonce`、`X-Signature`；首期不做 RSA/SM2 公私钥托管、不做响应加签且不叠加 `@ApiEncrypt`（`ext_open_app` 表预留 `sign_algorithm` 列默认 `HMAC_SHA256`）。
  3. **网关全局防洪 + 下游应用级动态限流**：Cloud 网关通过 `[C15]` `HeaderKeyResolver`（`X-App-Key`）对 `/open/**` 路由提供入口级分布式防洪；下游 `OpenPlatformAuthFilter` 验签通过后读取应用配置的 `rate_limit_per_minute`（未配则回落全局默认 `defaultRateLimitPerMinute`），直接复用底座 **`RateLimiterStore#tryAcquire`** 按 `appKey` 维度实施单应用独立动态限流，微服务维持零 Sentinel 三壳极简拓扑。

### 2.3 多租户运行时三项不变量

- **决策**：
  1. **管理台遵循租户套餐门禁**：`SolidExtensionDescriptor#isTenantPackageGated()` 返回 **`true`**，`2000 基础配置` 下的 `55000 开放平台`（`55000 ~ 55999`）受租户套餐勾选与三树剪枝规则管控。
  2. **入站与出站显式补齐租户可用性核验**：因 `TenantAvailabilityInterceptor` 仅挂载 `/admin/**`，`/open/**` 入站鉴权与出站 Webhook 投递在解析出目标 `tenantId`（非 `0` 时）必须显式调用 **`RemoteTenantService#isTenantAvailable(tenantId)`** 校验租户启用且未逻辑删除；租户失效时入站拒止 `403`、出站跳过投递。
  3. **零信任串租户隔离**：Cloud 网关经 `[C14]` `anonymous-only-paths` 将 `/open/**` 纳入纯匿名通道（清洗伪造内部头并签发 `Same-Token`，强制跳过 `populateAuthHeaders` 禁注管理端会话身份）；下游彻底忽略任何外部 `X-Tenant-Id`，依据全局唯一 `app_key` 反查权威 `app.tenantId` 覆写 `TenantContextHolder` 并在 `finally` 块强制复位；平台租户 `0` 创建的应用仅操作租户 `0` 上下文，不赋予隐式跨全租户读写特权。

### 2.4 双密钥平滑轮换、零二次明文与集群热失效

- **决策**：
  1. **高熵前缀凭据与严格加密**：统一签发 `ak_`（`app_key`）、`sk_`（`app_secret`）与 `whsec_`（`webhook_secret`，符合 `WebhookHeaderConstants.SECRET_PREFIX`）高熵凭据；所有主副密钥列均标注 **`@FieldEncrypt(failOnDecryptError = true)` + `StrictEncryptTypeHandler`**（`B61`）。
  2. **宽限期平滑轮换与即时吊销**：轮换时将当前主密钥平滑降级为副密钥并写入 `secondary_secret_expire_time`（支持 `0 / 1h / 6h / 24h / 72h`，默认 `24h`；宽限期内再次轮换时直接以当前主密钥覆盖旧副密钥，始终最多 2 把有效密钥）；同步提供“立即吊销副密钥”端点提前收口。入站与出站分别基于主副双密钥完成验签与 `t=...,v1=...,v0=...` 双签。
  3. **一次性明文展示 + 集群热驱逐**：密钥明文仅在创建或轮换返回中**展示一次**，常规查询永久返回脱敏摘要，**严禁提供任何二次解密查看接口**；运行期热路径使用短 TTL（`60s`）本地缓存，任何状态变更/密钥轮换/吊销/删除在事务提交后通过 **Redis Pub/Sub**（带 `nodeId` 防回环）广播驱逐集群全节点缓存。
  4. **单开关联动与 `prod` Fail-Fast 守卫**：`ExtOpenPlatformEnvironmentPostProcessor` 在 `ateng.solid.ext.open-platform.enabled=true` 时以最低优先级兜底激活 `ateng.boot.webhook.enabled=true`；启用扩展启动 `prod` 时强检 Redis 可用、合法 `@FieldEncrypt` 密钥、强制 `ateng.boot.webhook.security.require-https=true` 与 `block-private-addresses=true`，且 `http-allowed-hosts` 与 `private-address-allowed-hosts` 必须均为空。

### 2.5 Webhook 弱关联、租约 CAS 重试、熔断静默计数与日志防打爆

- **决策**：
  1. **弱关联端点模型**：`ext_open_webhook.app_id` 允许为空（支持纯出站事件订阅）；禁用关联 App 不影响 Webhook 投递；逻辑删除 App 时自动将其关联的 Webhook `app_id` 置为 `NULL` 解绑（在删除确认弹窗提示受影响数量），严禁级联误杀正在运行的事件订阅。
  2. **事务提交后投递与零 PII 内置事件**：`ateng-solid-common` 定义 `OpenPlatform*` / `OpenWebhookEventDescriptor` / `OpenWebhookEventPublisher`（默认 `Noop`）；业务发布事件时若处于活跃事务内强制挂接 `TransactionSynchronization#afterCommit` 后再异步投递；首期内置 **`open.ping.test`** 与监听 `UserDeletedEvent` 的零 PII 骨架事件 **`system.user.deleted`**（载荷仅含 `{ "userId": "..." }`）。
  3. **租约式 CAS 重试回收**：经 `[B52]` `WebhookTemplate` 执行全链路 SSRF 防护与投递；仅 `isRetryableFailure() == true`（超时/网络/5xx/429）入 `PENDING_RETRY` 按阶梯（`10s ➔ 1m ➔ 5m ➔ 30m ➔ 2h` + Jitter，最多 `5` 次）退避，命中 SSRF 拦截或明确不可重试 4xx 直入 `DEAD_LETTER`；内置 `@Scheduled(15s)` 通过 DB 原子 CAS（`PENDING_RETRY ➔ RETRYING` + `lock_until = now + 5m`）抢占执行，同时捞取 `RETRYING` 且 `lock_until < now` 的租约过期任务防止节点宕机导致永久卡死。
  4. **熔断静默计数与人工恢复**：端点连续失败达阈值（默认 `10` 次，任一成功归零）自动置 **`CIRCUIT_OPEN`**；熔断期间新匹配事件**不写入日志表**，改为原子递增端点 **`skipped_count`** 与 `last_skipped_time`；恢复采用管理员先测试推送确认后手动执行 **“重置熔断”**（不做自动 Half-Open 探活抖动）。
  5. **不可变死信重放、测试隔离与防扫描打爆**：手动重放死信沿用原 `event_id` 与原 `payload_json`（经 `WebhookDeliveryRequest.ofRaw`）按当前最新密钥投递并**新建日志行**（记 `replay_from_log_id`）；测试推送走全链路 SSRF 与签名且标 `is_test = 1`，**不计入熔断连续失败计数且不入重试队列**；未知 `AppKey` 入站扫描请求默认**仅打结构化 WARN 不写 `ext_open_call_log`**（`log-unknown-app: false`），调用日志绝不存请求/响应体明文与 `X-Signature`；两张无软删日志表内置每日 `03:30`（Redis 锁单点）按 `30` 天留存、每批 `1000` 条 ANSI SQL 物理清理。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **扩展与包命名** | 保留 `ext-open` 或改名已有 `ext-openapi` | 前者与现有 `ext-openapi` / `OpenApi*` 长期碰撞；后者会破坏 Wave 1 已落地三仓与裁剪脚本契约 |
| **功能合分粒度** | 将开放 API 与 Webhook 拆分为两套独立扩展 | 两者共享应用主体、租户守卫与管理入口，拆分会造成强跨扩展依赖或额外占用码段 |
| **入站验权机制** | 仅靠方法级 `@ApiSign` AOP，或在网关边缘直接查库/同步 Redis 验签 | 纯 AOP 漏标即裸奔且漏记异常审计；网关查库违反零 DB 红线且与单体行为分裂 |
| **多租户与鉴权** | 复用 `/admin/**` `exclude-paths` 放行 `/open/**`，或放任平台 `app` 跨租户读写 | 普通 `exclude-paths` 会误透传管理员会话与 `X-Tenant-Id`；平台应用隐式越权违背行级多租户契约 |
| **Webhook 归属** | `ext_open_webhook.app_id NOT NULL` 强绑定，删除 App 级联删除订阅 | 无法满足仅需 Webhook 回调的场景，且误删 App 会级联击穿业务回调链路 |
| **熔断期与日志** | 熔断期每条事件全量写 `SKIPPED` 日志，或未知 `AppKey` 全写 `ext_open_call_log` | 暴增的跳过事件或公网恶意扫描会迅速撑爆日志表，引发数据库写放大与雪崩 |
| **密钥查看策略** | 允许高权限管理员在详情页二次解密查看 `AppSecret` / `WebhookSecret` | 长期可回显增加凭据暴露面与内部泄露风险，行业通行的“一次生成 + 平滑轮换”更安全 |

---

## 4. 关联后果与约束

1. **对共享内核与既有文档**：`ateng-solid-common` 新增 `io.github.atengk.solid.common.spi.open.*` 契约与 `Noop` 兜底，不影响未启用扩展的启动与性能；根仓 `contracts.md`、`ADR-0005`、Wave 3 蓝图及 `foundation-enhancements-checklist.md` 同步完成 `ext-open` ➔ `ext-open-platform` 对齐；现有 `ext-openapi` 仅更新 `CONTEXT.md` 术语边界，行为与配置零变动。
2. **对底座联调与 `main` 锁版门禁**：`Spec 8B` 依赖 `ateng-boot` `B52`/`B53`/`B55`/`B56`/`B61`（已合入 `dev` 并刷新本地 `1.2.2-SNAPSHOT`）与 `ateng-cloud` `C14`/`C15`（已合入 `dev` 并刷新本地 `1.1.2-SNAPSHOT`）；`dev` 分支允许携带联调版本推进全量编码与测试，合入 `main` 与发版前必须锁回底座正式版本。
3. **对脚手架物理裁剪**：后续落地模块、网关双路由、`OPEN_PLATFORM_*` 围栏、双前端 `modules/ext-open-platform/` 与 E2E 用例均须按 `Spec 8B` 完整登记至 `scripts/customize/extensions-manifest.mjs`，保障 `--mode full` 下零残留物理裁剪。
