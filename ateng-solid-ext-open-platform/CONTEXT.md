# ateng-solid-ext-open-platform

对外开放平台与出站 Webhook 可插拔扩展上下文（`extensionId = "open-platform"`，对外开放 API 入口 `/open/**`，管理端路由 `/admin/ext/open-platform/**`）。同源装配至 `ateng-solid-bootstrap`（单体）与 `ateng-solid-cloud-system`（微服务系统壳），在术语、模块、配置与路由上与开发期接口文档开关 **`ext-openapi`** 彻底隔离。

## Language

**开放平台 (Open Platform / `ext-open-platform`)**:
承载企业外部系统通过 `/open/**` 调用入站开放 API 与接收出站 Webhook 事件回调的双向集成扩展上下文，在术语、模块、配置与路由上与开发期接口文档开关 `ext-openapi` 彻底隔离。
_Avoid_: 在扩展 ID、代码类名、SPI 或路由命名中使用 `ext-open` 或 `OpenApi*` 导致与开发期接口文档开关混称

**路径级 Fail-Closed 守卫 (Path-Level Fail-Closed Guard)**:
覆盖全部 `/open/**` 请求的路径级强制过滤器与拦截器组合，要求接入方验签、租户可用性、IP 白名单、防重放 Nonce 与目标方法 `@OpenPlatformScope` 全部显式满足方能放行；任何漏标 Scope 注解、缺头或组件缺失均默认拒止。
_Avoid_: 仅依赖方法级 AOP 注解并在漏标注解时默认放行、或信任外部传入的 `X-Tenant-Id` 与顺带管理端会话身份

**双密钥平滑轮换 (Dual-Key Graceful Rotation)**:
主密钥（`sk_` / `whsec_`）轮换时将旧主密钥平滑下沉为带宽限失效时间（默认 `24h`，可设 `0` 或随时人工吊销）的副密钥、并经 Redis Pub/Sub 集群即时驱逐缓存的零停机密钥更新机制；明文仅在生成瞬间展示一次且绝不提供二次解密查询接口。
_Avoid_: 允许在详情页二次解密回显密钥明文，或轮换瞬间强硬作废旧密钥导致合作方在线中断

**Webhook 弱关联 (Weak App-Webhook Association)**:
`ext_open_webhook.app_id` 允许为空的可选归属关系，既支持将回调端点按应用归组筛选，也允许创建不依赖入站 `AppKey` 的纯出站订阅；禁用 App 不中断回调，软删 App 时自动将关联端点的 `app_id` 置空解绑。
_Avoid_: 强绑定 `app_id NOT NULL` 并在禁用或删除应用时级联误杀正在运行的事件订阅

**租约式 CAS 重试回收 (Leased CAS Retry Recovery)**:
针对 `PENDING_RETRY` 与宕机滞留 `RETRYING` 状态日志的数据库原子抢占补偿机制，抢占同时写入有界租约截止时间 `lock_until`，确保集群多副本下不重投且单节点意外宕机后到期可被其他节点自动接管。
_Avoid_: 无租约直接置 `RETRYING` 导致节点重启后任务永久卡死

**熔断静默计数与人工恢复 (Circuit-Open Silent Counting & Manual Reset)**:
当正式投递连续失败达到阈值置为 `CIRCUIT_OPEN` 后，后续匹配事件不再落满投递日志表，改为原子递增端点的 `skipped_count` 供运维感知影响量，待管理台测试推送确认恢复后由管理员显式重置熔断重启。
_Avoid_: 熔断期间全量写入跳过日志打爆数据库，或在未确认对端恢复前自动半开探活造成反复抖动

**不可变死信重放 (Immutable Dead-Letter Replay)**:
管理员针对非 `SUCCESS`、非 `RETRYING` 正式投递日志发起的人工重放动作，固定复用原 `event_id` 与原 `payload_json`（按当前端点配置与最新双密钥投递），并严格以 `replay_from_log_id` 新增投递台账行，绝不覆写历史记录。
_Avoid_: 直接覆盖更新失败日志行的历史响应或篡改原始事件报文载荷

---

## Boundaries

- **向内允许依赖**：仅依赖 `ateng-solid-common`、`ateng-solid-system-api`（`RemoteTenantService`）、`ateng-boot-webhook`、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-flyway`、`ateng-boot-satoken` 与可选 `ateng-boot-redis`。
- **绝对禁止依赖**：严禁依赖 `ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-cloud-*`、Dubbo 与 Sentinel；严禁向 `TenantIgnoreTableProvider` 注册本模块 4 张业务与日志表。
- **命名零污染边界**：严禁出现任何 `OpenApi*` 类名、路由或 SPI 标识符（开发期文档扩展独占 `ateng-solid-ext-openapi`）。
