-- ============================================================================
-- ateng-solid-ext-workflow V1.0.1 桌面端同步演进：个人常用审批语表（PostgreSQL 15+/18 & H2 PG 模式）
-- 严格遵循 ADR-0002 tenant_id BIGINT NOT NULL DEFAULT 0 行级多租户隔离（无软删）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_wf_approval_phrase (
    id          BIGINT       NOT NULL,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    user_id     BIGINT       NOT NULL,
    content     VARCHAR(200) NOT NULL,
    sort        INT          NOT NULL DEFAULT 0,
    create_time TIMESTAMP    NOT NULL,
    update_time TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_wf_phrase_tenant_user ON ext_wf_approval_phrase (tenant_id, user_id, sort, id);

COMMENT ON TABLE ext_wf_approval_phrase IS '个人常用审批语表（无软删）';
COMMENT ON COLUMN ext_wf_approval_phrase.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_wf_approval_phrase.tenant_id IS '所属租户ID（ADR-0002）';
COMMENT ON COLUMN ext_wf_approval_phrase.user_id IS '所属用户ID';
COMMENT ON COLUMN ext_wf_approval_phrase.content IS '审批常用语正文';
COMMENT ON COLUMN ext_wf_approval_phrase.sort IS '展示排序号（升序）';
COMMENT ON COLUMN ext_wf_approval_phrase.create_time IS '创建时间';
COMMENT ON COLUMN ext_wf_approval_phrase.update_time IS '更新时间';
