-- ============================================================================
-- ateng-solid-ext-notice V1.0.1 桌面端同步演进：收件箱增量游标索引与跨端免打扰偏好表（PostgreSQL 15+/18 & H2 PG 模式）
-- ============================================================================

CREATE INDEX IF NOT EXISTS idx_ext_notice_tenant_pub_id ON ext_notice (tenant_id, status, publish_time, id);

CREATE TABLE IF NOT EXISTS ext_notice_user_pref (
    id                        BIGINT       NOT NULL,
    tenant_id                 BIGINT       NOT NULL DEFAULT 0,
    user_id                   BIGINT       NOT NULL,
    dnd_enabled               SMALLINT     NOT NULL DEFAULT 0,
    dnd_start_time            VARCHAR(5)   NULL,
    dnd_end_time              VARCHAR(5)   NULL,
    muted_types_json          VARCHAR(512) NULL,
    allow_urgent_breakthrough SMALLINT     NOT NULL DEFAULT 1,
    create_time               TIMESTAMP    NOT NULL,
    update_time               TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_notice_pref_tenant_user ON ext_notice_user_pref (tenant_id, user_id);

COMMENT ON TABLE ext_notice_user_pref IS '用户跨端通知免打扰偏好表（无软删）';
COMMENT ON COLUMN ext_notice_user_pref.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_notice_user_pref.tenant_id IS '所属租户ID';
COMMENT ON COLUMN ext_notice_user_pref.user_id IS '用户ID';
COMMENT ON COLUMN ext_notice_user_pref.dnd_enabled IS '是否启用免打扰（0否 1是）';
COMMENT ON COLUMN ext_notice_user_pref.dnd_start_time IS '免打扰开始时间（HH:mm）';
COMMENT ON COLUMN ext_notice_user_pref.dnd_end_time IS '免打扰结束时间（HH:mm）';
COMMENT ON COLUMN ext_notice_user_pref.muted_types_json IS '静音通知体裁编码JSON数组';
COMMENT ON COLUMN ext_notice_user_pref.allow_urgent_breakthrough IS '是否允许紧急级别（URGENT）穿透免打扰（0否 1是）';
COMMENT ON COLUMN ext_notice_user_pref.create_time IS '创建时间';
COMMENT ON COLUMN ext_notice_user_pref.update_time IS '更新时间';
