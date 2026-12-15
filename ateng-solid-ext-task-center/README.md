# ateng-solid-ext-task-center · 通用异步任务与万级批量导入导出中心模块

> 一句话定位：`ateng-solid` 的可插拔异步导入导出与长耗时任务中心模块（[`ADR-0020`](../docs/adr/0020-ext-task-center-architecture.md) · `extensionId = "task-center"` · Flyway 顺位 `180` · 菜单 `58000~58002` · 错误码 `119001~119018`），统一收敛三模源文件上传与提交一步消费 8KB 魔数安全闸、基于 Java 虚拟线程的受管执行引擎、`StrictEncrypt` 参数加密与脱敏展示、万级流式部分提交导入与《纠错清单.xlsx》生成、只读不可变重跑、全租户只读治理强制取消及每日低峰三级清理闭环。

---

## 0. 对外契约与能力全景速查矩阵

| 接口前缀 / 核心 SPI | 核心路径 / 方法 | 权限码 / 暴露域 | 核心职责 | 入口实现源码 |
| :--- | :--- | :--- | :--- | :--- |
| `/admin/ext/task-center/my/tasks` | `POST /` (`@RateLimiter` USER 30/60s)<br>`GET /page`, `GET /recent` (`limit ∈ [1,20]`)<br>`GET /{id:\d+}`, `POST /{id:\d+}/cancel`<br>`GET /{id:\d+}/download-url`<br>`POST /{id:\d+}/rerun` (`@RateLimiter` USER 20/60s) | `@SaCheckLogin`（个人自服务，强锁 `(tenant_id, operator_user_id)`） | 任务提交与一步消费 `uploadToken`、个人任务分页与抽屉概览、脱敏详情与前 200 条纠错预览、取消、现签 5 分钟 `attachment` 下载短链及终态只读不可变重跑 | [`MyTaskController.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/controller/MyTaskController.java) · [`MyTaskService.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/service/MyTaskService.java) |
| `/admin/ext/task-center/my` | `GET /handlers`<br>`POST /upload/init` (`@RateLimiter` USER 60/60s)<br>`PUT /upload/proxy/{uploadToken}/{partNumber:\d+}` (`application/octet-stream`)<br>`POST /upload/abort` | `@SaCheckLogin`（按处理器 `requiredPermission` 动态筛选授权） | 有权任务处理器元数据目录、三模自适应上传会话初始化、服务端流式分片代理上传与幂等中止清理 | [`MyTaskUploadController.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/controller/MyTaskUploadController.java) · [`TaskUploadService.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/service/TaskUploadService.java) |
| `/admin/ext/task-center/manage/tasks` | `GET /page`, `GET /{id:\d+}`<br>`POST /{id:\d+}/cancel` | `@SaCheckLogin` + `@SaCheckPermission("ext:task-center:manage")` | 全工作租户只读治理台账（`canDownload`/`canRerun` 恒为 `false`）、脱敏详情查看与带原因 CAS 强制取消（物理不暴露下载/重跑接口） | [`ManageTaskController.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/controller/ManageTaskController.java) · [`ManageTaskService.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/service/ManageTaskService.java) |
| Common 编程式提交门面 | `SolidAsyncTaskSubmitter#submit` / `isAvailable()` | `ateng-solid-common` SPI（开启后覆盖 `NoopSolidAsyncTaskSubmitter`） | 参数规范化、租户分布式锁原子并发配额判定、`PENDING` 密文落库及事务提交后（`afterCommit`）虚拟线程池派发 | [`DefaultSolidAsyncTaskSubmitter.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/service/DefaultSolidAsyncTaskSubmitter.java) |
| 处理器与执行上下文 SPI | `SolidAsyncTaskHandler` · `SolidAsyncTaskContext` · `AsyncTaskFinishedEvent` | `ateng-solid-common` SPI 契约（系统域内嵌 `sys_user_export` / `sys_user_import`） | 白名单注册表发现、零会话隔离执行、进度限频双写、取消信号检查与产物流式写出 | [`AsyncTaskExecutionEngine.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/engine/AsyncTaskExecutionEngine.java) · [`TaskHandlerRegistry.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/engine/TaskHandlerRegistry.java) |
| 内置系统域处理器示例 | `sys_user_export` (`READ_ONLY`, 可重跑)<br>`sys_user_import` (`PARTIAL_COMMIT`, 禁重跑) | `system:user:export`<br>`system:user:import` | 万级用户分页脱敏流式导出与 10 万行前瞻预扫 + 每批 500 行短事务部分提交 + 流式《纠错清单.xlsx》与脱敏预览 | [`SysUserAsyncExportHandler.java`](../ateng-solid-system/src/main/java/io/github/atengk/solid/system/task/SysUserAsyncExportHandler.java) · [`SysUserAsyncImportHandler.java`](../ateng-solid-system/src/main/java/io/github/atengk/solid/system/task/SysUserAsyncImportHandler.java) |
| 生命周期、调度与防呆守卫 | `ExtTaskCenterProdFailFastGuard` · `TaskOrphanRecoveryScheduler` · `TaskCleanupScheduler` · `TaskUserDeletedListener` | Spring 容器启动 & `@EnableScheduling` & 领域事件 | `prod` 双项硬检、每 2 分钟双类孤儿自愈、每日 `03:45` 三级物理清理（含 `B67` 前缀兜底清扫）与删人事件联动取消未决任务 | [`ExtTaskCenterAutoConfiguration.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/autoconfigure/ExtTaskCenterAutoConfiguration.java) |

---

## 1. 模块定位与依赖边界

- **极简独立扩展与同源双装配**：模块内聚实体、独立 Flyway 脚本、三模上传安全守卫、受管执行引擎、调度器与控制器，向内仅依赖 `ateng-solid-common` 与 `ateng-solid-system-api`（`RemoteTenantService` / `RemotePermissionService`），严禁依赖 `system`、`auth`、`security`、`bootstrap`、`ateng-cloud-*` 或任何其他 `ext-*` 模块（受 `ArchitectureGuardTest` 任务中心边界与扩展独立两条新增规则守护）；同时装配于单体壳 `ateng-solid-bootstrap` 与微服务系统壳 `ateng-solid-cloud-system`，Cloud 网关配 `solid-ext-task-center`（`/admin/ext/task-center/**`、`60s` 响应超时）与 `solid-storage-local`（`60s` 响应超时）并维持 `SA-SAME-TOKEN` 零信任防线。
- **开关默认与零副作用退让**：总开关 `ateng.solid.ext.task-center.enabled` 默认 `false`；关闭态下仅绑定配置属性，不装配控制器、Mapper、Flyway 迁移、调度器或真实提交门面（`ateng-solid-common` 维持 `NoopSolidAsyncTaskSubmitter`）。启用时注册能力描述符 `SolidExtensionDescriptor`（`extensionId = "task-center"`、`exposeBeforeLogin = false`、`isMonolithOnlyForFrontend = false`、`isTenantPackageGated = true`）。
- **包隔离与多租户红线**：仅 `controller` 包接触 Sa-Token 与 `HttpServletRequest`；`engine` / `scheduler` / `listener` 及全部 `SolidAsyncTaskHandler` 实现严禁调用 `StpUtil`、`LoginHelper` 或 Servlet API。`ext_async_task` 强制行级 `tenant_id` 隔离，**严禁进入 `TenantIgnoreTableProvider` 忽略清单**。
- **领域词汇与依赖真源**：完整通用语言、禁用边界与反模式见 [`CONTEXT.md`](./CONTEXT.md)；内部外部依赖版本号以 [`pom.xml`](./pom.xml) 为唯一真源（本文件严禁硬编码版本号）。

---

## 2. 核心架构与执行流转

```mermaid
flowchart LR
    U["用户浏览器 / 业务触发"] -->|"1. upload/init (50MB上限 / 白名单后缀)"| MODE{"UploadMode 裁决"}
    MODE -->|"PRESIGNED_SINGLE / MULTIPART"| S3["对象存储预签名直传"]
    MODE -->|"SERVER_PROXY (单片<=8MB)"| PROXY["PUT /my/upload/proxy/{token}/{part}"]
    S3 --> CREATE["POST /my/tasks 一步原子消费 uploadToken"]
    PROXY --> CREATE
    CREATE --> GATE["Redis Lua 抢占 + 分片合并 + 字节核对 + 8KB魔数闸"]
    GATE -->|"TaskConcurrencyLock"| DB["PENDING 落库 (StrictEncrypt params_json)"]
    DB -->|"afterCommit"| ENGINE["AsyncTaskExecutionEngine (虚拟线程 + 心跳续租5m/60s)"]
    ENGINE -->|"B65 上下文透传 + 实时权限/租户复核"| HANDLER["SolidAsyncTaskHandler.execute"]
    HANDLER -->|"StreamingFailSplitWriter (B66)"| ART["task-center/artifact/ 产物或纠错清单"]
    HANDLER --> REDIS["Redis 热进度 (15m TTL) & Pub/Sub 跨实例取消"]
    ART --> DL["GET /my/tasks/{id}/download-url (5m attachment 短链)"]
    ENGINE --> RECOVERY["TaskOrphanRecoveryScheduler (2m) & TaskCleanupScheduler (03:45 + B67)"]
```

---

## 3. 核心能力详述

### 3.1 扩展 SPI、6 态状态机与不可变重跑

1. **6 态状态机与正交产物标记**：任务状态严格流转于 `PENDING` ➔ `RUNNING` ➔ `SUCCESS` / `PARTIAL_SUCCESS` / `FAILED` / `CANCELLED`；产物保留期过期后仅由清理调度器置 `artifact_cleaned = 1`（再求下载短链抛出 `119010`），**绝不改写任务原始终态**。
2. **只读不可变重跑**：仅当任务已达终态、归属本人当前工作租户且处理器声明 `isRerunnable() == true`（如 `sys_user_export`），允许通过 `POST /my/tasks/{id}/rerun` 基于加密还原的 `params_json` 重新校验并**新建独立任务行**（回填 `rerun_from_task_id`），历史行永不覆写；所有有写库副作用的任务（如 `sys_user_import`）调用重跑恒抛出 `119008`。

### 3.2 三模自适应上传与一步消费安全闸 (`TaskUploadService` / `TaskUploadSecurityGuard`)

1. **三模自适应路由**：依据 `upload-mode`（`AUTO` / `SERVER_PROXY`）、存储驱动类型与 `presigned-single-threshold`（默认 `20MB`），自动裁决 `PRESIGNED_SINGLE`、S3 `PRESIGNED_MULTIPART`（默认 `5MB` 分片）或 `SERVER_PROXY`（代理模式单片硬上限 `8MB`），会话由 [`RedisTaskUploadSessionStore`](./src/main/java/io/github/atengk/solid/ext/taskcenter/session/RedisTaskUploadSessionStore.java) 以 Redis Hash + 原子 Lua 脚本维护状态机（Redis 不可用严格 Fail-Closed 抛 `119017`；非生产或测试无 Redis 基础设施时退避内存会话）。
2. **前置隔离与禁 `.tmp` 命名**：源文件统一存 `task-center/input/{tenantId}/{yyyyMMdd}/{uploadToken}.{ext}`，产物统一存 `task-center/artifact/{tenantId}/{yyyyMMdd}/{taskId}.{ext}`，保留真实小写安全后缀适配魔数守卫。
3. **提交一步消费安全闸**：放弃空洞的 `/upload/confirm`，直接在 `POST /my/tasks` 消费 `uploadToken` 瞬间依次完成：参数前置校验（避免先消费销毁刚传文件）➔ Redis Lua 抢占 `CONSUMING` ➔ 分片合并（若多片）➔ 真实存储字节长度与声明核对 ➔ 读取前 `8KB` 执行文件头魔数嗅探及 HTML/SVG/XML/脚本黑名单阻断（失败自动清理临时/已传对象）。

### 3.3 双层权限隔离、零密文异步安全复核与加密落库

1. **个人自服务 vs 全租户只读治理**：
   - `/my/**` 接口通过 `(tenant_id, operator_user_id)` 精确过滤，跨人或跨租户越权请求统一返回 `119001` 防枚举；
   - `/manage/**` 接口需持有 `ext:task-center:manage` 权限，检索本租户全员任务时 `canDownload` 与 `canRerun` 恒置 `false`，且**物理不提供下载或重跑 HTTP 端点**；
   - `TaskItemVO` 与 `TaskDetailVO` 仅下发脱敏的 `paramsDisplay`，**严禁包含 `paramsJson` 字段**。
2. **开跑前零密文安全复核与 `[B65]` 透传**：`ext_async_task` 不存会话 Token；任务进入工作线程前先调 `RemoteTenantService` 与 `RemotePermissionService#checkActorExecution` 核验工作租户有效、提交人未删停用且仍拥有目标权限（失守立即收敛为 `FAILED` + `119018`），随后重建 `TenantContextHolder`、`UserContextHolder` 与 `[B65]` `DataPermissionContextHolder`（跨租户超管受控透传），`finally` 彻底清理全部 `ThreadLocal`。
3. **参数密文落库**：`ext_async_task.params_json` 通过 `@FieldEncrypt(typeHandler = StrictEncryptTypeHandler.class)` 密文持久化（`v1:` 前缀），实体 `@ToString` 显式排除 `paramsJson`。

### 3.4 双类孤儿自愈、夜间三级清理与 `prod` Fail-Fast 守卫

- **两类孤儿自愈（[`TaskOrphanRecoveryScheduler`](./src/main/java/io/github/atengk/solid/ext/taskcenter/scheduler/TaskOrphanRecoveryScheduler.java)）**：每 2 分钟抢占分布式锁单点扫描并置 `FAILED`：
  1. `RUNNING` 且 `lease_expire_time < now`（执行节点失联超过 5 分钟租约，工作线程运行期每 60 秒心跳续租）；
  2. `PENDING` 且 `create_time < now - pendingTimeout`（默认超过 15 分钟仍未开始执行的排队孤儿）。
- **每日低峰三级清理与 `[B67]` 前缀兜底（[`TaskCleanupScheduler`](./src/main/java/io/github/atengk/solid/ext/taskcenter/scheduler/TaskCleanupScheduler.java)）**：默认每日 `03:45` 抢占分布式锁按 `1000` 条/批（单轮上限 `500` 批）分步执行：1) 终态未清理源文件补删置 `source_cleaned = 1`；2) 过期产物删除并正交置 `artifact_cleaned = 1`；3) 超 30 天终态台账物理删除；4) 调用 `StorageOperations#cleanExpiredObjects` 清扫 `task-center/input/`（默认 `24h`）与 `task-center/artifact/`（默认 `artifactRetentionDays + 1` 天）弃传及孤儿残留对象。
- **用户逻辑删除联动（[`TaskUserDeletedListener`](./src/main/java/io/github/atengk/solid/ext/taskcenter/listener/TaskUserDeletedListener.java)）**：监听 `UserDeletedEvent` 取消该用户名下全部 `PENDING`/`RUNNING` 未决任务。
- **生产启动期 Fail-Fast 防呆（[`ExtTaskCenterProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/taskcenter/guard/ExtTaskCenterProdFailFastGuard.java)）**：仅当 `enabled=true` 且激活 `prod`/`production`/`prod-*`/`prod_*` Profile 时强硬校验：
  1. 容器必须装配 `StringRedisTemplate` Bean（严禁生产多实例退化为单机锁/内存会话/假取消）；
  2. `ateng.boot.mybatis-plus.crypto.secret-key` 必须非空、无未解析占位符（禁 `${` / `YOUR_` / `CHANGE_ME` / `PLACEHOLDER`）且原文或 Base64 解码后为 16 / 24 / 32 字节。

### 3.5 数据库建模与确定性种子（Flyway `ext_task_center` 顺位 `180`）

> DDL 真源：[`V1.0.0__ext_task_center_init.sql` (MySQL)](./src/main/resources/db/migration/ext_task_center/mysql/V1.0.0__ext_task_center_init.sql) · [`V1.0.0__ext_task_center_init.sql` (PostgreSQL)](./src/main/resources/db/migration/ext_task_center/postgresql/V1.0.0__ext_task_center_init.sql)。

- **`ext_async_task`**：异步任务中心独占台账单表（受行级 `tenant_id` 隔离），包含 `task_code` / `task_type` / `commit_mode` / `rerun_from_task_id` / 6 态 `status` / 进度与计数列 / 加密 `params_json` / 脱敏 `params_display_json` / 结构化摘要 `result_summary_json`（含前 200 条脱敏预览）/ `source_*` / `artifact_*` / 节点租约列及 6 组索引（`idx_ext_task_my`、`idx_ext_task_manage`、`idx_ext_task_lease`、`idx_ext_task_status_create`、`idx_ext_task_artifact_clean`、`idx_ext_task_create_time`）。
- **`sys_menu` 确定性种子（`58000 ~ 58002`，挂载 `2000 基础配置` 目录，`platform_only = 0`）**：
  - `58000` 异步任务中心（路由 `/ext/task-center`，组件 `ext/task-center/index`）
  - `58001` 任务中心查询（`ext:task-center:list`）
  - `58002` 全租户任务治理（`ext:task-center:manage`）

---

## 4. 完整配置项、Redis 键空间与测试矩阵

### 4.1 核心配置项清单 (`ateng.solid.ext.task-center.*`)

> 配置真源：[`SolidExtTaskCenterProperties.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/properties/SolidExtTaskCenterProperties.java) 与 [`application.yml`](../ateng-solid-bootstrap/src/main/resources/application.yml)。

| 配置键 | 类型 | 默认值 | 启动期合法边界与说明 |
| :--- | :--- | :--- | :--- |
| `ateng.solid.ext.task-center.enabled` | `boolean` | `false` | 扩展总开关（对应 `SOLID_EXT_TASK_CENTER_ENABLED`） |
| `ateng.solid.ext.task-center.upload-mode` | `TaskUploadMode` | `AUTO` | 上传模式策略：`AUTO` 或 `SERVER_PROXY`（对应 `SOLID_EXT_TASK_CENTER_UPLOAD_MODE`） |
| `ateng.solid.ext.task-center.max-file-size` | `DataSize` | `50MB` | 异步导入源文件物理体积上限，启动校验 `[1MB, 200MB]` |
| `ateng.solid.ext.task-center.presigned-single-threshold` | `DataSize` | `20MB` | `AUTO` 模式下 S3 单直传与分片直传切换阈值（需 `> 0`） |
| `ateng.solid.ext.task-center.part-size` | `DataSize` | `5MB` | 分片大小（S3 下限 `5MB`；`SERVER_PROXY` 模式下上限 `8MB`） |
| `ateng.solid.ext.task-center.upload-session-ttl` | `Duration` | `2h` | 上传会话有效时长（正时长） |
| `ateng.solid.ext.task-center.presigned-upload-ttl` | `Duration` | `1h` | 预签名上传 URL 有效时长（不得超过 `upload-session-ttl`） |
| `ateng.solid.ext.task-center.download-url-ttl` | `Duration` | `5m` | 产物下载短链有效期（强制 `attachment`） |
| `ateng.solid.ext.task-center.max-concurrent-per-user` | `int` | `3` | 单用户同工作租户活跃（`PENDING` + `RUNNING`）并发上限（`>= 1`） |
| `ateng.solid.ext.task-center.max-concurrent-per-tenant` | `int` | `10` | 单租户总活跃并发上限（必须 `>= max-concurrent-per-user`） |
| `ateng.solid.ext.task-center.max-node-concurrency` | `int` | `4` | 单节点受管虚拟线程池并发执行信号量（`>= 1`） |
| `ateng.solid.ext.task-center.max-rows-per-task` | `int` | `100000` | 单任务最大允许处理数据行数默认上限（`>= 1`） |
| `ateng.solid.ext.task-center.import-batch-size` | `int` | `500` | 流式导入分批大小（`>= 1`） |
| `ateng.solid.ext.task-center.preview-error-limit` | `int` | `200` | `result_summary_json` 中脱敏错误预览条数上限（`>= 1`） |
| `ateng.solid.ext.task-center.progress-flush-percent-step` | `int` | `5` | 进度写库百分比步长阈值（`[1, 100]`） |
| `ateng.solid.ext.task-center.progress-flush-interval` | `Duration` | `2s` | 进度写库最小时间间隔（正时长） |
| `ateng.solid.ext.task-center.lease-duration` | `Duration` | `5m` | `RUNNING` 任务分布式租约有效期 |
| `ateng.solid.ext.task-center.heartbeat-interval` | `Duration` | `60s` | 运行中租约续期心跳间隔（必须严格小于 `lease-duration`） |
| `ateng.solid.ext.task-center.orphan-scan-interval` | `Duration` | `2m` | 两类孤儿任务自愈扫描周期 |
| `ateng.solid.ext.task-center.pending-timeout` | `Duration` | `15m` | `PENDING` 排队滞留孤儿收敛超时阈值 |
| `ateng.solid.ext.task-center.shutdown-grace-period` | `Duration` | `15s` | 优雅停机等待在跑任务中断退出宽限时长 |
| `ateng.solid.ext.task-center.source-orphan-ttl` | `Duration` | `24h` | 未消费弃传输入文件前缀兜底清理 TTL |
| `ateng.solid.ext.task-center.artifact-retention-days` | `int` | `7` | 导出及纠错产物物理留存天数（`>= 1`） |
| `ateng.solid.ext.task-center.task-retention-days` | `int` | `30` | 终态任务台账物理留存天数（`>= 1`） |
| `ateng.solid.ext.task-center.cleanup-cron` | `String` | `"0 45 3 * * ?"` | 每日低峰三级清理及存储兜底清扫 Cron 表达式 |

### 4.2 Redis 键空间与分布式协同频道清单

| Redis 键 / 频道 | TTL / 类型 | 用途说明 |
| :--- | :--- | :--- |
| `solid:ext:task-center:upload-session:{uploadToken}` | Hash · `upload-session-ttl` (`2h`) | Lua 原子维护上传会话与分片号列表 |
| `solid:ext:task-center:progress:{taskId}` | String(JSON) · `15m` | 任务热进度快照（`multiGet` 叠加至列表与详情） |
| `solid:ext:task-center:cancel:{taskId}` | String · `30m` | 跨实例取消短标记键（轮询快速感知） |
| `solid:ext:task-center:cancel` | Pub/Sub 频道 | 跨实例即时广播取消中断目标执行线程 |
| `solid:ext:task-center:submit-lock:{tenantId}` | 分布式锁 · `15s` | 租户并发配额校验与落库串行互斥锁 |
| `solid:ext:task-center:orphan-scan-lock` | 分布式锁 · `90s` | 两类孤儿任务自愈单点防重入锁 |
| `solid:ext:task-center:cleanup-lock` | 分布式锁 · `30m` | 每日低峰三级清理与存储前缀清扫互斥锁 |

### 4.3 离线单元测试锚点与运行命令

- 模块内核心单测：
  - [`AsyncTaskEngineGovernanceTest.java`](./src/test/java/io/github/atengk/solid/ext/taskcenter/engine/AsyncTaskEngineGovernanceTest.java)
  - [`ExtTaskCenterProdFailFastGuardTest.java`](./src/test/java/io/github/atengk/solid/ext/taskcenter/guard/ExtTaskCenterProdFailFastGuardTest.java)
  - [`SolidExtTaskCenterPropertiesTest.java`](./src/test/java/io/github/atengk/solid/ext/taskcenter/properties/SolidExtTaskCenterPropertiesTest.java)
  - [`TaskUploadSecurityGuardAndLocalDriverTest.java`](./src/test/java/io/github/atengk/solid/ext/taskcenter/support/TaskUploadSecurityGuardAndLocalDriverTest.java)
- 关联系统域处理器单测：
  - [`SysUserAsyncExportHandlerTest.java`](../ateng-solid-system/src/test/java/io/github/atengk/solid/system/task/SysUserAsyncExportHandlerTest.java)
  - [`SysUserAsyncImportHandlerTest.java`](../ateng-solid-system/src/test/java/io/github/atengk/solid/system/task/SysUserAsyncImportHandlerTest.java)

```bash
# 运行本扩展模块全部离线单元测试
mvn test -pl ateng-solid-ext-task-center -am -B

# 聚合工作区根一键运行双端 × 单体/Cloud 全栈 E2E 闭环（自动切配并测后还原）
bash scripts/solid.sh test all --suite ext-task-center
bash scripts/solid.sh test all --mode cloud --suite ext-task-center
```

---

## 5. 错误码附录 (`ExtTaskCenterResultCode`, `119001 ~ 119018`)

> 错误码真源：[`ExtTaskCenterResultCode.java`](./src/main/java/io/github/atengk/solid/ext/taskcenter/enums/ExtTaskCenterResultCode.java)。

| 错误码 | 枚举名 | 默认提示信息与触发条件 |
| :--- | :--- | :--- |
| `119001` | `TASK_NOT_FOUND` | 异步任务不存在或无权访问（含非本人或跨租户 IDOR 越权请求防枚举返回） |
| `119002` | `TASK_CODE_UNSUPPORTED` | 不支持的异步任务编码（传入未注册的 `taskCode`） |
| `119003` | `TASK_PERMISSION_DENIED` | 缺少执行该异步任务所需的业务权限 |
| `119004` | `TASK_PARAMS_INVALID` | 异步任务参数或源文件要求不合法（含参数超 64KB、空表、表头不符或超行数上限） |
| `119005` | `TASK_USER_CONCURRENCY_EXCEEDED` | 当前用户活跃异步任务数已达上限，请稍后再试 |
| `119006` | `TASK_TENANT_CONCURRENCY_EXCEEDED` | 当前租户活跃异步任务数已达上限，请稍后再试 |
| `119007` | `TASK_STATUS_CONFLICT` | 当前任务状态不允许该操作（如对已进入终态任务发起取消） |
| `119008` | `TASK_RERUN_FORBIDDEN` | 当前任务不允许重跑（未达终态或目标处理器 `isRerunnable() == false`，如导入写库任务） |
| `119009` | `TASK_ARTIFACT_NOT_READY` | 任务暂无可下载的产物文件（或对象存储不可用/签发失败） |
| `119010` | `TASK_ARTIFACT_EXPIRED` | 任务产物已过期并被清理（`artifact_cleaned = 1` 或超 `artifact_expire_time`） |
| `119011` | `TASK_UPLOAD_SESSION_NOT_FOUND` | 上传会话无效、已过期或任务上下文不匹配 |
| `119012` | `TASK_UPLOAD_SESSION_CONFLICT` | 上传会话已被消费或已中止（重复提交或续传冲突） |
| `119013` | `TASK_UPLOAD_FILE_TYPE_INVALID` | 不支持的源文件类型或前 8KB 魔数嗅探/脚本伪装校验未通过 |
| `119014` | `TASK_UPLOAD_FILE_TOO_LARGE` | 上传源文件声明或实际落盘字节数超出允许上限 |
| `119015` | `TASK_UPLOAD_PART_INVALID` | 上传分片序号越界、`Content-Length` 缺失或真实流长度与声明分片大小不匹配 |
| `119016` | `TASK_UPLOAD_STORAGE_VERIFY_FAILED` | 多分片合并失败或存储对象落盘真实字节核对不一致 |
| `119017` | `TASK_UPLOAD_SESSION_STORE_UNAVAILABLE` | 分布式上传会话 Redis 存储异常触发 Fail-Closed 熔断 |
| `119018` | `TASK_EXECUTION_SECURITY_REJECTED` | 异步任务开跑安全复核未通过（工作租户停用过期、提交人停用或权限已被回收） |
