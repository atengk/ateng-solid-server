-- ============================================================================
-- ateng-solid-ext-notice V1.0.1 桌面端同步演进：收件箱增量游标索引与跨端免打扰偏好表（MySQL 8.x & H2 MySQL 模式）
-- ============================================================================

CREATE INDEX idx_ext_notice_tenant_pub_id ON ext_notice (tenant_id, status, publish_time, id);

CREATE TABLE IF NOT EXISTS ext_notice_user_pref (
    id                        BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                 BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    user_id                   BIGINT       NOT NULL COMMENT '用户ID',
    dnd_enabled               TINYINT      NOT NULL DEFAULT 0 COMMENT '是否启用免打扰（0否 1是）',
    dnd_start_time            VARCHAR(5)   NULL COMMENT '免打扰开始时间（HH:mm）',
    dnd_end_time              VARCHAR(5)   NULL COMMENT '免打扰结束时间（HH:mm）',
    muted_types_json          VARCHAR(512) NULL COMMENT '静音通知体裁编码JSON数组（如["ANNOUNCEMENT"]）',
    allow_urgent_breakthrough TINYINT      NOT NULL DEFAULT 1 COMMENT '是否允许紧急级别（URGENT）穿透免打扰（0否 1是）',
    create_time               DATETIME     NOT NULL COMMENT '创建时间',
    update_time               DATETIME     NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_notice_pref_tenant_user (tenant_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户跨端通知免打扰偏好表（无软删）';
