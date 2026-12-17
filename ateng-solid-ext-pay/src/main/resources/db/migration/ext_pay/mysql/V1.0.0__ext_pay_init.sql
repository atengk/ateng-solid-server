-- ============================================================================
-- ext-pay 统一商业支付中心 MySQL 初始化脚本 (V1.0.0)
-- 独占 6 张租户隔离表与 65000 ~ 65011 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_pay_merchant (
    id                 BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id          BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID（严禁跨租户共享）',
    merchant_name      VARCHAR(120)  NOT NULL COMMENT '商户显示名称',
    merchant_code      VARCHAR(64)   NOT NULL COMMENT '租户内唯一编码（创建后不可变，组成逻辑商户键 extpay:t{tenantId}:{merchantCode}）',
    channel_type       VARCHAR(32)   NOT NULL COMMENT '支付渠道类型（WECHAT_PAY / ALIPAY / MOCK，创建后不可变）',
    app_id             VARCHAR(64)   NULL COMMENT '公开应用AppId冗余（便于列表检索）',
    external_mch_id    VARCHAR(64)   NULL COMMENT '微信直连mchId等外部商户号冗余',
    notify_token       VARCHAR(64)   NOT NULL COMMENT '全局唯一24位URL-safe高熵回调防伪令牌',
    public_config_json TEXT          NOT NULL COMMENT '非敏感公开配置JSON（验签模式、网关地址、公钥ID、证书模式等）',
    secret_config_json TEXT          NOT NULL COMMENT '严格加密敏感凭据JSON（私钥、APIv3Key、证书PEM、mockSecret等）',
    is_default         TINYINT       NOT NULL DEFAULT 0 COMMENT '是否租户内同渠道默认商户（0否 1是，同租户同渠道互斥唯一）',
    status             TINYINT       NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用；停用仅禁新单，放行在途回调与退款）',
    remark             VARCHAR(500)  NULL COMMENT '备注说明',
    version            INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time        DATETIME      NOT NULL COMMENT '创建时间',
    update_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time        DATETIME      NOT NULL COMMENT '更新时间',
    deleted            BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（存在关联订单/退款单禁止删除）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_pay_mch_code_deleted (tenant_id, merchant_code, deleted),
    UNIQUE KEY uk_ext_pay_mch_notify_token (notify_token),
    KEY idx_ext_pay_mch_tenant_ch (tenant_id, channel_type, status, is_default)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='支付中心多租户商户与渠道配置表';

CREATE TABLE IF NOT EXISTS ext_pay_order (
    id               BIGINT         NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id        BIGINT         NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    pay_order_no     VARCHAR(64)    NOT NULL COMMENT '平台全局唯一支付单号（外发outTradeNo）',
    merchant_id      BIGINT         NOT NULL COMMENT '归属ext_pay_merchant.id',
    merchant_code    VARCHAR(64)    NOT NULL COMMENT '商户编码冗余快照',
    channel_type     VARCHAR(32)    NOT NULL COMMENT '支付渠道类型（WECHAT_PAY / ALIPAY / MOCK）',
    trade_scene      VARCHAR(32)    NOT NULL COMMENT '交易场景类型（NATIVE / JSAPI / H5 / APP / PC_PAGE）',
    biz_type         VARCHAR(64)    NOT NULL COMMENT '上游业务域标签（沙箱试单固定SANDBOX_TEST）',
    biz_order_no     VARCHAR(64)    NOT NULL COMMENT '上游业务单据号（非唯一，允许关单后换渠道重试）',
    idempotency_key  VARCHAR(128)   NULL COMMENT '调用方显式幂等键',
    subject          VARCHAR(256)   NOT NULL COMMENT '商品/订单标题',
    description      VARCHAR(512)   NULL COMMENT '订单描述',
    total_amount     DECIMAL(12, 2) NOT NULL COMMENT '应付金额（元）',
    paid_amount      DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '实付确认金额（元）',
    refunded_amount  DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '累计成功已退款金额（元）',
    currency         VARCHAR(16)    NOT NULL DEFAULT 'CNY' COMMENT '币种',
    status           VARCHAR(32)    NOT NULL COMMENT '主状态（WAITING / SUCCESS / CLOSED / EXPIRED）',
    refund_status    VARCHAR(32)    NOT NULL DEFAULT 'NONE' COMMENT '正交退款态（NONE / PARTIAL / FULL）',
    channel_trade_no VARCHAR(128)   NULL COMMENT '渠道交易流水号',
    payer_identity   VARCHAR(128)   NULL COMMENT '渠道返回买家脱敏标识',
    pay_payload_json TEXT           NULL COMMENT '前端调起支付所需凭据快照JSON',
    attach           VARCHAR(256)   NULL COMMENT '透传附加数据',
    client_ip        VARCHAR(64)    NULL COMMENT '下单请求客户端IP',
    notify_url       VARCHAR(512)   NOT NULL COMMENT '本次实际外发回调地址快照',
    is_sandbox_test  TINYINT        NOT NULL DEFAULT 0 COMMENT '是否管理台沙箱试单（0正式 1沙箱）',
    expire_time      DATETIME       NOT NULL COMMENT '订单过期截止时间',
    pay_time         DATETIME       NULL COMMENT '渠道支付成功时间',
    close_time       DATETIME       NULL COMMENT '关单或过期关闭时间',
    close_reason     VARCHAR(256)   NULL COMMENT '关闭/过期原因',
    version          INT            NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by        VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time      DATETIME       NOT NULL COMMENT '创建时间',
    update_by        VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time      DATETIME       NOT NULL COMMENT '更新时间',
    deleted          BIGINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_pay_ord_no (pay_order_no),
    KEY idx_ext_pay_ord_biz (tenant_id, biz_type, biz_order_no),
    KEY idx_ext_pay_ord_idemp (tenant_id, idempotency_key),
    KEY idx_ext_pay_ord_mch_time (tenant_id, merchant_id, create_time),
    KEY idx_ext_pay_ord_status_time (tenant_id, status, create_time),
    KEY idx_ext_pay_ord_expire (status, expire_time),
    KEY idx_ext_pay_ord_ch_no (tenant_id, channel_trade_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='支付中心统一支付订单台账表';

CREATE TABLE IF NOT EXISTS ext_pay_refund (
    id                    BIGINT         NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id             BIGINT         NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    refund_no             VARCHAR(64)    NOT NULL COMMENT '平台全局唯一退款单号（外发outRefundNo）',
    out_refund_biz_no     VARCHAR(64)    NULL COMMENT '调用方可选外部退款请求流水（用于同单幂等防重）',
    pay_order_id          BIGINT         NOT NULL COMMENT '关联ext_pay_order.id',
    pay_order_no          VARCHAR(64)    NOT NULL COMMENT '关联ext_pay_order.pay_order_no',
    merchant_id           BIGINT         NOT NULL COMMENT '冗余商户主键',
    channel_type          VARCHAR(32)    NOT NULL COMMENT '支付渠道类型（WECHAT_PAY / ALIPAY / MOCK）',
    refund_amount         DECIMAL(12, 2) NOT NULL COMMENT '本次退款金额（元）',
    status                VARCHAR(32)    NOT NULL COMMENT '退款状态（PENDING / SUCCESS / FAILED）',
    reason                VARCHAR(256)   NULL COMMENT '退款原因',
    channel_refund_no     VARCHAR(128)   NULL COMMENT '渠道退款流水号',
    user_received_account VARCHAR(128)   NULL COMMENT '渠道返回的退款入账账户描述',
    fail_reason           VARCHAR(500)   NULL COMMENT '退款失败原因摘要',
    refund_time           DATETIME       NULL COMMENT '渠道确认退款成功时间',
    version               INT            NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by             VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time           DATETIME       NOT NULL COMMENT '创建时间',
    update_by             VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time           DATETIME       NOT NULL COMMENT '更新时间',
    deleted               BIGINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_pay_ref_no (refund_no),
    KEY idx_ext_pay_ref_order (tenant_id, pay_order_no, status),
    KEY idx_ext_pay_ref_biz (tenant_id, pay_order_no, out_refund_biz_no),
    KEY idx_ext_pay_ref_mch_time (tenant_id, merchant_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='支付中心统一退款单台账表';

CREATE TABLE IF NOT EXISTS ext_pay_notify_log (
    id                BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID（令牌/租户无效拒收记0）',
    merchant_id       BIGINT       NULL COMMENT '命中商户ID（未知令牌为NULL）',
    merchant_code     VARCHAR(64)  NULL COMMENT '商户编码冗余',
    channel_type      VARCHAR(32)  NOT NULL COMMENT '入站渠道标识',
    notify_token      VARCHAR(64)  NOT NULL COMMENT '入站令牌脱敏摘要',
    notify_event_type VARCHAR(32)  NOT NULL COMMENT '通知事件类型（PAYMENT / REFUND / ORDER_CLOSED / UNKNOWN）',
    pay_order_no      VARCHAR(64)  NULL COMMENT '解析出的平台订单号',
    refund_no         VARCHAR(64)  NULL COMMENT '解析出的平台退款单号',
    channel_trade_no  VARCHAR(128) NULL COMMENT '渠道交易号',
    verify_status     VARCHAR(32)  NOT NULL COMMENT '验签状态（VERIFIED / VERIFY_FAILED / REJECTED）',
    process_status    VARCHAR(32)  NOT NULL COMMENT '处理状态（PROCESSED / IGNORED_DUPLICATE / FAILED）',
    http_status       INT          NOT NULL COMMENT '返回给渠道的HTTP状态码',
    client_ip         VARCHAR(64)  NULL COMMENT '来源IP',
    headers_json      TEXT         NULL COMMENT '白名单请求头JSON',
    request_body      TEXT         NULL COMMENT '原始入站回调报文截断快照（<=16KB）',
    response_body     VARCHAR(512) NULL COMMENT '向渠道返回的应答报文',
    error_message     VARCHAR(500) NULL COMMENT '失败或验签拒止摘要',
    duration_ms       BIGINT       NOT NULL DEFAULT 0 COMMENT '处理耗时（毫秒）',
    replay_count      INT          NOT NULL DEFAULT 0 COMMENT '人工重放次数',
    create_time       DATETIME     NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_ext_pay_nlog_tenant_time (tenant_id, create_time),
    KEY idx_ext_pay_nlog_order (tenant_id, pay_order_no),
    KEY idx_ext_pay_nlog_mch (tenant_id, merchant_id, verify_status, process_status),
    KEY idx_ext_pay_nlog_create_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='支付中心异步回调通知只读日志表';

CREATE TABLE IF NOT EXISTS ext_pay_reconcile_batch (
    id                    BIGINT         NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id             BIGINT         NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    batch_no              VARCHAR(64)    NOT NULL COMMENT '全局唯一对账批次号',
    merchant_id           BIGINT         NOT NULL COMMENT '所属商户ID',
    merchant_code         VARCHAR(64)    NOT NULL COMMENT '商户编码冗余',
    channel_type          VARCHAR(32)    NOT NULL COMMENT '支付渠道类型',
    bill_date             VARCHAR(10)    NOT NULL COMMENT '对账日期yyyy-MM-dd',
    bill_type             VARCHAR(32)    NOT NULL DEFAULT 'ALL' COMMENT '账单类型（ALL / SUCCESS / REFUND）',
    source_mode           VARCHAR(32)    NOT NULL COMMENT '来源方式（CHANNEL_DOWNLOAD / MOCK_GENERATE / MANUAL_UPLOAD）',
    is_latest             TINYINT        NOT NULL DEFAULT 1 COMMENT '是否同商户同日期同类型最新批次（0否 1是）',
    status                VARCHAR(32)    NOT NULL COMMENT '批次状态（RUNNING / MATCHED / HAS_DIFF / FAILED）',
    channel_total_count   INT            NOT NULL DEFAULT 0 COMMENT '渠道汇总笔数',
    channel_total_amount  DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '渠道汇总支付金额（元）',
    channel_refund_amount DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '渠道汇总退款金额（元）',
    local_total_count     INT            NOT NULL DEFAULT 0 COMMENT '本地汇总笔数',
    local_total_amount    DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '本地汇总支付金额（元）',
    local_refund_amount   DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '本地汇总退款金额（元）',
    diff_count            INT            NOT NULL DEFAULT 0 COMMENT '差异总数',
    unresolved_diff_count INT            NOT NULL DEFAULT 0 COMMENT '未决差异数',
    error_message         VARCHAR(500)   NULL COMMENT '异常摘要',
    create_by             VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time           DATETIME       NOT NULL COMMENT '创建时间',
    finish_time           DATETIME       NULL COMMENT '完成时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_pay_rec_batch_no (batch_no),
    KEY idx_ext_pay_rec_mch_date (tenant_id, merchant_id, bill_date, bill_type, is_latest)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='支付中心日终对账不可变批次表';

CREATE TABLE IF NOT EXISTS ext_pay_reconcile_diff (
    id               BIGINT         NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id        BIGINT         NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    batch_id         BIGINT         NOT NULL COMMENT '关联ext_pay_reconcile_batch.id',
    merchant_id      BIGINT         NOT NULL COMMENT '商户ID',
    bill_date        VARCHAR(10)    NOT NULL COMMENT '对账日期yyyy-MM-dd',
    diff_type        VARCHAR(32)    NOT NULL COMMENT '差异类型（CHANNEL_ONLY / LOCAL_ONLY / AMOUNT_MISMATCH / STATUS_MISMATCH / REFUND_MISMATCH）',
    pay_order_no     VARCHAR(64)    NULL COMMENT '平台支付单号',
    refund_no        VARCHAR(64)    NULL COMMENT '平台退款单号',
    channel_trade_no VARCHAR(128)   NULL COMMENT '渠道交易流水号',
    channel_amount   DECIMAL(12, 2) NULL COMMENT '渠道金额（元）',
    local_amount     DECIMAL(12, 2) NULL COMMENT '本地金额（元）',
    channel_state    VARCHAR(64)    NULL COMMENT '渠道状态',
    local_state      VARCHAR(64)    NULL COMMENT '本地状态',
    raw_line_json    TEXT           NULL COMMENT '渠道原始行快照JSON',
    handle_status    VARCHAR(32)    NOT NULL DEFAULT 'PENDING' COMMENT '处置状态（PENDING / AUTO_FIXED / HANDLED / IGNORED）',
    handle_remark    VARCHAR(500)   NULL COMMENT '人工处理/忽略备注或自动补账记录',
    handled_by       VARCHAR(64)    NULL COMMENT '处置人',
    handled_time     DATETIME       NULL COMMENT '处置时间',
    version          INT            NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by        VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time      DATETIME       NOT NULL COMMENT '创建时间',
    update_by        VARCHAR(64)    NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time      DATETIME       NOT NULL COMMENT '更新时间',
    deleted          BIGINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    KEY idx_ext_pay_rdiff_batch (tenant_id, batch_id, handle_status, diff_type),
    KEY idx_ext_pay_rdiff_order (tenant_id, pay_order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='支付中心对账差异明细表';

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
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65001, 65000, 'F', '商户配置查询', NULL, NULL, NULL, NULL, 'ext:pay:merchant:query', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65002, 65000, 'F', '商户配置管理', NULL, NULL, NULL, NULL, 'ext:pay:merchant:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65003, 65000, 'F', '支付订单查询', NULL, NULL, NULL, NULL, 'ext:pay:order:query', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65004, 65000, 'F', '订单查单关单', NULL, NULL, NULL, NULL, 'ext:pay:order:operate', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65005, 65000, 'F', '退款记录查询', NULL, NULL, NULL, NULL, 'ext:pay:refund:query', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65006, 65000, 'F', '发起原路退款', NULL, NULL, NULL, NULL, 'ext:pay:refund:create', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65006);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65007, 65000, 'F', '通知日志查询', NULL, NULL, NULL, NULL, 'ext:pay:notify:query', NULL,
       7, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65007);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65008, 65000, 'F', '通知失败重放', NULL, NULL, NULL, NULL, 'ext:pay:notify:replay', NULL,
       8, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65008);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65009, 65000, 'F', '对账记录查询', NULL, NULL, NULL, NULL, 'ext:pay:reconcile:query', NULL,
       9, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65009);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65010, 65000, 'F', '对账执行与处置', NULL, NULL, NULL, NULL, 'ext:pay:reconcile:operate', NULL,
       10, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65010);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 65011, 65000, 'F', '沙箱收银测试', NULL, NULL, NULL, NULL, 'ext:pay:sandbox:test', NULL,
       11, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 65011);
