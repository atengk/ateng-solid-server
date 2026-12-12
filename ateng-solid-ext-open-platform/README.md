# ateng-solid-ext-open-platform · 对外开放平台与出站 Webhook 扩展

> 一句话定位：Wave 3 P0 **第三方系统接入开放平台与事件推送引擎**（`ADR-0017`），以单模块同源装配于 [`ateng-solid-bootstrap`](../ateng-solid-bootstrap/README.md) 单体壳与 [`ateng-solid-cloud-system`](../ateng-solid-cloud/ateng-solid-cloud-system/README.md) 微服务系统壳，对称提供 `/open/**` 路径级 Fail-Closed HMAC-SHA256 入站验签与 `@OpenPlatformScope` 授权、多租户双密钥宽限轮换、SSRF/3xx 防护及 CAS 租约重试/熔断/不可变重放出站 Webhook 引擎（与开发期接口文档 `ext-openapi` 彻底术语隔离）。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 / 载体 | 路由 / 标识 / SPI | 鉴权与权限码 | 核心行为与边界 | 实现载体 |
| :--- | :--- | :--- | :--- | :--- |
| **入站开放探针 API** | `GET /open/v1/ping` | `@OpenPlatformScope("open:ping:read")` + `@Anonymous`（入站由 `OpenPlatformAuthFilter` 接管）；Cloud 网关 `C14 anonymous-only-paths` + `C15 HeaderKeyResolver` | 返回 `OpenPingVO`（`appKey`、`appName`、`tenantId`、`scopes`、`serverTime`）；顺带管理端 `satoken-admin` / 伪造 `X-Tenant-Id` 时零身份与跨租户泄露 | `OpenPingController` · `OpenPlatformAuthFilter` · `OpenPlatformScopeInterceptor` |
| **元数据与能力目录** | `GET /admin/ext/open-platform/scopes`<br>`GET /admin/ext/open-platform/event-types` | `ext:open-platform:list`（`55001`） | 动态汇总内置与业务扩展注册的 `OpenPlatformScopeDescriptor` 与 `OpenWebhookEventDescriptor`（含示例载荷） | `OpenPlatformMetadataController` · `OpenPlatformScopeRegistry` |
| **开放应用管理** | `GET /apps/page`、`GET /apps/{id}`、`POST /apps`、`PUT /apps/{id}`、`PUT /apps/{id}/status`、`DELETE /apps/{id}`、`POST /apps/{id}/rotate-secret`、`POST /apps/{id}/revoke-secondary-secret` | `ext:open-platform:list`（`55001`）、`:create`（`55002`）、`:update`（`55003`）、`:delete`（`55004`）、`:rotate-secret`（`55005`） | `ak_`/`sk_` 高熵生成、`create`/`rotate-secret` 一次性明文回显、`StrictEncrypt` 密文落库、`0/1/6/24/72h` 宽限双密钥轮换、吊销与 Redis Pub/Sub 跨节点缓存驱逐；删应用同步解绑关联 Webhook | `OpenAppController` · `OpenAppManageService` · `OpenPlatformSecretSupport` · `OpenPlatformCacheEvictRegistrar` |
| **Webhook 订阅治理** | `GET /webhooks/page`、`GET /webhooks/{id}`、`POST /webhooks`、`PUT /webhooks/{id}`、`PUT /webhooks/{id}/status`、`DELETE /webhooks/{id}`、`POST /webhooks/{id}/rotate-secret`、`POST /webhooks/{id}/revoke-secondary-secret`、`POST /webhooks/{id}/test`、`POST /webhooks/{id}/reset-circuit` | `ext:open-platform:list`（`55001`）、`:webhook`（`55006`）、`:rotate-secret`（`55005`） | 支持可选关联 `appId` 或独立订阅、`whsec_` 一次返回 + 轮换吊销、URL 安全拦截（禁私网/`3xx`）、同步测试推送（`is_test=1` 不计失败）与 `CIRCUIT_OPEN` 人工复位 | `OpenWebhookController` · `OpenWebhookManageService` · `OpenWebhookSupport` |
| **调用与投递台账** | `GET /call-logs/page`、`GET /call-logs/{id}`、`GET /webhook-logs/page`、`GET /webhook-logs/{id}`、`POST /webhook-logs/{id}/replay` | `ext:open-platform:log`（`55007`） | 记录入站调用摘要（未知 `AppKey` 默认 `log-unknown-app: false` 不落库）、出站投递载荷/状态/DNS 解析 IP/响应片段，支持非 `SUCCESS` 非 `RETRYING` 正式日志不可变重放 | `OpenCallLogController` · `OpenWebhookLogController` · `OpenCallLogService` · `OpenWebhookDeliveryService` |
| **共享 SPI 扩展端口** | `@OpenPlatformScope`、`OpenPlatformScopeDescriptor`、`OpenWebhookEventDescriptor`、`OpenWebhookEventPublisher`、`OpenAppContextHolder` | 常驻 [`ateng-solid-common`](../ateng-solid-common/README.md) | 扩展关闭或物理裁剪时 `OpenPlatformCommonAutoConfiguration` 自动装配 `NoopOpenWebhookEventPublisher`，零阻塞主业务（如 `OpenWebhookUserDeletedListener` 在 `UserDeletedEvent` `afterCommit` 发布 `system.user.deleted`） | `common/spi/open/*` · `OpenPlatformCommonAutoConfiguration` |
| **菜单种子（非平台独占）** | `sys_menu` `55000 ~ 55007`（挂于 `2000` 基础配置，`platform_only = 0`） | 默认租户按套餐/角色授权分配 | `55000` `/ext/open-platform`（`ExtOpenPlatform`）及 7 枚细粒度按钮权限 `55001 ~ 55007` | `db/migration/ext_open_platform/{mysql,postgresql}/V1.0.0__ext_open_platform_init.sql` |

---

## 1. 模块定位与依赖边界

- **依赖基线（真源见 [pom.xml](./pom.xml) 与 [父 POM](../pom.xml)）**：仅依赖 `ateng-solid-common`、`ateng-solid-system-api` 及底座 `ateng-boot-{webhook,web,mybatis-plus,flyway,satoken}`（`ateng-boot-redis` 为可选条件依赖），**严禁引入 `ateng-solid-system`、`ateng-solid-auth`、`ateng-cloud-*` 与 Dubbo API**，保证同一字节码同时装配 `bootstrap` 与 `cloud-system`。
- **与 `ext-openapi` 严格术语隔离**：`ext-openapi` 为开发期 Swagger/OpenAPI 文档开关；本模块 `ext-open-platform`（配置前缀 `ateng.solid.ext.open-platform`、API `/admin/ext/open-platform/**`、开放前缀 `/open/**`）专为第三方应用接入与出站事件回调服务。
- **单开关联动前置处理器（[`ExtOpenPlatformEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/open/platform/env/ExtOpenPlatformEnvironmentPostProcessor.java)）**：在 `ateng.solid.ext.open-platform.enabled=true` 时，以最低优先级（`Ordered.LOWEST_PRECEDENCE - 20`，`atengSolidExtOpenPlatformDefaults` `addLast`，YAML/CLI 可覆盖）自动注入 `ateng.boot.webhook.enabled=true`、`ateng.boot.webhook.retry.max-attempts=6`、退避阶梯 `10s, 1m, 5m, 30m, 2h` 与 `ateng.boot.webhook.security.max-response-bytes=16KB`；扩展关闭或未显式开启时零注入，不干扰下游业务独立启用 `ateng-boot-webhook`。
- **Cloud 双态装配拓扑**：[`ateng-solid-cloud-gateway`](../ateng-solid-cloud/ateng-solid-cloud-gateway/README.md) 通过 `solid-ext-open-platform-admin`（`/admin/ext/open-platform/**`，受管理端会话与 `SA-SAME-TOKEN` 保护）与 `solid-ext-open-platform-ingress`（`/open/**`，经 `C14 anonymous-only-paths` 剥离外部伪造认证头并禁止混入主会话身份 + `C15 HeaderKeyResolver` 按 `X-App-Key` 限流）转发至 `lb://ateng-solid-cloud-system`。
- **领域词汇表**：详见 [CONTEXT.md](./CONTEXT.md) 与架构决策 [ADR-0017](../docs/adr/0017-ext-open-platform-architecture.md)。

---

## 2. 核心架构与内部流转

```mermaid
flowchart LR
    subgraph Ingress["入站开放 API 链路 (/open/**)"]
        C["第三方调用方<br/>(X-App-Key/Timestamp/Nonce/Signature)"] --> GW["Cloud Gateway (C14/C15)<br/>或 Monolith MVC"]
        GW --> AUTH["OpenPlatformAuthFilter<br/>Body 缓存 · IP/过期/租户可用性 · 双密钥 HMAC · Nonce · 单应用限流"]
        AUTH --> SCOPE["OpenPlatformScopeInterceptor<br/>锁定 TenantContextHolder · @OpenPlatformScope Fail-Closed"]
        SCOPE --> BIZ["/open/v1/ping 等控制器<br/>OpenAppContextHolder"]
        AUTH -.异步/收尾记账.-> CLOG["ext_open_call_log<br/>(unknownApp 默认不落库)"]
    end

    subgraph Outbound["出站 Webhook 投递、重试与熔断链路"]
        EV["业务事件 / UserDeletedEvent<br/>OpenWebhookEventPublisher (afterCommit)"] --> DISP["OpenWebhookDeliveryService<br/>CIRCUIT_OPEN 静默计 skipped_count"]
        DISP -->|测试 is_test=1 不计失败| HTTP["ateng-boot-webhook<br/>t=..,v1=..,v0=.. · 禁 3xx · Safe DNS"]
        HTTP --> WLOG["ext_open_webhook_log<br/>(SUCCESS / PENDING_RETRY / DEAD_LETTER)"]
        RETRY["OpenWebhookRetryScheduler<br/>CAS 抢占 RETRYING + lock_until 租约"] --> HTTP
        WLOG -.非 SUCCESS/RETRYING 正式日志.-> REPLAY["POST /webhook-logs/{id}/replay<br/>不可变原载荷重放 (replay_from_log_id)"]
    end
```

---

## 3. 业务规则、边界与防误改约束

1. **专属核心配置（`SolidExtOpenPlatformProperties`）**：
   - 开关与入站：`enabled`（默认 `false`）、`timestamp-tolerance-seconds`（`300`）、`max-body-size`（`1MB`）、`default-rate-limit-per-minute`（`600`）、`cache-ttl-seconds`（`60`）、`log-unknown-app`（`false`）、`log-retention-days`（`30`）、`default-grace-period-hours`（`24`，仅允许 `0/1/6/24/72`）；
   - 出站 Webhook（`ateng.solid.ext.open-platform.webhook.*`）：`circuit-breaker-threshold`（默认 `10`）、`max-retries`（默认 `5`，约束 `[0, 5]`）、`retry-poll-batch-size`（默认 `50`）、`retry-lease-seconds`（默认 `300`，最小值 `10`）。
2. **输入契约与参数范围**：
   - 应用（`OpenAppCreateRequest`）：`appName` 非空 `<= 120`、`scopes` 非空、`ipWhitelist <= 2000`、`rateLimitPerMinute` 范围 `[1, 1_000_000]`、`remark <= 500`；`appKey` 一经签发（`ak_` 前缀）支持全平台逻辑删防冲突唯一索引 `uk_ext_open_app_key_deleted (app_key, deleted)`，编辑时不可修改；
   - Webhook（`OpenWebhookCreateRequest`）：`webhookName` 非空 `<= 120`、`targetUrl` 非空 `<= 512`、`subscribedEvents` 非空、`timeoutMs` 范围 `[1000, 30000]`（空值默认 `5000`）、`maxRetries` 范围 `[0, 5]`（空值回落全局）、`remark <= 500`。
3. **双密钥平滑轮换、密文存储与跨节点失效**：
   - 入站 `appSecret`（`sk_`）与出站 `webhookSecret`（`whsec_`）及副密钥 `secondarySecret` 全量经 `StrictEncryptTypeHandler` 随机 IV AES 加密落库；仅创建与 `rotate-secret` 接口一次性返回明文，常规分页/详情仅返回脱敏摘要与 `hasSecondarySecret`/`secondarySecretExpireTime`；
   - 出站签名按 `X-Webhook-Signature: t=<epochSeconds>,v1=<primary>,v0=<secondary>`（副密钥在宽限期内且未过期时追加 `v0`），吊销即清除副密钥；变更后通过 Redis Pub/Sub（`OpenPlatformCacheEvictRegistrar`）广播驱逐应用/订阅 本地缓存。
4. **出站投递状态机、租约恢复与熔断静默计数**：
   - 状态枚举：`ACTIVE` / `DISABLED` / `CIRCUIT_OPEN`（`OpenWebhookStatusEnum`），`CIRCUIT_OPEN` 状态下严禁直接调用 `/webhooks/{id}/status` 设为 `ACTIVE`（抛出 `116017`），必须经 `/webhooks/{id}/reset-circuit` 复位后恢复；
   - 投递状态：`SUCCESS` / `PENDING_RETRY` / `RETRYING` / `DEAD_LETTER`（`OpenWebhookDeliveryStatusEnum`）；定时调度器（`OpenWebhookRetryScheduler`）先回收 `lock_until` 过期的卡死 `RETRYING` 任务再按批 CAS 抢占；`CIRCUIT_OPEN` 期间新触发正式事件直接原子累加 `skipped_count` 与 `last_skipped_time`，不发送请求也不产生投递日志；管理台同步测试（`is_test=1`）不累加连续失败计数；
   - 不可变重放仅面向非 `SUCCESS` 且非 `RETRYING` 且非测试（`is_test=0`）日志，沿用冻结 `payload_json` 并写入 `replay_from_log_id`。
5. **双数据库方言 Flyway 与日志清理**：
   - `ExtOpenPlatformAutoConfiguration` 挂载独立 `extOpenPlatformFlywayRegistration`（模块 `ext_open_platform`，迁移顺序 `150`），维护 4 张独立业务表（`ext_open_app`、`ext_open_webhook`、`ext_open_call_log`、`ext_open_webhook_log`）与独立历史表 `flyway_schema_history_ext_open_platform`，`mysql`/`postgresql` 各自完整脚本保持 MySQL 8.4 LTS、PostgreSQL 15+/18 及 H2 离线模式兼容；
   - `OpenPlatformLogCleanupScheduler` 依据 `log-retention-days` 分批清理过期调用与投递日志。

---

## 4. 安全护栏与非功能边界

| 安全防线 | 实现机制 | 防御边界 |
| :--- | :--- | :--- |
| **入站零身份混合与多租户可用性** | `OpenPlatformAuthFilter` + `OpenPlatformScopeInterceptor` + Gateway `C14` | 即使请求顺带管理端 `satoken-admin` 或伪造 `X-Tenant-Id`，网关 `anonymous-only-paths` 剥离认证头，服务端过滤器/拦截器强制锁定 `TenantContextHolder` 为应用归属租户并在 `finally` 复位；同步校验所属租户有效性与应用启停/有效期（不可用返回 `116010`/`116004`/`116005`） |
| **Replay & Anti-Flood Fail-Closed** | `OpenPlatformNonceRateLimitSupport` + `OpenPlatformAuthFilter` | 默认 `log-unknown-app: false` 使未知 `AppKey`（`116003`）与缺头（`116002`）拒绝写库防日志表打爆；时间窗（`300s`）、`Nonce` 防重放（`116008`）与单应用动态限流（`116012` HTTP `429`）在 Redis 不可用时 Fail-Closed；请求体上限 `1MB` 拦截 `116013` |
| **生产启动期 Fail-Fast 守卫** | [`ExtOpenPlatformProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/open/platform/guard/ExtOpenPlatformProdFailFastGuard.java) | `prod` 环境下扩展开启时，校验 Redis 可用性（禁止静默退化内存导致多节点放过重放/限流）、强制 `ateng.boot.webhook.security.require-https=true`、`block-private-addresses=true`，且禁止在 `allowed-hosts` / `http-allowed-hosts` / `private-address-allowed-hosts` 填入 `*` 通配放行 |
| **审计脱敏 exclude-params** | `bootstrap` & `cloud-system` `application.yml` / Nacos | 显式将 `appSecret`、`secondarySecret`、`webhookSecret`、`secondaryWebhookSecret` 纳入 `@OperateLog` 默认脱敏排除清单，`sys_oper_log` 不留明文密钥；事件触发（如 `UserDeletedEvent`）仅传最小化脱敏载荷 |
| **出站 SSRF 与重定向拦截** | `ateng-boot-webhook` + `OpenWebhookSupport` | 内网/回环/链路本地地址与 `3xx` 重定向统一拦截（创建/编辑拦截 `116015`，投递期标注 `REDIRECT_BLOCKED` 等失败分类），出站请求自动剥离内部授权头 |
| **关闭态零残留边界** | `@ConditionalOnProperty`（`matchIfMissing = false`） | `ateng.solid.ext.open-platform.enabled=false` 时不注册任何 Controller/Filter/Interceptor/Flyway/定时任务，无独立建表且无 `55000~55007` 菜单种子 |

---

## 5. 测试覆盖、错误码速查与验证入口

### 错误码段速查（`116001 ~ 116020`，真源见 [`ExtOpenPlatformResultCode`](./src/main/java/io/github/atengk/solid/ext/open/platform/enums/ExtOpenPlatformResultCode.java)）

- `116001` 开放平台能力未启用 | `116002` 缺少开放平台认证请求头 | `116003` 开放应用不存在 | `116004` 开放应用已停用 | `116005` 开放应用授权已过期
- `116006` 请求源 IP 未在白名单内 | `116007` 请求时间戳已过期 | `116008` 请求 Nonce 疑似重放 | `116009` 开放平台签名校验失败 | `116010` 应用所属租户不可用
- `116011` 应用未获得该接口 Scope 授权 | `116012` 应用调用频率超出配额限制 | `116013` 请求体大小超过限制 | `116014` 开放平台配置或密钥参数非法 | `116015` Webhook 目标地址不合法或被 SSRF 策略拦截
- `116016` Webhook 订阅端点不存在 | `116017` Webhook 订阅已熔断需先人工复位 | `116018` 当前 Webhook 投递日志不可重放 | `116019` 关联开放应用不存在或跨租户越权 | `116020` Webhook 测试推送失败

### 分层测试锚点与全栈 E2E 验证命令

| 测试层次 | 覆盖焦点与用例数 | 锚定测试文件 |
| :--- | :--- | :--- |
| 模块离线单测 | `EnvironmentPostProcessor` 默认注入（2）、`prod` Fail-Fast（6）、Filter 入站验签与流/上下文/限流（5）、Webhook 签名/重放/熔断/租约恢复/软删联动（7） | [ExtOpenPlatformEnvironmentPostProcessorTest](./src/test/java/io/github/atengk/solid/ext/open/platform/ExtOpenPlatformEnvironmentPostProcessorTest.java) · [ExtOpenPlatformProdFailFastGuardTest](./src/test/java/io/github/atengk/solid/ext/open/platform/ExtOpenPlatformProdFailFastGuardTest.java) · [OpenPlatformAuthFilterTest](./src/test/java/io/github/atengk/solid/ext/open/platform/OpenPlatformAuthFilterTest.java) · [OpenWebhookEngineTest](./src/test/java/io/github/atengk/solid/ext/open/platform/OpenWebhookEngineTest.java) |
| 单体集成测试 | 应用全生命周期/双密钥宽限与 `/open/v1/ping` H2 实库链路（2）、Webhook 测试/投递/重放/熔断全链路（2） | [ExtOpenPlatformLifecycleAndApiIntegrationTest](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtOpenPlatformLifecycleAndApiIntegrationTest.java) · [ExtOpenPlatformWebhookIntegrationTest](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtOpenPlatformWebhookIntegrationTest.java) |
| Cloud 契约与装配 | 网关静态/Nacos/动态路由及 `C14`/`C15` 契约（1）、`/open/**` 匿名去头与 `/admin/**` `401` 路由集成（2）、`cloud-system` YML/脱敏参数/关闭态零表零菜单（3）、`cloud-system` 缺 `SA-SAME-TOKEN` `403` 与双密钥/投递集成（2） | [CloudGatewayExtOpenPlatformContractTest](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtOpenPlatformContractTest.java) · [CloudGatewayExtOpenPlatformRouteIntegrationTest](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtOpenPlatformRouteIntegrationTest.java) · [CloudSystemExtOpenPlatformAssemblyIntegrationTest](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtOpenPlatformAssemblyIntegrationTest.java) · [CloudSystemExtOpenPlatformEnabledIntegrationTest](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtOpenPlatformEnabledIntegrationTest.java) |

```bash
# 1. 在 ateng-solid-server 根目录执行开放平台相关单测与集成测试
mvn test -Dtest="*OpenPlatform*" -B -T 1C -nsu

# 2. 在聚合工作区根目录执行全栈黑盒 E2E（含自动 Webhook Mock Receiver 与单体/Cloud 双态）
bash scripts/solid.sh test all --suite ext-open-platform
bash scripts/solid.sh test all --mode cloud --suite ext-open-platform
```
