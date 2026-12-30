# ADR-0011: 通知公告中心（`ext-notice`）混合零扇出回执、双视角隔离与 SSE 收口决策

- **状态**：`Accepted`
- **日期**：`2026-12-05`
- **作者**：Ateng
- **关联模块**：`ateng-solid-ext-notice`、`ateng-solid-system-api`、`ateng-solid-system`、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [`atengk/ateng-boot#1198` (`B35`)](https://github.com/atengk/ateng-boot/issues/1198) · [`atengk/ateng-boot#1199` (`B36`)](https://github.com/atengk/ateng-boot/issues/1199) · [`atengk/ateng-boot#1202` (`B41`)](https://github.com/atengk/ateng-boot/issues/1202) · [`atengk/ateng-solid#143` (`Spec 6C`)](https://github.com/atengk/ateng-solid/issues/143)

---

## 1. 背景与难以逆转的约束

作为第二阶段 Wave 1 的消息域可插拔扩展，`ateng-solid-ext-notice` 需同时支撑低成本的全员/定向站内通知、SaaS 多租户观察态下的实时触达、以及 MySQL / PostgreSQL / H2 跨库无方言摩擦运行。该领域存在三类一旦落库建模或外放协议后难以低成本逆转的架构分叉：

1. **全员扇出与状态机不可逆分叉**：全员公告若在发布时同步写入全租户回执会引发大租户写爆，若跨租户广播或混用 `sys_user` 会破坏租户隔离；而若允许已撤回/已发布记录直接修改内容或被直接删除，将污染历史已读回执的审计真实性；
2. **个人收件箱与管理工作视角混淆分叉**：在多租户跨租户观察态下，平台超管切入目标租户 `X-Tenant-Id` 时若把个人铃铛与 SSE 也切走，会导致本人消息流撕裂；同时若管理端选择定向部门/角色/用户直接复用 `/admin/system/**`，会使仅有 `ext:notice:create` 权限而无 `system:user:list` 的公告编辑员遭遇 `403`；
3. **`ateng-boot-realtime` (`B36`) 默认装配与 SSE 断连风险**：核查 `ateng-boot-realtime:1.2.2-SNAPSHOT` 确认其默认 `enabled=true`、`cors.allowed-origins=["*"]`、`GhostConnectionDetector` 按 `idleTimeout=60s` 检查上行活跃度强杀无上行心跳的 SSE 连接，且 `AtengSseController` 优先接受 `?userId`/`?tenantId` 参数；同时前端 `useExtensionSlotContext` 在切租户瞬间（`switching=true`）会短暂清零扩展集合。

---

## 2. 核心架构决策

### 2.1 混合零扇出回执模型与跨库幂等策略
- **决策**：
  1. **正交类型与严格状态机**：`noticeType`（`ANNOUNCEMENT` / `MESSAGE`）与 `targetType`（`ALL` / `DEPT` / `ROLE` / `USER`）完全正交；仅 `DRAFT` 与 `SCHEDULED` 可编辑，仅 `DRAFT` 与 `REVOKED` 可删除；`REVOKED` 为不可逆终态（撤回即从收件箱与未读数隐身，重发由前端复制预填新建草稿）；
  2. **混合双表与隐身隔离**：`ext_notice` + `ext_notice_receipt`（`uk_ext_notice_receipt_pair(tenant_id, notice_id, user_id)`）。`ALL` 全员公告发布时零扇出，收件箱与未读数动态 `LEFT JOIN` 聚合且仅纳入 `publish_time >= currentUser.createTime`，首次已读或隐藏时惰性写入回执；用户“隐藏”仅置 `is_hidden = 1`（不伪造 `is_read = 1`），`ALL` 公告管理端明细仅分页展示已读人员回执；
  3. **定时解析与防死循环**：`SCHEDULED` 提交时做容量预检（`<= 5000`），`@Scheduled` 跨租户扫描并在到点触发时切入对应 `tenantId` 实时解析最新在职未删用户；若因组织扩张超限则 CAS 退回 `DRAFT` 并记录 `fail_reason` 打破重试死循环，解析为 `0` 人则正常完成发布；
  4. **零方言幂等批写**：摒弃 `INSERT IGNORE` / `ON CONFLICT` 方言 SQL，统一采用“分批查已有配对 -> 仅插入缺失项 -> `DuplicateKeyException` 兜底收敛”与两步法 `全部已读`，保证 MySQL / PostgreSQL / H2 行为一致；
  5. **纯文本与防外链**：正文采用纯文本存储与 `white-space: pre-wrap` 安全渲染（零富文本/Markdown XSS 暴露面），`bizUrl` 前后端双校验仅放行单 `/` 开头的站内相对路由。

### 2.2 双视角准入隔离与最小只读目标选择器
- **决策**：
  1. **双视角分离**：`AdminProfileVO.enabledExtensions` 与 `/admin/ext/notice/{inbox/**,unread-count,stream}` 个人端点按登录人**归属租户（`ownerTenantId`）套餐**裁决（平台 `"0"` 恒有效），前端零菜单守卫继续锁定 `/403`；管理页 `/ext/notice` 与管理端点按**工作租户（`effectiveTenantId`）套餐 + `ext:notice:*` 权限**控制；
  2. **跨模块最小只读契约**：在 `AdminProfileDTO` 增补 `createTime`，并在 `ateng-solid-system-api` 新增 `RemoteRecipientService`（`cloud-system` 补齐 1:1 `RemoteRecipientDubboFacade`）；`ext-notice` 暴露受 `ext:notice:create | ext:notice:update` 保护的 `/admin/ext/notice/targets/{depts,roles,users}` 只读选择器（仅返回 ID 与展示名，零手机号/邮箱），彻底解耦公告权限与系统用户管理权限；
  3. **内部发送与触达 SPI**：`NoticeSendService`（默认 `MESSAGE`）与事务提交后触达扩展点 `NoticeChannelSender` SPI（Wave 1 内置 `SseNoticeChannelSender`）均先内聚于 `ateng-solid-ext-notice`，触达失败仅记 `WARN` 不回滚主库。

### 2.3 `B36` SSE 独占收口与超管观察态不断连防线
- **决策**：
  1. **配置锁定与前置安全守卫**：显式设置 `ateng.boot.realtime.enabled=${SOLID_EXT_NOTICE_REALTIME_ENABLED:false}`、`websocket.enabled=false`、`sse.path=/admin/ext/notice/stream`、`cors.allowed-origins=[]`、`auth.login-type=admin`、`auth.token-name=satoken-admin` 与 `heartbeat.interval=25s`（`B41`/`#1202` 在底座 `8a770c88` 闭环后，单向 SSE 已豁免 `60s idleTimeout` 误杀，上层已移除临时 `heartbeat.idle-timeout=35m` 兜底）；同时在 `ext-notice` 保留前置 `HandlerInterceptor` 守卫 `/admin/ext/notice/stream`，强制核验双开关、`ownerTenantId` 租户套餐权限并零容忍拒收任何 `?userId`/`?tenantId` 参数；
  2. **轻量信封与防瞬态断连**：`event: notice` 仅广播轻量信封（不含长正文），`ALL` 公告走单条 `sendToTenantAfterCommit`；前端采用模块级会话作用域单例管理 `fetch + ReadableStream` SSE（忽略 `tenantStore.switching` 瞬态抖动，仅消费 `event === 'notice'` 为未来多事件复用留界），未启用实时开关或降级态下结合聚焦同步与 `60s` 间隔校准未读数；Cloud 网关增设 `solid-ext-notice` 与长超时 `solid-ext-notice-stream` 独立路由。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **全员公告回执** | 发布时同步/异步将全租户在职员工全部写入 `ext_notice_receipt` | 大租户下触发瞬间写放大与锁竞争，且后续新入职员工与历史公告边界难以界定 |
| **幂等写入语法** | 编写 MySQL `INSERT IGNORE` 与 PG `ON CONFLICT DO NOTHING` 双套方言 SQL | 增加 `@db-dialect` 维护成本与 H2 双模测试适配摩擦；标准 ANSI 批查补插性能已满足上限 `5000` 约束 |
| **定向选人权限** | 管理页直接调用 `/admin/system/{dept,role,user}/**` | 迫使只负责发公告的运营账号必须额外持有 `system:*:list` 权限，打破最小授权原则 |
| **正文排版富文本** | 存储 HTML 或引入第三方 Markdown 解析器 | 引入跨端双栈维护成本与存储型 XSS 风险；纯文本 + `bizUrl` 站内跳转满足企业后台刚需 |
| **组件内持 SSE** | 将 SSE 生命周期绑定在 `NoticeBell` 顶栏插槽组件的挂载/卸载 | 超管跨租户切换时 `useExtensionSlotContext` 瞬态归零会误触发组件卸载重建与断连 |

---

## 4. 关联后果与约束

1. **对 `ateng-boot` 底座演进**：`B41`（[`atengk/ateng-boot#1202`](https://github.com/atengk/ateng-boot/issues/1202)）已于 `2026-12-05` 在底座 `dev`（`8a770c88`）闭环，`ext-notice` 已清除临时 `idle-timeout=35m` 抬高配置并刷新 `1.2.2-SNAPSHOT` 联调；`main` 合入与正式发版前随 `v1.2.2` 锁回正式版本号。
2. **对脚手架裁剪（`customize.sh --mode full`）**：`ext-notice` 在 `extensions-manifest.mjs` 中同时纳管 `ateng-solid-ext-notice`、`ateng-boot-realtime` 配置围栏、双网关路由 `solid-ext-notice` / `solid-ext-notice-stream`、双端 `src/modules/ext-notice` 及 `SOLID_EXT_NOTICE_*` 环境变量，确保裁剪时零实时依赖残留。
3. **对模块架构守卫**：扩展包受 `ArchitectureGuardTest` 规则 16 与规则 18 约束，禁止反向依赖 `system` 实现、`auth`、`security` 与 Cloud/Reactive API；`system-api` 新增 `RemoteRecipientService` 须在 `cloud-system` 补齐 1:1 `RemoteRecipientDubboFacade`。

---

## 5. 演进注记

### 2026-12-30 · 第五阶段 `Spec 13A` 修订（安全站内深链查询串、SSE 游标增量同步与跨端免打扰偏好）

1. **`bizUrl` 安全查询串放行与联动修复**：在保持单 `/` 站内相对路径防外链与防路径遍历底线不变的前提下，将 `ExtNoticeContextSupport#validateAndNormalizeBizUrl` 放宽为支持安全字符白名单查询串（`?k=v&...`，键与值仅限 `[a-zA-Z0-9._-]+`，总长 `<= 255`），使审批工作流与异步任务中心通知深链可直达目标详情抽屉；同步修复 `WorkflowNotificationListener` 立即发信误传非空 `publishTime` 触发 `111008` 的存量缺陷。
2. **SSE `eventId` 绑定与 `/inbox/sync` 增量同步**：`SseNoticeChannelSender` 改为 3 参 `RealtimeMessage.of(String.valueOf(noticeId), EVENT_NOTICE, envelope)` 使 SSE `id:` 帧等于 `noticeId`；断线补偿采用显式 `GET /admin/ext/notice/inbox/sync`（`(publish_time, id)` 升序游标返回完整最新回执状态与游标）而不注册底层 `RealtimeOfflineMessageProvider`，避免回放丢失最新已读/隐藏状态与绕开底座离线开关耦合。
3. **跨端免打扰偏好（`V1.0.1`）**：新增双库无软删表 `ext_notice_user_pref`（`uk_ext_notice_pref_tenant_user (tenant_id, user_id)`）及 `GET / PUT /admin/ext/notice/preferences`（锁定 `ownerTenantId` + 套餐门控 + `UserDeletedEvent` 自动清理），默认开启紧急告警穿透。
