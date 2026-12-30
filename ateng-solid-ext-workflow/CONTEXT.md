# ateng-solid-ext-workflow

轻量审批工作流可插拔业务扩展核心上下文（`extensionId = "workflow"`，单轨 Flyway 模块 `ext_workflow` 顺位 `190`，菜单根节点 `59000 审批中心` 及 `59100 ~ 59401` 六项权限，专属错误码段 `120001 ~ 120025`）。对内消费 `ateng-solid-ext-workflow-api`、`ateng-solid-system-api`（`RemoteRecipientService`）与 `ateng-solid-common`，封装底座 `ateng-boot-workflow` 7 表引擎并提供安全内核、防嫁接附件子系统、预设模板库与内置服务节点处理器。

## Language

- **单轨工作流迁移（Single-Track Workflow Flyway）**：关闭底座自带 Flyway 自动装配（`ateng.boot.workflow.flyway.enabled = false`），由上层经 `ExtensionFlywayConventions` 注册唯一模块 `ext_workflow`（顺位 `190`、基线 `"0"`），对称迁移 7 张引擎物理表（作为 `ADR-0023` 登记的 `ADR-0002` `VARCHAR(64)` 授权例外，由上层强制注入校验后租户与操作人字符串）、第 8 表 `ext_wf_attachment`（严格 `tenant_id BIGINT`）以及 `59000 ~ 59401` 菜单种子。
  _Avoid_：同时启用底座与扩展双 Flyway 导致 DDL 重复建表或历史表碰撞，或在 Flyway SQL 中向业务表写入示范流程脏数据。

- **草稿绑定防嫁接附件（Draft-to-Bound Attachment）**：物理零耦合 `ext-file`，直接复用 `StorageOperations` 完成三模上传、`8KB` 魔数核验与 `ext_wf_attachment` `DRAFT` 台账入库；在流程发起/重提/审批同事务内执行 `UPDATE ... WHERE status = 'DRAFT' AND uploader_id = ?` 原子 CAS 绑定至唯一 `(instanceId, fieldKey)`，下载严格校验参与身份与目标字段非 `HIDDEN` 后签发 `5m` `Content-Disposition: attachment` 短链。
  _Avoid_：将审批附件直连 `ext-file` 形成跨扩展强依赖、允许提交他人草稿或跨实例复用已绑定 `fileId`，或暴露内部 `objectKey` 与 `inline` 链接。

- **规范化表单白名单（Canonical Workflow Form Subset）**：发布前与干跑校验器（`WorkflowDefinitionValidator`）严格守护 14 类规范叶子控件（含 `date-range`）+ 3 类容器（`grid`、`card`、`subform` 嵌套深度 `<= 1`）、唯一英文 `modelKey`、零脚本回调/危险 HTML 属性、`100` 节点 / `512KB` 定义 JSON 上限、已注册 `SERVICE_TASK.handlerKey` 白名单以及禁用 SpEL 时的表达式连线拦截。
  _Avoid_：放行 `editor`/`code-editor`/`signature`/`validator` 脚本或任意非标组件，导致双轨前端（自研端设计器与 VBen 端表单）渲染分裂。

- **多视角隐藏字段仲裁（Multi-Role Hidden Field Arbitration）**：基于底座 `FieldPermissionGuard` 二级列权限能力（`WorkflowFormReadMasker`）区分四类视角：1）待办按当前节点矩阵裁剪；2）个人实例详情按用户真实关联节点集合（`START` / 历次人工节点 / 自动 `CC_TASK`）执行“至少一关联节点非 `HIDDEN` 即保留，全关联节点均 `HIDDEN` 则剥离”；3）纯人工抄送旁路执行最小权限（任意节点曾标 `HIDDEN` 即剥离）；4）管理员监控视角保留全量对照。
  _Avoid_：个人查看接口直接透传未剥离 `HIDDEN` 字段或 `subform.childKey` 明细列的原始实例 `formData`。

- **审批流执行令牌（Execution Token）**：引擎运行期用于支撑并行分叉/汇聚（`PARALLEL_GATEWAY` `FORK`/`JOIN`）与嵌套子分支推进的并发令牌树单元；退回前序节点时由引擎协同清理同名兄弟令牌及其挂靠未决待办，严禁多分支错乱残留或绕过分布式锁并发推进 Join 节点。
  _Avoid_：在多实例生产部署缺失 `StringRedisTemplate` 时放行应用启动，导致网关汇聚发生竞态推进。

- **无必填快捷批量同意与常用审批语（Quick Batch Approve & Approval Phrases）**：仅对当前节点权限矩阵不存在生效 `REQUIRED` 字段的本人待办开放快捷批量同意（逐条独立事务隔离失败不回滚整批，并在待办列表预标可快批态）；配合无软删用户级常用审批语与系统只读内置默认短语提升高频审批效率。
  _Avoid_：用单个大事务包裹批量同意导致一条失败全批回滚、绕过节点必填字段校验强行通过，或在跨租户观察态下允许批量审批或管理个人审批语。

## Boundaries

- **向内允许依赖**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-workflow-api`、`ateng-boot-workflow`、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-satoken`、`ateng-boot-storage` 及可选 `ateng-boot-flyway` / `ateng-boot-redis`。
- **绝对禁止依赖**：`ateng-solid-system` 实现、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-solid-cloud-*`、任意 sibling `ext-*`（含 `ext-file`、`ext-notice`、`ext-message`、`ext-audit-diff`）、`@Value`、`@RefreshScope` 与 `@Autowired` / `@Resource` 字段注入。
- **契约与脱敏红线**：导出至外部与上游的雪花主键严禁携带 `NumericLongSerializer`；个人发起/审批/抄送/上传严格拦截平台超管跨租户观察态。
