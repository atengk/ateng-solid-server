# ADR-0021: 字段级数据变更 Diff 审计扩展 (`ext-audit-diff`) 架构与脱敏隔离决策

- **状态**：`Accepted`
- **日期**：`2026-12-15`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system`、`ateng-solid-ext-audit-diff`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0007（列表脱敏与详情真明文）](../../../docs/adr/0007-api-list-masking-and-detail-plaintext-contract.md) · [根仓 ADR-0008（脚手架裁剪与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P1) 总蓝图](../../../docs/specs/phase2-wave3-p1-extensions-blueprint.md) · [`Spec 9B` 详细实施规格](../../../docs/specs/phase2-wave3-spec9b-audit-diff.md) · [P1-3 字段级变更 Diff 审计三底座调研](../../../docs/specs/_research/phase2-wave3-p1-audit-diff-foundations.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#246`（Spec 9B）](https://github.com/atengk/ateng-solid/issues/246) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`#231`](https://github.com/atengk/ateng-solid/issues/231) · [`#235`](https://github.com/atengk/ateng-solid/issues/235) · [`#237`](https://github.com/atengk/ateng-solid/issues/237) · [`atengk/ateng-boot#1234` (`B63`)](https://github.com/atengk/ateng-boot/issues/1234) · [`#1240` (`B69`)](https://github.com/atengk/ateng-boot/issues/1240) · [`atengk/ateng-cloud#221` (`C20`)](https://github.com/atengk/ateng-cloud/issues/221) · [`atengk/ateng-ui#405` (`U34`)](https://github.com/atengk/ateng-ui/issues/405)

---

## 1. 背景与难以逆转的约束

在推进 Wave 3 (P1) 第二项扩展 **`ext-audit-diff`**（路线 A 显式对象级字段变更 Diff 审计）时，经对 `ateng-boot-audit-diff`、`ateng-boot-mybatis-plus` 既有 `@AuditChange`、`ateng-solid-system` 8 大核心治理域、`ateng-solid-auth` 个人中心及双轨 `OperLogDetailDrawer` 的一手源码核查，识别出五项难以逆转的结构性约束：

1. **物理裁剪与 ArchUnit 规则 18 约束下的零注解跨模块边界**：`ateng-boot-audit-diff`（`[B63]`）随 `ext-audit-diff` 在 `customize.sh --mode full` 下同步物理裁剪，因此 `ateng-solid-common` 与 `ateng-solid-system` 绝不能编译依赖 `ateng-boot-audit-diff`（无法在 `SysUser`、`SysRole` 等实体上直接标注 `@DiffObject`/`@DiffField`）；同时 `ext-audit-diff` 受 `ArchitectureGuardTest` 规则 18 约束不得依赖 `system` 实现，且按 [`ADR-0007`](../../../docs/adr/0007-api-list-masking-and-detail-plaintext-contract.md) 不能在持久层 Entity 上添加 `@FieldSensitive` 干扰编辑详情明文回显。
2. **底座拆条模型与前端单行芯片模型的契约差异**：`ateng-boot-audit-diff` 对无序集合（如 `roleIds`/`menuIds`/`postIds`）默认按元素拆条产出多条同 `fieldPath` 的 `AuditDiffItem`，且动作枚举为 `DiffChangeType`（`ADDED`/`MODIFIED`/`REMOVED`），保护级别正交独立于 `protectionMode`（`NONE`/`MASKED`/`ENCRYPTED`/`REDACTED`）；而 `@atengk/element-plus` 已落地的 `<AtengFieldDiffTable>`（`[U34]`）及 VBen 对称表格采用单字段一行展示，以 `addedItems`/`removedItems` 渲染芯片数组，并采用 `'ADDED' | 'UPDATED' | 'REMOVED' | 'UNCHANGED' | 'REDACTED'` + `masked?: boolean`。
3. **个人中心跨服落盘与登录态静默升级的泄漏/误报风险**：`ProfileController`（修改资料、换头像、改密码）的数据库写入全部经 `RemoteUserServiceImpl` 落在 `ateng-solid-system`。当平台 `super_admin`（`ownerTenantId = 0`）在跨租户观察态（`X-Tenant-Id = T`）修改个人资料或密码时，若按工作租户 `T` 落盘审计记录，会导致普通租户 `T` 的审计员看见平台超管本人账号变更；同时登录态存在 `PasswordAuthGrantHandler ➔ RemoteUserServiceImpl#upgradePasswordHash` 静默算法升级，不能误报为用户主动改密。
4. **万级导入与隐式级联写路径引发的审计风暴与低信噪比噪声**：`SysUser` 同步/异步 Excel 批量导入（`Spec 9A` 最高 10 万行）与 4 类隐式级联操作（`createTenant` 初始化 6 张表、`updatePackage`/换套餐级联裁剪租户角色菜单、`SysMenu` 收紧 `platformOnly` 级联子树与解绑非平台关联、`SysDept` 换父级级联更新子孙 `ancestors`、`SysDictData` 设默认项清除同组其他默认标志）若逐行展开落盘，将制造海量写库风暴并淹没真实治理意图。
5. **双轨 `OperLogDetailDrawer`（`720px`）挂载第 6 壳位 `'oper-log-detail'` 的越权静默与挤压问题**：持有 `system:oper-log:list` 的账号未必拥有 `ext:audit-diff:list`，若抽屉无条件发请求会触发 `403` 干扰弹窗；且单次批量删除或修改共享同一 `traceId` 产生 `1:N`（如 50 条）Diff 记录时，在 `720px` 抽屉内全量平铺展开将严重挤压操作日志详情页阅读体验。

---

## 2. 核心架构决策

### 2.1 纯 Java 声明式 `common/spi/audit` 边界、单模块装配与单开关联动

- **决策**：
  1. **纯 Java 声明式 `AuditDiffService` SPI**：在 `ateng-solid-common` `io.github.atengk.solid.common.spi.audit` 包下定义零 `ateng-boot-audit-diff`、零 ORM、零 Web 依赖的纯 Java 契约 `AuditDiffService`（提供 `default boolean isEnabled() { return false; }`、`record(AuditDiffCommand)` 以及底层 `recordObjectDiff(...)` 供简单 POJO 或二开模块复用）、`NoopAuditDiffService` 及 `@ConditionalOnMissingBean` 的 `AuditDiffCommonAutoConfiguration`。核心 `system` 写路径前先判断 `if (auditDiffService.isEnabled())`，停用或物理裁剪时做到零快照构造、零关联标签查表、零反射与数据库开销；SPI 若存在辅助枚举，刻意**不实现 `IBaseEnum`** 防污染内核 `/admin/system/enums`。
  2. **结构化指令携带显式安全与译文元数据**：`AuditDiffCommand` 承载 `bizType`、`bizName`、`bizId`、`bizLabel`、`operateType`（复用 `OperateTypeEnum`）、`tenantIdOverride` 与 `extra`，通过不可变明细清单：
     - `AuditDiffFieldSpec`：显式声明 `fieldName`、`fieldLabel`、`oldValue`、`newValue`、`sensitiveType`（复用 `ateng-boot-core` `SensitiveType`）、`encrypted`、`dictType`、`enumClass`、`oldDisplayValue`、`newDisplayValue`、`order`；
     - `AuditDiffCollectionSpec`：声明 `fieldName`、`fieldLabel`、`oldItems`、`newItems`（每项同时携带 `rawValue` 与同步解析译文）及 `order`。
     由 `ateng-solid-ext-audit-diff` 实现类统一委托 `ateng-boot-audit-diff` 的 `AuditDiffTemplate` / `AuditDiffBuilder` 完成高精度/时区判等、三道安全防线仲裁、批量字典翻译、三级防爆截断、`DefaultDiffSummaryFormatter` 摘要生成及 `TransactionSynchronization#afterCommit` + `AsyncContext.wrap` 异步落盘。
  3. **纯单模块同源装配与单开关联动**：因 `ProfileController` 写库最终全部经 `RemoteUserServiceImpl` 落盘在 `ateng-solid-system`，`ateng-solid-ext-audit-diff` 保持纯单模块（仅挂载至 `bootstrap` 与 `ateng-solid-cloud-system`，零 `-api`、零 `cloud-auth`、`requiresExtensions: []`）。新增 `ExtAuditDiffEnvironmentPostProcessor`，未显式覆盖时自动将 `ateng.boot.audit-diff.enabled` 推导对齐 `ateng.solid.ext.audit-diff.enabled`（默认 `false`），并锁定默认 `after-commit=true`、`async=true`、`record-when-unchanged=false`。

### 2.2 落盘保真、出参归并的 Diff 明细契约与 `ext_audit_diff` 单表模型

- **决策**：
  1. **独立双库 Flyway 与只读单表模型**：配置独立 Flyway（`ExtensionFlywayConventions`：`ext_audit_diff`，顺位 `200`，历史表 `flyway_schema_history_ext_audit_diff` 自动免租户），独占只读单表 **`ext_audit_diff`**（继承 `BaseIdEntity` + `TenantAware<Long>`，无软删、无乐观锁；`trace_id VARCHAR(64)` 允许为 `NULL` 并建立非唯一组合索引 `idx_ext_diff_tenant_trace (tenant_id, trace_id)`，兼容 `1:0`/`1:N`/`0:1` 弱关联；`diff_items_json` 采用 MySQL `MEDIUMTEXT` / PostgreSQL `TEXT`）。
  2. **增设 `biz_label` 与对齐整型 `operate_type`**：在 `ext_audit_diff` 显式增设 **`biz_label VARCHAR(128)`**，同步固化变更瞬间的业务对象可读名（如 `zhangsan (张三)`、`研发部`、`sys.user.initPassword`），避免管理列表满屏 19 位雪花 ID 并支撑关键词搜索；**`operate_type`** 采用与 `sys_oper_log` 完全一致的 `SMALLINT` 整型编码（对应 `OperateTypeEnum`），使双轨前端直接复用现有 `/admin/system/enums` 的 `operateType` 静态枚举与标签样式。
  3. **落盘保真、出参归并、前端薄映射**：`ext_audit_diff.diff_items_json` 直接持久化 `ateng-boot-audit-diff` 原生 `List<AuditDiffItem>` JSON；后端查询详情接口返回的 `AuditDiffItemVO` **在服务端统一把同 `fieldPath` 的集合增删条目归并为单行**（填充 `addedItems` / `removedItems` 芯片数组），保留正交的 `changeType`（`ADDED`/`MODIFIED`/`REMOVED`）与 `protectionMode`（`NONE`/`MASKED`/`ENCRYPTED`/`REDACTED`）以及派生布尔位 `masked`（`protectionMode != NONE`），并对 `ENCRYPTED` / `REDACTED` 强制置空 `oldRawValue`/`newRawValue` 纵深防泄；双轨前端仅做极薄适配（`MODIFIED ➔ UPDATED`，`ENCRYPTED`/`REDACTED` 映射保护变更标签并置 `masked: true` 禁复制）。

### 2.3 三道永久不可逆敏感防线与同步译文固化（含重名菜单上下文）

- **决策**：
  1. **三道防线落盘脱敏且永久不可逆**：
     - 防线 1（PII）：`SysUser` 与 `SysDept` 上仅标注 `@FieldEncrypt` 而未标 `@FieldSensitive` 的 `phone`、`email`，由业务核通过 `AuditDiffFieldSpec` 显式指定 `SensitiveType.MOBILE_PHONE` / `SensitiveType.EMAIL` 委托 `DesensitizeUtil` 落盘掩码变化；
     - 防线 2（口令/密钥）：`SysUser.password`（含创建、重置、个人改密）与 `encrypted = true` 字段变化一律熔断为 `***[ENCRYPTED_CHANGED]`，严禁落盘明文、密文或 PBKDF2 散列；
     - 防线 3（动态系统参数）：在 `ext-audit-diff` 内置 `SysConfig` 专用 `DiffFieldRedactor`，针对 `sys.user.initPassword`、配置键分段词尾命中高敏词（`password`/`pwd`/`secret`/`token`/`key`/`private`/`credential`/`salt`，豁免 `count`/`time`/`enabled`/`length`/`expire`/`mode`/`flag` 等非敏词尾）及可配清单 `ateng.solid.ext.audit-diff.redacted-config-keys`，强制将 `configValue` 遮蔽为 `***[PROTECTED]`。
     所有 `MASKED`/`ENCRYPTED`/`REDACTED` 审计记录**对全部角色（含 `super_admin`）永久不可逆**，绝不提供明文查看后门。
  2. **同步译文格式规范**：审计发生瞬间同步解析枚举/字典/部门/角色/岗位/菜单名称并双存（原始编码/ID 留存 `rawValue`，不将 19 位雪花 ID 拼进展示芯片）。针对 `sys_menu` 按钮重名歧义，角色/套餐 `menuIds` 与菜单 `parentId` 在存在权限码时固化为 **`父菜单 / 菜单名 [perms]`**（如 `用户管理 / 新增 [system:user:create]`），无权限码时固化为 **`父菜单 / 菜单名`**（顶级节点记 `菜单名`）。

### 2.4 8 大治理域精细边界：10 项 `bizType`、个人中心隔离、高扇出导入与隐式级联收敛

- **决策**：
  1. **锁定 10 项标准 `bizType` 词典**：`sys_user`（用户）、`sys_role`（角色）、`sys_menu`（菜单）、`sys_dept`（部门）、`sys_post`（岗位）、`sys_tenant`（租户）、`sys_tenant_package`（租户套餐）、`sys_config`（系统参数）、`sys_dict_type`（字典类型）、`sys_dict_data`（字典数据），通过扩展专属 `GET /admin/ext/audit-diff/biz-types` 暴露。
  2. **个人中心强归属 `ownerTenantId` 与跳过静默哈希升级**：`ProfileController` 转调 `RemoteUserServiceImpl` 的 `updatePersonalProfile`、`uploadAvatar` 与 `updatePassword` 纳入 `sys_user` 审计（改密仅记 `password ➔ ***[ENCRYPTED_CHANGED]`），**强制写入被改用户自身 `ownerTenantId`**（防止平台超管在跨租户观察态修改本人资料被租户 `T` 审计员窥视；此时租户 `T` 侧操作日志抽屉查无 Diff 返回空数组属合法 `1:0`）；登录期 `upgradePasswordHash` 静默算法升级严格跳过不审计。
  3. **只审显式治理意图，严禁审计风暴**：
     - 同步（`<= 500` 行）及异步（`Spec 9A`）Excel 批量用户导入**不逐行写入 `ext_audit_diff`**；
     - 管理台显式发起的批量删除、批量状态变更按目标 `bizId` 拆为 `N` 条共享同一 `traceId` 的记录；
     - `createTenant` 仅记 1 条 `sys_tenant`（`INSERT`、`tenant_id = 0`、严禁记录 `adminPassword`），不展开内部初始化的默认部门、角色与初始超管；
     - `updatePackage`/换套餐缩容、`SysMenu` 收紧 `platformOnly` 级联子树与解绑、`SysDept` 换父级级联更新子孙 `ancestors`（且不记录底层 `ancestors` 字符串，聚焦带译文的 `parentId`）、`SysDictData` 设 `isDefault=1` 清除同组默认项均仅记录主编辑实体 1 条 Diff。

### 2.5 多租户读写隔离、套餐门控与全量留痕正交、休眠菜单零泄漏及清理/种子/错误码

- **决策**：
  1. **读写租户一致边界**：5 类平台共享表（`sys_tenant`、`sys_tenant_package`、`sys_menu`、`sys_dict_type`、`sys_dict_data`）强制经 `tenantIdOverride = 0L` 写入 `tenant_id = 0`；5 类租户隔离表写目标实体 `tenant_id`；查询全端点 100% 对齐 `SysLogQueryService` 强锁 `requireEffectiveTenantId()`（无跨租户汇总视角）。
  2. **套餐门控与全量留痕正交**：`SolidExtensionDescriptor#isTenantPackageGated()` 返回 **`true`**，多租户下仅套餐含 `ext:audit-diff` 菜单的租户可见独立菜单与 `'oper-log-detail'` 插槽；但只要全局 `ateng.solid.ext.audit-diff.enabled=true`，**所有租户的 8 大治理域写操作均照常落库留痕**（支撑超管观察态排障与升级套餐无断档回溯，且写链路零额外套餐查库）。
  3. **休眠扩展菜单零误报零泄漏**：`SysRoleService#updateRole` 与 `SysTenantPackageService#updatePackage` 比对 `existingMenuIds` 与合并休眠项 `preservedDisabledIds` 后的 `finalMenuIds`（休眠项自动抵消，既不误报删菜单也不泄漏停用扩展名称），`create`/`delete` 同样过滤停用扩展菜单 ID。
  4. **`prod` 按需 Redis 清理锁与调度**：核心 Diff 计算、异步写库与只读查询全程零 Redis 依赖；每日 `03:50`（`ateng.solid.ext.audit-diff.cleanup-cron`）按 `retention-days`（默认 `180`，`<= 0` 永久保留关闭清理）在 `TenantContextHolder.runWithoutTenant` 下执行 ANSI 两步批 `1000` 物理清理，复用 `StringRedisTemplate` `SET NX + Lua` 锁（`solid:ext:audit-diff:cleanup-lock`，`dev`/`test` 无 Redis 降级单机执行）；在 `prod` 环境仅当 `retention-days > 0` 且缺少 `StringRedisTemplate` 时启动 Fail-Fast（配置 `retention-days <= 0` 时允许零 Redis 启动）。
  5. **菜单种子与极简错误码**：在 `4000 审计安全` 下幂等写入 `60000`（`C` 菜单 `数据变更审计`，`/ext/audit-diff`，`ext/audit-diff/index`，`perms=NULL`，`keep_alive=0`，`platform_only=0`，`sort=4`）+ `60001`（`F` 按钮 `变更审计查询`，`perms='ext:audit-diff:list'`）；`ExtAuditDiffResultCode` 收敛 `121001 ~ 121006`（记录不存在 / 时间范围非法 / 查询参数非法 / TraceId 非法 / 配置非法 / 明细解析失败）。

### 2.6 严格只读四端点、双轨第 6 壳位 `'oper-log-detail'` 与双向 Trace 闭环

- **决策**：
  1. **4 个严格只读端点（全量 `@SaCheckPermission("ext:audit-diff:list")`）**：`GET /admin/ext/audit-diff/page`（分页摘要不含重字段 `items`）、`GET /admin/ext/audit-diff/{id}`（含服务端归并后的 `items`）、`GET /admin/ext/audit-diff/by-trace?traceId=...&limit=20`（使用 Query 参数规避 `traceId` 中允许的 `:` 字符在路径参数下的编码歧义，`limit` `1~50` 返回 `{ traceId, totalCount, truncated, records }`）、`GET /admin/ext/audit-diff/biz-types`；首期无导出接口，且**绝对零手工删改接口**；Cloud 网关新增 `solid-ext-audit-diff`（`/admin/ext/audit-diff/**` ➔ `lb://ateng-solid-cloud-system`，强制登录）。
  2. **双轨第 6 壳位 `'oper-log-detail'` 静默双门控与紧凑折叠**：双轨管理端扩展 `SolidSlotTarget` 新增 `'oper-log-detail'` 并挂载于 `OperLogDetailDrawer`；插槽仅在 `enabledExtensions.includes('audit-diff') && hasPermission('ext:audit-diff:list') && !!detail.traceId` 时发请求（缺权限时静默零渲染、零 `403` 请求）；`720px` 操作日志抽屉内默认使用 **`inline`（紧凑三列）** 并开放切换分列，默认仅展开第 1 条（多条时余项以折叠面板显示 `业务类型 + 对象名 + 变更摘要`），超过 `20` 条上限时提供跳转 `/ext/audit-diff?traceId=...` 入口。
  3. **双向 Trace 闭环与 `1440px` 列宽收敛**：独立页 `/ext/audit-diff` 支持初始 `?traceId=...` 自动回填检索，其 `880px` 详情抽屉默认使用 **`split`（标准四列）**，并在 `traceId` 非空且具备 `system:oper-log:list` 权限时提供一键跳转 `/system/oper-log?traceId=...`（微调双轨 `oper-log/index.vue` 读取初始 `route.query.traceId`）；`1440px` 列宽预算下默认展示 `业务类型`、`业务对象`、`操作类型`、`变更摘要`、`变更项数`、`操作人`、`发生时间`、`操作`，将 `id`/`bizId`/`traceId` 收纳至 `defaultHiddenColumns`。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **Diff 采集架构** | 复用 `ateng-boot-mybatis-plus` `@AuditChange` 或直接在 `SysUser` 等 Entity 上加 `@DiffField`/`@FieldSensitive` | `@AuditChange` 跳过 `INSERT`、无防泄漏脱敏且逐行 N+1 回查；Entity 加 `@DiffField` 违反 `ext-audit-diff` 可裁剪原则，加 `@FieldSensitive` 破坏 `ADR-0007` 编辑详情真明文契约 |
| **集合芯片归并位置** | 服务端原样下发拆条 `AuditDiffItem[]`，由自研端与 VBen 端各自在前端分组归并 | 导致双轨前端重复实现同一套集合归并、敏感原值清空及溢出计算逻辑，易出现双端展示口径漂移；改为落盘保真 + 服务端出参统一归并 |
| **批量与级联范围** | 对同步/异步 Excel 批量用户导入（最高 10 万行）与租户初始化/套餐级联逐行拆写 `ext_audit_diff` | 触发万级异步写库风暴并充斥低价值派生噪声，已有 `sys_oper_log` 与 `ext_async_task` 承载批处理台账 |
| **观察态个人中心归属** | 将平台超管在观察态 `X-Tenant-Id = T` 下修改本人资料的 Diff 写入租户 `T` | 会使租户 `T` 审计员越权看见平台账号 `0` 的个人资料/改密记录；改为强归属 `ownerTenantId` |
| **按 Trace 查询与脱敏回看** | 使用路径参数 `GET /by-trace/{traceId}`，或允许 `super_admin` 查看敏感配置/加密字段历史明文 | `TraceFilter` 允许 `:` 字符易引发路径参数路由歧义；开放明文回看后门将彻底击穿三道安全防线与不可变审计承诺 |
| **Redis 依赖与无权提示** | 无论是否启用自动清理在 `prod` 均强锁 Redis，或在日志抽屉无 `ext:audit-diff:list` 权限时照常发请求/展无权提示 | 写/查本身零 Redis 依赖，仅开启 `retention-days > 0` 定期清理时才需要集群锁；日志抽屉无权时强发请求或弹提示会污染主操作日志体验 |

---

## 4. 关联后果与约束

1. **对共享内核、系统域与网关**：`ateng-solid-common` 新增 `io.github.atengk.solid.common.spi.audit.*` 与 `AuditDiffCommonAutoConfiguration`；`ateng-solid-system` 8 大治理域写服务与 `RemoteUserServiceImpl` 接入 `if (auditDiffService.isEnabled())` 声明式记录；`ateng-solid-cloud-gateway` 与 `deploy/nacos` 新增 `solid-ext-audit-diff` 路由（含 `C20` `traceId` 入站对齐）。
2. **对双轨管理端与 `customize.sh` 裁剪**：双轨 `SolidSlotTarget` 同步扩充至 6 处标准壳位（新增 `'oper-log-detail'`）并微调 `oper-log/index.vue` 读取 `?traceId=`；自研端消费 `[U34]` `<AtengFieldDiffTable>`，VBen 端严守 `ADR-0010` 零 `@atengk/*` 以 `antdv-next` `Table`/`Tag` 1:1 对称自建；`scripts/customize/extensions-manifest.mjs` 与 Compose 围栏纳入 `id: 'audit-diff'`（无新增 `SHARED_FOUNDATION_ASSETS`）。
3. **对底座联调与 `main` 发版门禁**：`Spec 9B` 消费 `ateng-boot` `B63`、`B69`（`1.2.2-SNAPSHOT`）、`ateng-cloud` `C20`（`1.1.2-SNAPSHOT`）与 `ateng-ui` `U34`（本地 Yalc），外部三底座源码维持绝对只读；`dev` 分支允许携带联调产物推进全栈落地，合入 `main` 与正式发版前必须锁回三底座正式版本号。
