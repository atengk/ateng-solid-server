# ateng-solid-ext-screen

实时数据大屏中心与受控免登投屏可插拔扩展上下文（`extensionId = "screen"`，后台管理路由 `/admin/ext/screen/**`，公开免登录投屏路由 `/public/ext/screen/**`，双 WebSocket 接入端点 `/admin/ext/screen/ws` 与 `/public/ext/screen/ws`）。同源装配至 `ateng-solid-bootstrap`（单体）与 `ateng-solid-cloud-system`（微服务系统壳），消费共享实时基础设施 `ateng-boot-realtime`，按规范顺位 `160` 维护物理双列隔离表 `ext_screen`、`ext_screen_share` 与菜单权限种子 `56000 ~ 56007`。

---

## Language

**实时大屏 (Realtime Screen)**:
基于固定基准设计分辨率（默认 `1920x1080`）、24 列栅格与 6 类标准可视化卡片构成的可编排监控看板聚合根，严格通过受管白名单指标取数并支持实时 WebSocket 推流或降级轮询展示。
_Avoid_: 在系统中使用任意 SQL 报表、自由代码看板或将大屏混同为 JVM/OS 运维监控页

**画布草稿与已发布快照 (Draft Schema vs Published Snapshot)**:
物理分离存储于 `ext_screen` 的两份版本化画布 JSON（`draft_schema_json` 与 `published_schema_json`）：设计器编排始终作用于草稿并递增 `draft_version`，显式发布后方同步至只读已发布快照供运行态与投屏分享消费。
_Avoid_: 编辑保存直接覆盖线上正在投屏的画布配置，或在未发布草稿上直接开放匿名分享

**白名单指标提供者 (Whitelisted Metric Provider)**:
系统内部或二开业务模块通过实现 `SolidMetricDataProvider` SPI 向大屏注册的安全指标源，显式声明 `metricCode`、5 种规范数据形态、合法参数 Schema 及最小采样间隔下限（`>= 1s`）。
_Avoid_: 允许后台配置裸 SQL、SpEL 表达式、任意外部抓取 URL 或原生 ECharts `option` 脚本回调

**屏幕订阅群组 (Screen Subscription Group)**:
由客户端在 WS 建连后通过 `$subscribe` 加入的屏幕级受管群组（`screen:{tenantId}:{screenId}:{published|draft}`），经 `ScreenRealtimeGroupAuthProvider` 执行 Fail-Closed 校验后承载该屏全部卡片的合流推流。
_Avoid_: 客户端按单张卡片或参数自由拼接群组名订阅，或在服务层使用 `RoomManager` 命名

**受控投屏分享 (Controlled Screen Share)**:
面向免登录大屏展示场景创建的单向哈希凭证分享记录（`ext_screen_share`），仅持久化 `token_hash` 与加盐口令哈希、完整投屏链接仅创建时一次性展示，逻辑主体编码为 `share:{shareId}` 以支持撤销或下线时全集群瞬断。
_Avoid_: 可逆存储并允许二次查询明文分享链接，或允许草稿态/下线态大屏继续被公开访问

**两步投屏解锁与只读访问票据 (Two-Step Share Unlock & Access Token)**:
公开投屏端统一遵循的 `GET /meta ➔ POST /unlock` 安全访问协议：通过解锁校验后颁发的短效只读 `shareAccessToken`（`X-Screen-Share-Token`）与 15 秒一次性 `rtkt_` WS 票据，分别用于快照轮询、WS 建连及断线重换票，并随分享撤销或大屏下线同步驱逐失效。
_Avoid_: 无口令场景跳过解锁直接用长效 `shareToken` 建连 WS，或允许绕过过期与撤销校验继续轮询快照

**跨屏去重单点采样 (Deduplicated Single-Node Metric Sampling)**:
后台调度器先检查屏幕群组在线观众数（`0` 人零查库零广播），再对到期活跃卡片按 `(tenantId, metricCode, paramsHash)` 跨屏合并并以 Redisson 非阻塞短锁在集群内单点采样、带 3 秒单指标超时隔离与 `300ms` `LATEST_ONLY` 合流推送的采集机制。
_Avoid_: 无观众时持续定时空转扫库、多副本节点重复采样同一指标，或使用 `MessageAggregator`/`DebounceBuffer` 命名

**共享实时基础设施 (Shared Realtime Foundation)**:
被剥离出单个业务扩展独占、由 `notice` 与 `screen` 共同按需消费的 `ateng-boot-realtime` 底座及其幂等布尔 OR 开关推导与脚手架 `SHARED_FOUNDATION_ASSETS` 引用计数裁剪机制，确保单裁任一扩展零误杀且仅在双裁归零时净除。
_Avoid_: 强迫运维额外手动配置第三个公共总开关，或在扩展清单中由单一扩展独占绑定共享底座导致裁剪误伤

---

## Boundaries

- **向内允许依赖**：仅依赖 `ateng-solid-common`、`ateng-solid-system-api`（`RemoteTenantService`）、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-flyway`、`ateng-boot-satoken`，以及可选依赖 `ateng-boot-realtime`（`<optional>true</optional>`）与 `ateng-boot-redis`（`<optional>true</optional>`）。
- **绝对禁止依赖**：严禁依赖 `ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-cloud-*`、Dubbo 与 Sentinel；严禁向 `TenantIgnoreTableProvider` 注册 `ext_screen` 与 `ext_screen_share`。
- **双通道零越权边界**：`/public/ext/screen/**` 控制器方法必须全量标注 `@Anonymous` 并由后端通过 `shareToken` 单向哈希反查锁定权威 `tenantId`（忽略外部 `X-Tenant-Id`）；`/admin/ext/screen/ws` 与 `/public/ext/screen/ws` 由网关 `anonymous-only-paths` 清洗并绑定互不兼容的 `endpointId`（`default` vs `screen-public`）防止跨端重放。
