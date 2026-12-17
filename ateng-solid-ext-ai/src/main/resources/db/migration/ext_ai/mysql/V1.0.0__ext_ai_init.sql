-- ============================================================================
-- ext-ai AI 知识库与企业助手 MySQL 初始化脚本 (V1.0.0)
-- 独占 10 张租户隔离表（6 资产软删表 + 4 无软删物理表）与 62000 ~ 62503 菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_ai_model (
    id                       BIGINT         NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                BIGINT         NOT NULL DEFAULT 0 COMMENT '归属租户主键',
    model_code               VARCHAR(64)    NOT NULL COMMENT '租户内唯一编码（创建后不可变）',
    model_name               VARCHAR(120)   NOT NULL COMMENT '显示名称',
    model_type               VARCHAR(32)    NOT NULL COMMENT '模型类型（CHAT / EMBEDDING / RERANK，不可变）',
    provider_code            VARCHAR(32)    NOT NULL COMMENT '供应协议标识（OPENAI_COMPATIBLE / DEEPSEEK / DASHSCOPE / OLLAMA / VLLM / MOCK）',
    base_url                 VARCHAR(255)   NOT NULL COMMENT 'API 基址',
    model_identifier         VARCHAR(128)   NOT NULL COMMENT '上游实际模型标识名',
    api_key_encrypted        VARCHAR(1024)  NULL COMMENT '加密后的模型访问密钥（@FieldEncrypt）',
    api_key_masked           VARCHAR(64)    NULL COMMENT '不可逆脱敏密钥快照',
    custom_headers_encrypted TEXT           NULL COMMENT '加密 JSON 附加请求头',
    embedding_dimension      INT            NULL COMMENT '向量维度（EMBEDDING 类型必填）',
    rerank_protocol          VARCHAR(32)    NULL COMMENT '重排协议（AUTO / OPENAI_COMPATIBLE / DASHSCOPE）',
    max_context_tokens       INT            NOT NULL DEFAULT 8192 COMMENT '上下文窗口参考上限',
    supports_reasoning       TINYINT        NOT NULL DEFAULT 0 COMMENT '是否支持思考链输出（0否 1是）',
    input_price_per_million  DECIMAL(12, 6) NOT NULL DEFAULT 0.000000 COMMENT '输入百万 Token 参考单价',
    output_price_per_million DECIMAL(12, 6) NOT NULL DEFAULT 0.000000 COMMENT '输出百万 Token 参考单价',
    timeout_seconds          INT            NOT NULL DEFAULT 60 COMMENT '调用超时秒数',
    platform_shared          TINYINT        NOT NULL DEFAULT 0 COMMENT '是否平台只读共享（0否 1是，仅平台零租户可设）',
    status                   TINYINT        NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    remark                   VARCHAR(500)   NULL COMMENT '备注说明',
    version                  INT            NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by                VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time              DATETIME       NOT NULL COMMENT '创建时间',
    update_by                VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time              DATETIME       NOT NULL COMMENT '更新时间',
    deleted                  BIGINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ai_model_code_del (tenant_id, model_code, deleted),
    KEY idx_ext_ai_model_type_shared (model_type, platform_shared, status, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 模型加密托管表';

CREATE TABLE IF NOT EXISTS ext_ai_prompt (
    id                    BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id             BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户主键',
    prompt_code           VARCHAR(64)  NOT NULL COMMENT '提示词业务编码',
    prompt_name           VARCHAR(120) NOT NULL COMMENT '展示名称',
    category              VARCHAR(64)  NULL COMMENT '业务分类',
    version_no            INT          NOT NULL DEFAULT 1 COMMENT '同编码下递增版本号',
    label                 VARCHAR(16)  NOT NULL DEFAULT 'DRAFT' COMMENT '生命周期标签（DRAFT / CANARY / PROD）',
    content               MEDIUMTEXT   NOT NULL COMMENT '模板正文（支持 {{var}} 占位符）',
    variables_schema_json TEXT         NULL COMMENT '变量描述 JSON 数组',
    platform_shared       TINYINT      NOT NULL DEFAULT 0 COMMENT '是否平台共享（0否 1是，仅平台零租户可设）',
    status                TINYINT      NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    remark                VARCHAR(500) NULL COMMENT '版本说明',
    version               INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by             VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time           DATETIME     NOT NULL COMMENT '创建时间',
    update_by             VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time           DATETIME     NOT NULL COMMENT '更新时间',
    deleted               BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ai_prompt_code_ver_del (tenant_id, prompt_code, version_no, deleted),
    KEY idx_ext_ai_prompt_lookup (tenant_id, prompt_code, label, status),
    KEY idx_ext_ai_prompt_shared (platform_shared, label, status, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='单表多行版本化提示词表';

CREATE TABLE IF NOT EXISTS ext_ai_kb (
    id                       BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户主键（绝对隔离）',
    kb_code                  VARCHAR(64)  NOT NULL COMMENT '租户内唯一编码（创建后不可变）',
    kb_name                  VARCHAR(120) NOT NULL COMMENT '知识库名称',
    description              VARCHAR(500) NULL COMMENT '描述说明',
    retrieval_mode           VARCHAR(32)  NOT NULL DEFAULT 'HYBRID' COMMENT '检索模式（HYBRID / BM25_ONLY）',
    embedding_model_id       BIGINT       NULL COMMENT '绑定嵌入模型主键（HYBRID 必填）',
    embedding_dimension      INT          NOT NULL DEFAULT 0 COMMENT '创建时锁定的向量维度快照',
    splitter_type            VARCHAR(32)  NOT NULL DEFAULT 'RECURSIVE' COMMENT '分段器类型（RECURSIVE / MARKDOWN_HEADER）',
    chunk_size               INT          NOT NULL DEFAULT 500 COMMENT '默认分段大小',
    chunk_overlap            INT          NOT NULL DEFAULT 80 COMMENT '默认分段重叠大小',
    active_index_version     INT          NOT NULL DEFAULT 1 COMMENT '当前线上激活索引版本号',
    rebuilding_index_version INT          NULL COMMENT '重建中目标索引版本号',
    rebuild_status           VARCHAR(16)  NOT NULL DEFAULT 'IDLE' COMMENT '重建状态（IDLE / REBUILDING / FAILED）',
    visibility_scope         VARCHAR(32)  NOT NULL DEFAULT 'ALL_TENANT' COMMENT '可见范围（ALL_TENANT / SPECIFIED_DEPT_ROLE / PRIVATE）',
    visibility_dept_ids_json TEXT         NULL COMMENT '授权部门 ID JSON 数组',
    visibility_role_ids_json TEXT         NULL COMMENT '授权角色 ID JSON 数组',
    owner_user_id            BIGINT       NOT NULL DEFAULT 0 COMMENT '创建人或私有库归属人ID',
    doc_count                INT          NOT NULL DEFAULT 0 COMMENT '冗余文档计数',
    chunk_count              INT          NOT NULL DEFAULT 0 COMMENT '激活版本有效切片计数',
    status                   TINYINT      NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    version                  INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time              DATETIME     NOT NULL COMMENT '创建时间',
    update_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time              DATETIME     NOT NULL COMMENT '更新时间',
    deleted                  BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ai_kb_code_del (tenant_id, kb_code, deleted),
    KEY idx_ext_ai_kb_vis (tenant_id, visibility_scope, owner_user_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 知识库定义与索引版本表';

CREATE TABLE IF NOT EXISTS ext_ai_kb_doc (
    id             BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id      BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户主键',
    kb_id          BIGINT       NOT NULL COMMENT '所属知识库ID',
    source_type    VARCHAR(16)  NOT NULL DEFAULT 'FILE' COMMENT '来源类型（FILE / MANUAL_TEXT）',
    doc_name       VARCHAR(255) NOT NULL COMMENT '文档标题或文件名',
    file_format    VARCHAR(16)  NOT NULL COMMENT '文档格式（PDF / DOCX / XLSX / TXT / MD）',
    object_key     VARCHAR(255) NULL COMMENT '存储对象键（ext-ai/kb/...）',
    file_size      BIGINT       NOT NULL DEFAULT 0 COMMENT '文件字节数',
    doc_hash       VARCHAR(64)  NOT NULL COMMENT '文件内容 SHA-256 摘要',
    manual_content MEDIUMTEXT   NULL COMMENT '手工文本文档原始内容',
    parse_status   VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT '解析状态（PENDING / INDEXING / READY / FAILED）',
    chunk_count    INT          NOT NULL DEFAULT 0 COMMENT '切片数',
    error_message  VARCHAR(500) NULL COMMENT '摄取失败或超时说明',
    index_version  INT          NOT NULL DEFAULT 1 COMMENT '最近完成摄取的索引版本',
    lease_owner    VARCHAR(128) NULL COMMENT '当前摄取节点标识',
    lease_expire_at DATETIME    NULL COMMENT '摄取租约过期时刻',
    version        INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by      VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time    DATETIME     NOT NULL COMMENT '创建时间',
    update_by      VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time    DATETIME     NOT NULL COMMENT '更新时间',
    deleted        BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ai_doc_hash_del (tenant_id, kb_id, doc_hash, deleted),
    KEY idx_ext_ai_doc_kb_status (tenant_id, kb_id, parse_status),
    KEY idx_ext_ai_doc_lease (parse_status, lease_expire_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库文档与摄取状态租约表';

CREATE TABLE IF NOT EXISTS ext_ai_assistant (
    id                       BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户主键（绝对隔离）',
    assistant_code           VARCHAR(64)   NOT NULL COMMENT '租户内唯一编码（内置默认助手固定 default）',
    assistant_name           VARCHAR(120)  NOT NULL COMMENT '助手显示名称',
    description              VARCHAR(500)  NULL COMMENT '说明摘要',
    icon                     VARCHAR(128)  NULL COMMENT '图标标识',
    built_in                 TINYINT       NOT NULL DEFAULT 0 COMMENT '是否内置通用助手（0否 1是，不可删改编码）',
    chat_model_id            BIGINT        NULL COMMENT '绑定对话模型主键',
    prompt_code              VARCHAR(64)   NULL COMMENT '绑定版本化提示词编码',
    prompt_version_label     VARCHAR(16)   NOT NULL DEFAULT 'PROD' COMMENT '提示词版本标签（PROD / CANARY）',
    system_prompt_override   MEDIUMTEXT    NULL COMMENT '自定义系统提示词覆盖内容',
    kb_ids_json              TEXT          NULL COMMENT '绑定知识库 ID JSON 数组',
    rerank_model_id          BIGINT        NULL COMMENT '可选精排模型主键',
    top_k                    INT           NOT NULL DEFAULT 5 COMMENT '召回片段 TopK',
    rerank_top_n             INT           NOT NULL DEFAULT 5 COMMENT '重排保留 TopN',
    min_score                DECIMAL(5, 4) NOT NULL DEFAULT 0.3500 COMMENT '最低相关度阈值',
    temperature              DECIMAL(4, 2) NOT NULL DEFAULT 0.70 COMMENT '采样温度',
    max_output_tokens        INT           NULL COMMENT '最大输出 Token 限制',
    history_turns            INT           NOT NULL DEFAULT 6 COMMENT '携带多轮历史轮数',
    opening_message          VARCHAR(1000) NULL COMMENT '开场白',
    suggested_questions_json TEXT          NULL COMMENT '推荐提问 JSON 字符串数组',
    visibility_scope         VARCHAR(32)   NOT NULL DEFAULT 'ALL_TENANT' COMMENT '可见范围（ALL_TENANT / SPECIFIED_DEPT_ROLE / PRIVATE）',
    visibility_dept_ids_json TEXT          NULL COMMENT '授权部门 ID JSON 数组',
    visibility_role_ids_json TEXT          NULL COMMENT '授权角色 ID JSON 数组',
    owner_user_id            BIGINT        NOT NULL DEFAULT 0 COMMENT '创建人ID',
    sort                     INT           NOT NULL DEFAULT 0 COMMENT '排序号',
    status                   TINYINT       NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    version                  INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by                VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time              DATETIME      NOT NULL COMMENT '创建时间',
    update_by                VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time              DATETIME      NOT NULL COMMENT '更新时间',
    deleted                  BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ai_asst_code_del (tenant_id, assistant_code, deleted),
    KEY idx_ext_ai_asst_vis (tenant_id, visibility_scope, owner_user_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业 AI 助手聚合表';

CREATE TABLE IF NOT EXISTS ext_ai_session (
    id                BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户主键',
    user_id           BIGINT       NOT NULL COMMENT '唯一归属用户ID',
    assistant_id      BIGINT       NOT NULL COMMENT '所属助手ID',
    title             VARCHAR(120) NOT NULL COMMENT '会话标题',
    override_model_id BIGINT       NULL COMMENT '会话内临时切换的对话模型ID',
    message_count     INT          NOT NULL DEFAULT 0 COMMENT '有效消息计数',
    last_message_time DATETIME     NOT NULL COMMENT '最近消息时间',
    pinned            TINYINT      NOT NULL DEFAULT 0 COMMENT '置顶标记（0否 1是）',
    version           INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time       DATETIME     NOT NULL COMMENT '创建时间',
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time       DATETIME     NOT NULL COMMENT '更新时间',
    deleted           BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    KEY idx_ext_ai_sess_user_time (tenant_id, user_id, deleted, pinned, last_message_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='强隐私个人对话会话表';

CREATE TABLE IF NOT EXISTS ext_ai_quota_policy (
    id                                 BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                          BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户主键',
    scope_type                         VARCHAR(32)  NOT NULL COMMENT '策略作用域（TENANT_DEFAULT / USER_OVERRIDE）',
    target_user_id                     BIGINT       NOT NULL DEFAULT 0 COMMENT '目标用户ID（TENANT_DEFAULT恒0）',
    model_id                           BIGINT       NOT NULL DEFAULT 0 COMMENT '目标模型ID（0全局汇总；>0特定模型）',
    daily_request_limit                BIGINT       NULL COMMENT '日请求次数上限（NULL不限 0禁止）',
    daily_token_limit                  BIGINT       NULL COMMENT '日 Token 上限',
    monthly_request_limit              BIGINT       NULL COMMENT '月请求次数上限',
    monthly_token_limit                BIGINT       NULL COMMENT '月 Token 上限',
    user_default_daily_request_limit   BIGINT       NULL COMMENT '默认单用户日请求上限',
    user_default_daily_token_limit     BIGINT       NULL COMMENT '默认单用户日 Token 上限',
    user_default_monthly_request_limit BIGINT       NULL COMMENT '默认单用户月请求上限',
    user_default_monthly_token_limit   BIGINT       NULL COMMENT '默认单用户月 Token 上限',
    status                             TINYINT      NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    remark                             VARCHAR(500) NULL COMMENT '说明备注',
    create_by                          VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time                        DATETIME     NOT NULL COMMENT '创建时间',
    update_by                          VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time                        DATETIME     NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ai_quota_scope (tenant_id, scope_type, target_user_id, model_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 双层硬配额无软删物理策略表';

CREATE TABLE IF NOT EXISTS ext_ai_kb_chunk (
    id                   BIGINT     NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id            BIGINT     NOT NULL DEFAULT 0 COMMENT '所属租户主键',
    kb_id                BIGINT     NOT NULL COMMENT '所属知识库ID',
    doc_id               BIGINT     NOT NULL COMMENT '所属文档ID',
    index_version        INT        NOT NULL DEFAULT 1 COMMENT '索引版本号',
    chunk_no             INT        NOT NULL COMMENT '文档内切片序号',
    content              MEDIUMTEXT NOT NULL COMMENT '切片正文',
    token_count          INT        NOT NULL DEFAULT 0 COMMENT '估算 Token 数',
    embedding_vector_b64 MEDIUMTEXT NULL COMMENT '小端 float32[] Base64 向量载荷',
    embedding_dimension  INT        NOT NULL DEFAULT 0 COMMENT '向量维度',
    metadata_json        TEXT       NULL COMMENT '附加元数据 JSON',
    enabled              TINYINT    NOT NULL DEFAULT 1 COMMENT '启用状态（1启用 0禁用）',
    create_time          DATETIME   NOT NULL COMMENT '创建时间',
    update_time          DATETIME   NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ext_ai_chunk_kb_ver (tenant_id, kb_id, index_version, enabled),
    KEY idx_ext_ai_chunk_doc (tenant_id, doc_id, index_version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识切片与持久向量载荷无软删物理表';

CREATE TABLE IF NOT EXISTS ext_ai_message (
    id                  BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id           BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户主键',
    session_id          BIGINT       NOT NULL COMMENT '所属会话ID',
    user_id             BIGINT       NOT NULL COMMENT '归属用户ID（冗余校验）',
    role                VARCHAR(16)  NOT NULL COMMENT '消息角色（USER / ASSISTANT）',
    content             MEDIUMTEXT   NOT NULL COMMENT '消息正文',
    reasoning_content   MEDIUMTEXT   NULL COMMENT '思考链文本',
    citations_json      TEXT         NULL COMMENT 'RAG 引用溯源 JSON',
    status              VARCHAR(16)  NOT NULL DEFAULT 'COMPLETED' COMMENT '消息状态（STREAMING / COMPLETED / CANCELLED / FAILED）',
    replaced            TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已被末尾重生成替换（0否 1是）',
    model_id            BIGINT       NULL COMMENT '实际命中模型ID',
    model_name_snapshot VARCHAR(128) NULL COMMENT '模型名称快照',
    prompt_tokens       INT          NOT NULL DEFAULT 0 COMMENT '输入 Token 数',
    completion_tokens   INT          NOT NULL DEFAULT 0 COMMENT '输出 Token 数',
    total_tokens        INT          NOT NULL DEFAULT 0 COMMENT '总 Token 数',
    duration_ms         BIGINT       NOT NULL DEFAULT 0 COMMENT '耗时（毫秒）',
    trace_id            VARCHAR(64)  NULL COMMENT '链路追踪ID',
    error_message       VARCHAR(500) NULL COMMENT '错误信息',
    create_time         DATETIME     NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_ext_ai_msg_sess_time (tenant_id, session_id, replaced, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='单线对话消息无软删物理表';

CREATE TABLE IF NOT EXISTS ext_ai_audit_log (
    id                BIGINT         NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT         NOT NULL DEFAULT 0 COMMENT '所属租户主键',
    trace_id          VARCHAR(64)    NULL COMMENT '链路追踪ID',
    session_id        BIGINT         NULL COMMENT '会话ID',
    assistant_id      BIGINT         NULL COMMENT '助手ID',
    user_id           BIGINT         NOT NULL DEFAULT 0 COMMENT '调用用户ID',
    username          VARCHAR(64)    NOT NULL COMMENT '调用账号名',
    invoke_source     VARCHAR(32)    NOT NULL COMMENT '调用来源（CHAT_STREAM / SPI_CHAT / SPI_SEARCH / MODEL_TEST / KB_INGEST）',
    model_id          BIGINT         NULL COMMENT '模型ID',
    model_code        VARCHAR(64)    NULL COMMENT '模型编码',
    model_type        VARCHAR(32)    NULL COMMENT '模型类型',
    prompt_summary    VARCHAR(300)   NULL COMMENT '脱敏截断提示词摘要',
    response_summary  VARCHAR(300)   NULL COMMENT '脱敏截断回复摘要',
    prompt_tokens     INT            NOT NULL DEFAULT 0 COMMENT '输入 Token 数',
    completion_tokens INT            NOT NULL DEFAULT 0 COMMENT '输出 Token 数',
    total_tokens      INT            NOT NULL DEFAULT 0 COMMENT '总 Token 数',
    estimated         TINYINT        NOT NULL DEFAULT 0 COMMENT '是否为取消或断线估算用量（0否 1是）',
    estimated_cost    DECIMAL(12, 6) NOT NULL DEFAULT 0.000000 COMMENT '估算费用',
    first_token_ms    BIGINT         NULL COMMENT '首字延迟（毫秒）',
    duration_ms       BIGINT         NOT NULL DEFAULT 0 COMMENT '总耗时（毫秒）',
    status            VARCHAR(32)    NOT NULL COMMENT '状态（SUCCESS / CANCELLED / CLIENT_ABORTED / ERROR）',
    error_code        VARCHAR(64)    NULL COMMENT '错误码',
    error_message     VARCHAR(500)   NULL COMMENT '错误摘要',
    create_time       DATETIME       NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_ext_ai_audit_tenant_time (tenant_id, create_time),
    KEY idx_ext_ai_audit_user_time (tenant_id, user_id, create_time),
    KEY idx_ext_ai_audit_status_time (tenant_id, status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 调用永久脱敏只读审计流水表';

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
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62100, 62000, 'C', '智能对话', 'ExtAiChat', '/ext/ai/chat', 'ext/ai/chat/index', NULL, NULL, 'ChatDotRound',
       1, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62100);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62101, 62100, 'F', '对话消费', NULL, NULL, NULL, NULL, 'ext:ai:chat:use', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62101);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62200, 62000, 'C', '知识库', 'ExtAiKb', '/ext/ai/kb', 'ext/ai/kb/index', NULL, NULL, 'Collection',
       2, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62200);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62201, 62200, 'F', '知识库查询', NULL, NULL, NULL, NULL, 'ext:ai:kb:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62201);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62202, 62200, 'F', '知识库管理', NULL, NULL, NULL, NULL, 'ext:ai:kb:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62202);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62300, 62000, 'C', '助手与提示词', 'ExtAiAssistant', '/ext/ai/assistant', 'ext/ai/assistant/index', NULL, NULL, 'MagicStick',
       3, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62300);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62301, 62300, 'F', '助手查询', NULL, NULL, NULL, NULL, 'ext:ai:assistant:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62301);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62302, 62300, 'F', '助手管理', NULL, NULL, NULL, NULL, 'ext:ai:assistant:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62302);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62303, 62300, 'F', '提示词查询', NULL, NULL, NULL, NULL, 'ext:ai:prompt:list', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62303);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62304, 62300, 'F', '提示词管理', NULL, NULL, NULL, NULL, 'ext:ai:prompt:manage', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62304);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62400, 62000, 'C', '模型管理', 'ExtAiModel', '/ext/ai/model', 'ext/ai/model/index', NULL, NULL, 'Connection',
       4, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62400);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62401, 62400, 'F', '模型查询', NULL, NULL, NULL, NULL, 'ext:ai:model:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62401);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62402, 62400, 'F', '模型管理', NULL, NULL, NULL, NULL, 'ext:ai:model:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62402);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62500, 62000, 'C', '配额与审计', 'ExtAiQuota', '/ext/ai/quota', 'ext/ai/quota/index', NULL, NULL, 'DataAnalysis',
       5, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62500);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62501, 62500, 'F', '配额查询', NULL, NULL, NULL, NULL, 'ext:ai:quota:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62501);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62502, 62500, 'F', '配额管理', NULL, NULL, NULL, NULL, 'ext:ai:quota:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62502);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 62503, 62500, 'F', '审计查询', NULL, NULL, NULL, NULL, 'ext:ai:audit:list', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 62503);
