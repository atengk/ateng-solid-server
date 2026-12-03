CREATE TABLE ext_demo_alpha_item (
    id        BIGINT      NOT NULL,
    tenant_id BIGINT      NOT NULL DEFAULT 0,
    title     VARCHAR(64) NOT NULL,
    deleted   BIGINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE INDEX idx_ext_demo_alpha_tenant ON ext_demo_alpha_item (tenant_id);
COMMENT ON TABLE ext_demo_alpha_item IS 'Alpha示例扩展业务表';

CREATE TABLE ext_demo_global_meta (
    id         BIGINT       NOT NULL,
    meta_key   VARCHAR(64)  NOT NULL,
    meta_value VARCHAR(128) NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_ext_demo_global_meta_key ON ext_demo_global_meta (meta_key);
COMMENT ON TABLE ext_demo_global_meta IS '无租户列全局元数据表';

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
