# ateng-solid-ext-workspace 个人效率工作空间与全局检索扩展模块

> 一句话定位：[`ateng-solid-ext-workspace`](./pom.xml)（详细领域词汇表见 [`CONTEXT.md`](./CONTEXT.md)，架构决策见 [`ADR-0031`](../docs/adr/0031-ext-workspace-local-first-sync-and-search-architecture.md)）承担企业内部员工的 Local-First 个人效率工作空间双向增量同步（Markdown 便签、三列待办看板、常用文本片段）、全员只读脱敏同事通讯录以及基于 Java 21 虚拟线程的 6 源并发全局聚合检索。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 / 接口组 | 对外路由与认证模式 | 关键约束与架构不变量 | 锚定入口文件 |
| :--- | :--- | :--- | :--- |
| Local-First 双向增量同步 | `POST /admin/ext/workspace/sync/{pull,push}`（仅 `@SaCheckLogin`） | 全链路强锁定本人 `ownerTenantId` + `userId`（免疫超管观察态）；由 `ext_ws_sync_cursor` 在推送事务内行锁递推 3 表共享无间隙 `sync_seq`；`pull` 经自定义 SQL 显式返回含墓碑变更；`push` 支持条目级部分成功，便签走乐观锁冲突副本、待办/片段走 `clientUpdatedAt` LWW 且墓碑优先 | [`WorkspaceSyncController`](./src/main/java/io/github/atengk/solid/ext/workspace/controller/WorkspaceSyncController.java) |
| 全员只读脱敏同事通讯录 | `GET /admin/ext/workspace/directory/{depts,colleagues/page,colleagues/{userId}}`（仅 `@SaCheckLogin`） | 消费 `RemoteRecipientService` 纯 Java 契约；强锁定归属租户 `ownerTenantId`，仅返回在职正常员工且手机号/邮箱经脱敏处理（禁查离职或跨租户员工，缺省抛 `130007`） | [`WorkspaceDirectoryController`](./src/main/java/io/github/atengk/solid/ext/workspace/controller/WorkspaceDirectoryController.java) |
| 6 源并发全局聚合检索 | `GET /admin/ext/workspace/search`（仅 `@SaCheckLogin`） | 聚合本扩展 `COLLEAGUE`（`order = 5`）+ `WORKSPACE`（`order = 50`）与既有 4 路 `SolidGlobalSearchProvider`（`NOTICE`/`WORKFLOW`/`FILE`/`DOCUMENT`）；Java 21 虚拟线程并发执行，单源 `1500ms` 硬超时或异常自动隔离降级记入 `degradedCategories` | [`WorkspaceGlobalSearchController`](./src/main/java/io/github/atengk/solid/ext/workspace/controller/WorkspaceGlobalSearchController.java) |

---

## 1. 模块定位、表结构与零菜单设计

- **依赖拓扑与非套餐门控**：仅向内依赖 [`ateng-solid-common`](../ateng-solid-common/CONTEXT.md)（消费 `SolidGlobalSearchProvider` / `SolidGlobalSearchCategories` SPI 与 `UserDeletedEvent`）、[`ateng-solid-system-api`](../ateng-solid-system-api/CONTEXT.md)（消费 `RemoteRecipientService`）与 `ateng-boot-{web,mybatis-plus,satoken,flyway}`；单体期装配于 `ateng-solid-bootstrap`，微服务期装配于 `ateng-solid-cloud-system`；默认关闭（`ateng.solid.ext.workspace.enabled=false`）实现单开关零装配；注册 `SolidExtensionDescriptor(id="workspace", isTenantPackageGated=false)`，并预留空白菜单号段 `69000 ~ 69999`（**零 `sys_menu` 种子、零双轨管理后台 CRUD 页面**），确保非平台业务租户员工登录即可使用个人空间、同事通讯录与全局检索。
- **架构守卫红线**：受 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 41 与 43 硬约束——跨扩展零编译耦合、非 Web 核心包严禁依赖 `jakarta.servlet`、`/admin/ext/workspace/**` 严禁标注 `@Anonymous`。

### 1.1 数据库 3+1 张物理表模型（Flyway `ext_workspace`，顺位 `290`）

双库同构维护于 [`mysql/`](./src/main/resources/db/migration/ext_workspace/mysql/V1.0.0__ext_workspace_init.sql) 与 [`postgresql/`](./src/main/resources/db/migration/ext_workspace/postgresql/V1.0.0__ext_workspace_init.sql)，全表严格按 `(tenant_id, owner_user_id)` 隔离：

| 物理表名 | 核心主键 / 唯一约束 | 冲突策略与生命周期语义 | 实体载体 |
| :--- | :--- | :--- | :--- |
| `ext_ws_note` | `PK(id)` · `UK uk_ext_ws_note_owner_uid(tenant_id, owner_user_id, client_uid)` | Markdown 长文本便签（正文上限 `100,000` 字符、标签最多 10 项单项 `<= 32` 字符）；严格乐观锁 `baseVersion` 校验，版本冲突或命中远端墓碑时拒写并返回远端快照，由桌面端保存本机冲突副本 | [`ExtWsNote`](./src/main/java/io/github/atengk/solid/ext/workspace/entity/ExtWsNote.java) |
| `ext_ws_todo` | `PK(id)` · `UK uk_ext_ws_todo_owner_uid(tenant_id, owner_user_id, client_uid)` | 三列待办看板（`TODO`/`DOING`/`DONE`，优先级 `LOW`/`MEDIUM`/`HIGH`）；按 `client_updated_at` LWW 收敛且**墓碑优先**（已删除记录拒绝过期编辑复活） | [`ExtWsTodo`](./src/main/java/io/github/atengk/solid/ext/workspace/entity/ExtWsTodo.java) |
| `ext_ws_snippet` | `PK(id)` · `UK uk_ext_ws_snip_owner_uid(tenant_id, owner_user_id, client_uid)` | 常用文本片段（正文上限 `20,000` 字符，含快捷触发词 `shortcut`、分类 `category` 与使用计数 `use_count`）；同待办采用 `client_updated_at` LWW 且墓碑优先 | [`ExtWsSnippet`](./src/main/java/io/github/atengk/solid/ext/workspace/entity/ExtWsSnippet.java) |
| `ext_ws_sync_cursor` | `PK(id)` · `UK uk_ext_ws_cursor_owner(tenant_id, owner_user_id)` | **无软删列**的个人单调游标表；推送事务内通过行锁递推 `last_seq`，为 3 张业务表统一分配单调无间隙 `sync_seq` | [`ExtWsSyncCursor`](./src/main/java/io/github/atengk/solid/ext/workspace/entity/ExtWsSyncCursor.java) |

---

## 2. 全量 6 个 HTTP 端点契约明细（3 控制器，均需 `@SaCheckLogin`）

### 2.1 `WorkspaceSyncController`（2 端点，前缀 `/admin/ext/workspace/sync`）

| 方法与路径 | 入参 / 响应模型 | 核心同步协议语义 |
| :--- | :--- | :--- |
| `POST /pull` | [`WorkspaceSyncPullRequest`](./src/main/java/io/github/atengk/solid/ext/workspace/request/WorkspaceSyncPullRequest.java) ➔ [`WorkspaceSyncPullVO`](./src/main/java/io/github/atengk/solid/ext/workspace/vo/WorkspaceSyncPullVO.java) | 校验 `cursor >= 0`（非法抛 `130006`），`limit` 按 `[1, maxPullLimit]` 夹逼（缺省 `defaultPullLimit`）；经自定义 SQL 绕过 `@TableLogic` 合并查询 3 表中 `sync_seq > cursor` 的活跃记录与删除墓碑，按 `sync_seq` 升序截取并回传 `nextCursor` 与 `hasMore` |
| `POST /push` | [`WorkspaceSyncPushRequest`](./src/main/java/io/github/atengk/solid/ext/workspace/request/WorkspaceSyncPushRequest.java) ➔ [`WorkspaceSyncPushVO`](./src/main/java/io/github/atengk/solid/ext/workspace/vo/WorkspaceSyncPushVO.java) | 强校验单批条数 `<= maxPushBatchSize`（超限抛 `130002`）、实体类型（`NOTE`/`TODO`/`SNIPPET`）与动作（`UPSERT`/`DELETE`，非法抛 `130005`）；支持单批内条目级部分成功（`APPLIED` / `CONFLICT` / `STALE_IGNORED` / `REJECTED`）；新建遵循 `clientUid` 幂等去重并执行活跃配额与内容长度校验 |

### 2.2 `WorkspaceDirectoryController`（3 端点，前缀 `/admin/ext/workspace/directory`）

| 方法与路径 | 参数与约束 | 核心逻辑 |
| :--- | :--- | :--- |
| `GET /depts` | 无（强制锁定 `ownerTenantId`） | 返回当前归属租户下启用态组织部门树摘要（零跨租户越权） |
| `GET /colleagues/page` | `deptId`、`keyword`、`current`、`size`（[`WorkspaceColleaguePageQuery`](./src/main/java/io/github/atengk/solid/ext/workspace/request/WorkspaceColleaguePageQuery.java)） | 委托 `RemoteRecipientService` 分页检索同租户在职同事脱敏名片（含批量岗位聚合，避免 N+1） |
| `GET /colleagues/{userId}` | 路径参数数字型 `userId` | 返回同租户在职同事脱敏详情卡；若目标不存在、已停用/离职或非本租户统一抛出 `130007` |

### 2.3 `WorkspaceGlobalSearchController`（1 端点，前缀 `/admin/ext/workspace/search`）

| 方法与路径 | 参数与约束 | 核心逻辑 |
| :--- | :--- | :--- |
| `GET /` | `keyword`（必填且 `<= 64` 字符，非法抛 `130008`）、`categories`（可选逗号/数组过滤）、`limitPerCategory`（默认 `5`，夹逼 `[1, 20]`） | 并发调度全部已注册 `SolidGlobalSearchProvider`，透传本人 `ownerTenantId`、`userId`、权限集与角色集；每个提供者受 `searchProviderTimeout`（默认 `1500ms`）独立限时，返回按 `order` 排序的 [`WorkspaceGlobalSearchVO`](./src/main/java/io/github/atengk/solid/ext/workspace/vo/WorkspaceGlobalSearchVO.java)（`groups` + `degradedCategories`） |

---

## 3. 核心架构、SPI 提供者与离职清理

1. **非对称冲突仲裁模型**：
   - **便签（`NOTE`）**：长文本拒绝静默覆写——更新或删除时严格比对 `baseVersion`，若远端版本号变化或已标记墓碑，返回 `status = CONFLICT` 并附带最新远端快照（`remotePayload` / `remoteDeleted`），客户端据此无损保留本机冲突副本；
   - **待办（`TODO`）与文本片段（`SNIPPET`）**：采用 `clientUpdatedAt` Last-Write-Wins（LWW）收敛，且**墓碑优先**——若远端已删除（`deleted != 0`）或远端时间戳更新，则拒绝过期写入并返回 `STALE_IGNORED` 附远端状态，彻底杜绝幽灵复活。
2. **全局检索 6 源并发编排**：
   - 在 `ateng-solid-common` 的 `SolidGlobalSearchCategories` 中新增 `COLLEAGUE` 常量；本扩展注册 [`WorkspaceColleagueGlobalSearchProvider`](./src/main/java/io/github/atengk/solid/ext/workspace/search/WorkspaceColleagueGlobalSearchProvider.java)（`COLLEAGUE`，`order = 5`）与 [`WorkspacePersonalGlobalSearchProvider`](./src/main/java/io/github/atengk/solid/ext/workspace/search/WorkspacePersonalGlobalSearchProvider.java)（`WORKSPACE`，`order = 50`，涵盖便签/待办/片段），与 `ext-notice`/`ext-workflow`/`ext-file`/`ext-document` 的 4 路提供者形成 6 源聚合；
   - [`WorkspaceGlobalSearchService`](./src/main/java/io/github/atengk/solid/ext/workspace/service/WorkspaceGlobalSearchService.java) 使用 Java 21 虚拟线程（`Executors.newVirtualThreadPerTaskExecutor()`）并发执行各提供者并单源超时熔断，任何单源异常或超时均不拖垮主查询。
3. **员工离职物理清理（[`WorkspaceUserDeletedListener`](./src/main/java/io/github/atengk/solid/ext/workspace/listener/WorkspaceUserDeletedListener.java)）**：监听 `UserDeletedEvent` 同库物理删除目标员工名下的 `ext_ws_note`、`ext_ws_todo`、`ext_ws_snippet` 与 `ext_ws_sync_cursor` 四表全部记录（含逻辑删除墓碑），不留孤儿数据。
4. **Cloud 网关三源路由**：在 `cloud-gateway/application.yml`、`deploy/nacos/ateng-solid-cloud-gateway.yaml` 与 `deploy/nacos/gateway-routes.json` 的 `EXT:WORKSPACE_CFG` 围栏中声明单一强制鉴权路由 `solid-ext-workspace`（`Path=/admin/ext/workspace/**`、`order: 0`、`30s` 响应超时，零匿名白名单），转发至 `ateng-solid-cloud-system`。

---

## 4. 配置项与专属业务错误码清单

### 4.1 强类型配置属性（[`SolidExtWorkspaceProperties`](./src/main/java/io/github/atengk/solid/ext/workspace/properties/SolidExtWorkspaceProperties.java)）

| 配置键 (`ateng.solid.ext.workspace.*`) | 默认值 | 说明 |
| :--- | :---: | :--- |
| `enabled` | `false` | 扩展总开关（环境变量 `SOLID_EXT_WORKSPACE_ENABLED`，默认关闭） |
| `max-notes-per-user` | `500` | 单用户活跃 Markdown 便签数量上限 |
| `max-todos-per-user` | `1000` | 单用户活跃待办条目数量上限 |
| `max-snippets-per-user` | `500` | 单用户活跃常用文本片段数量上限 |
| `max-note-content-length` | `100000` | 单条 Markdown 便签正文字符长度上限 |
| `max-snippet-content-length` | `20000` | 单条文本片段正文字符长度上限 |
| `max-push-batch-size` | `100` | 单次 `sync/push` 最大批量条目数 |
| `default-pull-limit` | `100` | 单次 `sync/pull` 默认拉取条数 |
| `max-pull-limit` | `200` | 单次 `sync/pull` 最大拉取条数夹逼上限 |
| `search-provider-timeout` | `1500ms` | 全局聚合检索单个提供者硬超时阈值 |

### 4.2 专属业务错误码（`130001 ~ 130008`，共 8 项）

| 错误码 | 枚举常量 ([`ExtWorkspaceResultCode`](./src/main/java/io/github/atengk/solid/ext/workspace/result/ExtWorkspaceResultCode.java)) | 语义与触发条件 |
| :--- | :--- | :--- |
| `130001` | `WORKSPACE_SYNC_REQUEST_INVALID` | 同步请求体缺失、`clientUid` 非法、`clientUpdatedAt` 缺失或状态/优先级枚举越界 |
| `130002` | `WORKSPACE_SYNC_BATCH_LIMIT_EXCEEDED` | 单次推送条目数超过 `max-push-batch-size` 上限 |
| `130003` | `WORKSPACE_QUOTA_EXCEEDED` | 单用户活跃便签、待办或文本片段数量达到配额上限 |
| `130004` | `WORKSPACE_CONTENT_LIMIT_EXCEEDED` | 标题、描述、正文、快捷触发词或标签列表超出长度/数量护栏 |
| `130005` | `WORKSPACE_UNSUPPORTED_ENTITY_OR_ACTION` | 不支持的同步实体类型或动作类型 |
| `130006` | `WORKSPACE_SYNC_CURSOR_INVALID` | 增量拉取游标为负数或分页上限参数非法 |
| `130007` | `WORKSPACE_COLLEAGUE_NOT_FOUND` | 目标同事不存在、已离职或不属于当前归属租户 |
| `130008` | `WORKSPACE_SEARCH_KEYWORD_INVALID` | 全局聚合检索关键词为空白或超过最大长度限制 |

---

## 5. 自测验证锚点与运行指令

- **模块内单元测试（2 套件）**：[`WorkspaceSyncValidationAndProtocolTest`](./src/test/java/io/github/atengk/solid/ext/workspace/WorkspaceSyncValidationAndProtocolTest.java)、[`WorkspaceGlobalSearchAndDirectoryUnitTest`](./src/test/java/io/github/atengk/solid/ext/workspace/service/WorkspaceGlobalSearchAndDirectoryUnitTest.java)；
- **双库单体集成与架构守卫**：`ateng-solid-bootstrap` [`ExtWorkspaceLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtWorkspaceLifecycleAndApiIntegrationTest.java)、[`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java)（规则 41 & 43）与 [`ResultCodeSegmentTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ResultCodeSegmentTest.java)；
- **Cloud 系统壳与网关三源验证**：`ateng-solid-cloud-system` [`CloudSystemExtWorkspaceEnabledIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtWorkspaceEnabledIntegrationTest.java)、`ateng-solid-cloud-gateway` [`CloudGatewayExtWorkspaceContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtWorkspaceContractTest.java) & [`CloudGatewayExtWorkspaceRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtWorkspaceRouteIntegrationTest.java)。

```bash
# 运行本模块离线单元测试（在 ateng-solid-server 根目录执行）
mvn test -pl ateng-solid-ext-workspace -B -nsu

# 运行单体双库与 Cloud 网关/系统壳关联测试
mvn test -pl ateng-solid-bootstrap -Dtest=ExtWorkspaceLifecycleAndApiIntegrationTest,ArchitectureGuardTest,ResultCodeSegmentTest -B -nsu
mvn test -pl ateng-solid-cloud/ateng-solid-cloud-system -Dtest=CloudSystemExtWorkspaceEnabledIntegrationTest -B -nsu
mvn test -pl ateng-solid-cloud/ateng-solid-cloud-gateway -Dtest=CloudGatewayExtWorkspaceContractTest,CloudGatewayExtWorkspaceRouteIntegrationTest -B -nsu
```
