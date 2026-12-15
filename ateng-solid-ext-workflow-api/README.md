# ateng-solid-ext-workflow-api 轻量审批工作流跨模块纯契约模块

本模块是 `ext-workflow`（轻量审批工作流引擎扩展）在双态（单体 `bootstrap` 与分布式 `ateng-cloud`）共享业务内核下的**纯契约、配置属性、单开关联动、领域事件、服务节点 SPI 与错误码模块**；模块零 Web、零 ORM/Flyway、零 Redis 客户端与零 Dubbo 注解依赖，向主实现切片（[`ateng-solid-ext-workflow`](../ateng-solid-ext-workflow/README.md)）及后续外部业务模块/微服务壳提供统一抽象契约。

---

## 0. 对外契约与能力全景速查矩阵

| 能力维度 | 核心类型 | 契约定位 / 键域 | 设计约束与安全红线 | 对应实现 / 测试锚点 |
| :--- | :--- | :--- | :--- | :--- |
| 跨模块远程服务契约 | [`RemoteWorkflowService`](./src/main/java/io/github/atengk/solid/ext/workflow/api/service/RemoteWorkflowService.java) | 5 个远程方法 | 面向外部业务模块按 `bizType` + `bizKey` 发起、查询、撤回、终止及读审批历史；显式传 `tenantId`，返回裸 DTO/List（禁 `Result<T>`），异常抛 `BusinessException` | [`RemoteWorkflowDubboFacade`](../ateng-solid-cloud/ateng-solid-cloud-system/src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteWorkflowDubboFacade.java)<br/>[`ExtWorkflowApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/workflow/api/ExtWorkflowApiAndEnvTest.java) |
| 跨模块命令与只读 DTO | [`WorkflowRemoteStartCommand`](./src/main/java/io/github/atengk/solid/ext/workflow/api/command/WorkflowRemoteStartCommand.java)<br/>[`WorkflowRemoteInstanceDTO`](./src/main/java/io/github/atengk/solid/ext/workflow/api/dto/WorkflowRemoteInstanceDTO.java)<br/>[`WorkflowRemoteHistoryDTO`](./src/main/java/io/github/atengk/solid/ext/workflow/api/dto/WorkflowRemoteHistoryDTO.java) | 全员实现 `Serializable` | 所有雪花主外键使用普通 `Long` 声明，避免在契约层绑定 Web 序列化注解（精度防截断由上层 VO 收口，见 [`ADR-0023`](../docs/adr/0023-ext-workflow-engine-and-governance-architecture.md)） | [`ExtWorkflowApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/workflow/api/ExtWorkflowApiAndEnvTest.java) |
| 状态变更领域事件 | [`WorkflowStatusChangedEvent`](./src/main/java/io/github/atengk/solid/ext/workflow/api/event/WorkflowStatusChangedEvent.java) | 实现 `DomainEvent` | 在审批事务提交后（`afterCommit`）派发，携带 `eventId`/`tenantId`/`traceId`/`instanceId`/`bizType`/`bizKey`/`previousStatus`/`currentStatus`/`operatorUserId` | [`WorkflowNotificationListener`](../ateng-solid-ext-workflow/src/main/java/io/github/atengk/solid/ext/workflow/listener/WorkflowNotificationListener.java) |
| 受管服务节点 SPI | [`SolidWorkflowServiceTaskHandler`](./src/main/java/io/github/atengk/solid/ext/workflow/api/spi/SolidWorkflowServiceTaskHandler.java) | 继承底座 `WorkflowServiceTaskHandler` | 增量提供 `getDisplayName()` / `getDescription()` 设计器中文元数据，同时向后兼容原生底座 `WorkflowServiceTaskHandler` 白名单实现 | [`ExtWorkflowApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/workflow/api/ExtWorkflowApiAndEnvTest.java) |
| 静态分类与上传枚举 | [`WorkflowCategoryEnum`](./src/main/java/io/github/atengk/solid/ext/workflow/api/enums/WorkflowCategoryEnum.java)<br/>[`WorkflowAttachmentUploadMode`](./src/main/java/io/github/atengk/solid/ext/workflow/api/enums/WorkflowAttachmentUploadMode.java) | `@EnumAlias("workflowCategory")` + `AUTO`/`SERVER_PROXY` | 6 类业务分类（`GENERAL`/`HR`/`FINANCE`/`IT`/`PURCHASE`/`OTHER`）走系统静态枚举端点暴露，零多租户字典种子负担 | [`ExtWorkflowApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/workflow/api/ExtWorkflowApiAndEnvTest.java) |
| 扩展统一配置属性 | [`SolidExtWorkflowProperties`](./src/main/java/io/github/atengk/solid/ext/workflow/api/properties/SolidExtWorkflowProperties.java) | `ateng.solid.ext.workflow.*` | 统一收敛总开关、图节点/JSON 字节上限、汇报线深度夹逼、附件三模与白名单扩展名、站内信与外部消息模板联动开关 | [`ExtWorkflowApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/workflow/api/ExtWorkflowApiAndEnvTest.java) |
| 单开关联动前置处理器 | [`ExtWorkflowEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/workflow/api/env/ExtWorkflowEnvironmentPostProcessor.java) | `META-INF/spring.factories` | 关闭态压制底座 `enabled=false` 与 `flyway.enabled=false`；开启态以 `addLast` 注入单轨 `ext_wf_`、`MYBATIS_PLUS`、`REJECT`、`FAIL_FAST`、禁 SpEL 等安全默认基线 | [`ExtWorkflowApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/workflow/api/ExtWorkflowApiAndEnvTest.java) |
| 专属业务错误码段 | [`ExtWorkflowResultCode`](./src/main/java/io/github/atengk/solid/ext/workflow/api/result/ExtWorkflowResultCode.java) | `120001 ~ 120025`（段 `120000~120999`） | 实现底座 `IResultCode`，统一覆盖扩展未启用、观察态拦截、权限/IDOR、定义上限、表单 Schema、动作禁令、白名单处理器、SpEL 熔断、附件安全与生产 Fail-Fast | [`ExtWorkflowApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/workflow/api/ExtWorkflowApiAndEnvTest.java) |

---

## 1. 模块定位与依赖边界

- **极简纯契约约束**：
  - 本模块仅承载跨模块 Java 契约、属性模型、`EnvironmentPostProcessor` 与枚举/错误码，**严禁引入 Spring Web、MyBatis-Plus、JDBC、Flyway、Redis 客户端或 Dubbo 注解依赖**；
  - 由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 守护模块边界，确保主实现切片与微服务壳均仅单向依赖本模块。

```mermaid
flowchart LR
    API["ateng-solid-ext-workflow-api<br/>(纯契约 · 属性 · 事件 · SPI · 错误码)"]
    IMPL["ateng-solid-ext-workflow<br/>(主实现 · 5 控制器 · 8 表 Flyway · 校验与附件)"]
    CSYS["ateng-solid-cloud-system<br/>(@DubboService RemoteWorkflowDubboFacade)"]
    BIZ["外部业务扩展 / 后续域<br/>(按 bizType + bizKey 接入)"]

    IMPL -->|"实现 RemoteWorkflowService & 发布事件"| API
    CSYS -.->|"Dubbo 3 Triple 导出"| API
    BIZ -.->|"仅依赖纯契约 & 监听 WorkflowStatusChangedEvent"| API
```

---

## 2. 核心契约、配置属性与单开关联动详解

### 2.1 [`RemoteWorkflowService`](./src/main/java/io/github/atengk/solid/ext/workflow/api/service/RemoteWorkflowService.java) 五方法契约

1. `startProcess(WorkflowRemoteStartCommand command)`：在指定工作租户下代发起或由业务单据触发发起流程实例（支持 `bizType` + `bizKey`、`formData`、`variables`、`starterSelectedAssignees`、`ccUserIds` 与 `preventDuplicateActiveBusinessKey`）。
2. `getInstance(Long tenantId, Long instanceId)`：显式按 `tenantId` 定界查询流程实例只读视图（含 `status`、`formData`、`variables` 及 `startTime`/`endTime`）。
3. `withdraw(Long tenantId, Long operatorUserId, Long instanceId, String comment)`：以原发起人身份撤回允许撤回状态内的在途流程实例。
4. `terminate(Long tenantId, Long operatorUserId, Long instanceId, String reason)`：强制终止流程实例（用于单据作废或特权管控协同，`reason` 必填）。
5. `listTaskHistories(Long tenantId, Long instanceId)`：返回全量审批流转历史列表（无记录时保底返回空集合）。

### 2.2 [`SolidExtWorkflowProperties`](./src/main/java/io/github/atengk/solid/ext/workflow/api/properties/SolidExtWorkflowProperties.java) 属性矩阵（前缀 `ateng.solid.ext.workflow`）

| 属性路径 | 类型 | 默认值 / 边界夹逼 | 职责说明 |
| :--- | :--- | :--- | :--- |
| `enabled` | `boolean` | `false` | 扩展总开关（对应环境变量 `SOLID_EXT_WORKFLOW_ENABLED`） |
| `maxNodesPerGraph` | `int` | `100`（下界夹逼 `1`） | 单个流程定义图最大节点数量上限 |
| `maxDefinitionJsonBytes` | `int` | `524288`（512KB，下界夹逼 `4096`） | `graph` + `formSchema` + `fieldPermissions` + `policy` 总字节上限 |
| `maxReportLineDepth` | `int` | `5`（夹逼 `[1, 10]`） | 连续汇报线选人最大解析层级上限 |
| `attachment.uploadMode` | `WorkflowAttachmentUploadMode` | `AUTO` | 上传模式：`AUTO`（S3 预签名 / 本地自动降级代理）或 `SERVER_PROXY` |
| `attachment.maxFileSize` | `DataSize` | `20MB`（夹逼 `[1MB, 100MB]`） | 单个审批附件体积上限 |
| `attachment.partSize` | `DataSize` | `5MB`（S3 `[5MB, 8MB]` / 代理 `<= 5MB`） | 分片上传大小（代理态严守 core 5MB Multipart 限额） |
| `attachment.uploadSessionTtl` | `Duration` | `1h` | 上传会话票据有效时长 |
| `attachment.downloadUrlTtl` | `Duration` | `5m` | 现签下载短链 TTL |
| `attachment.draftRetention` | `Duration` | `24h` | 未绑定实例（`DRAFT`）孤儿附件保留时长 |
| `attachment.cleanupCron` | `String` | `0 55 3 * * ?` | 每日低峰清理过期 `DRAFT` 附件 Cron |
| `attachment.allowedExtensions` | `List<String>` | `pdf/doc/docx/xls/xlsx/ppt/pptx/txt/csv/png/jpg/jpeg/webp/zip` | 白名单小写扩展名（严禁 `html`/`svg`/`js`/`exe`/`sh`） |
| `notify.noticeEnabled` | `boolean` | `true` | 是否通过公共 `NoticeSendService` 发送待办/抄送/退回/终态站内信 |
| `notify.messageTemplateCodes.*` | `String` | 全部为空（Opt-in） | 外部消息中心模板编码映射（`taskCreated` / `ccCreated` / `returned` / `processCompleted`） |

### 2.3 [`ExtWorkflowEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/workflow/api/env/ExtWorkflowEnvironmentPostProcessor.java) 单开关联动规则

- 停用态（`ateng.solid.ext.workflow.enabled != true`）：注入最低优先属性源 `atengSolidExtWorkflowDefaults`，将 `ateng.boot.workflow.enabled=false` 与 `ateng.boot.workflow.flyway.enabled=false` 显式压制关闭（防止底座 `matchIfMissing=true` 误启）。
- 启用态（`ateng.solid.ext.workflow.enabled == true`）：以 `addLast` 最低优先级注入安全默认基线（允许更高优先级 YAML / 环境变量显式覆写）：
  - `ateng.boot.workflow.enabled=true`
  - `ateng.boot.workflow.flyway.enabled=false`（关闭底座自带 Flyway，由上层单轨 `ext_workflow` 接管 8 表与菜单种子）
  - `ateng.boot.workflow.table-prefix=ext_wf_`
  - `ateng.boot.workflow.storage-mode=MYBATIS_PLUS`
  - `ateng.boot.workflow.field-permission-mode=REJECT`
  - `ateng.boot.workflow.default-empty-assignee-policy=FAIL_FAST`
  - `ateng.boot.workflow.condition.spel-enabled=false`
  - `ateng.boot.workflow.max-auto-steps=64`
  - `ateng.boot.workflow.max-condition-depth=16`
  - `ateng.boot.workflow.metrics.enabled=true`

---

## 3. 专属业务错误码（[`ExtWorkflowResultCode`](./src/main/java/io/github/atengk/solid/ext/workflow/api/result/ExtWorkflowResultCode.java)，`120001 ~ 120025`）

| 枚举名 | 错误码 | HTTP 状态 | 说明 |
| :--- | :--- | :---: | :--- |
| `WORKFLOW_NOT_ENABLED` | `120001` | `404` | 审批工作流扩展未启用 |
| `WORKFLOW_PARAM_INVALID` | `120002` | `400` | 审批工作流请求参数不合法 |
| `OBSERVATION_PERSONAL_ACTION_FORBIDDEN` | `120003` | `403` | 跨租户观察态禁止执行个人发起、审批办理、抄送或上传草稿附件 |
| `WORKFLOW_INSTANCE_ACCESS_DENIED` | `120004` | `403` | 无权访问该审批流程实例 |
| `DEFINITION_LIMIT_EXCEEDED` | `120005` | `400` | 流程定义节点数量或 JSON 体积超出允许上限 |
| `FORM_SCHEMA_INVALID` | `120006` | `400` | 表单定义或字段权限配置不合法 |
| `WORKFLOW_STARTER_SCOPE_DENIED` | `120007` | `403` | 当前用户不在该流程允许的发起范围内 |
| `STARTER_SELECTED_ASSIGNEE_INVALID` | `120008` | `400` | 发起人自选审批人不在允许候选范围或目标用户不可用 |
| `ASSIGNEE_NOT_ACTIVE_IN_TENANT` | `120009` | `400` | 目标处理人或抄送人在当前租户不存在或已停用 |
| `NODE_ACTION_DISABLED` | `120010` | `403` | 当前节点禁止执行该审批动作或目标节点超出允许范围 |
| `SERVICE_HANDLER_NOT_REGISTERED` | `120011` | `400` | 自动服务节点处理器未在服务端白名单注册 |
| `SPEL_CONDITION_FORBIDDEN` | `120012` | `400` | 全局未启用 SpEL 条件求值，禁止使用 SpEL 表达式连线 |
| `INTERVENE_REASON_REQUIRED` | `120013` | `400` | 强制改派或强制终止流程实例必须填写原因说明 |
| `ATTACHMENT_UPLOAD_INVALID` | `120014` | `400` | 审批附件格式、大小或文件头安全校验未通过 |
| `ATTACHMENT_OWNERSHIP_DENIED` | `120015` | `403` | 审批附件归属权校验失败或禁止跨实例复用 |
| `ATTACHMENT_ACCESS_DENIED` | `120016` | `403` | 无权下载该审批附件或所属字段当前不可见 |
| `ATTACHMENT_NOT_FOUND` | `120017` | `404` | 审批附件记录或底层文件不存在 |
| `ATTACHMENT_UPLOAD_PART_INVALID` | `120018` | `400` | 附件分片序号或真实字节长度与声明不一致 |
| `ATTACHMENT_STORAGE_ERROR` | `120019` | `500` | 审批附件对象存储读写或签名异常 |
| `PRESET_NOT_FOUND` | `120020` | `404` | 请求的流程预设模板不存在 |
| `PROD_REDIS_REQUIRED` | `120021` | `500` | 生产环境启用工作流必须装配 `StringRedisTemplate` |
| `PROD_STORAGE_MODE_INVALID` | `120022` | `500` | 生产环境启用工作流严禁使用内存仓储模式 |
| `REPORT_LINE_DEPTH_EXCEEDED` | `120023` | `400` | 汇报线解析深度超过允许上限 |
| `TASK_OPERATOR_NOT_MATCH` | `120024` | `403` | 当前操作人不是该待办任务的合法受派人 |
| `UPLOAD_SESSION_UNAVAILABLE` | `120025` | `503` | 附件上传会话存储当前不可用 |

---

## 4. 关键防御与已知边界

- **关闭态零误启防线**：因底座 `AtengWorkflowAutoConfiguration` 默认 `matchIfMissing=true`，关闭态必须由 `ExtWorkflowEnvironmentPostProcessor` 显式写入 `ateng.boot.workflow.enabled=false` 与 `flyway.enabled=false`。
- **单轨 Flyway 与安全默认值**：开启态关闭底座自带 Flyway，锁定 `ext_wf_` 前缀、`MYBATIS_PLUS` 存储、`REJECT` 写越权拦截、`FAIL_FAST` 空审批人默认策略并禁用 SpEL，防止双轨表冲突与表达式注入风险。
- **边界声明**：本模块不含任何数据库迁移脚本、HTTP 控制器或 Redis 操作；完整引擎装配与治理能力由 [`ateng-solid-ext-workflow`](../ateng-solid-ext-workflow/README.md) 提供。

---

## 5. 自测验证与关联索引

### 5.1 自动化测试矩阵

| 测试类 | 验证职责 |
| :--- | :--- |
| [`ExtWorkflowApiAndEnvTest`](./src/test/java/io/github/atengk/solid/ext/workflow/api/ExtWorkflowApiAndEnvTest.java) | 验证 `enabled=false` 底座压制、`enabled=true` `addLast` 优先级校准、`SolidExtWorkflowProperties` 夹逼边界、`120001~120025` 错误码唯一完整、DTO/Command/Event `Serializable` 契约及 `WorkflowCategoryEnum` 解析 |

```bash
# 仅运行本纯契约模块离线单测（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-workflow-api test -Dtest=ExtWorkflowApiAndEnvTest -B -nsu
```

### 5.2 关联模块与决策文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 主实现模块：[`ateng-solid-ext-workflow`](../ateng-solid-ext-workflow/README.md)
- 架构决策记录：[`ADR-0023`](../docs/adr/0023-ext-workflow-engine-and-governance-architecture.md)
- 后端总览与索引：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
