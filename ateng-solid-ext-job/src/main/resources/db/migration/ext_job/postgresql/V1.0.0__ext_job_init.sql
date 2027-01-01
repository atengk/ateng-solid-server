-- ============================================================================
-- ateng-solid-ext-job 分布式任务调度中心扩展初始化脚本（PostgreSQL · V1.0.0）
-- 架构约定（ADR-0033）：
--   1. 外置独立 ateng-job-server 承载调度持久层，本模块零新增业务表；
--   2. 仅幂等写入确定性菜单与按钮权限种子 71000 ~ 71006（号段 71000 ~ 71999）；
--   3. 全部标记 platform_only = 0 纳入租户套餐门控（后端 BFF 对 ext:job:tenant:admin 二次硬锁平台租户 0）。
-- ============================================================================

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 71000, 2000, 'C', '任务调度中心', 'ExtJob', '/ext/job', 'ext/job/index', NULL, 'ext:job:read', 'Operation',
       6, 0, 0, 1, 0, 0,
       'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 71000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 71001, 71000, 'F', '调度只读', NULL, NULL, NULL, NULL, 'ext:job:read', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 71001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 71002, 71000, 'F', '日志查看', NULL, NULL, NULL, NULL, 'ext:job:log:read', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 71002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 71003, 71000, 'F', '定义编辑', NULL, NULL, NULL, NULL, 'ext:job:definition:write', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 71003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 71004, 71000, 'F', '手动触发', NULL, NULL, NULL, NULL, 'ext:job:execution:trigger', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 71004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 71005, 71000, 'F', '中止执行', NULL, NULL, NULL, NULL, 'ext:job:execution:cancel', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 71005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 71006, 71000, 'F', '跨租户管理', NULL, NULL, NULL, NULL, 'ext:job:tenant:admin', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2027-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 71006);
