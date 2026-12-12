-- ============================================================================
-- ateng-solid-ext-open-platform 初始化建表与确定性菜单种子（PostgreSQL 15+/18 & H2 PG 模式）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_open_app (
    id                           BIGINT        NOT NULL,
    tenant_id                    BIGINT        NOT NULL DEFAULT 0,
    app_name                     VARCHAR(120)  NOT NULL,
    app_key                      VARCHAR(64)   NOT NULL,
    app_secret                   VARCHAR(255)  NOT NULL,
    secondary_secret             VARCHAR(255)  NULL,
    secondary_secret_expire_time TIMESTAMP     NULL,
    sign_algorithm               VARCHAR(32)   NOT NULL DEFAULT 'HMAC_SHA256',
    scopes_json                  TEXT          NOT NULL,
    ip_whitelist                 VARCHAR(2000) NULL,
    rate_limit_per_minute        INT           NULL,
    status                       SMALLINT      NOT NULL DEFAULT 0,
    expire_time                  TIMESTAMP     NULL,
    last_call_time               TIMESTAMP     NULL,
    remark                       VARCHAR(500)  NULL,
    version                      INT           NOT NULL DEFAULT 0,
    create_by                    VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time                  TIMESTAMP     NOT NULL,
    update_by                    VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time                  TIMESTAMP     NOT NULL,
    deleted                      BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_open_app_key_deleted ON ext_open_app (app_key, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_open_app_tenant_status ON ext_open_app (tenant_id, status);

COMMENT ON TABLE ext_open_app IS '开放平台入站应用凭据表';
COMMENT ON COLUMN ext_open_app.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_open_app.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_open_app.app_name IS '应用名称';
COMMENT ON COLUMN ext_open_app.app_key IS '应用公钥标识（ak_前缀，全平台唯一）';
COMMENT ON COLUMN ext_open_app.app_secret IS '主签名密钥（sk_前缀，随机IV AES密文，StrictEncrypt）';
COMMENT ON COLUMN ext_open_app.secondary_secret IS '轮换宽限期副密钥（随机IV AES密文，StrictEncrypt）';
COMMENT ON COLUMN ext_open_app.secondary_secret_expire_time IS '副密钥宽限过期时间（NULL或已过期表示无效）';
COMMENT ON COLUMN ext_open_app.sign_algorithm IS '入站验签算法（首期固定HMAC_SHA256）';
COMMENT ON COLUMN ext_open_app.scopes_json IS '已授权Scope编码JSON数组';
COMMENT ON COLUMN ext_open_app.ip_whitelist IS '允许调用源IP/CIDR白名单（逗号或换行分隔，空表示不限）';
COMMENT ON COLUMN ext_open_app.rate_limit_per_minute IS '单应用每分钟请求配额上限（NULL回落全局默认）';
COMMENT ON COLUMN ext_open_app.status IS '启停状态（0正常 1停用，对齐CommonStatusEnum）';
COMMENT ON COLUMN ext_open_app.expire_time IS '应用有效期截止时间（NULL表示永不过期）';
COMMENT ON COLUMN ext_open_app.last_call_time IS '最近一次有效调用时间';
COMMENT ON COLUMN ext_open_app.remark IS '备注';
COMMENT ON COLUMN ext_open_app.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_open_app.create_by IS '创建人';
COMMENT ON COLUMN ext_open_app.create_time IS '创建时间';
COMMENT ON COLUMN ext_open_app.update_by IS '更新人';
COMMENT ON COLUMN ext_open_app.update_time IS '更新时间';
COMMENT ON COLUMN ext_open_app.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_open_webhook (
    id                           BIGINT        NOT NULL,
    tenant_id                    BIGINT        NOT NULL DEFAULT 0,
    app_id                       BIGINT        NULL,
    webhook_name                 VARCHAR(120)  NOT NULL,
    target_url                   VARCHAR(512)  NOT NULL,
    webhook_secret               VARCHAR(255)  NOT NULL,
    secondary_secret             VARCHAR(255)  NULL,
    secondary_secret_expire_time TIMESTAMP     NULL,
    subscribed_events_json       TEXT          NOT NULL,
    custom_headers_json          VARCHAR(2000) NULL,
    timeout_ms                   INT           NOT NULL DEFAULT 5000,
    max_retries                  INT           NOT NULL DEFAULT 5,
    status                       VARCHAR(32)   NOT NULL DEFAULT 'ACTIVE',
    consecutive_failures         INT           NOT NULL DEFAULT 0,
    skipped_count                BIGINT        NOT NULL DEFAULT 0,
    last_skipped_time            TIMESTAMP     NULL,
    circuit_opened_time          TIMESTAMP     NULL,
    last_delivery_time           TIMESTAMP     NULL,
    remark                       VARCHAR(500)  NULL,
    create_by                    VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time                  TIMESTAMP     NOT NULL,
    update_by                    VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time                  TIMESTAMP     NOT NULL,
    deleted                      BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_open_webhook_tenant_status ON ext_open_webhook (tenant_id, status);
CREATE INDEX IF NOT EXISTS idx_ext_open_webhook_tenant_app ON ext_open_webhook (tenant_id, app_id);

COMMENT ON TABLE ext_open_webhook IS '开放平台出站Webhook订阅端点表';
COMMENT ON COLUMN ext_open_webhook.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_open_webhook.tenant_id IS '所属租户ID';
COMMENT ON COLUMN ext_open_webhook.app_id IS '可选弱关联开放应用ID（软删App时自动置NULL解绑）';
COMMENT ON COLUMN ext_open_webhook.webhook_name IS '订阅名称';
COMMENT ON COLUMN ext_open_webhook.target_url IS '出站回调目标URL（prod强制HTTPS）';
COMMENT ON COLUMN ext_open_webhook.webhook_secret IS '主签名密钥（whsec_前缀，随机IV AES密文，StrictEncrypt）';
COMMENT ON COLUMN ext_open_webhook.secondary_secret IS '轮换宽限期副密钥（随机IV AES密文，StrictEncrypt）';
COMMENT ON COLUMN ext_open_webhook.secondary_secret_expire_time IS '副密钥宽限过期时间';
COMMENT ON COLUMN ext_open_webhook.subscribed_events_json IS '订阅事件类型JSON数组';
COMMENT ON COLUMN ext_open_webhook.custom_headers_json IS '可选自定义非保留出站请求头JSON对象';
COMMENT ON COLUMN ext_open_webhook.timeout_ms IS '单次读取超时毫秒数（受底座pool.max-read-timeout封顶）';
COMMENT ON COLUMN ext_open_webhook.max_retries IS '最大自动退避重试次数（0~5）';
COMMENT ON COLUMN ext_open_webhook.status IS '状态（ACTIVE启用 / DISABLED停用 / CIRCUIT_OPEN已熔断）';
COMMENT ON COLUMN ext_open_webhook.consecutive_failures IS '连续失败次数（成功即归零，测试推送不计入）';
COMMENT ON COLUMN ext_open_webhook.skipped_count IS '熔断期间静默跳过的投递事件计数';
COMMENT ON COLUMN ext_open_webhook.last_skipped_time IS '最近一次熔断跳过时间';
COMMENT ON COLUMN ext_open_webhook.circuit_opened_time IS '最近一次触发熔断时间';
COMMENT ON COLUMN ext_open_webhook.last_delivery_time IS '最近一次物理投递时间';
COMMENT ON COLUMN ext_open_webhook.remark IS '备注';
COMMENT ON COLUMN ext_open_webhook.create_by IS '创建人';
COMMENT ON COLUMN ext_open_webhook.create_time IS '创建时间';
COMMENT ON COLUMN ext_open_webhook.update_by IS '更新人';
COMMENT ON COLUMN ext_open_webhook.update_time IS '更新时间';
COMMENT ON COLUMN ext_open_webhook.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_open_call_log (
    id           BIGINT       NOT NULL,
    tenant_id    BIGINT       NOT NULL DEFAULT 0,
    app_id       BIGINT       NOT NULL,
    app_key      VARCHAR(64)  NOT NULL,
    http_method  VARCHAR(16)  NOT NULL,
    request_path VARCHAR(512) NOT NULL,
    client_ip    VARCHAR(64)  NOT NULL,
    http_status  INT          NOT NULL,
    biz_code     INT          NOT NULL,
    error_msg    VARCHAR(512) NULL,
    duration_ms  BIGINT       NOT NULL DEFAULT 0,
    trace_id     VARCHAR(64)  NULL,
    create_time  TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_open_call_log_tenant_time ON ext_open_call_log (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_open_call_log_app_time ON ext_open_call_log (tenant_id, app_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_open_call_log_create_time ON ext_open_call_log (create_time);

COMMENT ON TABLE ext_open_call_log IS '开放平台入站API调用审计日志表';
COMMENT ON COLUMN ext_open_call_log.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_open_call_log.tenant_id IS '归属租户ID';
COMMENT ON COLUMN ext_open_call_log.app_id IS '命中应用ID（未知AppKey默认不写库，配置开启时记0）';
COMMENT ON COLUMN ext_open_call_log.app_key IS '请求携带AppKey';
COMMENT ON COLUMN ext_open_call_log.http_method IS 'HTTP方法';
COMMENT ON COLUMN ext_open_call_log.request_path IS '请求URI路径';
COMMENT ON COLUMN ext_open_call_log.client_ip IS '客户端真实IP';
COMMENT ON COLUMN ext_open_call_log.http_status IS 'HTTP响应状态码';
COMMENT ON COLUMN ext_open_call_log.biz_code IS '业务错误码（200或116xxx等）';
COMMENT ON COLUMN ext_open_call_log.error_msg IS '截断失败原因摘要（不含签名与正文明文）';
COMMENT ON COLUMN ext_open_call_log.duration_ms IS '服务端耗时（毫秒）';
COMMENT ON COLUMN ext_open_call_log.trace_id IS '链路追踪ID';
COMMENT ON COLUMN ext_open_call_log.create_time IS '调用发生时间';

CREATE TABLE IF NOT EXISTS ext_open_webhook_log (
    id                 BIGINT        NOT NULL,
    tenant_id          BIGINT        NOT NULL DEFAULT 0,
    webhook_id         BIGINT        NOT NULL,
    event_id           VARCHAR(64)   NOT NULL,
    event_type         VARCHAR(120)  NOT NULL,
    target_url_masked  VARCHAR(512)  NOT NULL,
    payload_json       TEXT          NOT NULL,
    delivery_status    VARCHAR(32)   NOT NULL,
    failure_category   VARCHAR(32)   NULL,
    http_status        INT           NULL,
    resolved_ip        VARCHAR(64)   NULL,
    response_snippet   VARCHAR(4096) NULL,
    error_message      VARCHAR(512)  NULL,
    duration_ms        BIGINT        NOT NULL DEFAULT 0,
    retry_count        INT           NOT NULL DEFAULT 0,
    max_retries        INT           NOT NULL DEFAULT 5,
    next_retry_time    TIMESTAMP     NULL,
    lock_until         TIMESTAMP     NULL,
    is_test            SMALLINT      NOT NULL DEFAULT 0,
    replay_from_log_id BIGINT        NULL,
    trace_id           VARCHAR(64)   NULL,
    create_time        TIMESTAMP     NOT NULL,
    update_time        TIMESTAMP     NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_open_wh_log_tenant_time ON ext_open_webhook_log (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_open_wh_log_hook_time ON ext_open_webhook_log (tenant_id, webhook_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_open_wh_log_retry_scan ON ext_open_webhook_log (delivery_status, next_retry_time);
CREATE INDEX IF NOT EXISTS idx_ext_open_wh_log_lease_scan ON ext_open_webhook_log (delivery_status, lock_until);
CREATE INDEX IF NOT EXISTS idx_ext_open_wh_log_create_time ON ext_open_webhook_log (create_time);

COMMENT ON TABLE ext_open_webhook_log IS '开放平台出站Webhook投递台账与死信重试表';
COMMENT ON COLUMN ext_open_webhook_log.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_open_webhook_log.tenant_id IS '归属租户ID';
COMMENT ON COLUMN ext_open_webhook_log.webhook_id IS '订阅端点ID';
COMMENT ON COLUMN ext_open_webhook_log.event_id IS '标准事件全局唯一ID';
COMMENT ON COLUMN ext_open_webhook_log.event_type IS '事件类型编码';
COMMENT ON COLUMN ext_open_webhook_log.target_url_masked IS '脱敏后的目标回调URL';
COMMENT ON COLUMN ext_open_webhook_log.payload_json IS '原始出站JSON信封载荷（供重试与不可变重放）';
COMMENT ON COLUMN ext_open_webhook_log.delivery_status IS '投递状态（SUCCESS / PENDING_RETRY / RETRYING / DEAD_LETTER）';
COMMENT ON COLUMN ext_open_webhook_log.failure_category IS '失败分类（对齐WebhookFailureCategory）';
COMMENT ON COLUMN ext_open_webhook_log.http_status IS '远端HTTP响应码';
COMMENT ON COLUMN ext_open_webhook_log.resolved_ip IS 'DNS Pinning实际命中IP';
COMMENT ON COLUMN ext_open_webhook_log.response_snippet IS '截断响应体片段（<=4KB）';
COMMENT ON COLUMN ext_open_webhook_log.error_message IS '截断失败摘要';
COMMENT ON COLUMN ext_open_webhook_log.duration_ms IS '本次投递耗时（毫秒）';
COMMENT ON COLUMN ext_open_webhook_log.retry_count IS '已完成重试次数';
COMMENT ON COLUMN ext_open_webhook_log.max_retries IS '最大允许重试次数';
COMMENT ON COLUMN ext_open_webhook_log.next_retry_time IS '下一次计划退避重试时间';
COMMENT ON COLUMN ext_open_webhook_log.lock_until IS 'CAS抢占RETRYING状态租约过期时间（防节点宕机卡死）';
COMMENT ON COLUMN ext_open_webhook_log.is_test IS '是否管理台测试推送（0正式 1测试）';
COMMENT ON COLUMN ext_open_webhook_log.replay_from_log_id IS '手动重放关联的原死信/失败日志ID';
COMMENT ON COLUMN ext_open_webhook_log.trace_id IS '链路追踪ID';
COMMENT ON COLUMN ext_open_webhook_log.create_time IS '首推或重放创建时间';
COMMENT ON COLUMN ext_open_webhook_log.update_time IS '最近状态更新时间';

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
