# ADR-0014: 轻量定时任务扩展 (`ext-job-local`) 白名单执行、异步日志与集群同步架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-08`
- **作者**：Ateng
- **关联模块**：`ateng-solid-system-api`、`ateng-solid-system`、`ateng-solid-ext-job-local`、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [`phase2-wave2-spec7b-job-local.md`](../../../docs/specs/phase2-wave2-spec7b-job-local.md) · [`atengk/ateng-solid#164`](https://github.com/atengk/ateng-solid/issues/164) · [`#175`](https://github.com/atengk/ateng-solid/issues/175) · [`atengk/ateng-boot#1206` (`B38`)](https://github.com/atengk/ateng-boot/issues/1206) · [`atengk/ateng-solid#270`](https://github.com/atengk/ateng-solid/issues/270) · [`atengk/ateng-boot#1256`](https://github.com/atengk/ateng-boot/issues/1256)

---

## 1. 背景与难以逆转的约束

在落地 Wave 2 平台级轻量定时任务管理扩展 `ext-job-local`（对接 `ateng-boot-job-local` `B38` 集群同步能力）时，存在四类具有长期结构性影响的设计矛盾，若走捷径将直接引入 RCE 漏洞、状态撕裂、库压写爆或底座误激活缺陷：

1. **动态调度与安全执行红线**：传统定时任务控制台普遍在数据库保存自由文本 `invoke_target` 并经类名反射或 SpEL 表达式调用 Bean 方法，一旦后台权限失守将直接演变为任意代码执行（RCE）；与此同时，代码 `@LocalJob` 注解扫描生成的私有 `MethodInvokingJobHandler` 无法被动态 `LocalJobDynamicReloadHandler` 重建（返空反会导致注销静态任务），两类任务天然拥有不同的在线可编辑边界。
2. **平台专属菜单隔离与超管观察态接口视角的张力**：系统内核 `RemotePermissionServiceImpl` 按工作租户 `effectiveTenantId == 0` 过滤 `platform_only = 1` 菜单，使超管切入业务租户观察态时自动收起平台管理菜单；但 `ext-job-local` 的底层台账与执行日志为全局无租户平台资源，若直接复用 `effectiveTenantId == 0` 门禁或透传观察态 `X-Tenant-Id`，则会与 Wave 2 蓝图要求的“超管观察态接口维持平台全局视角”或安全隔离冲突。
3. **单机内存调度器与分布式日志写爆矛盾**：`ateng-boot-job-local` 默认在调度工作线程同步落盘执行记录、`LocalJobTemplate#getJob` 仅持有单 Pod 内存 `last*` 状态、且默认 `enabled=true` 并自动开启无 `@SaCheck*` 注解保护的 `/actuator/localjobs` 端点。若直接直写数据库、依赖单机最近态或放任底座自启，将在生产多副本部署下造成线程池误启、工作线程阻塞、数据库行锁写爆与跨副本视图分裂。
4. **手动同步触发超时与入参上下文伪造风险**：`LocalJobTemplate#trigger` 为同步阻塞执行，直接用于 HTTP 端点容易打穿网关响应超时；同时底座 `JobTenantMode.PARAM` 仍允许无租户上下文时读取 `params["tenantId"]`，必须严格隔离自由入参保留键与租户绑定渠道。

---

## 2. 核心架构决策

### 2.1 白名单 `SolidLocalJobHandler` 与 `STATIC`/`DYNAMIC` 分层编辑及孤儿态治理

- **决策**：
  1. **白名单受管 SPI 替代自由文本反射**：在 `ateng-solid-ext-job-local` 内部定义 `SolidLocalJobHandler`（暴露 `handlerCode`、`displayName`、`description`、`defaultParamsExample` 与 `execute(context, effectiveParams)`），不污染 `ateng-solid-common`；所有后台创建和编辑的动态任务必须引用已注册白名单编码，服务端严禁保存或解析任何类名、方法名或 SpEL 字符串。
  2. **`JobSource` 分层边界**：
     - **`STATIC`**（代码 `@LocalJob`）：在线仅允许修改**触发规则（`triggerType` + `cron`/`fixedRate`/`fixedDelay`）、启停状态与描述/备注**；并发、超时、重试、集群锁、多租户及降级策略在台账只读展示并以代码为准，**严禁调用 `reload` 与软删**；仅当代码移除该 `@LocalJob` 沦为运行时孤儿态 `UNREGISTERED` 时允许运维手动清理软删。
     - **`DYNAMIC`**（白名单动态任务）：持久化于 `ext_job`，支持除 `jobName` 外全量在线编辑（含更换 `handlerCode` 与 `defaultParams`）并通过 `LocalJobTemplate#reload(jobName)` 触发本机重建及 `B38` `RELOAD` 跨副本广播；运行期找不到对应处理器时不自动删库，保留台账并呈只读 `MISSING_HANDLER`（禁恢复/禁触发，允许编辑换处理器或删除）。
  3. **参数浅合并与演示开关**：仅 `DYNAMIC` 支持持久化 `defaultParams`（合法 JSON 对象 `<= 16KB`）；手动触发传非空 JSON 时执行剥离保留键后的**顶层浅合并覆盖**；内置无副作用 `solidDemoEchoHandler` 受 `demo-handler-enabled` 控制（基础与 `prod` 默认 `false`、`dev`/`test` 默认 `true`），`simulateFailure` 仅非 `prod` 生效。

### 2.2 平台全局无租户双表、菜单/接口守卫分离与异步受控触发

- **决策**：
  1. **平台全局无租户双表与 `TenantProvider` 桥接**：`ext_job`（逻辑删除 `uk_ext_job_name_deleted`）与 `ext_job_log`（物理硬删）均不设 `tenant_id` 列，经 `TenantIgnoreTableProvider` 自动豁免行级多租户过滤；在 `RemoteTenantService` 及 `RemoteTenantDubboFacade` 增量新增 `listAvailableTenantIds()`（开启多租户时实时查库返回未删、正常、未过期租户主键含 `0`；单租户关闭态 `TenantProvider` 直接返回 `["0"]`）。
  2. **菜单零改内核与接口按 `ownerTenantId == 0` 守卫刻意分离**：菜单 `53000 定时任务`（`platform_only = 1`）零侵入沿用内核 `RemotePermissionServiceImpl` `effectiveTenantId == 0` 过滤规则（观察态随其他平台专属菜单同步收起）；后端控制器 `/admin/ext/job-local/**` 则校验管理端会话真实归属租户 `ownerTenantId == 0L` + `@SaCheckPermission`，**忽略工作租户头 `X-Tenant-Id`** 始终面向全局平台台账与日志操作。
  3. **异步投递与双重上下文防伪**：`POST /admin/ext/job-local/{id}/trigger` 捕获操作人上下文后投递专用有界受管线程池（`extJobLocalTriggerExecutor`）异步执行并立即返回受理回执（满队抛 `114009` / 429）；业务自由 JSON `params` 与 `defaultParams` 均强制剥离 `traceId`/`userId`/`tenantId`（叠加底座 `allow-context-override-from-params=false`），仅当任务为 `JobTenantMode.PARAM` 且开启多租户时允许请求顶层强类型字段 `targetTenantId`（经 `RemoteTenantService#isTenantAvailable` 校验）绑定执行租户，其余情形锁定平台租户 `"0"`。

### 2.3 异步微批日志、单调 `last_*` 集群快照与单源 ANSI 两步分批清理

- **决策**：
  1. **有界异步微批日志与溢出保活**：`DbJobLogStorageProvider#saveLog` 写入有界内存队列（默认 `2048`）并由独立后台刷盘线程定期/定量微批落库（摘要截断 `1000` 字符、`error_stack`/`logs_text` 截断 `64KB`；日志分页列表剥离大字段仅详情按需返回）；**队列满时直接丢弃新日志、降频记 `WARN` 并累加丢弃计数，绝不阻塞任务 Worker 线程**。
  2. **集群一致最近执行快照**：在 `ext_job` 冗余 `last_fire_time`、`last_finish_time`、`last_duration_ms`、`last_status`、`last_trace_id`、`last_result_msg`，异步微批刷库后按 `job_name` 取最新记录执行单调条件更新（`WHERE job_name = ? AND deleted = 0 AND (last_fire_time IS NULL OR last_fire_time <= ?)`），**不更新人工审计列 `update_by`/`update_time`**。全部毫秒时长列在 VO 标注 `NumericLongSerializer` 保持 JSON `number`。
  3. **单源清理与 ANSI 两步零方言删除**：启用扩展时默认将底座 `log-cleanup-interval` 置为 `0s` 关闭写入热路径清理，唯一由内置 `@LocalJob("extJobLocalLogCleanupJob")`（默认 `0 30 3 * * ?`、`clusterLock=true`）及受 `retentionDays ∈ [1, 365]` 约束的手工接口执行标准 ANSI 两步法（查过期 `id` 批量 ➔ 按 `id IN (...)` 物理删除）分批清理，零方言兼容 MySQL、PostgreSQL 与 H2。

### 2.4 `ExtJobLocalEnvironmentPostProcessor` 单开关防呆与三段相序

- **决策**：
  1. **单开关联动环境后置处理器**：早于底座环境处理器执行——当 `ateng.solid.ext.job-local.enabled` 未显式为 `true` 时以最高优先级强置 `ateng.boot.job.local.enabled=false`（彻底消除未启扩展却创建调度线程池隐患）；开启时以低优先级注入 `log-cleanup-interval=0s`、`cluster-sync.enabled=true`、`cluster-sync.type=AUTO`、`actuator.enabled=false`、`persist-cluster-locked-log=false`、`allow-context-override-from-params=false`（允许显式配置覆写）；若显式强制 `REDIS` 锁/同步且缺失 Redis 则复用底座启动期 Fail-Fast。
  2. **装配顺序与 `SmartLifecycle` 三段相序**：`ExtJobLocalAutoConfiguration` 声明 `afterName = MybatisPlusAutoConfiguration` / `beforeName = AtengJobLocalAutoConfiguration`，且 `DbJobMetadataRepository#save` 捕获冷启动并发 `DuplicateKeyException` 转幂等更新并在更新时严格保留扩展专属列；停机与启动按 **异步日志刷盘器（`-20`）➔ 动态任务加载器（`-10`）➔ 底座 `LocalJobLifecycleManager`（`Integer.MAX_VALUE - 100`）** 编排，确保停机先排空运行任务再刷尽尾批日志，启动先加载动态任务再激活周期调度。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **动态任务执行目标** | 表存自由文本 `invoke_target` + 反射/SpEL 解析调用 | 存在高危后台 RCE 风险，违背安全基线 |
| **静态任务策略编辑** | 允许在线改静态任务 `timeout`/`strategy`/`clusterLock` 并仅“重启后生效” | 造成本机内存与台账双态撕裂，且远端副本消费 `B38` 同步事件读库合并会导致副本行为不一致 |
| **手动触发模型** | 同步阻塞 HTTP 线程等待 `LocalJobTemplate#trigger` 返回结果 | 长耗时任务或 `QUEUE` 排队会触发网关与浏览器请求超时 |
| **观察态菜单与接口口径** | 修改内核 `RemotePermissionServiceImpl` 让 `53000` 在观察态仍显示，或接口端按观察态 `403` 拒绝 | 改内核破坏全部 `platform_only` 菜单一致性；按观察态直接拒服又违背运维跨租户排查时保留全局调度视图的蓝图要求 |
| **集群最近执行展示** | 不冗余 `last_*` 列，列表每次实时子查询 `ext_job_log` 聚合最新状态 | 大表分页连查性能差且跨库 SQL 兼容性脆弱 |
| **过期日志清理** | 保留底座写入热路径清理，或写 `DELETE ... LIMIT` 方言语句 | 热路径清理造成写放大；`DELETE LIMIT` 在 PostgreSQL 不支持，破坏双库零方言兼容 |
| **底座运维端点** | 随扩展开启保留默认 `/actuator/localjobs` 端点 | 该端点无 `@SaCheck*` 权限校验，存在管理面旁路风险（需用时显式覆盖开启即可） |

---

## 4. 关联后果与约束

1. **对共享内核与底座演进**：`RemoteTenantService` 仅增量 1 个只读方法并透传至 Cloud 系统壳门面，对现有认证/租户核心路径零回归；`ateng-boot` 当前在 `dev` 消费 `1.2.2-SNAPSHOT`（含 `B38` 提交 `f8940d6f`），合入 `main` 与正式发版前须按规定锁回正式版本。
2. **对双端与脚手架裁剪**：双轨前端严格零共享包对称落位 `modules/ext-job-local/` 并依托后端 `GET /cron-preview` 免除前端重型 Cron 库；整模块连同独立网关路由 `solid-ext-job-local`、`JOB_LOCAL_*` 围栏及 `ExtJobLocalProperties`/`LocalJobHandler` 后缀扫描全部纳入 `extensions-manifest.mjs` 统一支持 `--mode full` 零残留裁剪。

---

## 5. 2026-12-16 演进修订（适配 `ateng-boot#1256` 企业级调度契约 · `#270`）

针对上游 [`atengk/ateng-boot#1256`](https://github.com/atengk/ateng-boot/issues/1256) 引入的企业级无中心调度增强契约（[`atengk/ateng-solid#270`](https://github.com/atengk/ateng-solid/issues/270)），经全栈领域梳理后确立以下四项增量架构决策，其余已有边界（白名单防 RCE、双库独立 Flyway、平台全局隔离、微批日志与单源清理）保持不变：

### 5.1 手动异步触发收口至底座 `LocalJobTemplate#triggerAsync`

- **决策**：移除上层独立的 `extJobLocalTriggerExecutor` Bean，改为在请求线程同步绑定 `UserContextHolder`（操作人）与 `TenantContextHolder`（受控目标租户）后直接调用 `localJobTemplate.triggerAsync(jobName, sanitizedParams)`，依托底座 `AsyncContext.wrap` 完整透传四维上下文；保留 `TaskRejectedException` / `RejectedExecutionException` 到 `114009`（`JOB_TRIGGER_QUEUE_FULL`）的业务异常映射，并对返回的 `CompletableFuture` 挂载非阻塞 `whenComplete` 仅记录未预期异常的轻量 `WARN` 观测（避免与底座异常日志形成日志风暴）；[`SolidExtJobLocalProperties`](../../ateng-solid-ext-job-local/src/main/java/io/github/atengk/solid/ext/job/local/properties/SolidExtJobLocalProperties.java) 中的 3 个旧线程池配置属性（`triggerPoolCoreSize`、`triggerPoolMaxSize`、`triggerQueueCapacity`）标记 `@Deprecated` 保持平滑退场。
- **权衡（放弃保留独立舱壁线程池）**：消除上层与底座双线程池重复维护与上下文手动封装负担，统一接入底座 JDK 21 虚拟线程 Worker 与 `LocalJobRuntimeInfo.activeExecutionCount` 活跃数统计；手动触发高频防刷仍由接口层 `@RateLimiter`（30 次 / 60s）承接。

### 5.2 `ext_job_log.execution_tenant_id VARCHAR(64)` 守护根仓 `ADR-0002` 不变量

- **决策**：`ext_job_log` 增补 `node_id VARCHAR(128) NULL` 与 **`execution_tenant_id VARCHAR(64) NULL`**（对外 API 字段命名为 `executionTenantId`，在 `DbJobLogStorageProvider` 与底座 `JobExecutionRecord#getTenantId()` 双向映射），刻意不命名为 `tenant_id`；日志分页查询支持 `nodeId` 包含模糊匹配与 `executionTenantId` 精确匹配，且仅新增 1 条轻量化复合索引 `idx_ext_job_log_tenant_fire (execution_tenant_id, fire_time DESC)` 以控制高频微批写入放大。
- **权衡（放弃直接新增 `tenant_id VARCHAR(64)`）**：根仓 `ADR-0002` 与 `contracts.md` 严格约定全库行级多租户隔离列统一为 `tenant_id BIGINT NOT NULL DEFAULT 0`；而 `ext_job_log` 属于 `TenantIgnoreTableProvider` 豁免的平台全局无租户表，该列仅在 `JobTenantMode.PARAM` 模态记录本次执行的绑定租户审计快照（`IGNORE` 与 `ITERATE` 模态均为 `null`）。改用 `execution_tenant_id` 既无损兼容底座 `String` 类型，又彻底杜绝语义与类型歧义。

### 5.3 `MANUAL` 纯手动任务、三态 `zone`/`clusterLockAutoRenew` 与目标时区预演边界

- **决策**：由于底座 `LocalJobTemplate` 仅提供 `CRON`/`FIXED_RATE`/`FIXED_DELAY` 的增量更新方法且 `STATIC` 注解任务严禁调用 `reload`，确立以下非对称治理与双字段契约：
  1. **纯手动任务（`TriggerType.MANUAL`）**：`DYNAMIC` 动态任务全面支持以 `MANUAL` 创建及在 `MANUAL` 与周期类型间在线互转；`STATIC` 静态任务兼容纳管 `@LocalJob(manual = true)` 为 `MANUAL`，但在线禁止修改触发类型（违规抛 `114007`），防止静态任务转为周期调度后无法转回。全部 `MANUAL` 任务台账固定保持 `RUNNING` 非周期运行态，界面禁用启停开关且 `PUT /{id}/status` 拒绝切换（抛 `100001`）；`GET /page` 的 `triggerType` 筛选同步支持 `MANUAL`。
  2. **配置态 / 生效态分离与显式重置**：`ext_job` 通过双库对称增量脚本 `V1.0.1__ext_job_local_enterprise_upgrade.sql` 增补 `zone VARCHAR(64) NULL` 与 `cluster_lock_auto_renew TINYINT(1) NULL`（PostgreSQL `SMALLINT NULL`，ORM Entity 映射为 `Integer` 以适配跨库契约）；`JobInfoVO` / `JobDetailVO` 同时返回配置态（可空三态 `zone`、`clusterLockAutoRenew`，`null` 表示跟随全局默认）与生效态（`effectiveZone`、`effectiveClusterLockAutoRenew`），避免编辑回显意外固化全局默认值；`JobUpdateRequest` 约定传 `zone=""` 或 `clearClusterLockAutoRenew=true` 时显式重置回 `NULL`（两者省略时维持局部更新不变）；`STATIC` 任务尝试篡改上述字段直接抛 `114007`，且 `DbJobMetadataRepository` 严格读取 `JobDefinition#getClusterLockAutoRenew()` 保留可空三态。
  3. **目标时区预演、统一运行态自省与终态对齐**：`GET /cron-preview` 增量支持可选 `zone` 参数（非法抛 `114004`），按预演目标时区格式化返回 `nextExecutionTimes` 并在 `CronPreviewVO` 回传生效 `zone`；`JobClusterStatusVO` 保留 `clusterLockType` 兼容并直接消费 `LocalJobTemplate#getRuntimeInfo()` 淘汰全限定类名硬编码判断，增量透出 `namespace`、`zone`、`clusterLockEnabled`、`clusterLockAutoRenew`、`workerMode`、`activeExecutionCount`、`registeredJobCount` 7 项自省指标（兼容新增 `JDBC` 锁驱动展示）；同步在 `JobLogStatusEnum` 与双前端补齐底座 `ITERATE` 模态产出的 `PARTIAL_SUCCESS` 终态。

### 5.4 无 Redis 双活 `ateng_job_lock` 按需 DDL 与应用级命名空间隔离默认值

- **决策**：底座 `JdbcJobClusterLockProvider` 所需的纯 ANSI 互斥锁表 `ateng_job_lock` **不纳入** `ext_job_local` 默认 Flyway 迁移脚本（避免单机或已部署 Redis 的默认用户库产生长期空置表，并严守 `auto-create-table=false` 生产 DBA 规范），改为在模块 `README.md` 与多态部署配置模板中提供可直接执行的 MySQL / PostgreSQL 建表 DDL 与 `ateng.boot.job.local.cluster-lock.type=JDBC` 开启指引；同时前置环境处理器直接承接底座 `isolate-by-application-name=true` 默认值不予压低，并在模板与文档中补齐滚动升级平滑回退开关与 `alert.anti-storm.store-type` 分布式防风暴配置说明。
