# ADR-0018: 实时数据大屏扩展 (`ext-screen`) 与共享实时底座 (`ateng-boot-realtime`) 解耦架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-12`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-security`、`ateng-solid-ext-notice`、`ateng-solid-ext-screen`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架裁剪与引用计数演进）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P0) 总蓝图](../../../docs/specs/phase2-wave3-p0-extensions-blueprint.md) · [`Spec 8C` 详细实施规格](../../../docs/specs/phase2-wave3-spec8c-screen-and-realtime-decouple.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`atengk/ateng-solid#198`](https://github.com/atengk/ateng-solid/issues/198) · [`atengk/ateng-boot#1221` (`B54`)](https://github.com/atengk/ateng-boot/issues/1221) · [`atengk/ateng-boot#1224` (`B57`)](https://github.com/atengk/ateng-boot/issues/1224) · [`atengk/ateng-cloud#215` (`C14`)](https://github.com/atengk/ateng-cloud/issues/215) · [`atengk/ateng-cloud#217` (`C16`)](https://github.com/atengk/ateng-cloud/issues/217) · [`atengk/ateng-ui#397~#399` (`U26~U28`)](https://github.com/atengk/ateng-ui/issues/397)

---

## 1. 背景与难以逆转的约束

在收敛 Wave 3 (P0) 第三项扩展 **`ext-screen`**（白名单指标实时 WebSocket 推流大屏 + 免登录受控投屏 + 24 列分层双轨画布）并同步推进共享实时基础设施解耦时，经过对 `ateng-boot-realtime`（`B57`）、`ateng-cloud-gateway`（`C14`、`C16`）、`ateng-ui`（`U26~U28`）及现网 `ext-notice` / 双轨前端的一手源码实证核查，暴露出五类需要长期固化的结构性张力：

1. **Cloud 网关 WS 短票据与下游 `AtengHandshakeInterceptor` 的衔接断层**：若在网关开启 `ateng.cloud.gateway.security.ws-ticket.enabled=true`，`SaTokenGatewayFilter` 会在边缘用 Redis Lua 核销并默认剥离 `?ticket=...` Query 参数，仅向后端注入 `X-User-Id`、`X-Tenant-Id` 与 `Same-Token`（不携带 `originTenantId`、`roles`、`permissions`、`scopes` 与 `endpointId`）；而下游 `AtengHandshakeInterceptor` 在 `allow-anonymous=false` 且提取不到任何凭据 Token 时会直接返回 `401`，根本不会进入 `RealtimeHandshakeAuthChain`。
2. **免登录投屏链接的口令防绕过、明文隔离与全集群瞬断**：浏览器公开投屏页需要同时支持“无口令直开”与“带查看口令解锁”，且一旦管理员撤销分享或下线大屏，必须毫秒级切断全部已连接的投屏 WebSocket 与后续 HTTP 快照轮询；同时历史分享链接若支持无限次明文查询回显将扩大凭据泄漏面。
3. **动态指标防注入（禁裸 SQL / SpEL）、防客户端恶意遍历与多副本采样放大**：若允许后台填写裸 SQL、SpEL 表达式或任意远程抓取 URL，将直接引入 RCE/SSRF/越权读库高危漏洞；若允许客户端 WS 帧自由拼装 `(metricCode, params)` 订阅群组，将暴露跨租户或未发布指标探测面；多节点各自独立定时扫库则会造成数据库热点放大。
4. **`ateng-boot-realtime` 被 `ext-notice` 独占耦合与单裁误杀风险**：现网仅有 `ateng-solid-ext-notice/pom.xml` 直接依赖 `ateng-boot-realtime`，且所有配置文件将 `ateng.boot.realtime.*` 封入 `EXT:NOTICE_CFG` 围栏并锁死 `websocket.enabled: false`，旧版 `scripts/customize` 亦缺乏共享依赖引用计数能力，导致单裁 `notice` 会使 `ext-screen` 编译崩溃，单开 `ext-screen` 时配置开关互相覆盖。
5. **双轨前端零共享源码包约束与公开 SPA 路由代理避碰**：`ADR-0010` 禁止 `admin-web` 与 `admin-web-vben` 抽取私有共享包且禁止 VBen 引入 `@atengk/*` / `gridstack`，但两套管理端运行同一份已发布大屏 JSON 时必须保持 24 列网格像素级同构；同时前端公开投屏页面 URL 必须避开反代至后端的 `/public/ext/screen/**` 前缀。

---

## 2. 核心架构决策

### 2.1 WS 握手短票据下沉核销与 Cloud/单体同源路由（`anonymous-only-paths` + `SaTokenWhitelistProvider`）

- **决策**：
  1. **网关保持 `ws-ticket.enabled: false`，走 `anonymous-only-paths` 纯匿名清洗透传**：在 `ateng-solid-cloud-gateway` 与 Nacos 网关模板中，将 `/admin/ext/screen/ws` 与 `/public/ext/screen/**` 一并纳入 `[C14]` `ateng.cloud.gateway.security.anonymous-only-paths`（清洗外部伪造 `X-User-Id`/`X-Tenant-Id`/`Same-Token`、强制跳过 `populateAuthHeaders` 禁注管理端会话、签发内部 `Same-Token`）；同时依托 `[C16]` 默认能力完成 `ticket`/`ws_ticket` 访问日志脱敏、`GatewayCryptoFilter` 对 `GET + Upgrade: websocket` 短路绕行及 `ateng.cloud.gateway.websocket.max-frame-payload-length: 512KB` 大帧透传；**网关侧保持 `ws-ticket.enabled: false`**。
  2. **下游统一消费 `rtkt_` 短票据**：在 `bootstrap` 与 `cloud-system` 进程内，`ExtScreenAutoConfiguration` 通过 `SaTokenWhitelistProvider` SPI 动态放行 `/admin/ext/screen/ws` 与 `/public/ext/screen/**`（避免在 YAML 中覆写 `ateng.boot.satoken.white-list` 冲掉 `/actuator/**` 等默认白名单），并在 `SolidSecurityWebMvcConfigurer` 的 `TenantAvailabilityInterceptor` 排除清单追加 `/admin/ext/screen/ws`。WS 握手全部统一由 `AtengHandshakeInterceptor` + `RealtimeHandshakeTicketAuthProvider` 执行一次性 `rtkt_` 原子核销与 `endpointId` 校验，完整保留 `userId`、`tenantId`、`originTenantId`、`roles`、`permissions`、`scopes` 与 `authType`（单体与 Cloud 100% 同构，且不改外部 `ateng-boot-realtime` 源码）。
  3. **多端点隔离与超管切租户**：主端点 `/admin/ext/screen/ws`（`default`）强锁 `allowed-auth-types: [ws_ticket]`、`read-only: true`、`token-query-param-names: [ticket, ws_ticket]`；公开投屏端点 `/public/ext/screen/ws`（`screen-public`）强锁 `allowed-auth-types: [share_ticket]`、`read-only: true`、`max-connections-per-user: 0`。超管在后台切换顶部工作租户时，前端立即断连并在列表/运行态协同重置（不再在 WS 建连后支持同连接动态切换租户）。

### 2.2 免登录受控投屏两步解锁、`share:{shareId}` 主体与一次性分享链接

- **决策**：
  1. **统一两步解锁协议**：全部公开投屏场景统一遵循 `GET /public/ext/screen/shares/{shareToken}/meta`（仅返回标题、`passcodeRequired`、设计尺寸与主题，绝不暴露画布 JSON 与指标数据） ➔ `POST /public/ext/screen/shares/{shareToken}/unlock`（无口令传空自动静默完成；有口令校验加盐 `passcode_hash` 并按 `shareId + clientIp` 叠加密防爆破 5 次错锁 15 分钟）。`unlock` 通过后返回已发布画布、`realtimeEnabled`、一枚绑定 `shareId/screenId/tenantId` 的短效只读访问票据 `shareAccessToken`（前端通过 `X-Screen-Share-Token` 头用于轮询快照与 WS 断线重换票）以及首连 `15s` `rtkt_` 票据；仅在 `unlock` 时更新 `last_access_time`，避免轮询写放大。
  2. **一次性完整链接展示与双向瞬断**：`ext_screen_share` 仅持久化单向 SHA-256 `token_hash`、展示前缀 `token_prefix` 与加盐 `passcode_hash`，**完整投屏 URL 仅在创建返回时一次性展示**，不提供二次明文查询接口。公开投屏 WS 逻辑用户主键统一编码为 **`"share:" + shareId`**（携带 `authType="share_ticket"`、`scopes=["screen:share:" + shareId]`）；管理员撤销分享、删除分享、下线或删除大屏时，事务提交后同步清理 Redis 中该分享对应的全部 `shareAccessToken`（依托 `shareId -> tokens` 反向索引）并调用 `RealtimeTemplate.kickoutUser("share:" + shareId)` 跨节点即时踢断所有在线投屏会话。
  3. **前端 SPA 路由避碰**：双轨前端公开投屏页面统一挂载至 **`/screen/share/:shareToken`**，彻底避开 Nginx/Vite 反向代理至后端的 `/public/ext/screen/**` 前缀。

### 2.3 屏幕级群组订阅、白名单 5 形态指标契约与跨屏去重单点采样

- **决策**：
  1. **屏幕级群组 + Fail-Closed 鉴权**：启用 `ateng.boot.realtime.group.client-subscribe-enabled=true` 与 `allow-subscribe-on-read-only=true`，装配 `ScreenRealtimeGroupAuthProvider`（实现 `RealtimeGroupAuthProvider`）。客户端连接后仅允许通过 `$subscribe` / `$unsubscribe` 订阅屏幕级群组 **`screen:{tenantId}:{screenId}:published`** 或 **`screen:{tenantId}:{screenId}:draft`**（严格校验会话租户一致、后台状态/权限匹配或公开分享仅可加入自身绑定的 `:published` 群组），**严禁客户端自定义按卡或按指标参数拼装群组名**。
  2. **严格白名单与 5 种规范数据形态**：`ateng-solid-common` 新增 `SolidMetricDataProvider` SPI，严禁后台配置裸 SQL、SpEL 表达式或任意远程抓取 URL；定义 **5 种强类型数据形态**（`KPI` / `TIME_SERIES` / `CATEGORY_PROPORTION` / `GAUGE` / `RANK`）服务 6 类标准卡片（`kpi` / `line` / `bar` / `pie` / `gauge` / `rank`），并规定 `minIntervalSeconds >= 1`。内置 **4 个**无副作用演示指标（`demo.realtime_kpi`、`demo.traffic_trend`、`demo.channel_share`、`demo.system_load`，默认仅 `dev` 开启）与 **1 套** `1920x1080` 开箱模板。
  3. **无人零空转 + 跨屏去重单点采样 + 合流背压**：后台调度器按 `1s` 节拍扫描活跃群组，通过 `RealtimeTemplate.getClusterGroupMemberCount(groupId) > 0` 跳过无人观看的大屏，实现**无人观看 0 查库 0 广播**；对存在观众的大屏，提取到期卡片引用的 `(tenantId, metricCode, paramsHash)` 跨屏去重，并通过 Redisson 非阻塞短锁在集群内保证同一周期仅单点采样、单次 `SolidMetricDataProvider#query` 施加 `3s` 超时隔离；经 `ScreenMetricPublisher` 调用 `RealtimeTemplate.sendToGroupCoalesced(groupId, coalesceKey, RealtimeMessage.ofDroppable(...), CoalesceMode.LATEST_ONLY)`（合流窗 `300ms`）结合底座 `BufferOverflowPolicy.DROP_OLDEST_DROPPABLE` 与 `512KB` 帧上限保障高频推流平稳不雪崩。

### 2.4 大屏三态生命周期、草稿/发布双列隔离与多租户安全校验

- **决策**：
  1. **`DRAFT` / `PUBLISHED` / `OFFLINE` 三态与版本差异**：`ext_screen` 物理分离 `draft_schema_json` 与 `published_schema_json`，配套递增版本号 `draft_version` / `published_version`。设计器保存只改草稿并递增 `draft_version`，支持「放弃草稿还原至已发布」；`DRAFT` 禁止创建分享；`OFFLINE` 保留已发布快照与分享元数据不删库，但立即踢断在线投屏并令所有公开投屏访问返回“大屏已下线”，重发布后未过期且未撤销的历史分享自动恢复可用；逻辑删除大屏级联软删关联分享并踢断在线 WS。
  2. **设计器按需预览与运行时跨租户保护**：设计器内拖拽调整卡片通过 `POST /admin/ext/screen/metrics/preview` 按需预览数据（避免 1s WS 推流干扰 GridStack 交互），全屏实时推流预览走运行态 `?mode=draft`（需 `ext:screen:design` 权限）；超管切顶部工作租户时前端若停留在具体大屏设计器或运行态页面，立即断开 WS 并自动跳回 `/ext/screen` 列表页；公开投屏端点与后台定时采样器在解析出非 `0` `tenantId` 时均显式调用 `RemoteTenantService#isTenantAvailable(tenantId)` 兜底校验租户有效性。

### 2.5 `ateng-boot-realtime` 解耦、双扩展幂等 OR 推导与共享底座引用计数裁剪

- **决策**：
  1. **依赖上收与双扩展幂等布尔 OR 推导**：将 `ateng-boot-realtime` 从 `ext-notice` 独占依赖中剥离，在 `ext-notice` 与 `ext-screen` POM 中标为 `<optional>true</optional>`，并在 `bootstrap` 与 `cloud-system` 中通过 `EXT:REALTIME_SHARED_DEP` / `EXT:REALTIME_SHARED_CFG` 统一托管共享基础设施。**不引入需要运维人工配置的第 3 个总开关**，而是由 `ExtNoticeEnvironmentPostProcessor` 与 `ExtScreenEnvironmentPostProcessor` 各自独立、幂等地对环境变量/配置执行布尔 OR 推导：
     - `sseEffective = notice.enabled && notice.realtime-enabled`
     - `wsEffective = screen.enabled && screen.realtime-enabled`
     - `ateng.boot.realtime.enabled = sseEffective || wsEffective`（同步精准启停 `sse.enabled` 与 `websocket.enabled`）。
     同步加固 `SseNoticeChannelSender` 联合判定 `ateng.boot.realtime.sse.enabled=true`，并重构 `ext-notice` 旧测试中对 `websocket.enabled == false` 的写死断言（保留 `ExtNoticeRealtimeTenantAutoConfiguration` 仅针对 `/admin/ext/notice/stream` 锁定 `originTenantId` 的行为，其余端点自然委派给底座 `DefaultRealtimeTenantResolver`）。
  2. **脚手架共享依赖引用计数裁剪**：同步在根仓 [`ADR-0008`](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) 与 `extensions-manifest.mjs` 新增 **`SHARED_FOUNDATION_ASSETS`** 引用计数模型（首期纳管 `realtime` 归属 `['notice', 'screen']`，并预留给后续 `Spec 8D` `['auth-otp', 'message']`），仅当归属扩展全部被裁剪时才移除共享底座依赖、配置围栏、Nginx/Vite 通用代理及 `guards.mjs` 基线锚点。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **WS 票据核销位置** | 开启网关 `ws-ticket.enabled=true` 在边缘消耗 `?ticket=` 并剥离参数 | 网关核销后不携带 `originTenantId`/`roles`/`permissions`/`scopes`，且剥离参数后下游 `AtengHandshakeInterceptor` 因无 Token 无法直接进入 `RealtimeHandshakeAuthChain`，强改需二改外部底座 |
| **投屏免登录模式** | 无口令时前端用长效 `shareToken` 直接建连 WS，有口令时再换票 | 存在两套分支协议，且分享中途开启口令或撤销后难以在所有入口统一阻断与驱逐访问令牌 |
| **WS 订阅粒度** | 允许前端按卡片自由发送 `(metricCode, params)` 订阅具体指标房间 | 暴露指标探测与任意参数遍历攻击面，且缺乏屏幕/分享级权限边界与跨屏去重能力 |
| **画布配置与取数** | 支持管理员后台写自定义 SQL/SpEL 或直接透传原生 ECharts `option` JSON | 裸 SQL/SpEL 与 JS `formatter` 字符串构成高危安全注入面，且极易破坏双轨渲染像素一致与版本校验 |
| **实时总开关治理** | 要求运维手动额外配置 `SOLID_REALTIME_ENABLED=true` 环境变量 | 单开 `notice` 或 `screen` 时极易漏配导致实时通道静默失效，提升部署与 E2E 编排心智负担 |
| **分享链接回显** | 数据库可逆加密存储完整 `shareToken` 并允许管理台随时复制原链接 | 扩大公开免登录凭据长期泄漏面；采用单向 `token_hash` + 一次性展示 + 撤销重建更契合安全基线 |

---

## 4. 关联后果与约束

1. **对共享内核与既有扩展**：`ateng-solid-common` 新增 `io.github.atengk.solid.common.spi.screen.*` 轻量 SPI 与 `NoopScreenMetricPublisher` 兜底，不影响未启用大屏扩展的系统性能；`ext-notice` 在单开、双开与裁剪 `screen` 四态下均维持既有 SSE 行为不变（仅解除测试对 `websocket.enabled == false` 的写死锁定）。
2. **对脚手架 `customize.sh` 与后续 `Spec 8D`**：引用计数裁剪表 `SHARED_FOUNDATION_ASSETS` 随 `Spec 8C` 一并建立，后续 `Spec 8D`（`ext-message`）可直接复用同一机制注册 `ateng-boot-{sms,mail}` 与 `[auth-otp, message]` 的共享归属。
3. **对底座联调与 `main` 锁版门禁**：`Spec 8C` 消费 `ateng-boot` `B54`/`B57`（`1.2.2-SNAPSHOT`）、`ateng-cloud` `C14`/`C16`（`1.1.2-SNAPSHOT`）及 `ateng-ui` `U26~U28`（本地 Yalc）且外部三底座源码维持零修改；`dev` 分支允许携带联调版本推进全量编码与测试，合入 `main` 与正式发版前必须待三底座正式发布并锁回正式版本号。
