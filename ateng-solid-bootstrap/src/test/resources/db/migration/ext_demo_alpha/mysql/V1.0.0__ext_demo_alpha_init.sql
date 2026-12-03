CREATE TABLE ext_demo_alpha_item (
    id        BIGINT      NOT NULL COMMENT '主键ID',
    tenant_id BIGINT      NOT NULL DEFAULT 0 COMMENT '租户ID',
    title     VARCHAR(64) NOT NULL COMMENT '条目标题',
    deleted   BIGINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    KEY idx_ext_demo_alpha_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Alpha示例扩展业务表';

CREATE TABLE ext_demo_global_meta (
    id         BIGINT       NOT NULL COMMENT '主键ID',
    meta_key   VARCHAR(64)  NOT NULL COMMENT '全局配置键',
    meta_value VARCHAR(128) NULL COMMENT '全局配置值',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_demo_global_meta_key (meta_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='无租户列全局元数据表';

INSERT INTO ext_demo_global_meta (id, meta_key, meta_value)
VALUES (1, 'alpha.version', '1.0.0');

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
) VALUES
    (50000, 0, 'M', 'Alpha示例扩展', NULL, '/ext/demo-alpha', NULL, '/ext/demo-alpha/items', NULL, 'Box',
     101, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (50010, 50000, 'C', 'Alpha示例列表', 'ExtDemoAlphaItems', '/ext/demo-alpha/items', 'ext/demo-alpha/item/index', NULL, NULL, 'List',
     1, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0),
    (50011, 50010, 'F', 'Alpha查询', NULL, NULL, NULL, NULL, 'ext:demo-alpha:item:list', NULL,
     1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0);
