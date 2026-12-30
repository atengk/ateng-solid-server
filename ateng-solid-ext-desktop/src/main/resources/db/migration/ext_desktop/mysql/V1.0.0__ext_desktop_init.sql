-- ============================================================================
-- ateng-solid-ext-desktop 跨平台桌面端发版与终端治理初始化脚本（MySQL 8.x · V1.0.0）
-- 独占 2 表：
--   1. ext_desktop_release：平台全局桌面版本发布表（无 tenant_id，按单行一产物建模）
--   2. ext_desktop_device ：租户隔离桌面终端信任台账表（无软删审计表，按 (tenant_id, user_id, device_id) 隔离）
-- 确定性菜单种子：68000 ~ 68204（版本发布 platform_only=1，终端治理 platform_only=0）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_desktop_release (
    id                    BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    channel               VARCHAR(16)   NOT NULL COMMENT '发布通道（stable / beta）',
    target                VARCHAR(16)   NOT NULL COMMENT '目标系统（windows / darwin / linux）',
    arch                  VARCHAR(16)   NOT NULL COMMENT '目标架构（x86_64 / aarch64）',
    version               VARCHAR(32)   NOT NULL COMMENT 'SemVer 2.0 版本号（如 1.2.0）',
    min_supported_version VARCHAR(32)   NULL COMMENT '可选最低兼容 SemVer 2.0 版本号（小于此版本触发强制更新）',
    download_url          VARCHAR(1024) NOT NULL COMMENT '安装包外部 HTTPS 下载地址',
    signature             TEXT          NOT NULL COMMENT 'Tauri Ed25519 minisign Base64 签名文本',
    release_notes         TEXT          NULL COMMENT '版本更新日志说明',
    status                TINYINT       NOT NULL DEFAULT 1 COMMENT '发布状态（0已发布 1草稿或下线）',
    publish_time          DATETIME      NULL COMMENT '最近发布时间',
    remark                VARCHAR(255)  NULL COMMENT '内部备注说明',
    create_by             VARCHAR(64)   NULL COMMENT '创建人',
    create_time           DATETIME      NULL COMMENT '创建时间',
    update_by             VARCHAR(64)   NULL COMMENT '更新人',
    update_time           DATETIME      NULL COMMENT '更新时间',
    deleted               BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_dt_rel_tuple_deleted (channel, target, arch, version, deleted),
    KEY idx_ext_dt_rel_lookup (channel, target, arch, status, publish_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台全局桌面端版本发布与 Tauri 签名更新清单表';

CREATE TABLE IF NOT EXISTS ext_desktop_device (
    id                  BIGINT       NOT NULL COMMENT '主键ID（雪花ID，对外即 deviceRecordId）',
    tenant_id           BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    user_id             BIGINT       NOT NULL COMMENT '关联内部员工 sys_user 主键ID',
    username            VARCHAR(64)  NOT NULL COMMENT '员工登录账号冗余快照（便于检索与离职后回显）',
    device_id           VARCHAR(64)  NOT NULL COMMENT '桌面终端唯一指纹标识（X-Device-Id）',
    device_name         VARCHAR(128) NULL COMMENT '终端主机名或展示别名',
    os_type             VARCHAR(16)  NOT NULL COMMENT '操作系统类型（WINDOWS / MACOS / LINUX）',
    os_version          VARCHAR(64)  NULL COMMENT '操作系统版本摘要',
    arch                VARCHAR(16)  NULL COMMENT 'CPU 架构（x86_64 / aarch64）',
    app_version         VARCHAR(32)  NOT NULL COMMENT '桌面客户端 SemVer 版本号',
    channel             VARCHAR(16)  NOT NULL DEFAULT 'stable' COMMENT '客户端订阅通道（stable / beta）',
    device_secret_enc   VARCHAR(512) NULL COMMENT '防伪对称密钥随机 IV AES 密文（StrictEncrypt，恢复信任置空待重签）',
    trust_status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT '终端信任状态（ACTIVE / REVOKED / WIPE_PENDING / WIPED）',
    last_ip             VARCHAR(64)  NULL COMMENT '最近心跳来源客户端 IP',
    last_heartbeat_time DATETIME     NOT NULL COMMENT '最近一次有效心跳时间',
    revoke_reason       VARCHAR(255) NULL COMMENT '吊销或发起远程擦除原因说明',
    revoked_by          VARCHAR(64)  NULL COMMENT '执行吊销操作人',
    revoked_time        DATETIME     NULL COMMENT '执行吊销时间',
    wipe_requested_by   VARCHAR(64)  NULL COMMENT '发起远程擦除操作人',
    wipe_requested_time DATETIME     NULL COMMENT '发起远程擦除时间',
    wiped_at            DATETIME     NULL COMMENT '客户端回执本地离线库销毁完成时间',
    create_by           VARCHAR(64)  NULL COMMENT '创建人',
    create_time         DATETIME     NULL COMMENT '创建时间',
    update_by           VARCHAR(64)  NULL COMMENT '更新人',
    update_time         DATETIME     NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_dt_dev_owner_device (tenant_id, user_id, device_id),
    KEY idx_ext_dt_dev_tenant_status (tenant_id, trust_status, last_heartbeat_time),
    KEY idx_ext_dt_dev_tenant_user (tenant_id, user_id, trust_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='租户隔离内部员工桌面终端信任与远程擦除审计台账表（无软删）';

-- ----------------------------------------------------------------------------
-- ext-desktop 确定性菜单与三段式权限种子（68000 ~ 68204，幂等写入）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68000, 0, 'M', '桌面工作台', 'ExtDesktop', '/ext/desktop', NULL, '/ext/desktop/devices', NULL, 'Monitor',
       80, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68100, 68000, 'C', '版本发布', 'ExtDesktopReleases', '/ext/desktop/releases', 'ext/desktop/releases/index', NULL, 'ext:desktop:release:list', 'Upload',
       1, 0, 0, 1, 0, 1,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68100);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68101, 68100, 'F', '版本查询', NULL, NULL, NULL, NULL, 'ext:desktop:release:list', NULL,
       1, 0, 0, 0, 0, 1,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68101);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68102, 68100, 'F', '新增版本', NULL, NULL, NULL, NULL, 'ext:desktop:release:create', NULL,
       2, 0, 0, 0, 0, 1,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68102);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68103, 68100, 'F', '编辑版本', NULL, NULL, NULL, NULL, 'ext:desktop:release:update', NULL,
       3, 0, 0, 0, 0, 1,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68103);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68104, 68100, 'F', '发布与下线版本', NULL, NULL, NULL, NULL, 'ext:desktop:release:publish', NULL,
       4, 0, 0, 0, 0, 1,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68104);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68105, 68100, 'F', '删除版本', NULL, NULL, NULL, NULL, 'ext:desktop:release:delete', NULL,
       5, 0, 0, 0, 0, 1,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68105);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68200, 68000, 'C', '终端治理', 'ExtDesktopDevices', '/ext/desktop/devices', 'ext/desktop/devices/index', NULL, 'ext:desktop:device:list', 'Laptop',
       2, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68200);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68201, 68200, 'F', '终端查询', NULL, NULL, NULL, NULL, 'ext:desktop:device:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68201);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68202, 68200, 'F', '吊销终端', NULL, NULL, NULL, NULL, 'ext:desktop:device:revoke', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68202);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68203, 68200, 'F', '远程擦除终端', NULL, NULL, NULL, NULL, 'ext:desktop:device:wipe', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68203);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 68204, 68200, 'F', '恢复终端信任', NULL, NULL, NULL, NULL, 'ext:desktop:device:trust', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 68204);
