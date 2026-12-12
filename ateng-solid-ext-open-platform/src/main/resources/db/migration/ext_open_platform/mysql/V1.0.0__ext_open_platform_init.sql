-- ============================================================================
-- ateng-solid-ext-open-platform 初始化建表与确定性菜单种子（MySQL 8.x & H2 MySQL 模式）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_open_app (
    id                          BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                   BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    app_name                    VARCHAR(120)  NOT NULL COMMENT '应用名称',
    app_key                     VARCHAR(64)   NOT NULL COMMENT '应用公钥标识（ak_前缀，全平台唯一）',
    app_secret                  VARCHAR(255)  NOT NULL COMMENT '主签名密钥（sk_前缀，随机IV AES密文，StrictEncrypt）',
    secondary_secret            VARCHAR(255)  NULL COMMENT '轮换宽限期副密钥（随机IV AES密文，StrictEncrypt）',
    secondary_secret_expire_time DATETIME     NULL COMMENT '副密钥宽限过期时间（NULL或已过期表示无效）',
    sign_algorithm              VARCHAR(32)   NOT NULL DEFAULT 'HMAC_SHA256' COMMENT '入站验签算法（首期固定HMAC_SHA256）',
    scopes_json                 TEXT          NOT NULL COMMENT '已授权Scope编码JSON数组',
    ip_whitelist                VARCHAR(2000) NULL COMMENT '允许调用源IP/CIDR白名单（逗号或换行分隔，空表示不限）',
    rate_limit_per_minute       INT           NULL COMMENT '单应用每分钟请求配额上限（NULL回落全局默认）',
    status                      TINYINT       NOT NULL DEFAULT 0 COMMENT '启停状态（0正常 1停用，对齐CommonStatusEnum）',
    expire_time                 DATETIME      NULL COMMENT '应用有效期截止时间（NULL表示永不过期）',
    last_call_time              DATETIME      NULL COMMENT '最近一次有效调用时间',
    remark                      VARCHAR(500)  NULL COMMENT '备注',
    version                     INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by                   VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time                 DATETIME      NOT NULL COMMENT '创建时间',
    update_by                   VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time                 DATETIME      NOT NULL COMMENT '更新时间',
    deleted                     BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_open_app_key_deleted (app_key, deleted),
    KEY idx_ext_open_app_tenant_status (tenant_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='开放平台入站应用凭据表';

CREATE TABLE IF NOT EXISTS ext_open_webhook (
    id                          BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                   BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    app_id                      BIGINT        NULL COMMENT '可选弱关联开放应用ID（软删App时自动置NULL解绑）',
    webhook_name                VARCHAR(120)  NOT NULL COMMENT '订阅名称',
    target_url                  VARCHAR(512)  NOT NULL COMMENT '出站回调目标URL（prod强制HTTPS）',
    webhook_secret              VARCHAR(255)  NOT NULL COMMENT '主签名密钥（whsec_前缀，随机IV AES密文，StrictEncrypt）',
    secondary_secret            VARCHAR(255)  NULL COMMENT '轮换宽限期副密钥（随机IV AES密文，StrictEncrypt）',
    secondary_secret_expire_time DATETIME     NULL COMMENT '副密钥宽限过期时间',
    subscribed_events_json      TEXT          NOT NULL COMMENT '订阅事件类型JSON数组',
    custom_headers_json         VARCHAR(2000) NULL COMMENT '可选自定义非保留出站请求头JSON对象',
    timeout_ms                  INT           NOT NULL DEFAULT 5000 COMMENT '单次读取超时毫秒数（受底座pool.max-read-timeout封顶）',
    max_retries                 INT           NOT NULL DEFAULT 5 COMMENT '最大自动退避重试次数（0~5）',
    status                      VARCHAR(32)   NOT NULL DEFAULT 'ACTIVE' COMMENT '状态（ACTIVE启用 / DISABLED停用 / CIRCUIT_OPEN已熔断）',
    consecutive_failures        INT           NOT NULL DEFAULT 0 COMMENT '连续失败次数（成功即归零，测试推送不计入）',
    skipped_count               BIGINT        NOT NULL DEFAULT 0 COMMENT '熔断期间静默跳过的投递事件计数',
    last_skipped_time           DATETIME      NULL COMMENT '最近一次熔断跳过时间',
    circuit_opened_time         DATETIME      NULL COMMENT '最近一次触发熔断时间',
    last_delivery_time          DATETIME      NULL COMMENT '最近一次物理投递时间',
    remark                      VARCHAR(500)  NULL COMMENT '备注',
    create_by                   VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time                 DATETIME      NOT NULL COMMENT '创建时间',
    update_by                   VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time                 DATETIME      NOT NULL COMMENT '更新时间',
    deleted                     BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    KEY idx_ext_open_webhook_tenant_status (tenant_id, status),
    KEY idx_ext_open_webhook_tenant_app (tenant_id, app_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='开放平台出站Webhook订阅端点表';

CREATE TABLE IF NOT EXISTS ext_open_call_log (
    id           BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id    BIGINT       NOT NULL DEFAULT 0 COMMENT '归属租户ID',
    app_id       BIGINT       NOT NULL COMMENT '命中应用ID（未知AppKey默认不写库，配置开启时记0）',
    app_key      VARCHAR(64)  NOT NULL COMMENT '请求携带AppKey',
    http_method  VARCHAR(16)  NOT NULL COMMENT 'HTTP方法',
    request_path VARCHAR(512) NOT NULL COMMENT '请求URI路径',
    client_ip    VARCHAR(64)  NOT NULL COMMENT '客户端真实IP',
    http_status  INT          NOT NULL COMMENT 'HTTP响应状态码',
    biz_code     INT          NOT NULL COMMENT '业务错误码（200或116xxx等）',
    error_msg    VARCHAR(512) NULL COMMENT '截断失败原因摘要（不含签名与正文明文）',
    duration_ms  BIGINT       NOT NULL DEFAULT 0 COMMENT '服务端耗时（毫秒）',
    trace_id     VARCHAR(64)  NULL COMMENT '链路追踪ID',
    create_time  DATETIME     NOT NULL COMMENT '调用发生时间',
    PRIMARY KEY (id),
    KEY idx_ext_open_call_log_tenant_time (tenant_id, create_time),
    KEY idx_ext_open_call_log_app_time (tenant_id, app_id, create_time),
    KEY idx_ext_open_call_log_create_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='开放平台入站API调用审计日志表';

CREATE TABLE IF NOT EXISTS ext_open_webhook_log (
    id                  BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id           BIGINT        NOT NULL DEFAULT 0 COMMENT '归属租户ID',
    webhook_id          BIGINT        NOT NULL COMMENT '订阅端点ID',
    event_id            VARCHAR(64)   NOT NULL COMMENT '标准事件全局唯一ID',
    event_type          VARCHAR(120)  NOT NULL COMMENT '事件类型编码',
    target_url_masked   VARCHAR(512)  NOT NULL COMMENT '脱敏后的目标回调URL',
    payload_json        TEXT          NOT NULL COMMENT '原始出站JSON信封载荷（供重试与不可变重放）',
    delivery_status     VARCHAR(32)   NOT NULL COMMENT '投递状态（SUCCESS / PENDING_RETRY / RETRYING / DEAD_LETTER）',
    failure_category    VARCHAR(32)   NULL COMMENT '失败分类（对齐WebhookFailureCategory）',
    http_status         INT           NULL COMMENT '远端HTTP响应码',
    resolved_ip         VARCHAR(64)   NULL COMMENT 'DNS Pinning实际命中IP',
    response_snippet    VARCHAR(4096) NULL COMMENT '截断响应体片段（<=4KB）',
    error_message       VARCHAR(512)  NULL COMMENT '截断失败摘要',
    duration_ms         BIGINT        NOT NULL DEFAULT 0 COMMENT '本次投递耗时（毫秒）',
    retry_count         INT           NOT NULL DEFAULT 0 COMMENT '已完成重试次数',
    max_retries         INT           NOT NULL DEFAULT 5 COMMENT '最大允许重试次数',
    next_retry_time     DATETIME      NULL COMMENT '下一次计划退避重试时间',
    lock_until          DATETIME      NULL COMMENT 'CAS抢占RETRYING状态租约过期时间（防节点宕机卡死）',
    is_test             TINYINT       NOT NULL DEFAULT 0 COMMENT '是否管理台测试推送（0正式 1测试）',
    replay_from_log_id  BIGINT        NULL COMMENT '手动重放关联的原死信/失败日志ID',
    trace_id            VARCHAR(64)   NULL COMMENT '链路追踪ID',
    create_time         DATETIME      NOT NULL COMMENT '首推或重放创建时间',
    update_time         DATETIME      NOT NULL COMMENT '最近状态更新时间',
    PRIMARY KEY (id),
    KEY idx_ext_open_wh_log_tenant_time (tenant_id, create_time),
    KEY idx_ext_open_wh_log_hook_time (tenant_id, webhook_id, create_time),
    KEY idx_ext_open_wh_log_retry_scan (delivery_status, next_retry_time),
    KEY idx_ext_open_wh_log_lease_scan (delivery_status, lock_until),
    KEY idx_ext_open_wh_log_create_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='开放平台出站Webhook投递台账与死信重试表';

-- ----------------------------------------------------------------------------
-- ext-open-platform 确定性菜单与按钮权限种子（55000 ~ 55007，挂于 2000 基础配置目录，platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 55000, 2000, 'C', '开放平台', 'ExtOpenPlatform', '/ext/open-platform', 'ext/open-platform/index', NULL, NULL, 'Connection',
       6, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 55000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 55001, 55000, 'F', '开放平台查询', NULL, NULL, NULL, NULL, 'ext:open-platform:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 55001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 55002, 55000, 'F', '开放应用新增', NULL, NULL, NULL, NULL, 'ext:open-platform:create', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 55002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 55003, 55000, 'F', '开放应用编辑', NULL, NULL, NULL, NULL, 'ext:open-platform:update', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 55003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 55004, 55000, 'F', '开放应用删除', NULL, NULL, NULL, NULL, 'ext:open-platform:delete', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 55004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 55005, 55000, 'F', '密钥轮换吊销', NULL, NULL, NULL, NULL, 'ext:open-platform:rotate-secret', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 55005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 55006, 55000, 'F', 'Webhook治理', NULL, NULL, NULL, NULL, 'ext:open-platform:webhook', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 55006);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 55007, 55000, 'F', '日志查看与重放', NULL, NULL, NULL, NULL, 'ext:open-platform:log', NULL,
       7, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 55007);
