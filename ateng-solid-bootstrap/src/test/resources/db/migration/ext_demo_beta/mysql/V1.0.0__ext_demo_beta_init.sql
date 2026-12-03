CREATE TABLE ext_demo_beta_record (
    id        BIGINT      NOT NULL COMMENT '主键ID',
    tenant_id BIGINT      NOT NULL DEFAULT 0 COMMENT '租户ID',
    code      VARCHAR(64) NOT NULL COMMENT '单据编码',
    deleted   BIGINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    KEY idx_ext_demo_beta_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Beta示例扩展业务表';

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
) VALUES
    (51000, 0, 'M', 'Beta示例扩展', NULL, '/ext/demo-beta', NULL, '/ext/demo-beta/orders', NULL, 'Tickets',
     102, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (51010, 51000, 'C', 'Beta工单管理', 'ExtDemoBetaOrders', '/ext/demo-beta/orders', 'ext/demo-beta/order/index', NULL, NULL, 'Document',
     1, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (51011, 51010, 'F', 'Beta工单查询', NULL, NULL, NULL, NULL, 'ext:demo-beta:order:list', NULL,
     1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (51012, 51010, 'F', 'Beta工单导出', NULL, NULL, NULL, NULL, 'ext:demo-beta:order:export', NULL,
     2, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (51020, 0, 'M', '扩展中性外层目录', NULL, '/ext-hub-beta-outer', NULL, '/custom-beta-view', NULL, 'Folder',
     103, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (51021, 51020, 'M', '扩展中性内层目录', NULL, '/ext-hub-beta-inner', NULL, '/custom-beta-view', NULL, 'FolderOpened',
     1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (51022, 51021, 'C', 'Beta聚合视图', 'ExtDemoBetaHub', '/custom-beta-view', 'ext/demo-beta/hub/index', NULL, NULL, 'Grid',
     1, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (51023, 51022, 'F', 'Beta聚合查询', NULL, NULL, NULL, NULL, 'ext:demo-beta:hub:query', NULL,
     1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (51030, 1100, 'F', 'Beta用户同步按钮', NULL, NULL, NULL, NULL, 'ext:demo-beta:user-addon:sync', NULL,
     99, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (51040, 2000, 'C', 'Beta基础配置扩展', 'ExtDemoBetaConfig', '/ext/demo-beta/config', 'ext/demo-beta/config/index', NULL, NULL, 'Setting',
     99, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0);
