# ateng-solid-ext-screen · 实时数据大屏与受控匿名投屏扩展模块

> 一句话定位：`ateng-solid` 体系的可插拔实时数据大屏与受控匿名投屏治理扩展模块，严格遵循「多租户隔离优先、白名单指标驱动（`SolidMetricDataProvider`）、双画布状态物理隔离（草稿 vs 已发布快照）与实时 WebSocket 按需激活 + 静默轮询优雅降级」准则；开启前零装配、零建表、零菜单；开启后支持设计期零 WS 按需预览、运行态 1920×1080 自适应缩放、双端点 `rtkt_` 一次性短票据实时推流、`scr_` / 查看口令零明文受控分享，以及与 `ext-notice` 完全解耦的共享 `ateng-boot-realtime` 实时通道。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 / 端点 | 核心接口 / 载体 | 权限与隔离边界 | 关联代码与测试锚点 |
| :--- | :--- | :--- | :--- |
| 大屏生命周期与双画布管理 | `GET /admin/ext/screen/page` · `GET /admin/ext/screen/{id}` · `POST /admin/ext/screen` · `PUT /admin/ext/screen/{id}` · `PUT /admin/ext/screen/{id}/draft` · `POST /admin/ext/screen/{id}/draft/discard` · `POST /admin/ext/screen/{id}/publish` · `POST /admin/ext/screen/{id}/offline` · `DELETE /admin/ext/screen/{id}` | Sa-Token 登录校验 + `ext:screen:*`（菜单种子 `56000~56007`）；物理隔离 `draft_schema` 与 `published_schema`，多租户行级隔离与乐观锁版本比对（`117020`） | [`ScreenAdminController.java`](./src/main/java/io/github/atengk/solid/ext/screen/controller/ScreenAdminController.java) · [`ScreenManageService.java`](./src/main/java/io/github/atengk/solid/ext/screen/service/ScreenManageService.java) · [`ExtScreenLifecycleAndApiIntegrationTest.java`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtScreenLifecycleAndApiIntegrationTest.java) |
| 白名单指标目录、模板与脱敏导出导入 | `GET /admin/ext/screen/metrics` · `GET /admin/ext/screen/templates/default` · `POST /admin/ext/screen/metrics/preview` · `GET /admin/ext/screen/{id}/export` · `POST /admin/ext/screen/import` | 所有卡片仅可绑定静态注册的白名单 `metricCode`；`ScreenSchemaValidator` 强校验未知键防注入（`unknownProperties`）与 24 列栅格边界；导出 JSON 零内部主键/租户/分享令牌 | [`ScreenSchemaValidator.java`](./src/main/java/io/github/atengk/solid/ext/screen/support/ScreenSchemaValidator.java) · [`ScreenMetricRegistry.java`](./src/main/java/io/github/atengk/solid/ext/screen/support/ScreenMetricRegistry.java) · [`ScreenSchemaValidatorAndRegistryTest.java`](./src/test/java/io/github/atengk/solid/ext/screen/ScreenSchemaValidatorAndRegistryTest.java) |
| 管理端运行态、快照与 WS 票据 | `GET /admin/ext/screen/{id}/runtime?mode=published\|draft` · `POST /admin/ext/screen/{id}/metrics/snapshot` · `POST /admin/ext/screen/ws-ticket` · WS `/admin/ext/screen/ws` | `mode=draft` 强检 `ext:screen:design`；WS 端点 ID `default` 强制 `ws-ticket-only`，15s 一次性 `rtkt_` 短票据；关闭实时能力时签票返回 `117017` 并降级轮询快照 | [`ScreenRealtimeCoordinator.java`](./src/main/java/io/github/atengk/solid/ext/screen/realtime/ScreenRealtimeCoordinator.java) · [`ScreenRealtimeGroupAuthProvider.java`](./src/main/java/io/github/atengk/solid/ext/screen/realtime/ScreenRealtimeGroupAuthProvider.java) |
| 受控免登录投屏分享与瞬断 | `GET/POST /admin/ext/screen/{id}/shares` · `POST /admin/ext/screen/shares/{shareId}/revoke` · `DELETE /admin/ext/screen/shares/{shareId}` · `GET /public/ext/screen/shares/{shareToken}/meta` · `POST .../unlock` · `POST .../metrics/snapshot` · `POST .../ws-ticket` · WS `/public/ext/screen/ws` | 创建分享仅当次返回 `scr_` 明文令牌，DB 仅存 SHA-256 摘要与 PBKDF2/慢哈希口令；`/meta` 解锁前零画布/业务泄露；5 次错口令锁 15 分钟（`117014`）；后续只读凭请求头 `X-Screen-Share-Token`；WS 端点 ID `screen-public` 独立隔离；撤销/下线/停用租户瞬断在线连接（CloseCode `4002`） | [`ScreenPublicController.java`](./src/main/java/io/github/atengk/solid/ext/screen/controller/ScreenPublicController.java) · [`ScreenShareStateStore.java`](./src/main/java/io/github/atengk/solid/ext/screen/support/ScreenShareStateStore.java) · [`ExtScreenShareAndRealtimeIntegrationTest.java`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtScreenShareAndRealtimeIntegrationTest.java) |
| 解耦 SPI 与业务主动推流 | `SolidMetricDataProvider` · `ScreenMetricPublisher` · `NoopScreenMetricPublisher` · `DemoScreenMetricDataProvider` | `ateng-solid-common` 声明 SPI 与空实现，不依赖 `ext-screen` 模块；业务事务内调用 `ScreenMetricPublisher` 自动挂接 `afterCommit` 向在线群组广播增量帧 | [`SolidMetricDataProvider.java`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/screen/SolidMetricDataProvider.java) · [`ScreenMetricPublisher.java`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/screen/ScreenMetricPublisher.java) · [`ScreenCommonSpiTest.java`](../ateng-solid-common/src/test/java/io/github/atengk/solid/common/spi/screen/ScreenCommonSpiTest.java) |
| 周期采样与生产 fail-fast 护栏 | `ScreenMetricSamplingScheduler` · `ScreenClusterLockSupport` · `ExtScreenProdFailFastGuard` | Redis + Redisson/Lua/fallback 分布式锁防多副本重复采样，活跃订阅群组按指标最小周期分组采样广播；`prod` 环境开启 `demo-metrics-enabled=true` 启动立即阻断 | [`ScreenMetricSamplingScheduler.java`](./src/main/java/io/github/atengk/solid/ext/screen/realtime/ScreenMetricSamplingScheduler.java) · [`ExtScreenProdFailFastGuard.java`](./src/main/java/io/github/atengk/solid/ext/screen/guard/ExtScreenProdFailFastGuard.java) · [`ExtScreenProdFailFastGuardAndSamplingTest.java`](./src/test/java/io/github/atengk/solid/ext/screen/ExtScreenProdFailFastGuardAndSamplingTest.java) |
| Cloud 微服务网关三路由与安全底座 | `solid-ext-screen-ws` (`-10`) · `solid-ext-screen-public` (`-10`) · `solid-ext-screen` (`0`) · `anonymous-only-paths` | `/admin/ext/screen/ws` 与 `/public/ext/screen/**` 纳入 Gateway `anonymous-only-paths` 剥离 `satoken-admin`/伪造身份头（C14/C18）；直连 `cloud-system` 仍受 `SA-SAME-TOKEN` `403` 零信任保护 | [`CloudGatewayExtScreenContractTest.java`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtScreenContractTest.java) · [`CloudGatewayExtScreenRouteIntegrationTest.java`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtScreenRouteIntegrationTest.java) · [`CloudSystemExtScreenAssemblyIntegrationTest.java`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtScreenAssemblyIntegrationTest.java) |

---

## 1. 模块定位与依赖边界

- **热插拔零存在感边界**：通过 `@ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = "enabled", havingValue = "true")` 控制整包装配；默认 `enabled=false` 时，不注册 Controller/Service/Mapper/Flyway 迁移器（`flyway_schema_history_ext_screen`）与 `56000~56007` 菜单种子，业务模块通过 [`ScreenMetricPublisher`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/screen/ScreenMetricPublisher.java) 回落为 `NoopScreenMetricPublisher`。
- **共享实时通道动态激活（与 `ext-notice` 正交解耦）**：[`ExtScreenEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/screen/env/ExtScreenEnvironmentPostProcessor.java) 仅当 `enabled=true && realtime-enabled=true` 时向 Spring 环境注入低优先级默认属性，动态开启 `ateng.boot.realtime.enabled=true` 并独立注册双端点鉴权策略（管理端 `default` 路径 `/admin/ext/screen/ws` 与公开投屏 `screen-public` 路径 `/public/ext/screen/ws` 均强制 `ws-ticket-only`）；关闭本模块或与 `ext-notice` 独立启停均互不干扰。
- **双模式同源装配**：核心逻辑全部收敛于本模块，单体装配入口在 [`ateng-solid-bootstrap`](../ateng-solid-bootstrap/README.md)，微服务下装配在 [`ateng-solid-cloud-system`](../ateng-solid-cloud/ateng-solid-cloud-system/pom.xml)，并通过 [`ExtScreenAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/screen/autoconfigure/ExtScreenAutoConfiguration.java) 暴露静态扩展元数据（`"screen"`）与实时群组鉴权扩展点。
- **领域术语契约**：[`CONTEXT.md`](./CONTEXT.md) 与架构决策记录 [`ADR-0018`](../docs/adr/0018-ext-screen-and-shared-realtime-architecture.md)。

---

## 2. 核心架构与数据流转

```mermaid
flowchart LR
    ADMIN["管理端浏览器<br/>(自研设计器/运行态 · VBen 只读)"] -->|"/admin/ext/screen/**"| GW["Cloud Gateway / Monolith<br/>(Sa-Token + anonymous-only-paths)"]
    PUB["匿名投屏浏览器<br/>(/screen/share/{token})"] -->|"/public/ext/screen/**<br/>(Header: X-Screen-Share-Token)"| GW
    GW --> CTRL["ScreenAdminController<br/>& ScreenPublicController"]
    CTRL --> SVC["Schema 校验 / 指标注册中心<br/>/ 分享状态机 (Redis + SHA-256)"]
    SVC --> DB[("ext_screen & ext_screen_share<br/>(Flyway MySQL/PG 独立历史表)")]
    SVC -->|"realtime=true 签发 rtkt_"| RT["ateng-boot-realtime<br/>(default & screen-public 双 WS 端点)"]
    SCHED["ScreenMetricSamplingScheduler<br/>& ScreenClusterLockSupport"] -->|"周期采样 / 事务 afterCommit"| RT
    RT -->|"screen:metrics / published / offline / 4002"| ADMIN
    RT -->|"screen:metrics / published / offline / 4002"| PUB
```

### 双运行模式与生命周期流转

1. **草稿/已发布物理隔离**：`ext_screen` 同时维护 `draft_schema`（`draft_version`）与 `published_schema`（`published_version`）。编辑保存仅变更草稿列，公开投屏与已发布运行态只读取快照列；`POST /publish` 时原子同步版本号并向在线 `published` 群组广播 `screen:published`；`POST /offline` 时立即下线并触发全端 WS 踢断（`CloseCode 4002`）。
2. **全链路 WebSocket 与优雅降级**：
   - `realtime-enabled=true` 时，页面仅持 15 秒一次性 `rtkt_` 票据建立 WS，订阅 `screen:{tenantId}:{screenId}:{published|draft}`；
   - `realtime-enabled=false` 时，管理端运行态与公开解锁接口均返回 `realtimeEnabled=false`，`/ws-ticket` 主动返回业务码 `117017`，前端自动跳过 WS 握手转入受页面可见性控制的安全 `/metrics/snapshot` 静默轮询。

---

## 3. 分域能力与接入示例

### 3.1 业务指标白名单 SPI 接入（零核心依赖）

业务模块仅需实现 `ateng-solid-common` 提供的 [`SolidMetricDataProvider`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/screen/SolidMetricDataProvider.java) 声明静态指标定义与按租户采样逻辑，可选注入 [`ScreenMetricPublisher`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/screen/ScreenMetricPublisher.java) 进行事件驱动主动推流：

```java
@Component
@RequiredArgsConstructor
public class OrderScreenMetricProvider implements SolidMetricDataProvider {

    private final ScreenMetricPublisher screenMetricPublisher;

    @Override
    public List<ScreenMetricDefinition> definitions() {
        return List.of(new ScreenMetricDefinition(
                "order.today_gmv",
                "今日成交总额",
                "订单经营",
                "按租户统计当日实时成交金额",
                MetricDataShape.KPI,
                Set.of(ScreenCardType.KPI, ScreenCardType.GAUGE),
                3,
                List.of()
        ));
    }

    @Override
    public ScreenMetricPayload sample(Long tenantId, String metricCode, Map<String, Object> params) {
        return new ScreenMetricPayload(
                metricCode,
                MetricDataShape.KPI,
                Map.of("value", 128500, "unit", "元"),
                Instant.now().toString()
        );
    }

    public void onOrderPaid(Long tenantId) {
        // 处于活跃事务时自动挂接 TransactionSynchronization.afterCommit，未回滚不推脏帧
        screenMetricPublisher.publish(tenantId, "order.today_gmv", Map.of(), Map.of("value", 128600, "unit", "元"));
    }
}
```

### 3.2 内置 4 项零副作用演示指标与生产保护

启用 `ateng.solid.ext.screen.demo-metrics-enabled=true`（`application-dev.yml` 默认开启，`application.yml` 与 `application-prod.yml` 默认 `false`）时，[`DemoScreenMetricDataProvider`](./src/main/java/io/github/atengk/solid/ext/screen/metric/DemoScreenMetricDataProvider.java) 提供 4 个开箱只读指标及对应预设大屏模板，不访问业务库、不产生写操作：
- `demo.realtime_kpi`（`KPI`，关键指标卡）
- `demo.traffic_trend`（`TIME_SERIES`，折线/柱状趋势图）
- `demo.channel_share`（`CATEGORY_PROPORTION`，饼图/分类对比）
- `demo.system_load`（`GAUGE`，仪表盘/负荷进度）

若在 `prod` Profile 下错误打开 `demo-metrics-enabled=true`，[`ExtScreenProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/screen/guard/ExtScreenProdFailFastGuard.java) 将在应用启动期直接 Fail-Fast 阻断启动。

### 3.3 `ScreenSchema v1` 白名单反注入与可移植导出

- **严禁裸脚本注入**：[`ScreenSchemaValidator`](./src/main/java/io/github/atengk/solid/ext/screen/support/ScreenSchemaValidator.java) 校验顶层版本（固定 `1`）、画布几何（固定 `24` 列、`width` `640~7680`、`height` `480~4320`）、字节上限、卡片数量上限及未声明扩展键 `unknownProperties`（显式拦截 `option`、`formatter`、`script` 等高危键，返回 `117006`）；
- **脱敏可移植 JSON**：导出载体 [`ScreenExportVO`](./src/main/java/io/github/atengk/solid/ext/screen/vo/ScreenExportVO.java) 固定 `format="ateng-solid-screen"`、`schemaVersion=1`，完全剔除 `id`、`tenantId` 与分享凭证，支持 `CREATE` 与 `OVERWRITE_DRAFT` 两种跨环境导入模式。

---

## 4. 安全红线与非功能边界

| 安全维度 | 强制机制 | 防御说明 |
| :--- | :--- | :--- |
| Cloud 网关 C14/C18 去会话隔离 | Gateway `anonymous-only-paths` 声明 `/admin/ext/screen/ws` 与 `/public/ext/screen/**` | 客户端即使在公开/WS 请求夹带有效 `satoken-admin` 或伪造 `X-User-Id`/`X-Tenant-Id`，网关统一剥离身份头并确保零管理信息泄露 |
| WebSocket `ws-ticket-only` 隔离 | 仅接收 URL 查询参数 `?ticket=rtkt_...`；双逻辑端点严格隔离 | 管理端 `rtkt_` 不可连 `/public/ext/screen/ws`，公开 `rtkt_` 不可连 `/admin/ext/screen/ws`；短票据 15s 单次消费即焚，重放拒止 |
| `$subscribe` Fail-Closed 越权阻断 | [`ScreenRealtimeGroupAuthProvider`](./src/main/java/io/github/atengk/solid/ext/screen/realtime/ScreenRealtimeGroupAuthProvider.java) 强验证群组形式 `screen:{tenantId}:{screenId}:{published\|draft}` | 公开投屏凭证试图订阅 `:draft`、跨租户群组或已失效/撤销大屏群组一律返回 `403` 拒绝订阅 |
| 受控分享全链路零明文 | `scr_` 分享令牌存 64 位 SHA-256 摘要；口令采用慢哈希；`sat_` 访问凭证仅置请求头 `X-Screen-Share-Token` 存于 Redis 与前端内存 | `/meta` 解锁前不返还 `schema` 与业务指标；5 次错口令自动锁定 15 分钟（`117014`）；分享撤销/大屏下线/删大屏/停用租户均立即驱逐缓存并触发 WS `4002` 踢断 |
| 多副本防重采样 | [`ScreenClusterLockSupport`](./src/main/java/io/github/atengk/solid/ext/screen/realtime/ScreenClusterLockSupport.java) | 多节点集群并发调度采样周期仅单副本实际持锁查询，避免压垮下游业务库 |

---

## 5. 完整配置清单与验证命令

### 5.1 核心配置与环境变量（前缀 `ateng.solid.ext.screen`）

| 配置键 / 环境变量 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `enabled` / `SOLID_EXT_SCREEN_ENABLED` | `false` | 实时数据大屏模块总开关（关闭态零装配、零建表、零菜单） |
| `realtime-enabled` / `SOLID_EXT_SCREEN_REALTIME_ENABLED` | `false` | WebSocket 实时推流开关（开启时同步激活底层 `ateng.boot.realtime.enabled`） |
| `demo-metrics-enabled` / `SOLID_EXT_SCREEN_DEMO_METRICS_ENABLED` | `false`（`dev` 环境为 `true`） | 内置 4 项零副作用演示指标开关（`prod` 禁止开启） |
| `ws-ticket-ttl-seconds` | `15` | 一次性 `rtkt_` WebSocket 握手短票据有效期（秒） |
| `share-access-ttl-seconds` | `7200` | 免登录投屏解锁后只读 `sat_` 凭证有效期（秒） |
| `max-shares-per-screen` | `20` | 单张大屏允许存在的最大有效未撤销分享数量上限 |
| `max-schema-bytes` | `524288` | 单份 `ScreenSchema` JSON 序列化体积上限（字节，默认 512KB） |
| `max-widgets-per-screen` | `50` | 单张大屏画布允许放置的卡片数量上限 |
| `sampling-poll-interval-ms` | `1000` | 活跃屏幕指标采样调度轮询间隔（毫秒） |
| `metric-query-timeout-seconds` | `3` | 单张卡片指标采样超时上限（秒，超时隔离降级不影响同屏其余卡片） |
| `passcode-max-attempts` | `5` | 公开分享查看口令连续输入错误触发锁定的最大次数 |
| `passcode-lock-minutes` | `15` | 连续输错达到上限后的锁定冷却时长（分钟） |

### 5.2 专属业务错误码（[`ExtScreenResultCode`](./src/main/java/io/github/atengk/solid/ext/screen/enums/ExtScreenResultCode.java) · `117001~117020`）

| 错误码 | 枚举名 | HTTP 状态 | 触发语义 |
| :--- | :--- | :--- | :--- |
| `117001` | `SCREEN_EXTENSION_DISABLED` | `404` | 大屏扩展未启用或当前运行态已关闭 |
| `117002` | `SCREEN_NOT_FOUND` | `404` | 大屏不存在或不属于当前工作租户 |
| `117003` | `SCREEN_NOT_PUBLISHED` | `409` | 大屏尚未发布，禁止访问已发布运行态或创建公开投屏 |
| `117004` | `SCREEN_OFFLINE` | `409` | 大屏已下线，无法继续提供已发布投屏 |
| `117005` | `SCREEN_CODE_EXISTS` | `409` | 当前租户下大屏编码已存在 |
| `117006` | `SCREEN_SCHEMA_INVALID` | `400` | `ScreenSchema v1` 结构、尺寸、体积或未知扩展字段非法 |
| `117007` | `SCREEN_METRIC_NOT_ALLOWED` | `403` | 卡片绑定的指标未在白名单注册或与卡片形态不兼容 |
| `117008` | `SCREEN_METRIC_QUERY_FAILED` | `500` | 指标采样或预览执行异常 |
| `117009` | `SCREEN_SHARE_LIMIT_EXCEEDED` | `429` | 单屏有效分享数超出上限 |
| `117010` | `SCREEN_SHARE_NOT_FOUND` | `404` | 投屏分享链接不存在 |
| `117011` | `SCREEN_SHARE_REVOKED` | `403` | 投屏分享已被管理员撤销 |
| `117012` | `SCREEN_SHARE_EXPIRED` | `403` | 投屏分享链接已过期 |
| `117013` | `SCREEN_SHARE_PASSCODE_INVALID` | `403` | 查看口令错误 |
| `117014` | `SCREEN_SHARE_PASSCODE_LOCKED` | `429` | 连续输错口令次数超限，触发锁定保护 |
| `117015` | `SCREEN_SHARE_ACCESS_TOKEN_INVALID` | `401` | 公开投屏只读凭证（`X-Screen-Share-Token`）缺失、无效或已失效 |
| `117016` | `SCREEN_TENANT_UNAVAILABLE` | `403` | 所属租户已被停用或过期，拒绝继续投放 |
| `117017` | `SCREEN_REALTIME_DISABLED` | `409` | 实时推流通道未启用（客户端须降级使用 `/metrics/snapshot` 轮询） |
| `117018` | `SCREEN_DRAFT_DISCARD_FORBIDDEN` | `409` | 尚未存在已发布快照版本，禁止还原草稿 |
| `117019` | `SCREEN_IMPORT_INVALID` | `400` | 导入的大屏 JSON 格式标识或载体内容不合法 |
| `117020` | `SCREEN_VERSION_CONFLICT` | `409` | 乐观锁版本冲突，大屏已被其他管理员更新 |

### 5.3 验证命令（模块级与聚合编排）

```bash
# 1. 模块单元测试与 Schema/Fail-Fast/Sampling 验证
mvn -pl ateng-solid-common,ateng-solid-ext-screen test -Dtest="*Screen*"

# 2. 单体与 Cloud 集成测试验证（包含 Flyway MySQL/PostgreSQL、真实 WS 握手与 C14 剥离）
mvn -pl ateng-solid-bootstrap,ateng-solid-cloud/ateng-solid-cloud-gateway,ateng-solid-cloud/ateng-solid-cloud-system test -Dtest="*Screen*"

# 3. 根工作区双管理端 + 单体/Cloud 全链路黑盒 E2E 验收（在根仓执行）
bash scripts/solid.sh test all --suite ext-screen
bash scripts/solid.sh test all --mode cloud --suite ext-screen
```
