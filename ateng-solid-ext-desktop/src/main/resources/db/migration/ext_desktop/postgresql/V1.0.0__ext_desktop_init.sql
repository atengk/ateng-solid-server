-- ============================================================================
-- ateng-solid-ext-desktop 跨平台桌面端发版与终端治理初始化脚本（PostgreSQL · V1.0.0）
-- 独占 2 表：
--   1. ext_desktop_release：平台全局桌面版本发布表（无 tenant_id，按单行一产物建模）
--   2. ext_desktop_device ：租户隔离桌面终端信任台账表（无软删审计表，按 (tenant_id, user_id, device_id) 隔离）
-- 确定性菜单种子：68000 ~ 68204（版本发布 platform_only=1，终端治理 platform_only=0）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_desktop_release (
    id                    BIGINT        NOT NULL,
    channel               VARCHAR(16)   NOT NULL,
    target                VARCHAR(16)   NOT NULL,
    arch                  VARCHAR(16)   NOT NULL,
    version               VARCHAR(32)   NOT NULL,
    min_supported_version VARCHAR(32)   NULL,
    download_url          VARCHAR(1024) NOT NULL,
    signature             TEXT          NOT NULL,
    release_notes         TEXT          NULL,
    status                SMALLINT      NOT NULL DEFAULT 1,
    publish_time          TIMESTAMP     NULL,
    remark                VARCHAR(255)  NULL,
    create_by             VARCHAR(64)   NULL,
    create_time           TIMESTAMP     NULL,
    update_by             VARCHAR(64)   NULL,
    update_time           TIMESTAMP     NULL,
    deleted               BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_ext_dt_rel_tuple_deleted UNIQUE (channel, target, arch, version, deleted)
);

CREATE INDEX IF NOT EXISTS idx_ext_dt_rel_lookup
    ON ext_desktop_release (channel, target, arch, status, publish_time);

COMMENT ON TABLE ext_desktop_release IS '平台全局桌面端版本发布与 Tauri 签名更新清单表';
COMMENT ON COLUMN ext_desktop_release.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_desktop_release.channel IS '发布通道（stable / beta）';
COMMENT ON COLUMN ext_desktop_release.target IS '目标系统（windows / darwin / linux）';
COMMENT ON COLUMN ext_desktop_release.arch IS '目标架构（x86_64 / aarch64）';
COMMENT ON COLUMN ext_desktop_release.version IS 'SemVer 2.0 版本号（如 1.2.0）';
COMMENT ON COLUMN ext_desktop_release.min_supported_version IS '可选最低兼容 SemVer 2.0 版本号（小于此版本触发强制更新）';
COMMENT ON COLUMN ext_desktop_release.download_url IS '安装包外部 HTTPS 下载地址';
COMMENT ON COLUMN ext_desktop_release.signature IS 'Tauri Ed25519 minisign Base64 签名文本';
COMMENT ON COLUMN ext_desktop_release.release_notes IS '版本更新日志说明';
COMMENT ON COLUMN ext_desktop_release.status IS '发布状态（0已发布 1草稿或下线）';
COMMENT ON COLUMN ext_desktop_release.publish_time IS '最近发布时间';
COMMENT ON COLUMN ext_desktop_release.remark IS '内部备注说明';
COMMENT ON COLUMN ext_desktop_release.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_desktop_device (
    id                  BIGINT       NOT NULL,
    tenant_id           BIGINT       NOT NULL DEFAULT 0,
    user_id             BIGINT       NOT NULL,
    username            VARCHAR(64)  NOT NULL,
    device_id           VARCHAR(64)  NOT NULL,
    device_name         VARCHAR(128) NULL,
    os_type             VARCHAR(16)  NOT NULL,
    os_version          VARCHAR(64)  NULL,
    arch                VARCHAR(16)  NULL,
    app_version         VARCHAR(32)  NOT NULL,
    channel             VARCHAR(16)  NOT NULL DEFAULT 'stable',
    device_secret_enc   VARCHAR(512) NULL,
    trust_status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    last_ip             VARCHAR(64)  NULL,
    last_heartbeat_time TIMESTAMP    NOT NULL,
    revoke_reason       VARCHAR(255) NULL,
    revoked_by          VARCHAR(64)  NULL,
    revoked_time        TIMESTAMP    NULL,
    wipe_requested_by   VARCHAR(64)  NULL,
    wipe_requested_time TIMESTAMP    NULL,
    wiped_at            TIMESTAMP    NULL,
    create_by           VARCHAR(64)  NULL,
    create_time         TIMESTAMP    NULL,
    update_by           VARCHAR(64)  NULL,
    update_time         TIMESTAMP    NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ext_dt_dev_owner_device UNIQUE (tenant_id, user_id, device_id)
);

CREATE INDEX IF NOT EXISTS idx_ext_dt_dev_tenant_status
    ON ext_desktop_device (tenant_id, trust_status, last_heartbeat_time);

CREATE INDEX IF NOT EXISTS idx_ext_dt_dev_tenant_user
    ON ext_desktop_device (tenant_id, user_id, trust_status);

COMMENT ON TABLE ext_desktop_device IS '租户隔离内部员工桌面终端信任与远程擦除审计台账表（无软删）';
COMMENT ON COLUMN ext_desktop_device.id IS '主键ID（雪花ID，对外即 deviceRecordId）';
COMMENT ON COLUMN ext_desktop_device.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_desktop_device.user_id IS '关联内部员工 sys_user 主键ID';
COMMENT ON COLUMN ext_desktop_device.username IS '员工登录账号冗余快照（便于检索与离职后回显）';
COMMENT ON COLUMN ext_desktop_device.device_id IS '桌面终端唯一指纹标识（X-Device-Id）';
COMMENT ON COLUMN ext_desktop_device.device_name IS '终端主机名或展示别名';
COMMENT ON COLUMN ext_desktop_device.os_type IS '操作系统类型（WINDOWS / MACOS / LINUX）';
COMMENT ON COLUMN ext_desktop_device.os_version IS '操作系统版本摘要';
COMMENT ON COLUMN ext_desktop_device.arch IS 'CPU 架构（x86_64 / aarch64）';
COMMENT ON COLUMN ext_desktop_device.app_version IS '桌面客户端 SemVer 版本号';
COMMENT ON COLUMN ext_desktop_device.channel IS '客户端订阅通道（stable / beta）';
COMMENT ON COLUMN ext_desktop_device.device_secret_enc IS '防伪对称密钥随机 IV AES 密文（StrictEncrypt，恢复信任置空待重签）';
COMMENT ON COLUMN ext_desktop_device.trust_status IS '终端信任状态（ACTIVE / REVOKED / WIPE_PENDING / WIPED）';
COMMENT ON COLUMN ext_desktop_device.last_ip IS '最近心跳来源客户端 IP';
COMMENT ON COLUMN ext_desktop_device.last_heartbeat_time IS '最近一次有效心跳时间';
COMMENT ON COLUMN ext_desktop_device.revoke_reason IS '吊销或发起远程擦除原因说明';
COMMENT ON COLUMN ext_desktop_device.revoked_by IS '执行吊销操作人';
COMMENT ON COLUMN ext_desktop_device.revoked_time IS '执行吊销时间';
COMMENT ON COLUMN ext_desktop_device.wipe_requested_by IS '发起远程擦除操作人';
COMMENT ON COLUMN ext_desktop_device.wipe_requested_time IS '发起远程擦除时间';
COMMENT ON COLUMN ext_desktop_device.wiped_at IS '客户端回执本地离线库销毁完成时间';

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
