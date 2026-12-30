-- ============================================================================
-- ateng-solid-ext-workflow V1.0.1 桌面端同步演进：个人常用审批语表（MySQL 8.x & H2 MySQL 模式）
-- 严格遵循 ADR-0002 tenant_id BIGINT NOT NULL DEFAULT 0 行级多租户隔离（无软删）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_wf_approval_phrase (
    id          BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID（ADR-0002）',
    user_id     BIGINT       NOT NULL COMMENT '所属用户ID',
    content     VARCHAR(200) NOT NULL COMMENT '审批常用语正文',
    sort        INT          NOT NULL DEFAULT 0 COMMENT '展示排序号（升序）',
    create_time DATETIME     NOT NULL COMMENT '创建时间',
    update_time DATETIME     NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ext_wf_phrase_tenant_user (tenant_id, user_id, sort, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人常用审批语表（无软删）';
