# ateng-solid-ext-audit-diff

字段级数据变更 Diff 审计可插拔扩展上下文（`extensionId = "audit-diff"`，菜单根节点 ID `60000` 与只读权限 `60001`，独占业务错误码段 `121001 ~ 121006`）。同源装配至 `ateng-solid-bootstrap`（单体）与 `ateng-solid-cloud-system`（微服务系统壳），对内实现 `ateng-solid-common` 声明的 `AuditDiffService` SPI 并桥接 `ateng-boot-audit-diff` 引擎，停用时通过 `ExtAuditDiffEnvironmentPostProcessor` 自动同步关闭底座引擎并零开销退避至 `NoopAuditDiffService`。

## Language

**显式对象级 Diff (Explicit Object-Level Diff)**：由领域写服务主动判断开关激活后，显式上报改前/改后结构化字段与聚合集合快照计算变更的声明式审计模型。
_Avoid_: MyBatis 底层 SQL 拦截 `@AuditChange` 自动回查、在核心 Entity 上硬加底层引擎注解或改写 `sys_oper_log` 表结构

**落盘保真与出参归并 (Persisted Fidelity vs Response Grouping)**：在单表 `ext_audit_diff.diff_items_json` 中原始持久化底层引擎生成的结构化变更条项，而在详情查询响应中按字段路径将集合增删条项合并为单行 `addedItems` / `removedItems` 芯片集合，并对受保护字段纵深置空原始值的分层契约。
_Avoid_: 前端双端各自重复分组计算或直接暴露加密字段原始值

**永久不可逆三道防线 (Permanent Irreversible Three-Line Defense)**：针对个人联系 PII 掩码（`MASKED`）、口令/加密列占位熔断（`ENCRYPTED` ➔ `***[ENCRYPTED_CHANGED]`）与动态系统参数关键字遮蔽（`REDACTED` ➔ `***[PROTECTED]`）执行的永久单向保护机制，对包括平台超级管理员在内的任何角色不提供明文回看入口。
_Avoid_: 审计表存明文口令/密文/AES 散列、在日志表保留未脱敏默认初始密码、或给超管开明文查看后门

**同步上下文译文双存 (Synchronous Contextual Snapshot Label)**：在变更计算瞬间同步解析并同时留存原始编码/主键与可读名称（其中重名菜单按钮按 `父菜单 / 菜单名 [perms]` 格式保留父级与权限上下文）的历史溯源策略，防止关联对象改名或删除后历史记录退化为孤儿编码。
_Avoid_: 仅存数字主键依赖前端动态反查字典、把 19 位雪花 ID 混入前端展示芯片、或只存孤立按钮名 `新增`/`删除`

**套餐门控与全量留痕正交 (Package-Gated Visibility vs Global Retention)**：在开启多租户时，依据租户套餐决定管理端菜单与操作日志详情壳位是否向租户界面开放展示（`isTenantPackageGated() = true`），而全局启用扩展期间所有租户的治理写操作照常留痕以支撑观察态排障与升级回溯的隔离原则。
_Avoid_: 写操作每笔额外查套餐裁撤留痕或未获套餐授权的租户界面暴露审计入口

**静默双门控 Trace 闭环 (Silently Gated Bidirectional Trace Loop)**：操作日志详情抽屉核心壳位 `'oper-log-detail'` 仅在扩展启用、持有只读审计权限且追踪号非空时静默按 Query 参数 `?traceId=` 拉取并折叠展示，同时独立审计详情支持一键跳回操作日志按同追踪号排查的双向溯源交互。
_Avoid_: 无审计权限时发请求触发 `403` 提示、用路径参数传含冒号的追踪号，或全量平铺数十条变更撑爆操作日志抽屉

---

## Boundaries

- **向内允许依赖**：仅允许依赖 `ateng-solid-common`、`ateng-solid-system-api`、`ateng-boot-audit-diff`、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-satoken` 与可选 `ateng-boot-flyway`、`ateng-boot-redis`。
- **绝对禁止依赖**：严禁依赖 `ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-cloud-*`、其他任何 `ateng-solid-ext-*` 模块、Dubbo 与 Sentinel。
- **包隔离与多租户红线**：仅 `controller` 包允许接触 Web/Servlet 边界（`engine` / `service` / `scheduler` / `guard` 严禁依赖 `jakarta.servlet`）；全部核心写/查路径零 Redis 依赖，仅在 `retention-days > 0` 时启用分布式清理锁与生产期 Redis 存在性校验；严禁向 `TenantIgnoreTableProvider` 注册受行级租户隔离的 `ext_audit_diff`。
