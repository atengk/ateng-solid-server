-- ============================================================================
-- ext-ai AI 知识库与企业助手 PostgreSQL 初始化脚本 (V1.0.0)
-- 独占 10 张租户隔离表（6 资产软删表 + 4 无软删物理表）与 62000 ~ 62503 菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_ai_model (
    id                       BIGINT         NOT NULL,
    tenant_id                BIGINT         NOT NULL DEFAULT 0,
    model_code               VARCHAR(64)    NOT NULL,
    model_name               VARCHAR(120)   NOT NULL,
    model_type               VARCHAR(32)    NOT NULL,
    provider_code            VARCHAR(32)    NOT NULL,
    base_url                 VARCHAR(255)   NOT NULL,
    model_identifier         VARCHAR(128)   NOT NULL,
    api_key_encrypted        VARCHAR(1024)  NULL,
    api_key_masked           VARCHAR(64)    NULL,
    custom_headers_encrypted TEXT           NULL,
    embedding_dimension      INT            NULL,
    rerank_protocol          VARCHAR(32)    NULL,
    max_context_tokens       INT            NOT NULL DEFAULT 8192,
    supports_reasoning       SMALLINT       NOT NULL DEFAULT 0,
    input_price_per_million  NUMERIC(12, 6) NOT NULL DEFAULT 0.000000,
    output_price_per_million NUMERIC(12, 6) NOT NULL DEFAULT 0.000000,
    timeout_seconds          INT            NOT NULL DEFAULT 60,
    platform_shared          SMALLINT       NOT NULL DEFAULT 0,
    status                   SMALLINT       NOT NULL DEFAULT 0,
    remark                   VARCHAR(500)   NULL,
    version                  INT            NOT NULL DEFAULT 0,
    create_by                VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM',
    create_time              TIMESTAMP      NOT NULL,
    update_by                VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM',
    update_time              TIMESTAMP      NOT NULL,
    deleted                  BIGINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_ai_model_code_del ON ext_ai_model (tenant_id, model_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_ai_model_type_shared ON ext_ai_model (model_type, platform_shared, status, deleted);

COMMENT ON TABLE ext_ai_model IS 'AI 模型加密托管表';
COMMENT ON COLUMN ext_ai_model.model_code IS '租户内唯一编码（创建后不可变）';
COMMENT ON COLUMN ext_ai_model.api_key_encrypted IS '加密后的模型访问密钥';
COMMENT ON COLUMN ext_ai_model.platform_shared IS '是否平台只读共享（0否 1是，仅平台零租户可设）';

CREATE TABLE IF NOT EXISTS ext_ai_prompt (
    id                    BIGINT       NOT NULL,
    tenant_id             BIGINT       NOT NULL DEFAULT 0,
    prompt_code           VARCHAR(64)  NOT NULL,
    prompt_name           VARCHAR(120) NOT NULL,
    category              VARCHAR(64)  NULL,
    version_no            INT          NOT NULL DEFAULT 1,
    label                 VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    content               TEXT         NOT NULL,
    variables_schema_json TEXT         NULL,
    platform_shared       SMALLINT     NOT NULL DEFAULT 0,
    status                SMALLINT     NOT NULL DEFAULT 0,
    remark                VARCHAR(500) NULL,
    version               INT          NOT NULL DEFAULT 0,
    create_by             VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time           TIMESTAMP    NOT NULL,
    update_by             VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time           TIMESTAMP    NOT NULL,
    deleted               BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_ai_prompt_code_ver_del ON ext_ai_prompt (tenant_id, prompt_code, version_no, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_ai_prompt_lookup ON ext_ai_prompt (tenant_id, prompt_code, label, status);
CREATE INDEX IF NOT EXISTS idx_ext_ai_prompt_shared ON ext_ai_prompt (platform_shared, label, status, deleted);

COMMENT ON TABLE ext_ai_prompt IS '单表多行版本化提示词表';
COMMENT ON COLUMN ext_ai_prompt.label IS '生命周期标签（DRAFT / CANARY / PROD）';
COMMENT ON COLUMN ext_ai_prompt.platform_shared IS '是否平台共享（0否 1是，仅平台零租户可设）';

CREATE TABLE IF NOT EXISTS ext_ai_kb (
    id                       BIGINT       NOT NULL,
    tenant_id                BIGINT       NOT NULL DEFAULT 0,
    kb_code                  VARCHAR(64)  NOT NULL,
    kb_name                  VARCHAR(120) NOT NULL,
    description              VARCHAR(500) NULL,
    retrieval_mode           VARCHAR(32)  NOT NULL DEFAULT 'HYBRID',
    embedding_model_id       BIGINT       NULL,
    embedding_dimension      INT          NOT NULL DEFAULT 0,
    splitter_type            VARCHAR(32)  NOT NULL DEFAULT 'RECURSIVE',
    chunk_size               INT          NOT NULL DEFAULT 500,
    chunk_overlap            INT          NOT NULL DEFAULT 80,
    active_index_version     INT          NOT NULL DEFAULT 1,
    rebuilding_index_version INT          NULL,
    rebuild_status           VARCHAR(16)  NOT NULL DEFAULT 'IDLE',
    visibility_scope         VARCHAR(32)  NOT NULL DEFAULT 'ALL_TENANT',
    visibility_dept_ids_json TEXT         NULL,
    visibility_role_ids_json TEXT         NULL,
    owner_user_id            BIGINT       NOT NULL DEFAULT 0,
    doc_count                INT          NOT NULL DEFAULT 0,
    chunk_count              INT          NOT NULL DEFAULT 0,
    status                   SMALLINT     NOT NULL DEFAULT 0,
    version                  INT          NOT NULL DEFAULT 0,
    create_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time              TIMESTAMP    NOT NULL,
    update_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time              TIMESTAMP    NOT NULL,
    deleted                  BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_ai_kb_code_del ON ext_ai_kb (tenant_id, kb_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_ai_kb_vis ON ext_ai_kb (tenant_id, visibility_scope, owner_user_id, status);

COMMENT ON TABLE ext_ai_kb IS 'AI 知识库定义与索引版本表';
COMMENT ON COLUMN ext_ai_kb.active_index_version IS '当前线上激活索引版本号';

CREATE TABLE IF NOT EXISTS ext_ai_kb_doc (
    id              BIGINT       NOT NULL,
    tenant_id       BIGINT       NOT NULL DEFAULT 0,
    kb_id           BIGINT       NOT NULL,
    source_type     VARCHAR(16)  NOT NULL DEFAULT 'FILE',
    doc_name        VARCHAR(255) NOT NULL,
    file_format     VARCHAR(16)  NOT NULL,
    object_key      VARCHAR(255) NULL,
    file_size       BIGINT       NOT NULL DEFAULT 0,
    doc_hash        VARCHAR(64)  NOT NULL,
    manual_content  TEXT         NULL,
    parse_status    VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    chunk_count     INT          NOT NULL DEFAULT 0,
    error_message   VARCHAR(500) NULL,
    index_version   INT          NOT NULL DEFAULT 1,
    lease_owner     VARCHAR(128) NULL,
    lease_expire_at TIMESTAMP    NULL,
    version         INT          NOT NULL DEFAULT 0,
    create_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time     TIMESTAMP    NOT NULL,
    update_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time     TIMESTAMP    NOT NULL,
    deleted         BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_ai_doc_hash_del ON ext_ai_kb_doc (tenant_id, kb_id, doc_hash, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_ai_doc_kb_status ON ext_ai_kb_doc (tenant_id, kb_id, parse_status);
CREATE INDEX IF NOT EXISTS idx_ext_ai_doc_lease ON ext_ai_kb_doc (parse_status, lease_expire_at);

COMMENT ON TABLE ext_ai_kb_doc IS '知识库文档与摄取状态租约表';

CREATE TABLE IF NOT EXISTS ext_ai_assistant (
    id                       BIGINT        NOT NULL,
    tenant_id                BIGINT        NOT NULL DEFAULT 0,
    assistant_code           VARCHAR(64)   NOT NULL,
    assistant_name           VARCHAR(120)  NOT NULL,
    description              VARCHAR(500)  NULL,
    icon                     VARCHAR(128)  NULL,
    built_in                 SMALLINT      NOT NULL DEFAULT 0,
    chat_model_id            BIGINT        NULL,
    prompt_code              VARCHAR(64)   NULL,
    prompt_version_label     VARCHAR(16)   NOT NULL DEFAULT 'PROD',
    system_prompt_override   TEXT          NULL,
    kb_ids_json              TEXT          NULL,
    rerank_model_id          BIGINT        NULL,
    top_k                    INT           NOT NULL DEFAULT 5,
    rerank_top_n             INT           NOT NULL DEFAULT 5,
    min_score                NUMERIC(5, 4) NOT NULL DEFAULT 0.3500,
    temperature              NUMERIC(4, 2) NOT NULL DEFAULT 0.70,
    max_output_tokens        INT           NULL,
    history_turns            INT           NOT NULL DEFAULT 6,
    opening_message          VARCHAR(1000) NULL,
    suggested_questions_json TEXT          NULL,
    visibility_scope         VARCHAR(32)   NOT NULL DEFAULT 'ALL_TENANT',
    visibility_dept_ids_json TEXT          NULL,
    visibility_role_ids_json TEXT          NULL,
    owner_user_id            BIGINT        NOT NULL DEFAULT 0,
    sort                     INT           NOT NULL DEFAULT 0,
    status                   SMALLINT      NOT NULL DEFAULT 0,
    version                  INT           NOT NULL DEFAULT 0,
    create_by                VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time              TIMESTAMP     NOT NULL,
    update_by                VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time              TIMESTAMP     NOT NULL,
    deleted                  BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_ai_asst_code_del ON ext_ai_assistant (tenant_id, assistant_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_ai_asst_vis ON ext_ai_assistant (tenant_id, visibility_scope, owner_user_id, status);

COMMENT ON TABLE ext_ai_assistant IS '企业 AI 助手聚合表';

CREATE TABLE IF NOT EXISTS ext_ai_session (
    id                BIGINT       NOT NULL,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    user_id           BIGINT       NOT NULL,
    assistant_id      BIGINT       NOT NULL,
    title             VARCHAR(120) NOT NULL,
    override_model_id BIGINT       NULL,
    message_count     INT          NOT NULL DEFAULT 0,
    last_message_time TIMESTAMP    NOT NULL,
    pinned            SMALLINT     NOT NULL DEFAULT 0,
    version           INT          NOT NULL DEFAULT 0,
    create_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time       TIMESTAMP    NOT NULL,
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time       TIMESTAMP    NOT NULL,
    deleted           BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_ai_sess_user_time ON ext_ai_session (tenant_id, user_id, deleted, pinned, last_message_time);

COMMENT ON TABLE ext_ai_session IS '强隐私个人对话会话表';

CREATE TABLE IF NOT EXISTS ext_ai_quota_policy (
    id                                 BIGINT       NOT NULL,
    tenant_id                          BIGINT       NOT NULL DEFAULT 0,
    scope_type                         VARCHAR(32)  NOT NULL,
    target_user_id                     BIGINT       NOT NULL DEFAULT 0,
    model_id                           BIGINT       NOT NULL DEFAULT 0,
    daily_request_limit                BIGINT       NULL,
    daily_token_limit                  BIGINT       NULL,
    monthly_request_limit              BIGINT       NULL,
    monthly_token_limit                BIGINT       NULL,
    user_default_daily_request_limit   BIGINT       NULL,
    user_default_daily_token_limit     BIGINT       NULL,
    user_default_monthly_request_limit BIGINT       NULL,
    user_default_monthly_token_limit   BIGINT       NULL,
    status                             SMALLINT     NOT NULL DEFAULT 0,
    remark                             VARCHAR(500) NULL,
    create_by                          VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time                        TIMESTAMP    NOT NULL,
    update_by                          VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time                        TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_ai_quota_scope ON ext_ai_quota_policy (tenant_id, scope_type, target_user_id, model_id);

COMMENT ON TABLE ext_ai_quota_policy IS 'AI 双层硬配额无软删物理策略表';

CREATE TABLE IF NOT EXISTS ext_ai_kb_chunk (
    id                   BIGINT    NOT NULL,
    tenant_id            BIGINT    NOT NULL DEFAULT 0,
    kb_id                BIGINT    NOT NULL,
    doc_id               BIGINT    NOT NULL,
    index_version        INT       NOT NULL DEFAULT 1,
    chunk_no             INT       NOT NULL,
    content              TEXT      NOT NULL,
    token_count          INT       NOT NULL DEFAULT 0,
    embedding_vector_b64 TEXT      NULL,
    embedding_dimension  INT       NOT NULL DEFAULT 0,
    metadata_json        TEXT      NULL,
    enabled              SMALLINT  NOT NULL DEFAULT 1,
    create_time          TIMESTAMP NOT NULL,
    update_time          TIMESTAMP NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_ai_chunk_kb_ver ON ext_ai_kb_chunk (tenant_id, kb_id, index_version, enabled);
CREATE INDEX IF NOT EXISTS idx_ext_ai_chunk_doc ON ext_ai_kb_chunk (tenant_id, doc_id, index_version);

COMMENT ON TABLE ext_ai_kb_chunk IS '知识切片与持久向量载荷无软删物理表';

CREATE TABLE IF NOT EXISTS ext_ai_message (
    id                  BIGINT       NOT NULL,
    tenant_id           BIGINT       NOT NULL DEFAULT 0,
    session_id          BIGINT       NOT NULL,
    user_id             BIGINT       NOT NULL,
    role                VARCHAR(16)  NOT NULL,
    content             TEXT         NOT NULL,
    reasoning_content   TEXT         NULL,
    citations_json      TEXT         NULL,
    status              VARCHAR(16)  NOT NULL DEFAULT 'COMPLETED',
    replaced            SMALLINT     NOT NULL DEFAULT 0,
    model_id            BIGINT       NULL,
    model_name_snapshot VARCHAR(128) NULL,
    prompt_tokens       INT          NOT NULL DEFAULT 0,
    completion_tokens   INT          NOT NULL DEFAULT 0,
    total_tokens        INT          NOT NULL DEFAULT 0,
    duration_ms         BIGINT       NOT NULL DEFAULT 0,
    trace_id            VARCHAR(64)  NULL,
    error_message       VARCHAR(500) NULL,
    create_time         TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_ai_msg_sess_time ON ext_ai_message (tenant_id, session_id, replaced, create_time);

COMMENT ON TABLE ext_ai_message IS '单线对话消息无软删物理表';

CREATE TABLE IF NOT EXISTS ext_ai_audit_log (
    id                BIGINT         NOT NULL,
    tenant_id         BIGINT         NOT NULL DEFAULT 0,
    trace_id          VARCHAR(64)    NULL,
    session_id        BIGINT         NULL,
    assistant_id      BIGINT         NULL,
    user_id           BIGINT         NOT NULL DEFAULT 0,
    username          VARCHAR(64)    NOT NULL,
    invoke_source     VARCHAR(32)    NOT NULL,
    model_id          BIGINT         NULL,
    model_code        VARCHAR(64)    NULL,
    model_type        VARCHAR(32)    NULL,
    prompt_summary    VARCHAR(300)   NULL,
    response_summary  VARCHAR(300)   NULL,
    prompt_tokens     INT            NOT NULL DEFAULT 0,
    completion_tokens INT            NOT NULL DEFAULT 0,
    total_tokens      INT            NOT NULL DEFAULT 0,
    estimated         SMALLINT       NOT NULL DEFAULT 0,
    estimated_cost    NUMERIC(12, 6) NOT NULL DEFAULT 0.000000,
    first_token_ms    BIGINT         NULL,
    duration_ms       BIGINT         NOT NULL DEFAULT 0,
    status            VARCHAR(32)    NOT NULL,
    error_code        VARCHAR(64)    NULL,
    error_message     VARCHAR(500)   NULL,
    create_time       TIMESTAMP      NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_ai_audit_tenant_time ON ext_ai_audit_log (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_ai_audit_user_time ON ext_ai_audit_log (tenant_id, user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_ai_audit_status_time ON ext_ai_audit_log (tenant_id, status, create_time);

COMMENT ON TABLE ext_ai_audit_log IS 'AI 调用永久脱敏只读审计流水表';

-- ----------------------------------------------------------------------------
-- ext-ai 确定性一级目录、5 子菜单与 12 项按钮权限种子（62000 ~ 62503，platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62000, 0, 'M', 'AI 中心', 'ExtAiRoot', '/ext/ai', NULL, '/ext/ai/chat', NULL, 'Cpu',
       10, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62100, 62000, 'C', '智能对话', 'ExtAiChat', '/ext/ai/chat', 'ext/ai/chat/index', NULL, NULL, 'ChatDotRound',
       1, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62100);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62101, 62100, 'F', '对话消费', NULL, NULL, NULL, NULL, 'ext:ai:chat:use', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62101);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62200, 62000, 'C', '知识库', 'ExtAiKb', '/ext/ai/kb', 'ext/ai/kb/index', NULL, NULL, 'Collection',
       2, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62200);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62201, 62200, 'F', '知识库查询', NULL, NULL, NULL, NULL, 'ext:ai:kb:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62201);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62202, 62200, 'F', '知识库管理', NULL, NULL, NULL, NULL, 'ext:ai:kb:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62202);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62300, 62000, 'C', '助手与提示词', 'ExtAiAssistant', '/ext/ai/assistant', 'ext/ai/assistant/index', NULL, NULL, 'MagicStick',
       3, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62300);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62301, 62300, 'F', '助手查询', NULL, NULL, NULL, NULL, 'ext:ai:assistant:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62301);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62302, 62300, 'F', '助手管理', NULL, NULL, NULL, NULL, 'ext:ai:assistant:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62302);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62303, 62300, 'F', '提示词查询', NULL, NULL, NULL, NULL, 'ext:ai:prompt:list', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62303);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62304, 62300, 'F', '提示词管理', NULL, NULL, NULL, NULL, 'ext:ai:prompt:manage', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62304);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62400, 62000, 'C', '模型管理', 'ExtAiModel', '/ext/ai/model', 'ext/ai/model/index', NULL, NULL, 'Connection',
       4, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62400);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62401, 62400, 'F', '模型查询', NULL, NULL, NULL, NULL, 'ext:ai:model:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62401);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62402, 62400, 'F', '模型管理', NULL, NULL, NULL, NULL, 'ext:ai:model:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62402);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62500, 62000, 'C', '配额与审计', 'ExtAiQuota', '/ext/ai/quota', 'ext/ai/quota/index', NULL, NULL, 'DataAnalysis',
       5, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62500);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62501, 62500, 'F', '配额查询', NULL, NULL, NULL, NULL, 'ext:ai:quota:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62501);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62502, 62500, 'F', '配额管理', NULL, NULL, NULL, NULL, 'ext:ai:quota:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62502);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62503, 62500, 'F', '审计查询', NULL, NULL, NULL, NULL, 'ext:ai:audit:list', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62503);
