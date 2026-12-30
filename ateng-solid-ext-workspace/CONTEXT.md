# ateng-solid-ext-workspace

面向企业内部员工的个人效率工作空间（Local-First 双向增量同步的 Markdown 便签、待办看板、常用文本片段）、全员只读脱敏同事通讯录与多源并发全局聚合检索上下文（错误码段 `130000~130999`，预留空白菜单号段 `69000~69999`，双库 Flyway 顺位 `290`，非租户套餐门控）。

## Language

**客户端幂等键 (Client UID)**:
桌面端离线新建便签、待办或文本片段时生成的稳定唯一标识（`client_uid`），与 `(tenant_id, owner_user_id)` 组成唯一约束，保障弱网超时重试不产生重复脏记录。
_Avoid_: 直接用客户端 UUID 替代 64 位雪花主键

**个人单调同步游标 (Per-User Monotonic Sync Cursor)**:
由 `ext_ws_sync_cursor` 在推送事务内按用户行锁递推的无间隙递增序号（`sync_seq`），作为 3 张工作空间业务表共享的统一增量拉取水位线。
_Avoid_: 依赖跨节点系统时钟的 `update_time` 游标

**同步墓碑 (Sync Tombstone)**:
执行逻辑删除后保留 `sync_seq` 与 `deleted_at` 并由自定义 SQL 绕过 `@TableLogic` 显式下发给其他终端的删除记录，用于确保多设备一致删除且在 LWW 实体中阻断过期编辑复活。
_Avoid_: 物理硬删导致其他离线设备永久残留幽灵数据

**长文本冲突副本 (Note Conflict Copy)**:
长文本 Markdown 便签在服务端检测到 `baseVersion` 不匹配或远端已删墓碑时拒写并返回远端快照，由客户端自动将本机未提交稿另存的零丢字保护副本。
_Avoid_: 对长文本便签执行静默后写覆盖（LWW）
