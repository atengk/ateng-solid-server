-- ============================================================================
-- ext-message 多通道消息模板与触达中心 PostgreSQL 初始化脚本 (V1.0.0)
-- 独占业务表（受行级多租户隔离保护）与 57000 ~ 57005 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_message_channel (
    id                 BIGINT        NOT NULL,
    tenant_id          BIGINT        NOT NULL DEFAULT 0,
    channel_name       VARCHAR(120)  NOT NULL,
    channel_code       VARCHAR(64)   NOT NULL,
    channel_type       VARCHAR(32)   NOT NULL,
    provider_code      VARCHAR(64)   NULL,
    public_config_json TEXT          NOT NULL,
    secret_config_json TEXT          NOT NULL,
    is_default         SMALLINT      NOT NULL DEFAULT 0,
    platform_shared    SMALLINT      NOT NULL DEFAULT 0,
    status             SMALLINT      NOT NULL DEFAULT 0,
    remark             VARCHAR(500)  NULL,
    version            INT           NOT NULL DEFAULT 0,
    create_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time        TIMESTAMP     NOT NULL,
    update_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time        TIMESTAMP     NOT NULL,
    deleted            BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_msg_ch_code_deleted ON ext_message_channel (tenant_id, channel_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_msg_ch_tenant_type ON ext_message_channel (tenant_id, channel_type, status, is_default);

COMMENT ON TABLE ext_message_channel IS '消息中心多通道渠道配置表';
COMMENT ON COLUMN ext_message_channel.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_message_channel.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_message_channel.channel_name IS '渠道显示名称';
COMMENT ON COLUMN ext_message_channel.channel_code IS '渠道唯一编码（租户内唯一，创建后不可变）';
COMMENT ON COLUMN ext_message_channel.channel_type IS '通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）';
COMMENT ON COLUMN ext_message_channel.provider_code IS '细分厂商编码（如 aliyun / tencent / smtp 等，群机器人与通道同名）';
COMMENT ON COLUMN ext_message_channel.public_config_json IS '非敏感公开配置JSON（主机/端口/签名/发件人/频控/日配额等）';
COMMENT ON COLUMN ext_message_channel.secret_config_json IS '严格加密敏感凭据JSON（Webhook URL/Secret/AKSecret/SMTP口令等，v1:密文）';
COMMENT ON COLUMN ext_message_channel.is_default IS '是否租户内该通道默认渠道（0否 1是，同租户同类型互斥唯一）';
COMMENT ON COLUMN ext_message_channel.platform_shared IS '是否允许作为平台共享兜底渠道（0否 1是；仅tenant_id=0的SMS/EMAIL允许设为1）';
COMMENT ON COLUMN ext_message_channel.status IS '状态（0正常 1停用）';
COMMENT ON COLUMN ext_message_channel.remark IS '备注说明';
COMMENT ON COLUMN ext_message_channel.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_message_channel.create_by IS '创建人';
COMMENT ON COLUMN ext_message_channel.create_time IS '创建时间';
COMMENT ON COLUMN ext_message_channel.update_by IS '更新人';
COMMENT ON COLUMN ext_message_channel.update_time IS '更新时间';
COMMENT ON COLUMN ext_message_channel.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_message_template (
    id                   BIGINT        NOT NULL,
    tenant_id            BIGINT        NOT NULL DEFAULT 0,
    template_name        VARCHAR(120)  NOT NULL,
    template_code        VARCHAR(64)   NOT NULL,
    channel_type         VARCHAR(32)   NOT NULL,
    channel_id           BIGINT        NULL,
    content_type         VARCHAR(32)   NOT NULL,
    provider_template_id VARCHAR(128)  NULL,
    title_template       VARCHAR(255)  NULL,
    content_template     TEXT          NOT NULL,
    variable_schema_json TEXT          NULL,
    card_config_json     TEXT          NULL,
    allow_mention_all    SMALLINT      NOT NULL DEFAULT 0,
    platform_shared      SMALLINT      NOT NULL DEFAULT 0,
    status               SMALLINT      NOT NULL DEFAULT 0,
    remark               VARCHAR(500)  NULL,
    version              INT           NOT NULL DEFAULT 0,
    create_by            VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time          TIMESTAMP     NOT NULL,
    update_by            VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time          TIMESTAMP     NOT NULL,
    deleted              BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_msg_tpl_code_deleted ON ext_message_template (tenant_id, template_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_msg_tpl_tenant_type ON ext_message_template (tenant_id, channel_type, status);
CREATE INDEX IF NOT EXISTS idx_ext_msg_tpl_channel ON ext_message_template (tenant_id, channel_id);

COMMENT ON TABLE ext_message_template IS '消息中心模板中心表';
COMMENT ON COLUMN ext_message_template.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_message_template.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_message_template.template_name IS '模板显示名称';
COMMENT ON COLUMN ext_message_template.template_code IS '模板唯一编码（租户内唯一，创建后不可变）';
COMMENT ON COLUMN ext_message_template.channel_type IS '适用通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）';
COMMENT ON COLUMN ext_message_template.channel_id IS '可选绑定的默认渠道ID（可空；强校验同租户与同通道类型）';
COMMENT ON COLUMN ext_message_template.content_type IS '正文体裁（TEXT / MARKDOWN / CARD / HTML）';
COMMENT ON COLUMN ext_message_template.provider_template_id IS '云短信厂商审核模板ID（SMS通道可用）';
COMMENT ON COLUMN ext_message_template.title_template IS '标题/邮件主题/卡片标题模板（支持扁平${var}）';
COMMENT ON COLUMN ext_message_template.content_template IS '正文/预览内容模板（仅支持扁平${var}）';
COMMENT ON COLUMN ext_message_template.variable_schema_json IS '声明变量Schema JSON数组（定义key/label/exampleValue/defaultValue/required）';
COMMENT ON COLUMN ext_message_template.card_config_json IS '交互卡片扩展结构JSON（headerColor/btnOrientation/按钮列表等）';
COMMENT ON COLUMN ext_message_template.allow_mention_all IS '群机器人是否允许显式@所有人（0禁止 1允许）';
COMMENT ON COLUMN ext_message_template.platform_shared IS '是否允许作为平台共享兜底模板（0否 1是；仅tenant_id=0的SMS/EMAIL允许设为1）';
COMMENT ON COLUMN ext_message_template.status IS '状态（0正常 1停用）';
COMMENT ON COLUMN ext_message_template.remark IS '备注说明';
COMMENT ON COLUMN ext_message_template.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_message_template.create_by IS '创建人';
COMMENT ON COLUMN ext_message_template.create_time IS '创建时间';
COMMENT ON COLUMN ext_message_template.update_by IS '更新人';
COMMENT ON COLUMN ext_message_template.update_time IS '更新时间';
COMMENT ON COLUMN ext_message_template.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_message_log (
    id                  BIGINT        NOT NULL,
    tenant_id           BIGINT        NOT NULL DEFAULT 0,
    batch_id            VARCHAR(64)   NOT NULL,
    root_log_id         BIGINT        NOT NULL,
    retry_from_log_id   BIGINT        NULL,
    channel_id          BIGINT        NULL,
    channel_code        VARCHAR(64)   NULL,
    channel_tenant_id   BIGINT        NULL,
    channel_type        VARCHAR(32)   NOT NULL,
    template_id         BIGINT        NULL,
    template_code       VARCHAR(64)   NULL,
    receiver_type       VARCHAR(32)   NOT NULL,
    receiver_user_id    BIGINT        NULL,
    receiver_masked     VARCHAR(128)  NOT NULL,
    receiver_encrypted  VARCHAR(512)  NULL,
    rendered_subject    VARCHAR(255)  NULL,
    rendered_snippet    VARCHAR(4096) NULL,
    resend_payload_json TEXT          NULL,
    status              VARCHAR(32)   NOT NULL,
    error_code          VARCHAR(64)   NULL,
    error_message       VARCHAR(500)  NULL,
    provider_msg_id     VARCHAR(128)  NULL,
    duration_ms         BIGINT        NOT NULL DEFAULT 0,
    is_test             SMALLINT      NOT NULL DEFAULT 0,
    retryable           SMALLINT      NOT NULL DEFAULT 0,
    retry_count         INT           NOT NULL DEFAULT 0,
    retry_resolved      SMALLINT      NOT NULL DEFAULT 0,
    biz_type            VARCHAR(64)   NULL,
    biz_id              VARCHAR(64)   NULL,
    trace_id            VARCHAR(64)   NULL,
    create_by           VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time         TIMESTAMP     NOT NULL,
    update_time         TIMESTAMP     NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_msg_log_tenant_time ON ext_message_log (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_msg_log_batch ON ext_message_log (tenant_id, batch_id);
CREATE INDEX IF NOT EXISTS idx_ext_msg_log_root ON ext_message_log (tenant_id, root_log_id);
CREATE INDEX IF NOT EXISTS idx_ext_msg_log_status ON ext_message_log (tenant_id, status, channel_type, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_msg_log_create_time ON ext_message_log (create_time);

COMMENT ON TABLE ext_message_log IS '消息中心单目标发送台账与不可变重发表';
COMMENT ON COLUMN ext_message_log.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_message_log.tenant_id IS '发起租户ID（平台共享兜底发信亦记入发起租户）';
COMMENT ON COLUMN ext_message_log.batch_id IS '同批次共享发送批次号';
COMMENT ON COLUMN ext_message_log.root_log_id IS '重发链根日志ID（首发送时等于自身id）';
COMMENT ON COLUMN ext_message_log.retry_from_log_id IS '本次重发直接来源的上一条失败日志ID';
COMMENT ON COLUMN ext_message_log.channel_id IS '实际投递渠道ID（解析失败时可空）';
COMMENT ON COLUMN ext_message_log.channel_code IS '实际投递渠道编码冗余';
COMMENT ON COLUMN ext_message_log.channel_tenant_id IS '实际渠道所属租户ID（自有等于tenant_id，平台兜底为0）';
COMMENT ON COLUMN ext_message_log.channel_type IS '通道类型';
COMMENT ON COLUMN ext_message_log.template_id IS '使用模板ID';
COMMENT ON COLUMN ext_message_log.template_code IS '使用模板编码冗余';
COMMENT ON COLUMN ext_message_log.receiver_type IS '目标类型（PHONE / EMAIL / USER_ID / ROBOT）';
COMMENT ON COLUMN ext_message_log.receiver_user_id IS '解析自系统内部用户时的用户ID';
COMMENT ON COLUMN ext_message_log.receiver_masked IS '脱敏收件人展示串（如 138****1234 / a***@example.com / 群名称）';
COMMENT ON COLUMN ext_message_log.receiver_encrypted IS '加密存储的真实目标地址（仅非测试失败可重发行落库，永不出库至VO）';
COMMENT ON COLUMN ext_message_log.rendered_subject IS '渲染后标题或邮件主题摘要';
COMMENT ON COLUMN ext_message_log.rendered_snippet IS '脱敏/安全清洗后的渲染正文截断摘要（<=4096字符）';
COMMENT ON COLUMN ext_message_log.resend_payload_json IS '严格加密的重发上下文JSON（仅is_test=0且可重发FAILED行落库，<=64KB）';
COMMENT ON COLUMN ext_message_log.status IS '发送状态（SUCCESS / FAILED）';
COMMENT ON COLUMN ext_message_log.error_code IS '失败错误码';
COMMENT ON COLUMN ext_message_log.error_message IS '脱敏失败原因摘要';
COMMENT ON COLUMN ext_message_log.provider_msg_id IS '第三方网关返回消息回执ID';
COMMENT ON COLUMN ext_message_log.duration_ms IS '外部投递耗时（毫秒）';
COMMENT ON COLUMN ext_message_log.is_test IS '是否管理台试发或连通性测试（0正式 1测试；测试行禁止重发）';
COMMENT ON COLUMN ext_message_log.retryable IS '是否具备重发资格（0否 1是）';
COMMENT ON COLUMN ext_message_log.retry_count IS '根记录累计已发起重发次数（上限3）';
COMMENT ON COLUMN ext_message_log.retry_resolved IS '重发链是否已由后续重发成功闭环（0未闭环 1已闭环禁止再重发）';
COMMENT ON COLUMN ext_message_log.biz_type IS '调用方业务类型标签';
COMMENT ON COLUMN ext_message_log.biz_id IS '调用方业务单据ID';
COMMENT ON COLUMN ext_message_log.trace_id IS '链路追踪ID';
COMMENT ON COLUMN ext_message_log.create_by IS '触发人或系统账号';
COMMENT ON COLUMN ext_message_log.create_time IS '记录创建时间';
COMMENT ON COLUMN ext_message_log.update_time IS '记录更新时间';

-- ----------------------------------------------------------------------------
-- ext-message 确定性菜单与按钮权限种子（57000 ~ 57005，挂于 2000 基础配置目录，platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57000, 2000, 'C', '消息中心', 'ExtMessage', '/ext/message', 'ext/message/index', NULL, NULL, 'Message',
       8, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57001, 57000, 'F', '消息中心查询', NULL, NULL, NULL, NULL, 'ext:message:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57002, 57000, 'F', '渠道配置管理', NULL, NULL, NULL, NULL, 'ext:message:channel', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57003, 57000, 'F', '消息模板管理', NULL, NULL, NULL, NULL, 'ext:message:template', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57004, 57000, 'F', '消息发送与重发', NULL, NULL, NULL, NULL, 'ext:message:send', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57005, 57000, 'F', '发送记录查询', NULL, NULL, NULL, NULL, 'ext:message:log', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57005);
