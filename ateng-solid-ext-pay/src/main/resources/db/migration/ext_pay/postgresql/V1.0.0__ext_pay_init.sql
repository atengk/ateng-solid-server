-- ============================================================================
-- ext-pay 统一商业支付中心 PostgreSQL 初始化脚本 (V1.0.0)
-- 独占 6 张租户隔离表与 65000 ~ 65011 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_pay_merchant (
    id                 BIGINT        NOT NULL,
    tenant_id          BIGINT        NOT NULL DEFAULT 0,
    merchant_name      VARCHAR(120)  NOT NULL,
    merchant_code      VARCHAR(64)   NOT NULL,
    channel_type       VARCHAR(32)   NOT NULL,
    app_id             VARCHAR(64)   NULL,
    external_mch_id    VARCHAR(64)   NULL,
    notify_token       VARCHAR(64)   NOT NULL,
    public_config_json TEXT          NOT NULL,
    secret_config_json TEXT          NOT NULL,
    is_default         SMALLINT      NOT NULL DEFAULT 0,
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

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_pay_mch_code_deleted ON ext_pay_merchant (tenant_id, merchant_code, deleted);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_pay_mch_notify_token ON ext_pay_merchant (notify_token);
CREATE INDEX IF NOT EXISTS idx_ext_pay_mch_tenant_ch ON ext_pay_merchant (tenant_id, channel_type, status, is_default);

COMMENT ON TABLE ext_pay_merchant IS '支付中心多租户商户与渠道配置表';
COMMENT ON COLUMN ext_pay_merchant.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_pay_merchant.tenant_id IS '所属租户ID（严禁跨租户共享）';
COMMENT ON COLUMN ext_pay_merchant.merchant_name IS '商户显示名称';
COMMENT ON COLUMN ext_pay_merchant.merchant_code IS '租户内唯一编码（创建后不可变）';
COMMENT ON COLUMN ext_pay_merchant.channel_type IS '支付渠道类型（WECHAT_PAY / ALIPAY / MOCK）';
COMMENT ON COLUMN ext_pay_merchant.app_id IS '公开应用AppId冗余';
COMMENT ON COLUMN ext_pay_merchant.external_mch_id IS '外部商户号冗余';
COMMENT ON COLUMN ext_pay_merchant.notify_token IS '全局唯一24位URL-safe高熵回调防伪令牌';
COMMENT ON COLUMN ext_pay_merchant.public_config_json IS '非敏感公开配置JSON';
COMMENT ON COLUMN ext_pay_merchant.secret_config_json IS '严格加密敏感凭据JSON';
COMMENT ON COLUMN ext_pay_merchant.is_default IS '是否租户内同渠道默认商户（0否 1是）';
COMMENT ON COLUMN ext_pay_merchant.status IS '状态（0启用 1停用）';
COMMENT ON COLUMN ext_pay_merchant.remark IS '备注说明';
COMMENT ON COLUMN ext_pay_merchant.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_pay_merchant.deleted IS '逻辑删除标识';

CREATE TABLE IF NOT EXISTS ext_pay_order (
    id               BIGINT         NOT NULL,
    tenant_id        BIGINT         NOT NULL DEFAULT 0,
    pay_order_no     VARCHAR(64)    NOT NULL,
    merchant_id      BIGINT         NOT NULL,
    merchant_code    VARCHAR(64)    NOT NULL,
    channel_type     VARCHAR(32)    NOT NULL,
    trade_scene      VARCHAR(32)    NOT NULL,
    biz_type         VARCHAR(64)    NOT NULL,
    biz_order_no     VARCHAR(64)    NOT NULL,
    idempotency_key  VARCHAR(128)   NULL,
    subject          VARCHAR(256)   NOT NULL,
    description      VARCHAR(512)   NULL,
    total_amount     NUMERIC(12, 2) NOT NULL,
    paid_amount      NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    refunded_amount  NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    currency         VARCHAR(16)    NOT NULL DEFAULT 'CNY',
    status           VARCHAR(32)    NOT NULL,
    refund_status    VARCHAR(32)    NOT NULL DEFAULT 'NONE',
    channel_trade_no VARCHAR(128)   NULL,
    payer_identity   VARCHAR(128)   NULL,
    pay_payload_json TEXT           NULL,
    attach           VARCHAR(256)   NULL,
    client_ip        VARCHAR(64)    NULL,
    notify_url       VARCHAR(512)   NOT NULL,
    is_sandbox_test  SMALLINT       NOT NULL DEFAULT 0,
    expire_time      TIMESTAMP      NOT NULL,
    pay_time         TIMESTAMP      NULL,
    close_time       TIMESTAMP      NULL,
    close_reason     VARCHAR(256)   NULL,
    version          INT            NOT NULL DEFAULT 0,
    create_by        VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM',
    create_time      TIMESTAMP      NOT NULL,
    update_by        VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM',
    update_time      TIMESTAMP      NOT NULL,
    deleted          BIGINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_pay_ord_no ON ext_pay_order (pay_order_no);
CREATE INDEX IF NOT EXISTS idx_ext_pay_ord_biz ON ext_pay_order (tenant_id, biz_type, biz_order_no);
CREATE INDEX IF NOT EXISTS idx_ext_pay_ord_idemp ON ext_pay_order (tenant_id, idempotency_key);
CREATE INDEX IF NOT EXISTS idx_ext_pay_ord_mch_time ON ext_pay_order (tenant_id, merchant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_pay_ord_status_time ON ext_pay_order (tenant_id, status, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_pay_ord_expire ON ext_pay_order (status, expire_time);
CREATE INDEX IF NOT EXISTS idx_ext_pay_ord_ch_no ON ext_pay_order (tenant_id, channel_trade_no);

COMMENT ON TABLE ext_pay_order IS '支付中心统一支付订单台账表';
COMMENT ON COLUMN ext_pay_order.pay_order_no IS '平台全局唯一支付单号';
COMMENT ON COLUMN ext_pay_order.biz_order_no IS '上游业务单据号（非唯一）';
COMMENT ON COLUMN ext_pay_order.status IS '主状态（WAITING / SUCCESS / CLOSED / EXPIRED）';
COMMENT ON COLUMN ext_pay_order.refund_status IS '正交退款态（NONE / PARTIAL / FULL）';

CREATE TABLE IF NOT EXISTS ext_pay_refund (
    id                    BIGINT         NOT NULL,
    tenant_id             BIGINT         NOT NULL DEFAULT 0,
    refund_no             VARCHAR(64)    NOT NULL,
    out_refund_biz_no     VARCHAR(64)    NULL,
    pay_order_id          BIGINT         NOT NULL,
    pay_order_no          VARCHAR(64)    NOT NULL,
    merchant_id           BIGINT         NOT NULL,
    channel_type          VARCHAR(32)    NOT NULL,
    refund_amount         NUMERIC(12, 2) NOT NULL,
    status                VARCHAR(32)    NOT NULL,
    reason                VARCHAR(256)   NULL,
    channel_refund_no     VARCHAR(128)   NULL,
    user_received_account VARCHAR(128)   NULL,
    fail_reason           VARCHAR(500)   NULL,
    refund_time           TIMESTAMP      NULL,
    version               INT            NOT NULL DEFAULT 0,
    create_by             VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM',
    create_time           TIMESTAMP      NOT NULL,
    update_by             VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM',
    update_time           TIMESTAMP      NOT NULL,
    deleted               BIGINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_pay_ref_no ON ext_pay_refund (refund_no);
CREATE INDEX IF NOT EXISTS idx_ext_pay_ref_order ON ext_pay_refund (tenant_id, pay_order_no, status);
CREATE INDEX IF NOT EXISTS idx_ext_pay_ref_biz ON ext_pay_refund (tenant_id, pay_order_no, out_refund_biz_no);
CREATE INDEX IF NOT EXISTS idx_ext_pay_ref_mch_time ON ext_pay_refund (tenant_id, merchant_id, create_time);

COMMENT ON TABLE ext_pay_refund IS '支付中心统一退款单台账表';
COMMENT ON COLUMN ext_pay_refund.refund_no IS '平台全局唯一退款单号';
COMMENT ON COLUMN ext_pay_refund.status IS '退款状态（PENDING / SUCCESS / FAILED）';

CREATE TABLE IF NOT EXISTS ext_pay_notify_log (
    id                BIGINT       NOT NULL,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    merchant_id       BIGINT       NULL,
    merchant_code     VARCHAR(64)  NULL,
    channel_type      VARCHAR(32)  NOT NULL,
    notify_token      VARCHAR(64)  NOT NULL,
    notify_event_type VARCHAR(32)  NOT NULL,
    pay_order_no      VARCHAR(64)  NULL,
    refund_no         VARCHAR(64)  NULL,
    channel_trade_no  VARCHAR(128) NULL,
    verify_status     VARCHAR(32)  NOT NULL,
    process_status    VARCHAR(32)  NOT NULL,
    http_status       INT          NOT NULL,
    client_ip         VARCHAR(64)  NULL,
    headers_json      TEXT         NULL,
    request_body      TEXT         NULL,
    response_body     VARCHAR(512) NULL,
    error_message     VARCHAR(500) NULL,
    duration_ms       BIGINT       NOT NULL DEFAULT 0,
    replay_count      INT          NOT NULL DEFAULT 0,
    create_time       TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_pay_nlog_tenant_time ON ext_pay_notify_log (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_pay_nlog_order ON ext_pay_notify_log (tenant_id, pay_order_no);
CREATE INDEX IF NOT EXISTS idx_ext_pay_nlog_mch ON ext_pay_notify_log (tenant_id, merchant_id, verify_status, process_status);
CREATE INDEX IF NOT EXISTS idx_ext_pay_nlog_create_time ON ext_pay_notify_log (create_time);

COMMENT ON TABLE ext_pay_notify_log IS '支付中心异步回调通知只读日志表';

CREATE TABLE IF NOT EXISTS ext_pay_reconcile_batch (
    id                    BIGINT         NOT NULL,
    tenant_id             BIGINT         NOT NULL DEFAULT 0,
    batch_no              VARCHAR(64)    NOT NULL,
    merchant_id           BIGINT         NOT NULL,
    merchant_code         VARCHAR(64)    NOT NULL,
    channel_type          VARCHAR(32)    NOT NULL,
    bill_date             VARCHAR(10)    NOT NULL,
    bill_type             VARCHAR(32)    NOT NULL DEFAULT 'ALL',
    source_mode           VARCHAR(32)    NOT NULL,
    is_latest             SMALLINT       NOT NULL DEFAULT 1,
    status                VARCHAR(32)    NOT NULL,
    channel_total_count   INT            NOT NULL DEFAULT 0,
    channel_total_amount  NUMERIC(14, 2) NOT NULL DEFAULT 0.00,
    channel_refund_amount NUMERIC(14, 2) NOT NULL DEFAULT 0.00,
    local_total_count     INT            NOT NULL DEFAULT 0,
    local_total_amount    NUMERIC(14, 2) NOT NULL DEFAULT 0.00,
    local_refund_amount   NUMERIC(14, 2) NOT NULL DEFAULT 0.00,
    diff_count            INT            NOT NULL DEFAULT 0,
    unresolved_diff_count INT            NOT NULL DEFAULT 0,
    error_message         VARCHAR(500)   NULL,
    create_by             VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM',
    create_time           TIMESTAMP      NOT NULL,
    finish_time           TIMESTAMP      NULL,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_pay_rec_batch_no ON ext_pay_reconcile_batch (batch_no);
CREATE INDEX IF NOT EXISTS idx_ext_pay_rec_mch_date ON ext_pay_reconcile_batch (tenant_id, merchant_id, bill_date, bill_type, is_latest);

COMMENT ON TABLE ext_pay_reconcile_batch IS '支付中心日终对账不可变批次表';

CREATE TABLE IF NOT EXISTS ext_pay_reconcile_diff (
    id               BIGINT         NOT NULL,
    tenant_id        BIGINT         NOT NULL DEFAULT 0,
    batch_id         BIGINT         NOT NULL,
    merchant_id      BIGINT         NOT NULL,
    bill_date        VARCHAR(10)    NOT NULL,
    diff_type        VARCHAR(32)    NOT NULL,
    pay_order_no     VARCHAR(64)    NULL,
    refund_no        VARCHAR(64)    NULL,
    channel_trade_no VARCHAR(128)   NULL,
    channel_amount   NUMERIC(12, 2) NULL,
    local_amount     NUMERIC(12, 2) NULL,
    channel_state    VARCHAR(64)    NULL,
    local_state      VARCHAR(64)    NULL,
    raw_line_json    TEXT           NULL,
    handle_status    VARCHAR(32)    NOT NULL DEFAULT 'PENDING',
    handle_remark    VARCHAR(500)   NULL,
    handled_by       VARCHAR(64)    NULL,
    handled_time     TIMESTAMP      NULL,
    version          INT            NOT NULL DEFAULT 0,
    create_by        VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM',
    create_time      TIMESTAMP      NOT NULL,
    update_by        VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM',
    update_time      TIMESTAMP      NOT NULL,
    deleted          BIGINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_pay_rdiff_batch ON ext_pay_reconcile_diff (tenant_id, batch_id, handle_status, diff_type);
CREATE INDEX IF NOT EXISTS idx_ext_pay_rdiff_order ON ext_pay_reconcile_diff (tenant_id, pay_order_no);

COMMENT ON TABLE ext_pay_reconcile_diff IS '支付中心对账差异明细表';

-- ----------------------------------------------------------------------------
-- ext-pay 确定性菜单与按钮权限种子（65000 ~ 65011，挂于 2000 基础配置目录，platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65000, 2000, 'C', '支付中心', 'ExtPay', '/ext/pay', 'ext/pay/index', NULL, NULL, 'Wallet',
       10, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65001, 65000, 'F', '商户配置查询', NULL, NULL, NULL, NULL, 'ext:pay:merchant:query', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65002, 65000, 'F', '商户配置管理', NULL, NULL, NULL, NULL, 'ext:pay:merchant:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65003, 65000, 'F', '支付订单查询', NULL, NULL, NULL, NULL, 'ext:pay:order:query', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65004, 65000, 'F', '订单查单关单', NULL, NULL, NULL, NULL, 'ext:pay:order:operate', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65005, 65000, 'F', '退款记录查询', NULL, NULL, NULL, NULL, 'ext:pay:refund:query', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65006, 65000, 'F', '发起原路退款', NULL, NULL, NULL, NULL, 'ext:pay:refund:create', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65006);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65007, 65000, 'F', '通知日志查询', NULL, NULL, NULL, NULL, 'ext:pay:notify:query', NULL,
       7, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65007);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65008, 65000, 'F', '通知失败重放', NULL, NULL, NULL, NULL, 'ext:pay:notify:replay', NULL,
       8, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65008);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65009, 65000, 'F', '对账记录查询', NULL, NULL, NULL, NULL, 'ext:pay:reconcile:query', NULL,
       9, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65009);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65010, 65000, 'F', '对账执行与处置', NULL, NULL, NULL, NULL, 'ext:pay:reconcile:operate', NULL,
       10, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65010);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65011, 65000, 'F', '沙箱收银测试', NULL, NULL, NULL, NULL, 'ext:pay:sandbox:test', NULL,
       11, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65011);
