# ateng-solid-ext-task-center

通用异步导入导出与长耗时任务中心可插拔扩展上下文（`extensionId = "task-center"`，菜单根节点 ID `58000` 与按钮权限 `58001`/`58002`）。同源装配至 `ateng-solid-bootstrap`（单体）与 `ateng-solid-cloud-system`（微服务系统壳），对内承接各业务域注册的 `SolidAsyncTaskHandler` SPI 实现，严禁向上依赖具体业务域模块。

## Language

**三模自适应上传与提交一步消费 (3-Mode Upload & One-Step Atomic Token Consumption)**:
按照目标上传模式（`AUTO` / `SERVER_PROXY`）、底层存储驱动能力（S3 vs Local）与文件阈值（20MB），自动裁决走 S3 单直传、S3 分片直传或服务端分片代理（单片上限 8MB）；放弃多余的 `/upload/confirm` 端点，改为用户在 `POST /admin/ext/task-center/my/tasks` 提交瞬间执行“原子抢占会话 → 分片合并 → 真实字节核对 → 前 8KB 魔数嗅探”四步安全闸。
_Avoid_: 暴露独立的 `/upload/confirm` 空洞接口导致文件脱钩滞留，或在未验证真实字节与 8KB 魔数前将文件放行进入任务队列

**双层权限隔离 (/my/** 与 /manage/**)**:
个人自服务端点（`/my/**`）对所有登录用户开放并按 `tenant_id + operator_user_id` 强锁定本人记录与下载/重跑权限；全租户治理解析端点（`/manage/**`）需显式持有 `ext:task-center:manage` 权限，仅允许检索当前工作租户全员脱敏台账与强制取消未决任务，**物理不提供跨人产物下载或重跑接口**。
_Avoid_: 在全租户管理台接口返回他人预签名下载链接（`canDownload` 必须恒为 `false`），或绕过操作人自身数据隔离边界

**零密文异步安全复核 (Zero-Secret Async Security Recheck)**:
禁止任务入库明文/密文会话凭据或跨线程持有 Web 会话对象；任务真正进入工作线程执行前，必须先通过 `RemoteTenantService` 与 `RemotePermissionService#checkActorExecution(ownerTenantId, taskTenantId, operatorUserId, requiredPermission)` 实时核验租户未停用过期、提交人未删停用且仍拥有实时权限后方能开跑，并依 `[B65]` 将最新超管身份注入上下文且在 `finally` 彻底清理全部 `ThreadLocal`。
_Avoid_: 在后台 `engine`/`scheduler`/`listener` 或 `SolidAsyncTaskHandler` 中调用 `StpUtil`、`LoginHelper` 或假设提交瞬间的权限直到开跑依然有效

**双类孤儿自愈与租约心跳 (Dual-Orphan Recovery & Lease Heartbeat)**:
`RUNNING` 期间由执行引擎每 60 秒续租 `lease_expire_time = now + 5m` 防止被误杀；2 分钟单点分布式巡检同时收敛两类故障孤儿并置 `FAILED`：1) 超租约的 `RUNNING`（节点宕机失联）；2) 超出排队阈值（默认 `15m`）的滞留 `PENDING`（落库后实例瞬崩永卡排队态）。
_Avoid_: 只扫 `lease_expire_time` 超时的运行中任务而遗漏永远卡在 `PENDING` 的排队孤儿

**流式纠错拆分与独立短事务部分提交 (Streaming Fail-Split & Independent Short-Tx Partial Commit)**:
导入类任务在写入前置阶段（0 写库时）先预扫计数并拦截超上限或空文件；正文消费固定按 500 行分段开启独立短事务提交合法行，错误行即刻流式写入 `[B66]` `StreamingFailSplitWriter` 临时纠错清单并在任务结束时作为统一 `artifact` 产出；前 200 条纠错摘要须按列脱敏手机号/邮箱后写入结果 JSON，完整清单供操作人下载核改。
_Avoid_: 因个别数据行格式失败回滚已提交批次，或在 `PARTIAL_COMMIT` 下整表 OOM 全量缓冲错误明细与明文泄露 PII

**产物生命周期与任务状态正交 (Orthogonal Artifact Lifecycle)**:
产物保留期过期并经每日 03:45 物理清扫仅置 `artifact_cleaned = 1`（`download-url` 拒签抛出 `119010`），**绝对不改写任务原始终态**（`SUCCESS` / `PARTIAL_SUCCESS` / `FAILED` / `CANCELLED`），保留审计事实与纠错统计可追溯性。
_Avoid_: 清理过期下载文件时顺带将任务历史状态抹改为过时/失败或删除未过 30 天保留期的台账记录

**不可变重跑与 `paramsJson` 永不出库 (Immutable Rerun & Secret-Safe Params)**:
严禁对有写库副作用的 `IMPORT` 或受限任务重跑；仅当 `handler.isRerunnable() == true` 且本人重跑终态任务时，基于 `@FieldEncrypt` 还原的原始 `paramsJson` 重新核验参数与并发配额，新建独立任务行并记录 `rerun_from_task_id`，所有 VO 严禁包含 `paramsJson` 仅下发脱敏的 `paramsDisplay`。
_Avoid_: 原位覆写覆盖旧任务状态掩盖历史失败现场，或在 `/my/**`/`/manage/**` 响应 DTO 中序列化密文或敏感原始参数

**前缀隔离无 `.tmp` 与 B67 前缀兜底 (No-.tmp Key Isolation & B67 Cleanup)**:
所有导入源文件与产物必须分别落入 `task-center/input/{tenantId}/{yyyyMMdd}/` 与 `task-center/artifact/{tenantId}/{yyyyMMdd}/` 并保留真实小写后缀（`.xlsx`/`.xls`/`.csv`/`.txt`/`.json`）适配 `StorageGuard` 与对象清理，每日 03:45 除三级 DB 清理外须调用底座 `[B67]` `cleanExpiredObjects` 按前缀清扫弃传与孤儿残留对象。
_Avoid_: 向对象键拼接 `.tmp` 伪后缀导致后续二次扫描或直读校验异常，或弃传文件无人清理长期堆积存储配额

---

## Boundaries

- **向内允许依赖**：仅允许依赖 `ateng-solid-common`、`ateng-solid-system-api`（`RemoteTenantService` / `RemotePermissionService`）、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-flyway`、`ateng-boot-satoken`、`ateng-boot-storage`、`ateng-boot-excel` 与可选 `ateng-boot-redis`。
- **绝对禁止依赖**：严禁依赖 `ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-cloud-*`、其他任何 `ateng-solid-ext-*` 模块（含 `ext-file`/`ext-message`）、Dubbo 与 Sentinel。
- **包隔离与多租户红线**：仅 `controller` 包允许引用 Sa-Token 会话静态工具（`StpUtil` / `LoginHelper`）与 Servlet API；`engine`/`scheduler`/`listener` 与一切 `SolidAsyncTaskHandler` 实现严禁接触 Web 会话与 Servlet API；严禁向 `TenantIgnoreTableProvider` 注册受行级租户隔离的 `ext_async_task`（且绝不复制 `sys_user` 等多表冗余列）。
