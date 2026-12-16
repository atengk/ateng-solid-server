# ateng-solid-ext-job-local 平台轻量定时任务与执行日志管理扩展模块

> 一句话定位：Wave 2 平台级可插拔调度域扩展（路由前缀 `/admin/ext/job-local/**`，业务错误码段 `114000~114999`，独立 Flyway 模块 `ext_job_local`，菜单种子 `53000~53006` 全量标记 `platform_only = 1`），基于底座轻量定时任务引擎提供 `@LocalJob` 代码静态任务台账纳管、[`SolidLocalJobHandler`](./src/main/java/io/github/atengk/solid/ext/job/local/spi/SolidLocalJobHandler.java) 白名单受控动态任务、异步有界手动触发与保留键剥离、有界微批日志存储与集群单调快照，以及 ANSI 两步零方言分批日志治理；严格受 `ateng.solid.ext.job-local.enabled=true`（默认 `false`）单开关条件守卫，零耦合系统核心实现。

---

## 0. 对外契约、核心组件与端点全景速查

| 能力域 | 产物 / 入口 | 核心端点 / SPI / 配置键 | 核心输入 / 输出与边界约定 | 锚定验证测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 任务台账全生命周期与状态治理 | [`ExtJobLocalController`](./src/main/java/io/github/atengk/solid/ext/job/local/controller/ExtJobLocalController.java)<br/>[`ExtJobLocalManageService`](./src/main/java/io/github/atengk/solid/ext/job/local/service/ExtJobLocalManageService.java) | `GET /admin/ext/job-local/page` (`ext:job-local:list`)<br/>`GET /admin/ext/job-local/{id}` (`ext:job-local:list`)<br/>`POST /admin/ext/job-local` (`ext:job-local:create`, `@Idempotent`, `@OperateLog`)<br/>`PUT /admin/ext/job-local/{id}` (`ext:job-local:update`, `@OperateLog`)<br/>`PUT /admin/ext/job-local/{id}/status` (`ext:job-local:update`, `@OperateLog`)<br/>`DELETE /admin/ext/job-local/{ids}` (`ext:job-local:delete`, `@OperateLog`) | 平台专属全局域（强制登录人真实归属租户 `ownerTenantId == 0L` 且免疫 `X-Tenant-Id` 观察态头）；支持 `STATIC` 与 `DYNAMIC` 分层治理、`zone` 时区覆写与三态 `clusterLockAutoRenew`（同步输出配置态与生效态）；`DYNAMIC` 支持 `MANUAL` 及周期互转，`STATIC` `@LocalJob(manual=true)` 只读展示且禁互转；`MANUAL` 恒定 `RUNNING` 且禁启停切换（`100001`）；活跃静态任务禁删（`114006`） | [`ExtJobLocalLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtJobLocalLifecycleAndApiIntegrationTest.java)<br/>[`CloudSystemExtJobLocalEnabledIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtJobLocalEnabledIntegrationTest.java) |
| 异步手动触发、白名单检索与调度观测 | [`ExtJobLocalController`](./src/main/java/io/github/atengk/solid/ext/job/local/controller/ExtJobLocalController.java)<br/>[`SolidLocalJobHandlerRegistry`](./src/main/java/io/github/atengk/solid/ext/job/local/spi/SolidLocalJobHandlerRegistry.java)<br/>[`ExtJobLocalParamSupport`](./src/main/java/io/github/atengk/solid/ext/job/local/support/ExtJobLocalParamSupport.java) | `POST /admin/ext/job-local/{id}/trigger` (`ext:job-local:trigger`, `@RateLimiter` 30次/60s, `@OperateLog`)<br/>`GET /admin/ext/job-local/handlers` (`ext:job-local:list`)<br/>`GET /admin/ext/job-local/cron-preview` (`ext:job-local:list`, 支持可选 `zone`)<br/>`GET /admin/ext/job-local/cluster-status` (`ext:job-local:list`) | `PAUSED` 态允许手工试跑，`UNREGISTERED`/`MISSING_HANDLER` 阻断（`114008`）；收口委托底座 `LocalJobTemplate#triggerAsync`（透传四维上下文，满队拒收抛 `114009`）；入参剥离 `traceId`/`userId`/`tenantId` 并浅合并 `defaultParams`；`cron-preview` 支持指定 `zone`（缺省取引擎默认时区）；`cluster-status` 基于 `getRuntimeInfo()` 输出 `namespace`/`zone`/`workerMode`/`activeExecutionCount`/`registeredJobCount` 等运行态快照 | [`ExtJobLocalParamAndTenantSupportTest`](./src/test/java/io/github/atengk/solid/ext/job/local/ExtJobLocalParamAndTenantSupportTest.java)<br/>[`ExtJobLocalLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/ateng/solid/ExtJobLocalLifecycleAndApiIntegrationTest.java) |
| 执行历史日志查询与有界清理 | [`ExtJobLocalLogService`](./src/main/java/io/github/atengk/solid/ext/job/local/service/ExtJobLocalLogService.java)<br/>[`ExtJobLogCleanupService`](./src/main/java/io/github/atengk/solid/ext/job/local/storage/ExtJobLogCleanupService.java)<br/>[`ExtJobLocalLogCleanupJob`](./src/main/java/io/github/atengk/solid/ext/job/local/handler/ExtJobLocalLogCleanupJob.java) | `GET /admin/ext/job-local/logs/page` (`ext:job-local:log`)<br/>`GET /admin/ext/job-local/logs/{logId}` (`ext:job-local:log`)<br/>`POST /admin/ext/job-local/logs/clean` (`ext:job-local:delete`, `@OperateLog`) | 分页支持 `jobName`/`status`（含 `PARTIAL_SUCCESS`）/`triggerType`/`traceId`/`nodeId`（包含模糊）/`executionTenantId`（精确）与触发时间窗检索并剥离大字段；详情返回逐行日志与堆栈；`node_id` 与 `execution_tenant_id` 记录真实执行节点与目标租户 | [`DbJobLogStorageProviderTest`](./src/test/java/io/github/atengk/solid/ext/job/local/DbJobLogStorageProviderTest.java)<br/>[`ExtJobLocalLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtJobLocalLifecycleAndApiIntegrationTest.java) |
| 底座持久化与多租户 SPI 覆盖 | [`DbJobMetadataRepository`](./src/main/java/io/github/atengk/solid/ext/job/local/storage/DbJobMetadataRepository.java)<br/>[`DbJobLogStorageProvider`](./src/main/java/io/github/atengk/solid/ext/job/local/storage/DbJobLogStorageProvider.java)<br/>[`SolidTenantProvider`](./src/main/java/io/github/atengk/solid/ext/job/local/support/SolidTenantProvider.java)<br/>[`DynamicJobBootstrapLifecycle`](./src/main/java/io/github/atengk/solid/ext/job/local/support/DynamicJobBootstrapLifecycle.java) | `JobMetadataRepository`<br/>`JobLogStorageProvider` (`SmartLifecycle`)<br/>`TenantProvider`<br/>`LocalJobDynamicReloadHandler` (`RELOAD`) | `DbJobMetadataRepository` 保列 UPSERT 并兜底多副本冷启动唯一键冲突；`DbJobLogStorageProvider` 非阻塞入队（满队丢弃降频告警）并条件单调回写 `ext_job.last_*`；`DynamicJobBootstrapLifecycle` 启动装载 `DYNAMIC` 任务，缺失处理器容错跳过；`SolidTenantProvider` 对接 `RemoteTenantService#listAvailableTenantIds()` | [`DbJobMetadataRepositoryTest`](./src/test/java/io/github/atengk/solid/ext/job/local/DbJobMetadataRepositoryTest.java)<br/>[`DbJobLogStorageProviderTest`](./src/test/java/io/github/atengk/solid/ext/job/local/DbJobLogStorageProviderTest.java)<br/>[`ExtJobLocalParamAndTenantSupportTest`](./src/test/java/io/github/atengk/solid/ext/job/local/ExtJobLocalParamAndTenantSupportTest.java) |
| 单开关环境收敛与动态自动装配 | [`ExtJobLocalEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/job/local/env/ExtJobLocalEnvironmentPostProcessor.java)<br/>[`ExtJobLocalAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/job/local/autoconfigure/ExtJobLocalAutoConfiguration.java)<br/>[`SolidExtJobLocalProperties`](./src/main/java/io/github/atengk/solid/ext/job/local/properties/SolidExtJobLocalProperties.java) | `ateng.solid.ext.job-local.enabled`（默认 `false`）<br/>`FlywayModuleRegistration` (`ext_job_local`)<br/>`SolidExtensionDescriptor` (`job-local`)<br/>`TenantIgnoreTableProvider` | 开关关闭时前置压低 `ateng.boot.job.local.enabled=false` 实现零线程池、零建表与 `404` 零装配；开启时低优先级注入安全默认值并注册双库 Flyway 脚本与全局忽略表 `ext_job`/`ext_job_log` | [`ExtJobLocalEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/job/local/ExtJobLocalEnvironmentPostProcessorTest.java)<br/>[`CloudSystemExtJobLocalAssemblyIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtJobLocalAssemblyIntegrationTest.java)<br/>[`CloudGatewayExtJobLocalContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtJobLocalContractTest.java)<br/>[`CloudGatewayExtJobLocalRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtJobLocalRouteIntegrationTest.java) |

---

## 1. 模块定位与依赖边界

- **严格编译隔离**：本模块仅依赖 `ateng-solid-common`、`ateng-solid-system-api`、`ateng-boot-starter-job-local` 及必需的 `ateng-boot-{web,mybatis-plus,satoken,flyway}`，**严禁反向依赖** `ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-security` 或任何启动壳与 Cloud/Dubbo 依赖（由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 18 硬守卫）。
- **双层可选（运行期单开关 + 编译期围栏）**：
  - **运行期单开关**：`ateng.solid.ext.job-local.enabled` 默认 `false`（对应环境变量 `SOLID_EXT_JOB_LOCAL_ENABLED`）。未启用时，[`ExtJobLocalEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/job/local/env/ExtJobLocalEnvironmentPostProcessor.java) 在容器刷新前高优先级覆写 `ateng.boot.job.local.enabled=false`，防止底座扫描 `@LocalJob` 或拉起调度线程；同时 [`ExtJobLocalAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/job/local/autoconfigure/ExtJobLocalAutoConfiguration.java) 不装配控制器、Mapper、线程池、Flyway 模块与扩展描述符，所有管理接口返回 `404`。
  - **编译期按需裁剪**：模块在单体宿主 `ateng-solid-bootstrap`、微服务系统壳 `ateng-solid-cloud-system`、网关壳 `ateng-solid-cloud-gateway` 与 Nacos/Compose 模板中均以 `EXT:JOB_LOCAL_DEP` / `EXT:JOB_LOCAL_CFG` 标准围栏边界声明，支持随脚手架整体剥离。
- **双态同源共享与零匿名网关**：单体宿主 `ateng-solid-bootstrap` 与微服务系统壳 `ateng-solid-cloud-system` 均复用同一份业务扩展实现；Cloud 边缘网关 `ateng-solid-cloud-gateway` 与 Nacos `gateway-routes.json` 通过独立路由 `solid-ext-job-local`（`order: 0`，`Path=/admin/ext/job-local/**`）将请求转发至 `lb://ateng-solid-cloud-system`，且**零新增匿名白名单**，全程受 Sa-Token 登录态、`Same-Token` 与平台默认租户归属隔离三重校验。

---

## 2. 核心架构与调度治理流转

```mermaid
flowchart LR
    STATIC_ANN["@LocalJob 静态注解方法<br/>(jobSource=STATIC)"] -->|"启动扫描保列 UPSERT"| DB_LEDGER["ext_job 持久化台账"]
    DYN_CREATE["POST /admin/ext/job-local<br/>(选择 SolidLocalJobHandler)"] -->|"校验 handlerCode 并写库"| DB_LEDGER
    DB_LEDGER -->|"静态仅调规则/启停/描述<br/>动态全量调优与软删"| RUNTIME["节点运行态观测 (JobRuntimeState)"]
    RUNTIME -->|"调度内存正常纳管"| REG["REGISTERED (可操作/可触发)"]
    RUNTIME -->|"静态注解已从代码移除"| UNREG["UNREGISTERED (孤儿态 · 仅允许删除)"]
    RUNTIME -->|"动态 handlerCode 下线"| MISS["MISSING_HANDLER (只读告警 · 不自动删库)"]
```

```mermaid
sequenceDiagram
    participant Admin as 平台默认租户管理员
    participant Guard as PlatformAccessSupport
    participant Svc as ExtJobLocalManageService
    participant Engine as LocalJobTemplate & Executor
    participant Sync as ClusterSyncProvider (可选 Redis)
    participant LogBuf as DbJobLogStorageProvider (微批队列)

    Admin->>Guard: 发起新增/修改/启停或手动触发
    Guard->>Guard: 校验 ownerTenantId == 0L (忽略 X-Tenant-Id)
    Guard->>Svc: 放行进入平台全局任务治理
    alt 新增 / 修改 / 启停 / 删除
        Svc->>Svc: 校验白名单 handlerCode & 剥离保留键
        Svc->>Engine: 本地热注册 / 更新规则 / 暂停 / 恢复 / 注销
        Svc->>Sync: 广播 RELOAD 通知其他副本同步内存态
    else 手动异步触发 (POST /{id}/trigger)
        Svc->>Svc: 校验 PARAM 目标租户 & 浅合并 defaultParams + runtimeParams
        Svc-->>Admin: 立即返回 JobTriggerAcceptedVO (traceId + accepted=true)
        Svc->>Engine: 委托 localJobTemplate.triggerAsync (满队抛 114009)
    end
    Engine->>LogBuf: 执行结束非阻塞入队 ExecutionRecord
    LogBuf->>LogBuf: 按批量阈值/间隔微批插入 ext_job_log 并单调回写 ext_job.last_*
```

---

## 3. 核心能力实现（配置 · 调用 · 边界闭环）

### 3.1 独立 Flyway 双库迁移、全局无租户忽略表与平台专属菜单种子

1. **独立双库脚本**：
   - MySQL 8.x 与 H2 MySQL 脚本：[`mysql/V1.0.0__ext_job_local_init.sql`](./src/main/resources/db/migration/ext_job_local/mysql/V1.0.0__ext_job_local_init.sql)、[`mysql/V1.0.1__ext_job_local_enterprise_upgrade.sql`](./src/main/resources/db/migration/ext_job_local/mysql/V1.0.1__ext_job_local_enterprise_upgrade.sql)
   - PostgreSQL 15+ 脚本：[`postgresql/V1.0.0__ext_job_local_init.sql`](./src/main/resources/db/migration/ext_job_local/postgresql/V1.0.0__ext_job_local_init.sql)、[`postgresql/V1.0.1__ext_job_local_enterprise_upgrade.sql`](./src/main/resources/db/migration/ext_job_local/postgresql/V1.0.1__ext_job_local_enterprise_upgrade.sql)
2. **数据模型与租户忽略表**：
   - 核心表为 `ext_job`（含唯一键 `uk_ext_job_name_deleted(job_name, deleted)`、`job_source`、`handler_code`、`zone`、`cluster_lock_auto_renew` 三态覆写、`default_params` 及 `last_*` 集群快照列）与 `ext_job_log`（含 `job_name`、`trace_id`、`node_id`、`execution_tenant_id`、`trigger_type`、`fire_time`、索引 `idx_ext_job_log_tenant_fire` 及有界截断列 `result_msg`/`error_message`/`error_stack`/`logs_text`）。
   - 模块启用时通过 `TenantIgnoreTableProvider` 动态注册 `ext_job` 与 `ext_job_log` 为全局无租户忽略表，独立隔离迁移记录表 `flyway_schema_history_ext_job_local`（Order `120`）。`ext_job_log.execution_tenant_id` 专用于记录 `PARAM` 模态目标租户（`IGNORE`/`ITERATE` 记为 `NULL`），保留 `ADR-0002` 行隔离列 `tenant_id` 原语义不变。
3. **可选无 Redis JDBC 集群互斥锁建表 DDL（默认 Flyway 不强制建表）**：
   - 在无 Redis 的单库双活/多副本环境中，若启用 `ateng.boot.job.local.cluster-lock.type=JDBC`（推荐保持 `auto-create-table=false` 由 DBA/项目迁移统一管控），需预先创建锁表 `ateng_job_lock`：

```sql
-- MySQL 8.x
CREATE TABLE IF NOT EXISTS ateng_job_lock (
    lock_key        VARCHAR(200) NOT NULL COMMENT '集群锁键（自动包含 namespace 前缀）',
    lock_owner      VARCHAR(128) NOT NULL COMMENT '持锁节点与线程实例标识',
    acquired_at     TIMESTAMP(3) NOT NULL COMMENT '最近获锁/续期时间',
    lease_expire_at TIMESTAMP(3) NOT NULL COMMENT '锁租约到期时间',
    PRIMARY KEY (lock_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='ateng-boot-job-local JDBC集群互斥锁表';

-- PostgreSQL 15+
CREATE TABLE IF NOT EXISTS ateng_job_lock (
    lock_key        VARCHAR(200) NOT NULL,
    lock_owner      VARCHAR(128) NOT NULL,
    acquired_at     TIMESTAMP(3) NOT NULL,
    lease_expire_at TIMESTAMP(3) NOT NULL,
    PRIMARY KEY (lock_key)
);
```
3. **确定性平台专属菜单种子（`53000 ~ 53006`）**：
   - 全量挂载于 `parent_id = 2000`（系统运维/基础目录），且全部声明 `platform_only = 1`（仅平台默认租户可见，超管观察态自动按内核规则收起）：
     - `53000`：定时任务（`/ext/job-local`，视图 `ext/job-local/index`）
     - `53001`：`ext:job-local:list` · `53002`：`ext:job-local:create` · `53003`：`ext:job-local:update` · `53004`：`ext:job-local:delete` · `53005`：`ext:job-local:trigger` · `53006`：`ext:job-local:log`

### 3.2 白名单任务处理器 SPI 与静态/动态分层治理

1. **内置演示处理器 vs 自定义白名单处理器示例**：
   - 模块内置无副作用回显处理器 [`SolidDemoEchoJobHandler`](./src/main/java/io/github/atengk/solid/ext/job/local/handler/SolidDemoEchoJobHandler.java)（编码 `solidDemoEchoHandler`，仅 `demo-handler-enabled=true` 时注册，`prod`/`production` 环境自动屏蔽 `simulateFailure`）。
   - 业务域只需向 Spring 容器注册实现 [`SolidLocalJobHandler`](./src/main/java/io/github/atengk/solid/ext/job/local/spi/SolidLocalJobHandler.java) 的受管 Bean 即可被 [`SolidLocalJobHandlerRegistry`](./src/main/java/io/github/atengk/solid/ext/job/local/spi/SolidLocalJobHandlerRegistry.java) 自动发现（启动校验唯一编码 `[a-zA-Z0-9._-]`）：

```java
@Component
public class ReportExportCleanupHandler implements SolidLocalJobHandler {

    @Override
    public String getHandlerCode() {
        return "reportExportCleanup";
    }

    @Override
    public String getDisplayName() {
        return "导出临时文件清理";
    }

    @Override
    public String getDefaultParamsExample() {
        return "{\"expireHours\":24}";
    }

    @Override
    public Object execute(JobContext context, Map<String, Object> effectiveParams) {
        context.log("开始执行导出临时文件清理, params=" + effectiveParams);
        return "cleaned";
    }
}
```

2. **分层治理硬边界与 `MANUAL` 纯手动契约**：
   - **静态注解任务（`STATIC`）**：禁止修改 `jobName`、`handlerCode`、并发策略、`timeoutMs`、重试配置、集群锁、`zone`、`clusterLockAutoRenew`、`tenantMode` 与 `defaultParams`，且禁止在 `MANUAL` 与周期调度类型之间互转（违规均抛 `114007`）；`@LocalJob(manual = true)` 注册的静态任务恒定为 `RUNNING` 且只读展示；仅当注解已从代码移出处于 `UNREGISTERED` 孤儿态时允许软删，活跃静态任务禁止删除（抛 `114006`）。
   - **动态任务（`DYNAMIC`）**：必须绑定已注册的 `handlerCode`（缺失抛 `114003`），支持热注册、`zone`/`clusterLockAutoRenew` 调整（更新传 `zone=""` 清空时区覆写，传 `clearClusterLockAutoRenew=true` 重置续期覆写）、`MANUAL` 与周期类型自由切换、启停与软删；创建后尝试变更 `jobName` 立即阻断并抛 `114012`。
   - **纯手动任务（`MANUAL`）生命周期**：仅通过 `POST /{id}/trigger` 手工触发执行，`nextExecutionTime` 恒为 `null`、台账状态恒定 `RUNNING`，调用 `PUT /{id}/status` 切换启停返回 `100001`。

### 3.3 平台隔离守卫、保留键剥离与受控多租户执行

1. **平台归属隔离（[`ExtJobLocalPlatformAccessSupport`](./src/main/java/io/github/atengk/solid/ext/job/local/support/ExtJobLocalPlatformAccessSupport.java)）**：所有管理与日志接口严格校验 Sa-Token 会话真实归属租户 `ownerTenantId == 0L`；即使超管在请求头传入 `X-Tenant-Id` 观察某业务租户，也不会切换或过滤全局任务台账。
2. **保留上下文键剥离（[`ExtJobLocalParamSupport`](./src/main/java/io/github/atengk/solid/ext/job/local/support/ExtJobLocalParamSupport.java)）**：无论是动态任务持久化的 `defaultParams` 还是手动触发传入的 `params`，均强制检验为顶层 JSON Object（超限或非法抛 `114005`），并强制剥离 `traceId`、`userId`、`tenantId` 保留键，再执行顶层浅合并，彻底阻断通过 JSON 参数篡改线程租户与操作人上下文。
3. **多租户受控执行与服务发现一致性（[`SolidTenantProvider`](./src/main/java/io/github/atengk/solid/ext/job/local/support/SolidTenantProvider.java)）**：
   - `IGNORE` 模态及未传有效目标租户的 `PARAM` 模态统一严格绑定平台默认租户 `0`；
   - 开启多租户时，`PARAM` 模态通过独立 `targetTenantId` 字段经 `RemoteTenantService.isTenantAvailable(targetTenantId)` 校验后切入目标租户上下文（非法抛 `114010`）；`ITERATE` 模态则通过 `SolidTenantProvider` 委托 `RemoteTenantService.listAvailableTenantIds()`（在 Cloud 系统壳经本地 `RemoteTenantServiceImpl` 与 Dubbo `RemoteTenantDubboFacade` 保持 1:1 一致）轮询全部在用正常租户。

### 3.4 三段启停相序、有界微批日志与零方言日志清理

1. **三段 `SmartLifecycle` 优雅启停编排**：
   - 第一段 [`DbJobLogStorageProvider`](./src/main/java/io/github/atengk/solid/ext/job/local/storage/DbJobLogStorageProvider.java)（`phase = LocalJobLifecycleManager.LIFECYCLE_PHASE - 20`）：最先启动守护刷盘线程，最后关闭并排空尾批待写日志；
   - 第二段 [`DynamicJobBootstrapLifecycle`](./src/main/java/io/github/atengk/solid/ext/job/local/support/DynamicJobBootstrapLifecycle.java)（`phase = LocalJobLifecycleManager.LIFECYCLE_PHASE - 10`）：从数据库加载全部 `DYNAMIC` 任务装配至 `LocalJobTemplate`，处理器下线仅告警跳过绝不自动删库或阻塞启动；
   - 第三段底座 `LocalJobLifecycleManager`：激活调度并在停机时排空运行中的 Worker。
2. **有界微批日志与集群单调快照**：工作线程调用 `saveLog` 仅执行非阻塞 `ArrayBlockingQueue.offer`（队列满直接丢弃新日志并以至少 `10s` 间隔降频打 `WARN`，绝不拖慢调度线程）；后台按 `logFlushBatchSize` / `logFlushInterval` 批插 `ext_job_log`，随后按最新 `fire_time` 条件单调回写 `ext_job.last_*` 列且不污染人工 `update_by`/`update_time`。
3. **单源 ANSI 两步分批物理清理**：关闭底座热路径清理，所有清理收口至 [`ExtJobLogCleanupService`](./src/main/java/io/github/atengk/solid/ext/job/local/storage/ExtJobLogCleanupService.java)（先无 COUNT 分页查询过期主键集合，再按主键批量 `deleteByIds`，受 `logCleanBatchSize` 与 `logCleanMaxBatchesPerRun` 双重限制）。内置 [`ExtJobLocalLogCleanupJob`](./src/main/java/io/github/atengk/solid/ext/job/local/handler/ExtJobLocalLogCleanupJob.java) 默认每日 `03:30`（开启 `clusterLock = true`）按 `logRetentionDays` 执行一次清理；手工清理端点强校验保留 `1~365` 天。

---

## 4. 扩展点与非功能防线

- **标准扩展注册 SPI**：
  - `SolidExtensionDescriptor`：`extensionId = "job-local"`、`exposeBeforeLogin = false`、`isMonolithOnlyForFrontend = false`、`isTenantPackageGated = false`（平台专属全局运维扩展，不纳入普通租户套餐门槛）。
  - `FlywayModuleRegistration`：`moduleName = "ext_job_local"`、`historyTable = "flyway_schema_history_ext_job_local"`、Order `DEFAULT_MODULE_ORDER + 20`。
- **单开关联动环境收敛（[`ExtJobLocalEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/job/local/env/ExtJobLocalEnvironmentPostProcessor.java)）**：
  - 当 `ateng.solid.ext.job-local.enabled=true` 时，低优先级自动注入安全默认值（均可按需在运维配置显式覆盖）：
    - `ateng.boot.job.local.log-cleanup-interval=0s`（关闭写入热路径自动删表）
    - `ateng.boot.job.local.cluster-sync.enabled=true`、`type=AUTO`（无 Redis 自动降级本地）
    - `ateng.boot.job.local.actuator.enabled=false`（关闭无独立 RBAC 的底座运维端点）
    - `ateng.boot.job.local.persist-cluster-locked-log=false`
    - `ateng.boot.job.local.allow-context-override-from-params=false`
    - `ateng.boot.job.local.prefer-database-config=true`
- **接口防护与跨库兼容性**：手动触发挂 `@RateLimiter(limitType = LimitType.USER, count = 30, time = 60)`；新增任务挂 `@Idempotent`；全部写操作挂 `@OperateLog`；模糊检索统一走 `ExtJobLocalContextSupport.applyContainsLike`（标准 `ESCAPE '!'`，兼容 MySQL 8.x / PostgreSQL 15+ / H2）。

---

## 5. 完整配置清单、错误码附录与关联文档

### 5.1 全量配置字典（`ateng.solid.ext.job-local.*` 与集群同步开关）

| 配置键 | 默认值 | 校验边界 / 说明 |
| :--- | :--- | :--- |
| `ateng.solid.ext.job-local.enabled` | `false` | 扩展模块总开关（对应 `SOLID_EXT_JOB_LOCAL_ENABLED`；关闭时彻底压低底座调度器） |
| `ateng.solid.ext.job-local.log-retention-days` | `30` | 内置夜间清理任务 `extJobLocalLogCleanupJob` 默认保留天数（对应 `SOLID_EXT_JOB_LOCAL_LOG_RETENTION_DAYS`，范围 `1~3650`） |
| `ateng.solid.ext.job-local.log-clean-batch-size` | `1000` | 单批 ANSI 两步删除检出并删除的最大主键数（范围 `100~5000`） |
| `ateng.solid.ext.job-local.log-clean-max-batches-per-run` | `50` | 单轮清理任务最大执行批次数上限（范围 `1~500`） |
| `ateng.solid.ext.job-local.log-queue-capacity` | `2048` | 异步微批日志内存有界队列容量（范围 `128~20000`） |
| `ateng.solid.ext.job-local.log-flush-batch-size` | `100` | 单次微批刷库插入 `ext_job_log` 最大条数（范围 `10~500`） |
| `ateng.solid.ext.job-local.log-flush-interval` | `1s` | 异步微批刷盘最大等待间隔（须 `> 0`） |
| `ateng.solid.ext.job-local.log-max-text-bytes` | `65536` | `error_stack` 与 `logs_text` 字符截断上限（范围 `1024~1048576`） |
| `ateng.solid.ext.job-local.max-params-length` | `16384` | `defaultParams` 与触发 `params` JSON 字符串最大长度（范围 `256~131072`） |
| `ateng.solid.ext.job-local.batch-delete-max-size` | `50` | 单次批量软删任务数上限（范围 `1~100`） |
| `ateng.solid.ext.job-local.trigger-pool-core-size` | `2` | **已废弃（`@Deprecated`）**：自 `1.1.0` 起手动异步触发已统一收口至 `ateng.boot.job.local.worker.core-pool-size` |
| `ateng.solid.ext.job-local.trigger-pool-max-size` | `8` | **已废弃（`@Deprecated`）**：自 `1.1.0` 起手动异步触发已统一收口至 `ateng.boot.job.local.worker.max-pool-size` |
| `ateng.solid.ext.job-local.trigger-queue-capacity` | `64` | **已废弃（`@Deprecated`）**：自 `1.1.0` 起手动异步触发已统一收口至 `ateng.boot.job.local.worker.queue-capacity` |
| `ateng.solid.ext.job-local.demo-handler-enabled` | `false` | 是否注册内置演示处理器 `solidDemoEchoHandler`（对应 `SOLID_EXT_JOB_LOCAL_DEMO_HANDLER_ENABLED`；`dev`/`test` 环境基线默认 `true`，`prod` 与基础配置默认 `false`） |
| `ateng.boot.job.local.namespace` | `""` | 应用级双层隔离显式命名空间（留空且开启 `isolate-by-application-name=true` 时默认取 `spring.application.name`） |
| `ateng.boot.job.local.isolate-by-application-name` | `true` | 是否按 `spring.application.name` 自动隔离共享 Redis / JDBC 锁与同步频道；老集群兼容不隔离键时可显式置为 `false` |
| `ateng.boot.job.local.zone` | 系统默认 | 引擎全局默认调度时区标识（如 `Asia/Shanghai`、`UTC`；可被任务级 `zone` 覆写） |
| `ateng.boot.job.local.worker.mode` | `AUTO` | Worker 执行器线程模式（`AUTO`、`PLATFORM`、`VIRTUAL`；JDK 21 + 开启虚拟线程时 `AUTO` 解析为虚拟线程，需有界队列拒绝观测可显式置 `PLATFORM`） |
| `ateng.boot.job.local.cluster-lock.type` | `AUTO` | 集群互斥锁驱动（`AUTO` / `REDIS` / `JDBC` / `LOCAL`；选 `JDBC` 时推荐配置 `auto-create-table=false` 并先执行 `ateng_job_lock` DDL） |
| `ateng.boot.job.local.cluster-sync.enabled` | `true` | 底座轻量集群动态同步开关（对应 `SOLID_EXT_JOB_LOCAL_CLUSTER_SYNC_ENABLED`；配合底座 `AUTO` 模式无 Redis 自动安全降级） |
| `ateng.boot.job.local.alert.anti-storm.store-type` | `AUTO` | 告警防风暴聚合状态存储类型（`AUTO` 随 Redis 自动切换 / `REDIS` 集群聚合 / `LOCAL` 本机内存聚合） |

### 5.2 业务错误码附录（`114001~114012`）

| 枚举常量 | 错误码 | 默认提示文案 |
| :--- | :---: | :--- |
| `JOB_NOT_FOUND` | `114001` | 定时任务不存在 |
| `JOB_NAME_EXISTS` | `114002` | 任务名称已存在 |
| `JOB_HANDLER_NOT_FOUND` | `114003` | 白名单任务处理器不存在或已下线 |
| `JOB_TRIGGER_INVALID` | `114004` | Cron 表达式或调度周期参数不合法 |
| `JOB_PARAMS_INVALID` | `114005` | 任务参数必须为合法 JSON 对象且不超过大小上限 |
| `JOB_STATIC_DELETE_FORBIDDEN` | `114006` | 仍在运行的静态注解任务不允许删除 |
| `JOB_STATIC_FIELD_READONLY` | `114007` | 静态注解任务仅允许修改触发规则、启停状态与描述 |
| `JOB_RUNTIME_UNAVAILABLE` | `114008` | 任务未在调度引擎注册或处理器缺失，当前仅支持只读或清理 |
| `JOB_TRIGGER_QUEUE_FULL` | `114009` | 手动触发队列繁忙，请稍后再试 |
| `JOB_TARGET_TENANT_INVALID` | `114010` | 目标租户不存在或不可用 |
| `JOB_LOG_NOT_FOUND` | `114011` | 任务执行日志不存在 |
| `JOB_NAME_IMMUTABLE` | `114012` | 任务名称创建后不允许修改 |

### 5.3 关联文档与配置模板

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 架构决策记录：[`ADR-0014`](../docs/adr/0014-ext-job-local-whitelist-and-sync-architecture.md)
- 单体本地敏感配置模板：[`application-local.example.yml`](../ateng-solid-bootstrap/src/main/resources/application-local.example.yml)
- 微服务本地共享配置模板：[`application-cloud-local.example.yml`](../ateng-solid-cloud/application-cloud-local.example.yml)
- Cloud Nacos 模板：[`ateng-solid-cloud-system.yaml`](../deploy/nacos/ateng-solid-cloud-system.yaml) · [`ateng-solid-cloud-gateway.yaml`](../deploy/nacos/ateng-solid-cloud-gateway.yaml) · [`gateway-routes.json`](../deploy/nacos/gateway-routes.json)
- 服务端架构总览：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
