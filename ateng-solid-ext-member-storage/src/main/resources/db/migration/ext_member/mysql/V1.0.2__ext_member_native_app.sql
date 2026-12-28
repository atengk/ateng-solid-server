-- ============================================================================
-- ext-member 原生 App 最小增量 MySQL 迁移脚本 (V1.0.2)
-- 1. ext_member_identity 增补严格加密 revoke_token 列（仅存 Apple refresh_token，严禁存微信 session_key）
-- 2. 新建 ext_member_app_version 三态版本发布表及防软删唯一/检索索引
-- 3. 幂等写入 66300 ~ 66304 版本发布确定性菜单与按钮权限种子（platform_only=0）
-- ============================================================================

ALTER TABLE ext_member_identity
    ADD COLUMN revoke_token VARCHAR(1024) NULL COMMENT 'Apple注销吊销专用加密刷新令牌（严禁存微信session_key）';

CREATE TABLE IF NOT EXISTS ext_member_app_version (
    id                 BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id          BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID（独立品牌取归属租户，聚合态固定0）',
    platform           VARCHAR(16)   NOT NULL COMMENT '运行平台（ANDROID / IOS）',
    version_name       VARCHAR(32)   NOT NULL COMMENT '展示版本号（如 1.2.0）',
    version_code       INT           NOT NULL COMMENT '正整数构建号（递增比较基线）',
    min_supported_code INT           NOT NULL COMMENT '最低兼容构建号（<= version_code）',
    update_log         VARCHAR(1000) NULL COMMENT '更新日志说明',
    download_url       VARCHAR(512)  NOT NULL COMMENT '商店或合规下载外链（仅限 https / itms-apps / market）',
    status             TINYINT       NOT NULL DEFAULT 1 COMMENT '状态（0已发布 1草稿或下线）',
    publish_time       DATETIME      NULL COMMENT '最近发布时间',
    remark             VARCHAR(500)  NULL COMMENT '内部备注说明',
    create_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time        DATETIME      NOT NULL COMMENT '创建时间',
    update_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time        DATETIME      NOT NULL COMMENT '更新时间',
    deleted            BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mem_ver_plat_code_del (tenant_id, platform, version_code, deleted),
    KEY idx_ext_mem_ver_tenant_plat_st (tenant_id, platform, status, version_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='C端原生App三态版本发布表';

-- ----------------------------------------------------------------------------
-- ext-member 版本发布确定性菜单与按钮权限种子（66300 ~ 66304，全量 platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66300, 66000, 'C', '版本发布', 'ExtMemberVersions', '/ext/member/versions', 'ext/member/versions/index', NULL, 'ext:member:version:list', 'UploadFilled',
       3, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66300);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66301, 66300, 'F', '新增版本', NULL, NULL, NULL, NULL, 'ext:member:version:create', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66301);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66302, 66300, 'F', '编辑版本', NULL, NULL, NULL, NULL, 'ext:member:version:update', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66302);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66303, 66300, 'F', '删除版本', NULL, NULL, NULL, NULL, 'ext:member:version:delete', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66303);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66304, 66300, 'F', '发布与下线版本', NULL, NULL, NULL, NULL, 'ext:member:version:publish', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66304);
