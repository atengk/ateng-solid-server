-- ============================================================================
-- ext-message 多通道消息模板与触达中心 MySQL 初始化脚本 (V1.0.0)
-- 独占业务表（受行级多租户隔离保护）与 57000 ~ 57005 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_message_channel (
    id                 BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id          BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    channel_name       VARCHAR(120)  NOT NULL COMMENT '渠道显示名称',
    channel_code       VARCHAR(64)   NOT NULL COMMENT '渠道唯一编码（租户内唯一，创建后不可变）',
    channel_type       VARCHAR(32)   NOT NULL COMMENT '通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）',
    provider_code      VARCHAR(64)   NULL COMMENT '细分厂商编码（如 aliyun / tencent / smtp 等，群机器人与通道同名）',
    public_config_json TEXT          NOT NULL COMMENT '非敏感公开配置JSON（主机/端口/签名/发件人/频控/日配额等）',
    secret_config_json TEXT          NOT NULL COMMENT '严格加密敏感凭据JSON（Webhook URL/Secret/AKSecret/SMTP口令等，v1:密文）',
    is_default         TINYINT       NOT NULL DEFAULT 0 COMMENT '是否租户内该通道默认渠道（0否 1是，同租户同类型互斥唯一）',
    platform_shared    TINYINT       NOT NULL DEFAULT 0 COMMENT '是否允许作为平台共享兜底渠道（0否 1是；仅tenant_id=0的SMS/EMAIL允许设为1）',
    status             TINYINT       NOT NULL DEFAULT 0 COMMENT '状态（0正常 1停用）',
    remark             VARCHAR(500)  NULL COMMENT '备注说明',
    version            INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time        DATETIME      NOT NULL COMMENT '创建时间',
    update_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time        DATETIME      NOT NULL COMMENT '更新时间',
    deleted            BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_msg_ch_code_deleted (tenant_id, channel_code, deleted),
    KEY idx_ext_msg_ch_tenant_type (tenant_id, channel_type, status, is_default)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息中心多通道渠道配置表';

CREATE TABLE IF NOT EXISTS ext_message_template (
    id                   BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id            BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    template_name        VARCHAR(120)  NOT NULL COMMENT '模板显示名称',
    template_code        VARCHAR(64)   NOT NULL COMMENT '模板唯一编码（租户内唯一，创建后不可变）',
    channel_type         VARCHAR(32)   NOT NULL COMMENT '适用通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）',
    channel_id           BIGINT        NULL COMMENT '可选绑定的默认渠道ID（可空；强校验同租户与同通道类型）',
    content_type         VARCHAR(32)   NOT NULL COMMENT '正文体裁（TEXT / MARKDOWN / CARD / HTML）',
    provider_template_id VARCHAR(128)  NULL COMMENT '云短信厂商审核模板ID（SMS通道可用）',
    title_template       VARCHAR(255)  NULL COMMENT '标题/邮件主题/卡片标题模板（支持扁平${var}）',
    content_template     MEDIUMTEXT    NOT NULL COMMENT '正文/预览内容模板（仅支持扁平${var}）',
    variable_schema_json TEXT          NULL COMMENT '声明变量Schema JSON数组（定义key/label/exampleValue/defaultValue/required）',
    card_config_json     TEXT          NULL COMMENT '交互卡片扩展结构JSON（headerColor/btnOrientation/按钮列表等）',
    allow_mention_all    TINYINT       NOT NULL DEFAULT 0 COMMENT '群机器人是否允许显式@所有人（0禁止 1允许）',
    platform_shared      TINYINT       NOT NULL DEFAULT 0 COMMENT '是否允许作为平台共享兜底模板（0否 1是；仅tenant_id=0的SMS/EMAIL允许设为1）',
    status               TINYINT       NOT NULL DEFAULT 0 COMMENT '状态（0正常 1停用）',
    remark               VARCHAR(500)  NULL COMMENT '备注说明',
    version              INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by            VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time          DATETIME      NOT NULL COMMENT '创建时间',
    update_by            VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time          DATETIME      NOT NULL COMMENT '更新时间',
    deleted              BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_msg_tpl_code_deleted (tenant_id, template_code, deleted),
    KEY idx_ext_msg_tpl_tenant_type (tenant_id, channel_type, status),
    KEY idx_ext_msg_tpl_channel (tenant_id, channel_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息中心模板中心表';

CREATE TABLE IF NOT EXISTS ext_message_log (
    id                  BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id           BIGINT        NOT NULL DEFAULT 0 COMMENT '发起租户ID（平台共享兜底发信亦记入发起租户）',
    batch_id            VARCHAR(64)   NOT NULL COMMENT '同批次共享发送批次号',
    root_log_id         BIGINT        NOT NULL COMMENT '重发链根日志ID（首发送时等于自身id）',
    retry_from_log_id   BIGINT        NULL COMMENT '本次重发直接来源的上一条失败日志ID',
    channel_id          BIGINT        NULL COMMENT '实际投递渠道ID（解析失败时可空）',
    channel_code        VARCHAR(64)   NULL COMMENT '实际投递渠道编码冗余',
    channel_tenant_id   BIGINT        NULL COMMENT '实际渠道所属租户ID（自有等于tenant_id，平台兜底为0）',
    channel_type        VARCHAR(32)   NOT NULL COMMENT '通道类型',
    template_id         BIGINT        NULL COMMENT '使用模板ID',
    template_code       VARCHAR(64)   NULL COMMENT '使用模板编码冗余',
    receiver_type       VARCHAR(32)   NOT NULL COMMENT '目标类型（PHONE / EMAIL / USER_ID / ROBOT）',
    receiver_user_id    BIGINT        NULL COMMENT '解析自系统内部用户时的用户ID',
    receiver_masked     VARCHAR(128)  NOT NULL COMMENT '脱敏收件人展示串（如 138****1234 / a***@example.com / 群名称）',
    receiver_encrypted  VARCHAR(512)  NULL COMMENT '加密存储的真实目标地址（仅非测试失败可重发行落库，永不出库至VO）',
    rendered_subject    VARCHAR(255)  NULL COMMENT '渲染后标题或邮件主题摘要',
    rendered_snippet    VARCHAR(4096) NULL COMMENT '脱敏/安全清洗后的渲染正文截断摘要（<=4096字符）',
    resend_payload_json TEXT          NULL COMMENT '严格加密的重发上下文JSON（仅is_test=0且可重发FAILED行落库，<=64KB）',
    status              VARCHAR(32)   NOT NULL COMMENT '发送状态（SUCCESS / FAILED）',
    error_code          VARCHAR(64)   NULL COMMENT '失败错误码',
    error_message       VARCHAR(500)  NULL COMMENT '脱敏失败原因摘要',
    provider_msg_id     VARCHAR(128)  NULL COMMENT '第三方网关返回消息回执ID',
    duration_ms         BIGINT        NOT NULL DEFAULT 0 COMMENT '外部投递耗时（毫秒）',
    is_test             TINYINT       NOT NULL DEFAULT 0 COMMENT '是否管理台试发或连通性测试（0正式 1测试；测试行禁止重发）',
    retryable           TINYINT       NOT NULL DEFAULT 0 COMMENT '是否具备重发资格（0否 1是）',
    retry_count         INT           NOT NULL DEFAULT 0 COMMENT '根记录累计已发起重发次数（上限3）',
    retry_resolved      TINYINT       NOT NULL DEFAULT 0 COMMENT '重发链是否已由后续重发成功闭环（0未闭环 1已闭环禁止再重发）',
    biz_type            VARCHAR(64)   NULL COMMENT '调用方业务类型标签',
    biz_id              VARCHAR(64)   NULL COMMENT '调用方业务单据ID',
    trace_id            VARCHAR(64)   NULL COMMENT '链路追踪ID',
    create_by           VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '触发人或系统账号',
    create_time         DATETIME      NOT NULL COMMENT '记录创建时间',
    update_time         DATETIME      NOT NULL COMMENT '记录更新时间',
    PRIMARY KEY (id),
    KEY idx_ext_msg_log_tenant_time (tenant_id, create_time),
    KEY idx_ext_msg_log_batch (tenant_id, batch_id),
    KEY idx_ext_msg_log_root (tenant_id, root_log_id),
    KEY idx_ext_msg_log_status (tenant_id, status, channel_type, create_time),
    KEY idx_ext_msg_log_create_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息中心单目标发送台账与不可变重发表';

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
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57001, 57000, 'F', '消息中心查询', NULL, NULL, NULL, NULL, 'ext:message:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57002, 57000, 'F', '渠道配置管理', NULL, NULL, NULL, NULL, 'ext:message:channel', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57003, 57000, 'F', '消息模板管理', NULL, NULL, NULL, NULL, 'ext:message:template', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57004, 57000, 'F', '消息发送与重发', NULL, NULL, NULL, NULL, 'ext:message:send', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 57005, 57000, 'F', '发送记录查询', NULL, NULL, NULL, NULL, 'ext:message:log', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 57005);
