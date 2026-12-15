# ADR-0020: 异步任务中心与大数据导入导出扩展 (`ext-task-center`) 架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-15`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-system`、`ateng-solid-ext-task-center`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0007（列表脱敏与详情真明文）](../../../docs/adr/0007-api-list-masking-and-detail-plaintext-contract.md) · [根仓 ADR-0008（脚手架裁剪与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P1) 总蓝图](../../../docs/specs/phase2-wave3-p1-extensions-blueprint.md) · [`Spec 9A` 详细实施规格](../../../docs/specs/phase2-wave3-spec9a-task-center.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#238`（Spec 9A）](https://github.com/atengk/ateng-solid/issues/238) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`atengk/ateng-solid#233`](https://github.com/atengk/ateng-solid/issues/233) · [`atengk/ateng-boot#1236` (`B65`)](https://github.com/atengk/ateng-boot/issues/1236) ~ [`#1238` (`B67`)](https://github.com/atengk/ateng-boot/issues/1238) · [`atengk/ateng-cloud#220` (`C19`)](https://github.com/atengk/ateng-cloud/issues/220) · [`atengk/ateng-ui#402` (`U31`)](https://github.com/atengk/ateng-ui/issues/402) ~ [`#404` (`U33`)](https://github.com/atengk/ateng-ui/issues/404)

---

## 1. 背景与难以逆转的约束

在推进 Wave 3 (P1) 首项扩展 **`ext-task-center`**（用户触发的大数据集异步 Excel 导入导出与批处理中心）时，经对 `ateng-boot-excel`、`ateng-boot-storage`、`ateng-boot-mybatis-plus`、`ateng-cloud-gateway` 与 `ateng-solid-system` 现网用户导入导出链路进行一手代码核查，暴露出五项结构性张力与工程约束：

1. **底座 `async/` 模型不可充当通用任务中心，且无必要再建重型后端任务底座**：`ateng-boot-excel/async` 写死单一 `OutputStream` 导出契约、仅取消本机 `localFutureMap`、缺少持久化分页台账与租户隔离，且不连接 `ateng-boot-storage`；另一方面，异步任务中心的核心价值在于多租户 DB 台账（`ext_async_task`）、`SolidAsyncTaskHandler` 业务 SPI 编排及流式存储集成（与 `ext-file` 复用 `ateng-boot-storage` 同构），若再强建独立 `ateng-boot-task` 反而会与既有模块职责重叠且拖慢交付链路。
2. **异步线程脱离 HTTP 会话后的数据权限断链与口令密文暴露隐患**：实证表明 `AsyncContext.wrap` 此前遗漏 `DataPermissionContextHolder`，平台 `super_admin` 跨租户观察态发起 `@DataScope` 异步导出会静默归零进而命中 `denyAll()` 导出 0 行（已由 `B65` 底座修复）。同时，工作线程严禁调用 `StpUtil`/`LoginHelper`；若仅凭既有 `system-api` 复核提交人账号是否仍在职与权限是否未回收，调 `RemoteUserService#getAuthUserById` 会向非认证扩展暴露 `passwordHash` 慢哈希密文，循环查角色权限又会引发 N+1 RPC 与重复全表查菜单。
3. **管理员全租户治理与 `@DataScope` 数据隔离的越权冲突**：顶栏抽屉需要允许仅持业务权限（如 `system:user:export`）的普通业务员自助发起、查看、取消、下载本人任务，而任务中心管理员（`ext:task-center:manage`）需要查看租户内全部任务并强制取消卡死任务；但如果允许治理端跨人下载他人导出或纠错产物，普通角色只要拿到 `ext:task-center:manage` 就能横向或纵向越权窃取他人或超管观察态导出的全量敏感表。
4. **Tomcat `5MB` Multipart 硬上限与“先传后提”的中间悬空态矛盾**：`bootstrap`/`cloud-system` 全局锁定 `multipart.max-file-size = 5MB`，且网关全局超时 `10s`；面向 `<= 50MB` 的大批量导入源文件无法直接走 Multipart 表单。而若机械照搬 `ext-file` 在初始化与提交之间插一道 `/upload/confirm`，会产生“文件已入库确认但任务尚未创建”的孤儿台账。
5. **512MB 容器堆下万级 Excel 导入的 OOM 风险与写库重跑副作用**：现网 `ExcelFeedbackUtil.renderErrorFeedback` 使用 `WorkbookFactory.create` 将整本原工作簿载入内存 DOM，在默认 `-Xmx512m` 容器下万级导入必发 `OutOfMemoryError`；且写库型异步导入一旦在分批提交中途配额耗尽、并发唯一键冲突或运行中被取消，绝不能像只读导出那样原地或新建重跑，亦不能全文件落入单一大长事务锁表。

---

## 2. 核心架构决策

### 2.1 零新建后端底座包 + 编程式 `[B67]` 前缀兜底清理

- **决策**：
  1. **不新建 `ateng-boot-task` 模块**：直接基于三底座通用增强（`B65` 数据权限异步透传、`B66` 流式取消/行号进度/`StreamingFailSplitWriter`、`B67` 前缀过期清理、`C19` 办公流 MIME 穿透、`U31~U33`），在 `ateng-solid-server` 单模块 **`ateng-solid-ext-task-center`** 内自研 DB + Redis 协同引擎，同源装配至 `bootstrap` 与 `ateng-solid-cloud-system`，保持 `requiresExtensions: []` 并与 `ext-file` 围栏 100% 独立。
  2. **编程式调用 `[B67]` 前缀清理而不修改全局存储配置**：任务中心不改写全局 `ateng.boot.storage.lifecycle-cleaner.*` YAML 开关（防止单扩展开关耦合全局存储基础设施或引发裁剪误伤），改由任务中心内部每日 `03:45` 分布式单点清理调度在执行完 DB 驱动的三级 TTL 清理（源文件立删/补扫、7 天过期产物删对象置标记、30 天台账 ANSI 两步归档）后，直接调用 `StorageOperations.cleanExpiredObjects("task-center/input/", 24h)` 与 `cleanExpiredObjects("task-center/artifact/", artifactRetentionDays + 1d)` 兜底回收弃传孤儿文件。

### 2.2 `ateng-solid-common/spi/task` 轻量 SPI、非 `IBaseEnum` 枚举与微增 `checkActorExecution`

- **决策**：
  1. **`common/spi/task` 纯 Java SPI 与防枚举污染**：在 `ateng-solid-common` 定义 `SolidAsyncTaskHandler`、`SolidAsyncTaskContext`、`SolidAsyncTaskSubmitter`（默认 `NoopSolidAsyncTaskSubmitter` 降级抛出 `503` 防止静默吞任务）与 `AsyncTaskFinishedEvent`。其中的 `AsyncTaskType`、`AsyncTaskCommitMode`、`AsyncTaskStatus` 严格作为**普通 Java 枚举（不实现 `IBaseEnum`）**，防止扩展停用或物理裁剪后污染纯内核 `/admin/system/enums` 静态枚举清单。
  2. **破例微增 1 个零密文聚合核验方法 `RemotePermissionService#checkActorExecution`**：修正蓝图原定的 `system-api` 零增量方案，在 `RemotePermissionService` 新增 `checkActorExecution(ownerTenantId, effectiveTenantId, userId, requiredPermission)` 返回不可变 3 字段 `ActorExecutionCheckDTO(userActive, superAdmin, permitted)`（并同步补齐 `RemotePermissionDubboFacade` 1:1 透传）。内部仅查询 `sys_user` 主键与 `status`（零加载 `passwordHash`），一次判定提交人在职、跨租户合法性、平台 `super_admin` 实时身份与套餐内实时权限，彻底消除异步线程调用 `StpUtil`/`LoginHelper` 或 N+1 查表，并可供后续 `Spec 9D` 直接复用。
  3. **异步安全复核与 `[B65]` 重建**：异步工作线程开跑前必经 `SolidTenantProperties` + `RemoteTenantService.isTenantAvailable` + `checkActorExecution` 实时复核，通过后重建 `TenantContextHolder`、`UserContextHolder` 与复核后的 `DataPermissionContextHolder.setSuperAdmin(true)`，再借助 `[B65]` 自动透传至 `password-hash` 子池并在 `finally` 彻底清理。

### 2.3 `/my/**` 自服务与 `/manage/**` 治理分离、硬禁跨人下载与 `58000~58002` 种子收敛

- **决策**：
  1. **个人自服务端点 `/admin/ext/task-center/my/**`**：统一标注 `@SaCheckLogin` 并强制校验 `tenant_id == 当前工作租户 && operator_user_id == 当前登录人`；创建上传、提交任务与重跑时动态实时核验当前用户拥有目标 `Handler.getRequiredPermission()`，使业务用户无需额外配置 `ext:task-center:*` 权限即可闭环操作本人任务与顶栏抽屉。
  2. **全租户治理端点 `/admin/ext/task-center/manage/**`**：统一标注 `@SaCheckPermission("ext:task-center:manage")`，允许查看租户全员任务元信息、脱敏参数与脱敏错误摘要，并可执行 CAS 强制取消；**物理不提供任何跨人下载他人导出或纠错产物的后端端点与前端入口**，彻底堵死借任务中心绕过 `@DataScope` 越权下载渠道。
  3. **精简 `sys_menu` 种子为 `58000 ~ 58002`（挂于 `2000`，`sort = 9`，`platform_only = 0`）**：仅保留 `58000 异步任务中心`、`58001 ext:task-center:list` 与 `58002 ext:task-center:manage`，消除不承载真实后端校验的空壳 `create`/`cancel`/`download` 按钮权限。

### 2.4 三模上传 + `POST /my/tasks` 一步消费安全闸与受控临时文件写产物

- **决策**：
  1. **三模自适应上传 + 一步原子消费 `uploadToken`**：复刻 `ext-file` 的 `PRESIGNED_SINGLE` / `PRESIGNED_MULTIPART` / `SERVER_PROXY` 三模协议（`init` 必传 `taskCode` 校验权限、后缀与 `50MB` 上限，禁用 `.tmp` 后缀，Local 代理走 `application/octet-stream` 分片流写并同步放宽 `solid-ext-task-center` 与核心 `solid-storage-local` 网关超时至 `60000ms`）。**取消独立 `/upload/confirm` 端点**，由 `POST /my/tasks` 一步原子抢占上传会话并完成“多分片合并 ➔ 落盘真实字节核对 ➔ 前 `8KB` 魔数嗅探 ➔ 落库 `PENDING`”，彻底消除已确认无主悬空台账；弃传孤儿文件由 `[B67]` `24h` 回收。
  2. **受控临时文件写产物替代 `PipedOutputStream`**：`SolidAsyncTaskContext#writeArtifact` 采用 `Files.createTempFile` 承载流式写出，完成后以已知精确长度调用 `StorageOperations.upload` 并在 `finally` 确定性删除本地临时文件；若任务异常或取消绝不上传半成品产物，避免双线程管道流死锁风险与未知长度 S3 分片缓冲放大。

### 2.5 `sys_user` 前置轻量计行 + `PARTIAL_COMMIT` 边缘语义与流式《纠错清单.xlsx》

- **决策**：
  1. **前置轻量计行预扫**：`SysUserAsyncImportHandler` 开跑前先以 Fesod 执行一遍轻量流式计行与表头预扫（`< 1s`、零全量实例化），遇空文件或 `> 100,000` 行在**零写库前直接阻断为 `FAILED`**，通过后锁定精确 `totalRows` 驱动真实 `0~100%` 进度。
  2. **每批 500 行 `PARTIAL_COMMIT` 与两项并发边缘契约**：依托 `[B66]` `BatchValidationListener` 暴露 1-based `ExcelRowData<UserImportDTO>` 与无限流式错误消费，共享任务级字典缓存并跨批在任务内存维护文件内查重集，合法行并行 PBKDF2 后按独立短事务落库；遇**租户配额中途不足**时按剩余名额截取前 N 行落库吃满配额并将余下所有行写入纠错清单；遇**毫秒级并发 `DuplicateKeyException`** 时重查本批库内唯一键，仅剔除真实冲突行并对其余合法行重试落库一次；运行中被取消时已提交批次不回滚，若取消前已有失败行仍封存《纠错清单.xlsx》。
  3. **抗 OOM 差错导出与双端同步兼容**：使用 `[B66]` `StreamingFailSplitWriter`（关闭 POI 细胞批注防 OOM、附加原始行号与失败原因列）流式生成《纠错清单.xlsx》并截断保留前 `200` 条预览（`phone`/`email` `rawValue` 经 `DesensitizeUtil` 掩码）；原 `<= 500` 行同步整批原子导入与 `<= 50,000` 行同步导出保持 100% 不变。

### 2.6 `params_json` 密文隔离、6 态/清理正交、两类孤儿自愈与不可变重跑

- **决策**：
  1. **参数密文与展示摘要双列分离**：`ext_async_task.params_json` 承载含手机号/邮箱等业务入参的真实规范化 JSON，统一绑定 `StrictEncryptTypeHandler` 加密落库且**永不映射至任何 VO**；管理台展示与审计脱敏依赖提交期生成的脱敏摘要 `params_display_json` 及审计排除项 `uploadToken`/`params`。
  2. **6 态执行态与产物清理正交**：`status` 仅维护 `PENDING`/`RUNNING`/`SUCCESS`/`PARTIAL_SUCCESS`/`FAILED`/`CANCELLED`，产物过期仅由 `artifact_expire_time` 与 `artifact_cleaned` 独立追踪，绝不破坏历史终态结论。
  3. **跨实例取消、租约两类孤儿自愈与不可变重跑**：取消走 DB CAS + Redis 短键 + Pub/Sub 唤醒本机中断；`RUNNING` 持 `5m` 租约（`60s` 续租），每 `2m` 分布式单点扫描同时收敛“超租约 `RUNNING`”与“超 `15m` 滞留 `PENDING`”两类孤儿；仅只读导出支持本人基于原加密参数新建关联 `rerun_from_task_id` 的独立任务行，严禁原地修改历史记录；监听 `UserDeletedEvent` 自动取消被删用户未决任务。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **底座模块划分** | 在 `ateng-boot` 新建 `ateng-boot-task` 通用引擎并在 `ext-task-center` 实现其 Store | 任务中心核心价值高度依赖业务租户台账与 SPI 编排，与 `ext-file` 复用 `storage` 同构；新建底座包会与 `excel/async`/`job-local` 重叠并拉长上游发版周期 |
| **异步权限复核** | 沿用 `RemoteUserService#getAuthUserById` + 循环调 `getPermissionsByRoleKey`，或完全不校验排队前快照 | `getAuthUserById` 向非认证包暴露 `passwordHash` 违反最小权限，循环调用引发 N+1 查表，仅靠排队快照会放行已停用/降权用户；微增 `checkActorExecution` 最安全内聚 |
| **管理台产物下载** | 允许持有 `ext:task-center:manage` 的管理员跨人下载他人导出/纠错文件 | 管理员在租户内可借此直接获取持有更大 `@DataScope`（含超管切观察租户）成员导出的全量敏感数据，违背最小权限与数据范围防线 |
| **大文件上传与落盘** | 复用 `ext-file` 的 `/init -> /confirm` 两段确认，或使用 `PipedOutputStream` 写出产物 | 独立 `/confirm` 易产生未绑任务的游离悬空台账；`PipedOutputStream` 在写入抛错或取消时极易引发双线程死锁；一步消费 + 受控临时文件无中间态且支持已知长度流式上传 |
| **万级导入错误反馈** | 调用 `ExcelFeedbackUtil.renderErrorFeedback` 载入原工作簿 DOM 回写批注 | 在 `-Xmx512m` 默认容器堆下解析万级 Excel 必触发 OOM；改用流式 `StreamingFailSplitWriter` 内存占用恒定且兼容多 Sheet 切分 |
| **清理配置耦合** | 将 `task-center/input/` 写入主配置文件 `ateng.boot.storage.lifecycle-cleaner.rules` | 会将单一扩展逻辑耦合至核心公共存储开关与配置段，污染 `customize.sh` 物理裁剪边界；改由扩展内部 `03:45` 定时调 `[B67]` 编程式 API 完全自洽 |

---

## 4. 关联后果与约束

1. **对共享内核、系统域与微服务桥接**：`ateng-solid-common` 新增 `io.github.atengk.solid.common.spi.task.*` 与 `TaskCommonAutoConfiguration`（无扩展时由 `Noop` 抛出 `503` 防误用）；`ateng-solid-system-api`、`ateng-solid-system` 与 `ateng-solid-cloud-system` 新增 `RemotePermissionService#checkActorExecution` 与 `ActorExecutionCheckDTO`；`ateng-solid-system` 新增互零依赖的 `SysUserAsyncExportHandler` 与 `SysUserAsyncImportHandler`（保持既有同步 导入/导出 100% 兼容）；同步修订根仓 [Wave 3 (P1) 总蓝图](../../../docs/specs/phase2-wave3-p1-extensions-blueprint.md) 中的 `system-api` 增量与 `58000` 权限说明。
2. **对网关配置、Compose 与双轨前端**：`ateng-solid-cloud-gateway` 与 `deploy/nacos` 为 `solid-ext-task-center` 与核心 `solid-storage-local` 统一配置 `60000ms` 超时；自研端消费 `[U31]`~`[U33]`，VBen 端严守 `ADR-0010` 在扩展内部对称手写实现。
3. **对底座联调与 `main` 发版门禁**：`Spec 9A` 消费 `ateng-boot` `B65~B67`（`1.2.2-SNAPSHOT`）、`ateng-cloud` `C19`（`1.1.2-SNAPSHOT`）与 `ateng-ui` `U31~U33`（本地 Yalc），外部三底座源码维持绝对只读；`dev` 分支允许携带联调产物推进全栈落地，合入 `main` 与正式发版前必须锁回三底座正式版本号。
