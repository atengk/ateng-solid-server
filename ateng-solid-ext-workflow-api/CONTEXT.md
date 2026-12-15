# ateng-solid-ext-workflow-api 领域词汇表

本模块定义轻量审批工作流扩展（`ext-workflow`）的纯 Java 跨模块契约、错误码（`120001 ~ 120025`）、强类型配置属性与单开关联动环境处理器。

## 核心术语

- **工作流业务单据契约（Workflow Business Contract）**：面向下游业务域或微服务导出的纯 Java 发起/查询/撤回/强终契约（`RemoteWorkflowService`、`WorkflowRemoteStartCommand`、`WorkflowRemoteInstanceDTO`、`WorkflowRemoteHistoryDTO`）以及事务提交后派发的 `WorkflowStatusChangedEvent`（`DomainEvent`），通过 `bizType` + `bizKey` 将审批流状态回传业务单据，所有主键采用普通 `Long` 声明且零 Web/ORM/RPC 框架依赖。
- **工作流静态分类（Workflow Category）**：通过 `WorkflowCategoryEnum`（`GENERAL` / `HR` / `FINANCE` / `IT` / `PURCHASE` / `OTHER`）及 `@EnumAlias("workflowCategory")` 经系统内核静态枚举端点统一暴露的流程分类体系，零多租户动态字典种子负担。
