# ateng-solid-ext-workflow 轻量审批工作流主实现与治理模块

本模块是 `ext-workflow`（基于自研轻量引擎 `ateng-boot-workflow` 的审批工作流扩展）在双态（单体 `bootstrap` 与分布式 `ateng-cloud-system`）共享业务内核下的**全功能主实现、单轨双库 Flyway 迁移（顺位 `190`）、40 个 `/admin/ext/workflow/**` 接口、7 类安全选人、三模受控附件与治理监控模块**；与 `ext-file` 物理零耦合，依托公共 `NoticeSendService`（`common/spi/notice`）与可选 `MessageSendService` 异步触发通知。

---

## 0. 对外契约与能力全景速查矩阵

| 控制器 / 能力域 | 路由前缀 | 端点数 | 核心权限 / 门控 | 设计约束与安全红线 | 实现与测试锚点 |
| :--- | :--- | :---: | :--- | :--- | :--- |
| 定义设计器、预设与选人 | [`WorkflowDefinitionController`](./src/main/java/io/github/atengk/solid/ext/workflow/controller/WorkflowDefinitionController.java) (`/admin/ext/workflow`) | 13 | `ext:workflow:definition`<br/>`ext:workflow:publish`<br/>`/recipients/options` 4 权 `OR` | 干跑校验、不可变发布快照、挂起/恢复、在途防删、内置 2 套只读预设（`preset_leave_apply`、`preset_expense_claim`）与白名单 `SERVICE_TASK` 发现；非敏感选人零手机号/邮箱外泄 | [`WorkflowDefinitionManageService`](./src/main/java/io/github/atengk/solid/ext/workflow/service/WorkflowDefinitionManageService.java)<br/>[`WorkflowDefinitionValidatorAndPresetTest`](./src/test/java/io/github/atengk/solid/ext/workflow/validator/WorkflowDefinitionValidatorAndPresetTest.java) |
| 个人发起与实例流转 | [`WorkflowInstanceController`](./src/main/java/io/github/atengk/solid/ext/workflow/controller/WorkflowInstanceController.java) (`/admin/ext/workflow`) | 6 | `ext:workflow:start`<br/>(`resubmit`/`withdraw`/`my-started` 含 `approve` `OR`；详情含 `monitor` `OR`) | 拦截跨租户观察态（`120003`）、核 `START` 部门/角色范围（`120007`）、自选候选池防伪造（`120008`）、`DRAFT -> BOUND` CAS 绑定附件、防 IDOR 与读侧 `HIDDEN` 字段剥离 | [`WorkflowRuntimeService`](./src/main/java/io/github/atengk/solid/ext/workflow/service/WorkflowRuntimeService.java)<br/>[`WorkflowWebServicesAndMaskingTest`](./src/test/java/io/github/atengk/solid/ext/workflow/service/WorkflowWebServicesAndMaskingTest.java) |
| 我的审批工作台与抄送 | [`WorkflowWorkbenchController`](./src/main/java/io/github/atengk/solid/ext/workflow/controller/WorkflowWorkbenchController.java) (`/admin/ext/workflow`) | 13 | `ext:workflow:approve`<br/>(`workbench-counts` 含 `start` `OR`) | 待办/已办分页、Tab 徽标计数、同意/驳回/可退回节点计算/退回/转办、人工抄送与单条/批量已读；严守 `task` 合法受派人校验（`120024`）与节点动作禁令（`120010`） | [`WorkflowRuntimeService`](./src/main/java/io/github/atengk/solid/ext/workflow/service/WorkflowRuntimeService.java)<br/>[`WorkflowFormReadMaskerAndPolicyTest`](./src/test/java/io/github/atengk/solid/ext/workflow/security/WorkflowFormReadMaskerAndPolicyTest.java) |
| 全租户监控与特权干预 | [`WorkflowManageController`](./src/main/java/io/github/atengk/solid/ext/workflow/controller/WorkflowManageController.java) (`/admin/ext/workflow/manage`) | 4 | `ext:workflow:monitor`<br/>`ext:workflow:intervene` | 监控全量详情不过滤 `HIDDEN` 字段并标红已离职/停用受派人；强制改派与强制终止必填干预原因（`120013`）并记录 `@OperateLog` | [`WorkflowMonitorManageService`](./src/main/java/io/github/atengk/solid/ext/workflow/service/WorkflowMonitorManageService.java)<br/>[`WorkflowWebServicesAndMaskingTest`](./src/test/java/io/github/atengk/solid/ext/workflow/service/WorkflowWebServicesAndMaskingTest.java) |
| 三模受控审批附件 | [`WorkflowAttachmentController`](./src/main/java/io/github/atengk/solid/ext/workflow/controller/WorkflowAttachmentController.java) (`/admin/ext/workflow/attachments`) | 4 | `@SaCheckLogin` + 归属/参与/非 `HIDDEN` 守卫 | 与 `ext-file` 物理零耦合；`upload-init` 拦截观察态与非法扩展名、`SERVER_PROXY` 原始二进制分片守 `5MB`、`upload-complete` 核前 `8KB` 魔数落 `DRAFT`、`download-url` 现签 `5m` 短链（`HIDDEN` 字段禁下载 `120016`） | [`WorkflowAttachmentService`](./src/main/java/io/github/atengk/solid/ext/workflow/attachment/WorkflowAttachmentService.java)<br/>[`WorkflowAttachmentSecurityAndLifecycleTest`](./src/test/java/io/github/atengk/solid/ext/workflow/attachment/WorkflowAttachmentSecurityAndLifecycleTest.java) |

---

## 1. 模块定位、表结构与权限种子

- **双态装配边界**：通过 [`ExtWorkflowAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/workflow/autoconfigure/ExtWorkflowAutoConfiguration.java) 在 `AtengWorkflowAutoConfiguration` 之前装配；同时服务单体 `bootstrap` 与 Cloud 系统壳 `cloud-system`（由 [`RemoteWorkflowDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteWorkflowDubboFacade.java) 暴露 `RemoteWorkflowService`）。
- **租户套餐门控描述符**：`extensionId = "workflow"`，`exposeBeforeLogin = false`，`isMonolithOnlyForFrontend = false`，`isTenantPackageGated = true`。
- **单轨双库 Flyway 迁移**（顺位 `190` = `ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 90`，排在 `ext_task_center` `180` 之后与 `ext_audit_diff` `200` 之前；基线版本 `0`）：
  - MySQL 脚本：[`V1.0.0__ext_workflow_init.sql`](./src/main/resources/db/migration/ext_workflow/mysql/V1.0.0__ext_workflow_init.sql)
  - PostgreSQL 脚本：[`V1.0.0__ext_workflow_init.sql`](./src/main/resources/db/migration/ext_workflow/postgresql/V1.0.0__ext_workflow_init.sql)

### 1.1 数据库 8 表模型（含 `ADR-0002` 授权例外）

| 表名 | 职责定位 | 关键约束 |
| :--- | :--- | :--- |
| `ext_wf_process_def` | 流程定义主表与草稿内容 | 租户隔离 + 乐观锁 `version`；与发布历史解耦 |
| `ext_wf_process_def_version` | 不可变已发布流程版本快照 | 按 `process_def_id` + `version_no` 冻结图/表单/权限/策略 |
| `ext_wf_instance` | 审批流程实例运行时主表 | 存储 `business_key`（`bizType` + `bizKey`）、状态与表单数据 |
| `ext_wf_execution_token` | 并行 Fork/Join 执行令牌表 | 支撑多分支汇聚、网关状态与防重复推进 |
| `ext_wf_task` | 待办/已办审批任务表 | 绑定当前受派人、节点策略与状态 |
| `ext_wf_task_history` | 不可变审批流转与干预流水表 | 留存提交/同意/驳回/退回/转办/撤回/终止全过程 |
| `ext_wf_cc_record` | 抄送收件箱与已读状态表 | 按受抄送人与实例定界，支持单条/批量已读 |
| `ext_wf_attachment` | 审批附件安全台账表（第 8 附属表） | `DRAFT -> BOUND` 状态机防跨实例盗链嫁接；低峰定时清理超 `24h` 过期 `DRAFT` |

> 前 7 张引擎表按 [`ADR-0023`](../docs/adr/0023-ext-workflow-engine-and-governance-architecture.md) 授权沿用 `VARCHAR(64)` 主键模型例外；面向前端 JSON 的雪花 ID 由上层 VO 统一转字符串防 JS 精度截断。

### 1.2 菜单与权限码种子（`59000 ~ 59401`，`platform_only = 0`）

| 菜单 ID | 类型 | 路由 / 标识 | 名称 | 说明 |
| :---: | :---: | :--- | :--- | :--- |
| `59000` | `M` | `/ext/workflow` | 审批中心 | 受租户套餐门禁管控目录 |
| `59100` | `C` | `ext:workflow:start` | 发起审批 | 发起申请与个人我发起的列表 |
| `59200` | `C` | `ext:workflow:approve` | 我的审批 | 待办/已办/抄送工作台 |
| `59300` | `C` | `ext:workflow:definition` | 流程定义 | 列表、预设模板、草稿编辑与干跑校验 |
| `59301` | `F` | `ext:workflow:publish` | 发布流程 | 发布不可变版本、挂起与恢复 |
| `59400` | `C` | `ext:workflow:monitor` | 流程监控 | 全租户实例排查与全量详情 |
| `59401` | `F` | `ext:workflow:intervene` | 强制干预 | 强制改派与强制终止（必填原因） |

---

## 2. 全量 40 个 HTTP 端点契约明细

### 2.1 `WorkflowDefinitionController`（13 端点，前缀 `/admin/ext/workflow`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/service-handlers` | `ext:workflow:definition` | 发现服务端已注册白名单 `SERVICE_TASK` 处理器（内置 `workflow_amount_risk_tag`） |
| `GET` | `/definitions/presets` | `ext:workflow:definition` | 获取只读示范预设模板（`preset_leave_apply`、`preset_expense_claim`） |
| `GET` | `/definitions/page` | `ext:workflow:definition` | 分页查询当前工作租户流程定义 |
| `GET` | `/definitions/{processKey}` | `ext:workflow:definition` | 查询流程定义及当前草稿详情 |
| `GET` | `/definitions/{processKey}/versions` | `ext:workflow:definition` | 查询不可变已发布历史版本列表 |
| `GET` | `/definitions/{processKey}/versions/{versionNo}` | `ext:workflow:definition` | 查询指定版本快照详情（含全局 `spelEnabled`） |
| `POST` | `/definitions/validate` | `ext:workflow:definition` | 干跑校验图结构、14+3 表单控件、权限矩阵、字节上限、处理器与 SpEL 守卫 |
| `POST` | `/definitions/draft` | `ext:workflow:definition` | 保存或更新流程定义草稿（支持乐观锁 `version`） |
| `POST` | `/definitions/{processKey}/publish` | `ext:workflow:publish` | 全量强校验后发布不可变版本快照 |
| `PUT` | `/definitions/{processKey}/suspend` | `ext:workflow:publish` | 挂起已发布流程定义 |
| `PUT` | `/definitions/{processKey}/resume` | `ext:workflow:publish` | 恢复已挂起流程定义 |
| `DELETE` | `/definitions/{processKey}` | `ext:workflow:definition` | 软删除流程定义（存在在途活跃或退回待重提实例时拦截） |
| `GET` | `/recipients/options` | `definition \| start \| approve \| intervene` | 聚合查询当前租户非敏感部门/角色/人员选项（无手机号/邮箱外泄） |

### 2.2 `WorkflowInstanceController`（6 端点，前缀 `/admin/ext/workflow`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/definitions/available` | `ext:workflow:start` | 列出当前用户符合 `START` 发起范围的可发起流程 |
| `POST` | `/instances/start` | `ext:workflow:start` | 发起流程实例（拦观察态、校候选池、绑 `DRAFT -> BOUND` 附件） |
| `POST` | `/instances/{instanceId}/resubmit` | `start \| approve` | 修改并重新提交退回至 `START` 节点的流程实例 |
| `POST` | `/instances/{instanceId}/withdraw` | `start \| approve` | 发起人撤回允许撤回状态内的流程实例 |
| `GET` | `/instances/my-started/page` | `start \| approve` | 分页查询「我发起的」流程实例 |
| `GET` | `/instances/{instanceId}` | `start \| approve \| monitor` | 个人视角聚合详情（防 IDOR + 读侧 `HIDDEN` 字段剥离） |

### 2.3 `WorkflowWorkbenchController`（13 端点，前缀 `/admin/ext/workflow`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/tasks/todo/page` | `ext:workflow:approve` | 分页查询「待我审批」任务列表 |
| `GET` | `/tasks/done/page` | `ext:workflow:approve` | 分页查询「我已审批」任务列表 |
| `GET` | `/tasks/workbench-counts` | `start \| approve` | 统计待办、未读抄送与退回待重提数量 |
| `GET` | `/tasks/{taskId}` | `ext:workflow:approve` | 查看待办办理详情（按当前节点剥离 `HIDDEN` 字段与返回动作策略） |
| `POST` | `/tasks/{taskId}/approve` | `ext:workflow:approve` | 同意通过（拦观察态、支持可写字段编辑与附件绑定） |
| `POST` | `/tasks/{taskId}/reject` | `ext:workflow:approve` | 驳回终止流程实例（校 `allowReject`） |
| `GET` | `/tasks/{taskId}/returnable-nodes` | `ext:workflow:approve` | 计算 `allowReturn` + `returnScope` 允许退回的目标节点清单 |
| `POST` | `/tasks/{taskId}/return` | `ext:workflow:approve` | 退回至指定前置审批节点或 `START` |
| `POST` | `/tasks/{taskId}/transfer` | `ext:workflow:approve` | 转办本人待办至同租户在职同事 |
| `POST` | `/instances/{instanceId}/cc` | `ext:workflow:approve` | 人工抄送实例至同租户在职同事 |
| `GET` | `/cc/page` | `ext:workflow:approve` | 分页查询「抄送给我」收件箱 |
| `PUT` | `/cc/{ccId}/read` | `ext:workflow:approve` | 标记单条本人抄送已读 |
| `PUT` | `/cc/read-batch` | `ext:workflow:approve` | 批量标记抄送已读并返回更新条数 |

### 2.4 `WorkflowManageController`（4 端点，前缀 `/admin/ext/workflow/manage`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/instances/page` | `ext:workflow:monitor` | 全租户分页查询流程实例 |
| `GET` | `/instances/{instanceId}` | `ext:workflow:monitor` | 监控全量详情（不过滤 `HIDDEN` 并标红失效受派人待办） |
| `POST` | `/tasks/{taskId}/reassign` | `ext:workflow:intervene` | 强制改派未决待办至同租户在职同事（必填原因 `120013`） |
| `POST` | `/instances/{instanceId}/terminate` | `ext:workflow:intervene` | 强制终止在途/退回中实例（必填原因 `120013`） |

### 2.5 `WorkflowAttachmentController`（4 端点，前缀 `/admin/ext/workflow/attachments`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `POST` | `/upload-init` | `@SaCheckLogin`（拦观察态） | 初始化上传会话、白名单校验并裁决 `AUTO` / `SERVER_PROXY` |
| `PUT` | `/upload-parts/{uploadToken}/{partNumber}` | `@SaCheckLogin` | 原始二进制流（`application/octet-stream`）分片代理上传 |
| `POST` | `/upload-complete` | `@SaCheckLogin` | 校验前 `8KB` 魔数与落盘字节一致，生成 `DRAFT` 附件台账 |
| `GET` | `/{fileId}/download-url` | `@SaCheckLogin` + 归属/非 `HIDDEN` | 核权限后现签 `5m` 受控下载短链 |

---

## 3. 核心架构机制与内置资产

```mermaid
flowchart TB
    CTRL["5 个 REST Controller (/admin/ext/workflow/**)<br/>WorkflowWebOperatorResolver 仲裁工作租户与观察态"] --> DEF["WorkflowDefinitionManageService<br/>校验器 · 只读预设库 · 白名单处理器"]
    CTRL --> RT["WorkflowRuntimeService<br/>发起 · 办理 · 退回 · 转办 · 抄送"]
    CTRL --> MON["WorkflowMonitorManageService<br/>监控 · 失效高亮 · 强改派/强终止"]
    CTRL --> ATT["WorkflowAttachmentService<br/>三模上传 · 8KB 魔数 · DRAFT→BOUND"]
    DEF --> VAL["WorkflowDefinitionValidator<br/>14+3 表单白名单 · 字节上限 · 禁裸 SpEL"]
    RT --> RES["SolidWorkflowAssigneeResolver<br/>7 类选人 + skipSelf/skipEmptyUpward/FAIL_FAST"]
    RT --> MASK["WorkflowFormReadMasker<br/>4 视角读侧 HIDDEN 字段剥离"]
    RT --> EVT["WorkflowStatusChangedEvent (afterCommit)<br/>WorkflowNotificationListener"]
    EVT --> NOTICE["NoticeSendService (ext-notice 站内信)"]
    EVT --> MSG["MessageSendService (Opt-in 外部消息)"]
    ATT --> CLEAN["WorkflowAttachmentCleanupScheduler<br/>Cron 0 55 3 * * ? + 分布式锁"]
```

- **内置只读示范预设模板（[`WorkflowPresetLibrary`](./src/main/java/io/github/atengk/solid/ext/workflow/preset/WorkflowPresetLibrary.java)）**：`preset_leave_apply`（请假审批）、`preset_expense_claim`（费用报销，含条件路由、并行会签/分支与自动风控节点）。
- **内置 `SERVICE_TASK` 白名单处理器**：`workflow_amount_risk_tag`（[`AmountRiskTagServiceTaskHandler`](./src/main/java/io/github/atengk/solid/ext/workflow/handler/AmountRiskTagServiceTaskHandler.java)）。
- **核心安全守卫与基础设施**：
  - [`SolidWorkflowAssigneeResolver`](./src/main/java/io/github/atengk/solid/ext/workflow/resolver/SolidWorkflowAssigneeResolver.java)：接管全部 7 类选人（含连续汇报线深度夹逼 `1~10`、`skipSelf`、`skipEmptyUpward` 与默认 `FAIL_FAST` 空审批人阻断）；
  - [`WorkflowInstanceAccessGuard`](./src/main/java/io/github/atengk/solid/ext/workflow/security/WorkflowInstanceAccessGuard.java)：拦截非发起人/非受派人/非抄送人/非监控管理员的越权（IDOR）读取；
  - [`WorkflowFormReadMasker`](./src/main/java/io/github/atengk/solid/ext/workflow/security/WorkflowFormReadMasker.java)：按查看视角（发起人/审批人/抄送人/监控管理员）剥离 `HIDDEN` 字段及对应附件下载权限；
  - [`ExtWorkflowProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/workflow/guard/ExtWorkflowProdFailFastGuard.java)：生产环境强校验 `StringRedisTemplate`（`120021`）并严禁内存仓储模式（`120022`）；
  - [`RedisWorkflowAttachmentUploadSessionStore`](./src/main/java/io/github/atengk/solid/ext/workflow/attachment/RedisWorkflowAttachmentUploadSessionStore.java)：Redis 原子 Lua 上传会话委托（非生产无 Redis 时降级有界内存）；
  - [`WorkflowAttachmentCleanupScheduler`](./src/main/java/io/github/atengk/solid/ext/workflow/scheduler/WorkflowAttachmentCleanupScheduler.java)：每日 `03:55` 经分布式锁低峰清理过期 `DRAFT` 孤儿附件。

---

## 4. 关键防御与已知边界

- **跨租户观察态强阻断**：平台超管在观察租户下禁止发起、办理、抄送与上传草稿附件（`120003`），仅允许查阅监控、流程治理与特权干预。
- **禁裸 SpEL 表达式注入**：默认 `ateng.boot.workflow.condition.spel-enabled=false`，发布或干跑含 `spelExpression` 连线直接拒绝（`120012`）。
- **附件防盗链与防脚本上传**：严禁 `html`/`svg`/`js`/`exe`/`sh` 扩展名；强制前 `8KB` 魔数核验；提交时 CAS 绑定仅允许本人同租户 `DRAFT` 附件，杜绝跨实例盗链嫁接（`120015`）。
- **与 `ext-file` 解耦**：独立管理 `ext_wf_attachment` 与 `DRAFT -> BOUND` 生命周期，不依赖或耦合 `ext-file` 模块。

---

## 5. 自测验证矩阵与配置附录

### 5.1 自动化测试锚点（8 个模块单测 + 3 个跨模块测试）

| 层级 | 测试类 | 核心覆盖点 |
| :--- | :--- | :--- |
| 模块单测 | [`WorkflowDefinitionValidatorAndPresetTest`](./src/test/java/io/github/atengk/solid/ext/workflow/validator/WorkflowDefinitionValidatorAndPresetTest.java) | 图结构/节点/字节上限、14+3 规范控件、白名单处理器、SpEL 阻断与只读预设 |
| 模块单测 | [`SolidWorkflowAssigneeResolverTest`](./src/test/java/io/github/atengk/solid/ext/workflow/resolver/SolidWorkflowAssigneeResolverTest.java) | 7 类选人、汇报线深度上限、`skipSelf`/`skipEmptyUpward`/`FAIL_FAST` 与停用过滤 |
| 模块单测 | [`WorkflowFormReadMaskerAndPolicyTest`](./src/test/java/io/github/atengk/solid/ext/workflow/security/WorkflowFormReadMaskerAndPolicyTest.java) | 四视角 `HIDDEN` 剥离、写越权策略与发起范围/动作禁令 |
| 模块单测 | [`WorkflowAttachmentSecurityAndLifecycleTest`](./src/test/java/io/github/atengk/solid/ext/workflow/attachment/WorkflowAttachmentSecurityAndLifecycleTest.java) | 扩展名黑名单、`8KB` 魔数、`SERVER_PROXY` 分片校验、`DRAFT -> BOUND` 防嫁接与清理 |
| 模块单测 | [`WorkflowWebServicesAndMaskingTest`](./src/test/java/io/github/atengk/solid/ext/workflow/service/WorkflowWebServicesAndMaskingTest.java) | 定义/运行/监控服务、IDOR 守卫、失效高亮与干预必填原因 |
| 模块单测 | [`WorkflowNotificationListenerTest`](./src/test/java/io/github/atengk/solid/ext/workflow/listener/WorkflowNotificationListenerTest.java) | `afterCommit` 站内信与 Opt-in 外部消息模板联动 |
| 模块单测 | [`ExtWorkflowProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/workflow/guard/ExtWorkflowProdFailFastGuardTest.java) | 生产环境 Redis 必备与禁内存仓储 Fail-Fast 守卫 |
| 模块单测 | [`ExtWorkflowMigrationAndEngineTest`](./src/test/java/io/github/atengk/solid/ext/workflow/migration/ExtWorkflowMigrationAndEngineTest.java) | 双库 Flyway `190` 迁移、8 表建模与引擎主干推进 |
| 跨模块集成 | [`ExtWorkflowLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtWorkflowLifecycleAndApiIntegrationTest.java) | 单体全栈容器启停、REST 生命周期与契约联调 |
| 网关契约 | [`CloudGatewayExtWorkflowContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtWorkflowContractTest.java) | Cloud 网关路由表、超时与零匿名策略静态契约 |
| 网关集成 | [`CloudGatewayExtWorkflowRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtWorkflowRouteIntegrationTest.java) | Cloud 网关 `/admin/ext/workflow/**` 路由转发与 `SA-SAME-TOKEN` 透传 |

```bash
# 运行本模块全部离线单测（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-workflow test -B -nsu
```

### 5.2 环境变量速查

| 环境变量 | 映射属性 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- |
| `SOLID_EXT_WORKFLOW_ENABLED` | `ateng.solid.ext.workflow.enabled` | `false` | 工作流扩展总开关 |
| `SOLID_EXT_WORKFLOW_UPLOAD_MODE` | `ateng.solid.ext.workflow.attachment.upload-mode` | `AUTO` | `AUTO` 或 `SERVER_PROXY` |
| `SOLID_EXT_WORKFLOW_NOTICE_ENABLED` | `ateng.solid.ext.workflow.notify.notice-enabled` | `true` | 是否联动 `ext-notice` 发送站内信 |

### 5.3 关联文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 纯契约模块：[`ateng-solid-ext-workflow-api`](../ateng-solid-ext-workflow-api/README.md)
- 架构决策记录：[`ADR-0023`](../docs/adr/0023-ext-workflow-engine-and-governance-architecture.md)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
