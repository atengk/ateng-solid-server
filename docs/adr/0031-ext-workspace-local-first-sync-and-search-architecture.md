# ADR-0031: 个人效率工作空间扩展 (`ext-workspace`) 非套餐门控、单调个人同步游标与非对称冲突仲裁架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-30`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-workspace`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-{gateway,system}`、`scripts/customize`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0015（跨平台桌面工作台架构）](../../../docs/adr/0015-cross-platform-desktop-and-companion-architecture.md) · [第五阶段总蓝图](../../../docs/specs/phase5-desktop-blueprint.md) · [`Spec 13A`（同事卡与全局聚合检索 SPI）](../../../docs/specs/phase5-spec13a-kernel-and-extensions-sync.md) · [`Spec 13B`（新建双官方扩展详规）](../../../docs/specs/phase5-spec13b-ext-desktop-and-ext-workspace.md) · [`contracts.md`](../../../docs/agents/contracts.md)

---

## 1. 背景与难以逆转的约束

第五阶段桌面端需要向企业内部员工提供 Local-First 离线优先的个人效率空间（Markdown 便签、待办看板、常用文本片段）、全员只读脱敏同事通讯录以及跨模块全局聚合检索（`Spotlight`）。在将官方扩展 **`ateng-solid-ext-workspace`** 从蓝图推进至详细实施规格时，经一手源码核查暴露出四项一旦落库或定契约便难以逆转的架构约束：

1. **零后台菜单与 `isTenantPackageGated = true` 的源码实证矛盾**：核查 `RemoteExtensionServiceImpl#loadGrantedExtensionsFromPackage` 证实，框架对 `isTenantPackageGated = true` 的扩展**完全依赖** `sys_tenant_package_menu` 关联的 `sys_menu` 节点（按 `path`/`component`/`perms` 前缀）裁决租户是否获得授权。若按第五阶段总蓝图初稿将零后台管理页、零 `sys_menu` 种子的 `ext-workspace` 设为 `isTenantPackageGated = true`，所有非平台业务租户（`tenantId > 0`）都将永久无法在 `/admin/auth/info` 中获得 `"workspace"` 扩展能力。
2. **离线新建幂等性、游标无间隙单调性与 `@TableLogic` 墓碑屏蔽陷阱**：
   - 客户端在离线状态下新建便签、待办或文本片段时无服务端 64 位雪花主键，若网络超时重试极易产生重复脏数据；
   - 若仅依赖 `update_time` 时间戳作为同步游标，跨节点时钟漂移与并发事务提交顺序差异会导致其他设备永久漏拉记录；
   - 框架 `BaseFullEntity` 继承自 `BaseLogicEntity`（`@TableLogic(value = "0", delval = "id")`），常规 MyBatis-Plus 查询会自动拼装 `deleted = 0`，直接屏蔽了多端同步必须下发的逻辑删除墓碑（Tombstone）。
3. **长文本便签防静默丢字 vs 轻量待办/片段无感收敛的非对称语义**：多台办公电脑离线编辑同一篇长 Markdown 便签时，简单的后写覆盖会导致数千字笔记静默丢失；而待办看板状态推进或短文本片段调整若频繁弹窗要求人工解决冲突，又会严重破坏桌面效率工具体验。
4. **跨扩展全局聚合检索的线程上下文安全与长尾超时隔离**：`SolidGlobalSearchProvider` 要求实现类严禁访问 Servlet / HTTP 请求上下文，且多达 6 类提供者（同事、通知、审批、文件、文档、个人工作空间）并发查询时，单源慢查询或故障绝不能拖垮命令面板毫秒级响应体验。

---

## 2. 核心架构决策

### 2.1 `isTenantPackageGated = false` 校准与零后台菜单纯员工自服务定位

> _相对第五阶段总蓝图初稿（`phase5-desktop-blueprint.md` §5.1）的显式演进校准：将 `ext-workspace` 由 `isTenantPackageGated = true` 修正为 `false`，以消除零 `sys_menu` 种子下非平台租户被永久锁死的实证缺陷。_

- **决策**：
  1. `ext-workspace` 注册 `SolidExtensionDescriptor` 时将 `isTenantPackageGated()` 设为 **`false`**（与 `ext-desktop`、`ext-i18n`、`ext-auth-mfa`、`ext-sso-server` 保持一致），零 `sys_menu` 种子与零后台管理页面（`69000 ~ 69999` 菜单号段继续预留空白）。只要服务端启用 `ateng.solid.ext.workspace.enabled = true`，全部正常可用租户的员工均可直接消费效率空间同步、脱敏同事通讯录与全局聚合检索。
  2. 全部 `/admin/ext/workspace/**` 接口仅标注 `@SaCheckLogin`（零后台管理权限门槛），且强锁定登录主体真实归属租户 `ownerTenantId` 与本人 `userId`，彻底无视平台超管跨租户观察态 `X-Tenant-Id`，防止管理巡检污染个人效率空间与桌面全局检索。

### 2.2 3+1 表模型、`client_uid` 幂等键、个人单调无间隙游标与显式墓碑拉取

- **决策**：
  1. **3 张业务表继承 `BaseFullEntity` 并引入 `client_uid` 幂等键**：`ext_ws_note`、`ext_ws_todo`、`ext_ws_snippet` 均继承 `BaseFullEntity` 并实现 `TenantAware<Long>`，保持 64 位雪花 `BIGINT id` 与 `@Version` 乐观锁；同时统一增设客户端生成的幂等键 `client_uid VARCHAR(64) NOT NULL` 与联合唯一索引 `uk_ext_ws_*_owner_uid (tenant_id, owner_user_id, client_uid)`，离线新建网络重试自动幂等归并，绝不重复落库。
  2. **第 4 张内部无软删游标表 `ext_ws_sync_cursor`**：新增轻量化内部序列表 `ext_ws_sync_cursor`（`id`、`tenant_id`、`owner_user_id`、`last_seq BIGINT`、`update_time`，唯一键 `uk_ext_ws_cursor_owner (tenant_id, owner_user_id)`）。每次 `sync/push` 事务内对当前用户的游标行加行锁单调递增分配 `sync_seq`，3 张业务表共享同一用户级严格单调无间隙游标，在 MySQL、PostgreSQL 与 H2 三库下 100% 通用，零时钟漂移、零 Redis 强依赖。
  3. **自定义 SQL 显式拉取墓碑行**：`POST /admin/ext/workspace/sync/pull` 通过独立 Mapper 自定义 SQL 显式绕过 `@TableLogic` 默认过滤条件，按 `sync_seq > #{cursor}` 升序同时拉取活跃行（`deleted = 0`）与删除墓碑行（`deleted != 0`），响应统一透出 `deleted: boolean` 与 `deletedAt`，供其他终端同步清理本地 `rusqlite` 记录。

### 2.3 纯同步协议接口收口与非对称冲突仲裁

- **决策**：
  1. **纯同步协议收口（零冗余 CRUD 接口）**：面向 Local-First 桌面工作台仅暴露 `POST /admin/ext/workspace/sync/pull` 与 `POST /admin/ext/workspace/sync/push` 两条批同步端点，不额外重复维护 15 条桌面端与管理后台均不消费的常规单条 REST CRUD 接口。
  2. **条目级部分成功与非对称冲突仲裁**：`sync/push` 单批上限 `100` 条，逐条独立仲裁不因单条冲突回滚同批其余合法写入：
     - **长文本便签（`ext_ws_note`）**：更新与删除均严格校验 `baseVersion == db.version`；若远端版本已推进或远端已被删除（墓碑行），一律拒绝覆写并单条返回 `CONFLICT` + 最新远端快照（含 `serverDeleted` 标记），由客户端零丢字自动生成「冲突副本」；
     - **轻量条目（`ext_ws_todo`、`ext_ws_snippet`）**：采用基于客户端修改时间戳的 LWW（`clientUpdatedAt >= server.clientUpdatedAt` 胜出，旧端提交返 `STALE_IGNORED` + 远端新态），并确立**墓碑优先于过期编辑**原则，防止已删除的待办或文本片段被离线旧设备僵尸复活。
  3. **个人配额护栏与离职物理清理**：通过 `SolidExtWorkspaceProperties` 约束单用户活跃条数上限（默认便签 `500`、待办 `1000`、片段 `500`）与正文/标签长度上限；监听 `UserDeletedEvent` 自动物理清理离职用户在 4 张工作空间表下的全部个人私有数据。

### 2.4 脱敏同事通讯录透出与 6 源虚拟线程有界并发聚合检索

- **决策**：
  1. **脱敏同事通讯录端点**：委托 `Spec 13A` 已在 `system-api` 落地的 `RemoteRecipientService`（`listActiveDeptOptions`、`pageColleagueDirectory`、`getColleagueCard`），通过 `/admin/ext/workspace/directory/**` 向全员只读透出归属租户在职未删同事卡片（联系字段已在系统服务层强制脱敏，零明文 PII 流出）。
  2. **增补 `COLLEAGUE` 类别与 6 源虚拟线程并发聚合**：在 `common` `SolidGlobalSearchCategories` 增补 `COLLEAGUE` 常量（仍不实现 `IBaseEnum`），由 `ext-workspace` 同时注册 `COLLEAGUE`（`order = 5`）与 `WORKSPACE`（`order = 50`）两项 `SolidGlobalSearchProvider`，与 `Spec 13A` 的 4 项提供者（`NOTICE:10`、`WORKFLOW:20`、`FILE:30`、`DOCUMENT:40`）组成完整 6 源命令面板检索矩阵。
  3. **上下文快照隔离与单源硬超时降级**：`GET /admin/ext/workspace/search` 在请求线程预先采集不可变 `SolidGlobalSearchContext` / `SolidGlobalSearchQuery` 快照，再通过 Java 21 虚拟线程并发派发至各就绪提供者，单源硬超时 **`1500ms`**；单源超时或抛出异常仅记录 `WARN` 并在响应 `degradedCategories` 列表标注，绝不阻断其余分类结果返回。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **租户套餐门控策略** | 维持 `isTenantPackageGated = true` 并在 `69000` 写入 1 条侧边栏不可见的虚拟能力菜单 | 在角色/套餐树中引入无管理页面的虚拟菜单节点会增加菜单管理与权限配置心智负担；设为 `false` 与 `ext-desktop` / `ext-i18n` 一致且零污染菜单树 |
| **增量游标生成机制** | 严格限制 3 张表并以 `(update_time, id)` 复合时间戳作为同步游标 | 跨节点系统时钟回拨与并发事务提交可见性空洞会导致客户端永久漏拉记录；3 张表各自维护独立游标也会增加客户端同步状态机复杂度 |
| **离线主键模型** | 放弃 64 位雪花主键，直接用客户端 `UUID` 字符串作为数据库主键 | 违背 `contracts.md` 全局雪花 `BIGINT` 主键契约，且破坏 `BaseFullEntity` / `BaseLogicEntity` 的 `delval = "id"` 长整型防软删唯一键机制 |
| **便签冲突处理** | 全量 3 类实体均采用静默 LWW 覆盖 | 长文本 Markdown 便签离线多端编辑极易导致大段手写内容无声覆盖丢失，必须坚持冲突拒写 + 客户端冲突副本兜底 |
| **工作空间接口暴露** | 除 `sync/{pull,push}` 外额外提供 15 条常规单条 CRUD REST 接口 | 桌面端全程 Local-First 读写本机 `rusqlite` 且后台无管理页，额外维护两套写入口只会制造游标与冲突语义分叉 |

---

## 4. 关联后果与约束

1. **跨模块最小增量与配额冻结**：`ateng-solid-common` 仅在 `SolidGlobalSearchCategories` 增补 `COLLEAGUE` 常量；新建单模块 `ateng-solid-ext-workspace`（双态同源挂 `bootstrap` 与 `cloud-system`），独占双库 Flyway `ext_workspace`（顺位 `290`，3+1 表：`ext_ws_{note,todo,snippet}` 与 `ext_ws_sync_cursor`）、零 `sys_menu` 种子（保留号段 `69000 ~ 69999`）与业务错误码段 `130000 ~ 130999`（实际 `130001 ~ 130008`）。
2. **网关、架构守卫与脱壳清册**：Cloud 网关在 `# === EXT:WORKSPACE_CFG:START/END ===` 围栏内同步三源路由 `solid-ext-workspace`（`/admin/ext/workspace/**`，`30s`）；`ArchitectureGuardTest` 增补 `ext-workspace` 跨扩展独立、非 Web 核心包零 Servlet 及 `/admin/ext/workspace/**` 严禁 `@Anonymous` 规则；同步登记至 `scripts/customize/extensions-manifest.mjs`（零双轨管理端页面目录）。
3. **跨文档一致性**：第五阶段总蓝图（`phase5-desktop-blueprint.md`）同步注记 `ext-workspace` 的 `isTenantPackageGated = false` 与 `ext_ws_sync_cursor` 游标表校准，确保蓝图、ADR 与 `Spec 13B` 唯一真源 100% 对齐。
