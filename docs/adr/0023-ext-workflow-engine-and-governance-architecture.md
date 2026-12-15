# ADR-0023: 轻量审批工作流扩展 (`ext-workflow`) 引擎架构、多租户豁免与治理边界决策

- **状态**：`Accepted`
- **日期**：`2026-12-15`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-system`、`ateng-solid-ext-notice`、`ateng-solid-ext-workflow-api`（拟建）、`ateng-solid-ext-workflow`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P1) 总蓝图](../../../docs/specs/phase2-wave3-p1-extensions-blueprint.md) · [`Spec 9D` 详细实施规格](../../../docs/specs/phase2-wave3-spec9d-workflow.md) · [P1-2 轻量审批工作流三底座调研](../../../docs/specs/_research/phase2-wave3-p1-workflow-foundations.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`#230`](https://github.com/atengk/ateng-solid/issues/230) · [`#237`](https://github.com/atengk/ateng-solid/issues/237) · [`atengk/ateng-boot#1233` (`B62`)](https://github.com/atengk/ateng-boot/issues/1233) · [`#1239` (`B68`)](https://github.com/atengk/ateng-boot/issues/1239) · [`#1255` (`B72`)](https://github.com/atengk/ateng-boot/issues/1255) · [`atengk/ateng-ui#406` (`U35`)](https://github.com/atengk/ateng-ui/issues/406) · [`#407` (`U36`)](https://github.com/atengk/ateng-ui/issues/407)

---

## 1. 背景与难以逆转的约束

在收敛 Wave 3 (P1) 压轴扩展 **`ext-workflow`**（轻量审批工作流）详细实施规格（`Spec 9D`）时，经对 `ateng-boot-workflow`（`[B62]`）、`ateng-boot-core`（`[B68]`）、`@atengk/flow-vue`（`[U35]`）、`@atengk/form-designer-vue`（`[U36]`）及 `ateng-solid-server` / `admin-web` / `admin-web-vben` 源码的一手交叉核查，识别出以下结构性约束与现实缺口：

1. **底座 `ateng-boot-workflow` 的表模型、坐标保留与二级权限缺口**：底座 7 张引擎物理表已落地为 `tenant_id VARCHAR(64)` 与 `WorkflowTenantIgnoreTableProvider` 显式免拦截模式；底座 `WorkflowFlywayRegistrationConfiguration` 默认 `order = 0` 且未配置 `baselineVersion = "0"`，在已有系统表的数据库上直接装配会引发跳过建表或双历史表分裂；`WorkflowEdge` 缺少 `properties` 扩展字段会导致 `@atengk/flow-vue` 折线拐点 `pointsList` 在落库时被静默丢弃；`FieldPermissionGuard` 仅按顶层键校验，对子表二级权限 `subformKey.childKey` 存在必填误报（`65023`）与写篡改绕过隐患；同时底座 6 个 VO 在 `Long` 主外键上标记了 `@JsonSerialize(using = NumericLongSerializer.class)`，若直接向前端返回会导致 19 位雪花 ID 在浏览器 `JSON.parse` 时失真。
2. **双模块同源装配与跨模块组织汇报线语义**：`SysUser` 无直属上级字段，汇报线只能沿部门 `leaderUserId` 与 `SysDept.ancestors` 上溯；同时底层 `AssigneeResolutionService` 对 `USERS`/`FORM_FIELD`/`STARTER_SELECT` 默认直通，缺少同租户在职校验与自选候选池边界防线；此外 `NoticeSendService` 当前耦合在 `ext-notice` 模块内部。
3. **审批附件防越权与多视角可见性冲突**：发起草稿期尚无 `instanceId`，且同一实例内不同节点对同一表单字段或附件可分别设置 `EDITABLE`/`READONLY`/`HIDDEN`，单靠对象存储 Key 或无表扫描难以防止跨实例盗链嫁接与 `HIDDEN` 附件泄漏。
4. **分层双轨 UI 一致性约束**：自研端消费 `@atengk/*`，VBen 端严守 `ADR-0010` 零 `@atengk/*` 与零 LogicFlow 编辑态；两套前端必须严格共用同一套表单组件子集、结构化条件规则与图坐标契约。

---

## 2. 核心架构决策

### 2.1 底座零补丁增补 `[B72]` 与上层 VO 雪花主键隔离

- **决策**：严格遵循 [根仓 ADR-0004](../../../docs/adr/0004-foundation-driven-framework-coevolution.md)，在 [底座待增强清单](../../../docs/specs/foundation-enhancements-checklist.md) 登记并向底座提单 **`[B72]`**（[`atengk/ateng-boot#1255`](https://github.com/atengk/ateng-boot/issues/1255)，为 `ateng-boot-workflow` 补充 `WorkflowEdge.properties` 与 `FieldPermissionGuard` 数组行级 `subform.childField` 二级列权限校验），不在上层将坐标挂入 `START` 节点折中或放弃子表列权限。
- **序列化防线**：`ext-workflow` 所有 `/admin/ext/workflow/**` Controller 与 `ext-workflow-api` DTO 一律映射为上层专属 VO（普通 `Long` 按 `contracts.md` 序列化为 JSON `string`），严禁将带有 `@JsonSerialize(using = NumericLongSerializer.class)` 的底座 VO 直接序列化输出至管理端前端。

### 2.2 单轨 Flyway（`190`）与 `ADR-0002` 引擎 7 表 `VARCHAR(64)` 授权例外

- **决策**：
  1. `ExtWorkflowEnvironmentPostProcessor`（`addLast` 最低优先级）按 `ateng.solid.ext.workflow.enabled`（默认 `false`）单开关联动 `ateng.boot.workflow.*`，并显式将 `ateng.boot.workflow.flyway.enabled` 置为 **`false`**、锁定 `table-prefix = ext_wf_`、`storage-mode = MYBATIS_PLUS`、`field-permission-mode = REJECT`、`default-empty-assignee-policy = FAIL_FAST`、`condition.spel-enabled = false`；
  2. 由 `ext-workflow` 使用 `ExtensionFlywayConventions` 注册唯一单轨迁移（`ext_workflow`，`order = 190`，`baselineVersion = "0"`，`flyway_schema_history_ext_workflow`）统一交付 8 张双库表与 `59000 ~ 59401` 菜单种子；
  3. **显式登记 `ADR-0002` 例外**：7 张工作流引擎底座表（`ext_wf_process_def`、`ext_wf_process_def_version`、`ext_wf_instance`、`ext_wf_execution_token`、`ext_wf_task`、`ext_wf_task_history`、`ext_wf_cc_record`）承接 `ateng-boot-workflow` 通用持久层契约保留 `tenant_id VARCHAR(64)`（经 `WorkflowTenantIgnoreTableProvider` 免拦截并显式注入 `String.valueOf(tenantId)`）；`ext-workflow` 上层新增的第 8 表 `ext_wf_attachment` 严格回归 `tenant_id BIGINT` 与 `TenantAware<Long>`。

### 2.3 第 8 附属台账表 `ext_wf_attachment` 与 `DRAFT ➔ BOUND` 防嫁接闭环

- **决策**：在 7 张引擎表之外引入极简附属表 **`ext_wf_attachment`**（无软删），与 `ext-file` 物理零耦合、直接复用内核 `StorageOperations`：
  - 上传期经三模自适应（S3 预签名 / Local `SERVER_PROXY` `<= 5MB` 分片）+ 扩展名/8KB 魔数校验后落库为 `status = 'DRAFT'`（`instance_id = NULL`）；
  - 发起/重提/审批提交表单附件字段时，原子校验 `fileId` 属于本人 `DRAFT` 或本实例已有 `BOUND` 附件，并在同一事务内 CAS 绑定 `(instance_id, field_key)` 置 `BOUND`；
  - 下载接口对 `DRAFT` 仅放行上传人本人，对 `BOUND` 强制校验参与人/监控权及该 `field_key` 在当前视角非 `HIDDEN`，再现签 `5m` 短链并强制 `Content-Disposition: attachment`；每日 `03:55` 分布式锁清理超 `24h` `DRAFT` 孤儿（辅以 `[B67]` 前缀 TTL 兜底）。

### 2.4 多租户套餐门控、平台观察态分离、参与人 IDOR 与多视角读侧 `HIDDEN` 仲裁

- **决策**：
  1. **套餐与观察态边界**：`SolidExtensionDescriptor#isTenantPackageGated()` 设为 **`true`**；当平台 `super_admin` 切入普通租户观察态时，开放 `59300` 定义治理与 `59400` 监控干预，明确拒止 `59100`/`59200`/草稿上传等个人业务操作（`120003`），防跨租户组织架构污染；
  2. **实例防 IDOR**：个人访问仅对发起人、任意节点待/已办受派人、抄送接收人放行，其余拒绝（`120004`）；
  3. **读侧 `HIDDEN` 字段剥离仲裁**：待办办理按 `task.nodeId` 精确剥离（含 `subform.childField`）；个人详情按用户在本实例真实关联节点（`START` + 历任 `USER_TASK` + 自动 `CC_TASK`）取**可见并集**（全关联节点均 `HIDDEN` 才隐藏）；纯人工抄送采用最小权限（剥离曾在 `START` 或任一节点标过 `HIDDEN` 的字段）；`59400` 监控视图保留全量字段以支撑排查干预。

### 2.5 全 7 类选人租户/候选池守卫、汇报线上溯、动作策略与 `FAIL_FAST` 默认兜底

- **决策**：
  1. `ateng-solid-system-api` `RecipientDeptOptionDTO` 增量暴露 `leaderUserId`，`RemoteRecipientService` 增量提供 `resolveDeptLeaderUserId` 与 `resolveReportingLineLeaderIds`（同步 `cloud-system` `RemoteRecipientDubboFacade` 1:1 透传）；
  2. `SolidWorkflowAssigneeResolver` 覆写 `supports(AssigneeType)` 返回 `true` 全面接管全部 7 类选人类型，统一经 `RemoteRecipientService` 校验“当前工作租户 + 启用 + 未删除”，强校验 `STARTER_SELECT` 提交人选在节点候选池范围内；`DEPT_LEADER` / `REPORT_LINE` 默认开启 `skipSelf=true` 与 `skipEmptyUpward=true`；
  3. 解析后空审批人严格对齐底座 `EmptyAssigneePolicy` 且全局默认 **`FAIL_FAST`**（抛 `65018` 回滚当前提交），防止主数据缺人时静默放行或误废单；
  4. 通过 `WorkflowNode.properties` 标准化 `allowReject`/`allowReturn`/`returnScope`(`ANY_PASSED`/`PREVIOUS`/`START`)/`allowTransfer`/`allowCc` 五项动作策略（双向校验并下发 `availableActions`），并在 `START.properties` 支持 `starterScopeType`/`starterScopeIds`（`ALL`/`DEPT`/`ROLE`）；
  5. `UserDeletedEvent` 与人员停用绝不自动删除或废止在途单，由 `59400` 实例监控标记 `assigneeInactive = true` 引导管理员经 `ext:workflow:intervene` 改派。

### 2.6 共享通知下沉、`14+3` 规范表单白名单、预设模板库与分层双轨前端

- **决策**：
  1. 将 `NoticeSendService` / `NoticeSendCommand` 下沉至 `ateng-solid-common/spi/notice`（附 `NoopNoticeSendService`），`ext-notice` 切换实现公共 SPI；`ext-workflow` 在 `afterCommit` 事件默认发站内信（`bizUrl` 深链直达 `/ext/workflow/workbench`），`MessageSendService` 按模板编码配置 Opt-in 触发；
  2. 锁定双端同源规范表单（14 叶子控件含 `date-range` + `grid`/`card`/`subform` 深度 `<= 1`），发布期服务端硬校验上限（`<= 100` 节点、`<= 512KB` JSON）、白名单控件、禁脚本与 `SERVICE_TASK.handlerKey` 存在性；内置 1 个零副作用处理器 `workflow_amount_risk_tag` 与只读 `GET /definitions/presets`（2 套示范模板一键创建草稿，零 Flyway 业务脏数据）；
  3. 分层双轨 UI：自研端独立异步拆包 `@atengk/{flow-vue,form-designer-vue}`（全屏 `/ext/workflow/designer/:id` 用根入口，运行态用 `./viewer` & `./renderer`，`spel-enabled=false` 时隐藏 SpEL 仅展示结构化条件树 DSL）；VBen 端零 `@atengk/*` 交付 `59300` 列表/预设/JSON 导入导出/治理 + `WorkflowSchemaForm` + ~250 行纯 SVG `<WorkflowSvgViewer>` 完整运行态；不新增前端第 7 核心壳位。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **工作流引擎** | 引入 Flowable / Activiti / Warm-Flow | 引入重型 BPMN/外部表结构与许可/升级复杂度，破坏与 `ateng-boot` 原生轻量 JSON 模型及多租户约定 |
| **坐标与子表权限缺口** | 在 `START` 节点借壳存边坐标并放弃 `subform` 列级权限 | 违背 `ADR-0004` 零补丁红线且直接使 `U36` 既成子表列权限无法防御恶意请求篡改 |
| **Flyway 迁移方案** | 保留底座 `WorkflowFlywayRegistrationConfiguration` 与上层并行 | 默认 `order=0` 且无 `baselineVersion="0"` 易在存量库跳表，并分裂出两张历史记录表 |
| **审批附件隔离** | 不建 `ext_wf_attachment` 而靠 Redis 临时票据 + 递归扫描 `formData` | 无法持久防跨实例 `fileId` 嫁接与高效精准清理孤儿文件，字段 `HIDDEN` 校验易漏 |
| **空审批人默认策略** | 默认采用 `AUTO_REJECT` 或 `AUTO_PASS` | `AUTO_PASS` 导致无审批静默放行高危漏洞，`AUTO_REJECT` 易在组织配置疏漏时误废已填长表单 |
| **示范流程模板与待办入口** | Flyway 写入默认租户 `0` 业务表 / 新增第 7 前端核心壳位 | 污染多租户生产库且新增租户无法共用预设；顶栏已有 `ext-notice` 铃铛 SSE，零新壳位更符合 `ADR-0010` 极简约束 |

---

## 4. 关联后果与约束

1. **共享内核与系统域增量**：`ateng-solid-common` 新增 `spi/notice` 与 `NoticeCommonAutoConfiguration`（`ext-notice` 移除内部重复接口切换实现）；`ateng-solid-system-api` `RecipientDeptOptionDTO` 新增 `leaderUserId`、`RemoteRecipientService` 新增 `resolveDeptLeaderUserId` 与 `resolveReportingLineLeaderIds`（`cloud-system` 1:1 门面）；新增 `ateng-solid-ext-workflow-{api,workflow}`（`120001~120025` 错误码、`59000~59401` 菜单种子、单轨 Flyway `190`）。
2. **网关、裁剪与双轨前端**：`cloud-gateway` 新增 `solid-ext-workflow`（`60s` 超时，零白名单）；`extensions-manifest.mjs` 声明 `requiresExtensions: []`、`adminWeb.packageDependencies: ['@atengk/flow-vue', '@atengk/form-designer-vue']` 与独立拆包围栏 `WORKFLOW_CHUNK`（零新增 `SHARED_FOUNDATION_ASSETS`）；VBen 端严格零 `@atengk/*`。
3. **底座前置门禁**：`T0` 已完成刷新验真——**`[B72]`**（[`atengk/ateng-boot#1255`](https://github.com/atengk/ateng-boot/issues/1255)，提交 `e997c440`）已于隔离副本无痕刷新至本地 `1.2.2-SNAPSHOT` 并经 `javap` 验真，`U35`/`U36`（提交 `4211e10`）已重建 `dist` 并经 `pnpm pack` + `yalc publish --push --replace` 推送至本地 Yalc 就绪；合入 `main` 与正式发版前须将三底座全部锁回正式版本号。
