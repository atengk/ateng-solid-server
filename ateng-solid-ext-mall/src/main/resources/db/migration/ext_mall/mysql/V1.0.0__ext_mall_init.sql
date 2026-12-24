-- ============================================================================
-- ext-mall 精简示范精品商城 MySQL 初始化脚本 (V1.0.0)
-- 独占 9 张租户隔离表与 67000 ~ 67504 确定性菜单权限种子（platform_only=0）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_mall_banner (
    id           BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id    BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    title        VARCHAR(120) NOT NULL COMMENT '轮播标题',
    image_url    VARCHAR(512) NOT NULL COMMENT '图片相对对象键或HTTPS外链',
    link_type    VARCHAR(32)  NOT NULL DEFAULT 'NONE' COMMENT '站内白名单跳转类型（PRODUCT / CATEGORY / NONE）',
    link_target  VARCHAR(64)  NULL COMMENT '跳转目标ID（SPU或分类雪花ID字符串）',
    sort         INT          NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    status       TINYINT      NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    create_by    VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time  DATETIME     NOT NULL COMMENT '创建时间',
    update_by    VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time  DATETIME     NOT NULL COMMENT '更新时间',
    deleted      BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    KEY idx_ext_mall_bnr_tenant_sort (tenant_id, status, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商城首页轮播配置表';

CREATE TABLE IF NOT EXISTS ext_mall_category (
    id            BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id     BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    parent_id     BIGINT       NOT NULL DEFAULT 0 COMMENT '父分类ID（0为一级分类，最多两级）',
    category_name VARCHAR(64)  NOT NULL COMMENT '分类名称',
    icon_url      VARCHAR(512) NULL COMMENT '图标相对对象键或HTTPS外链',
    sort          INT          NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    status        TINYINT      NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    create_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time   DATETIME     NOT NULL COMMENT '创建时间',
    update_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time   DATETIME     NOT NULL COMMENT '更新时间',
    deleted       BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mall_cat_parent_name_del (tenant_id, parent_id, category_name, deleted),
    KEY idx_ext_mall_cat_tenant_parent (tenant_id, parent_id, status, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商城两级商品分类表';

CREATE TABLE IF NOT EXISTS ext_mall_spu (
    id                 BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id          BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    spu_code           VARCHAR(64)   NOT NULL COMMENT '商品编码（租户内未删唯一，留空生成SPU+雪花ID）',
    spu_name           VARCHAR(160)  NOT NULL COMMENT '商品名称',
    subtitle           VARCHAR(255)  NULL COMMENT '商品副标题/卖点',
    category_id        BIGINT        NOT NULL COMMENT '所属分类ID（一级或二级）',
    spec_mode          VARCHAR(16)   NOT NULL DEFAULT 'SINGLE' COMMENT '规格模式（SINGLE / MULTI）',
    spec_schema_json   TEXT          NOT NULL COMMENT '多规格维度定义JSON（单规格为[]）',
    cover_url          VARCHAR(512)  NOT NULL COMMENT '主封面图相对对象键或HTTPS外链',
    slider_images_json TEXT          NOT NULL COMMENT '轮播图数组JSON（仅存对象键或HTTPS外链）',
    detail_blocks_json TEXT          NOT NULL COMMENT '纯结构化详情图文块JSON（禁存HTML）',
    min_price          DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '启用SKU最低售价快照（元）',
    max_price          DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '启用SKU最高售价快照（元）',
    sales_count        INT           NOT NULL DEFAULT 0 COMMENT '净销量展示快照（支付加/退款减，下限0）',
    is_recommended     TINYINT       NOT NULL DEFAULT 0 COMMENT '是否首页推荐（0否 1是）',
    sale_status        VARCHAR(16)   NOT NULL DEFAULT 'DRAFT' COMMENT '上架状态（DRAFT / ON_SALE / OFF_SALE）',
    sort               INT           NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    version            INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time        DATETIME      NOT NULL COMMENT '创建时间',
    update_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time        DATETIME      NOT NULL COMMENT '更新时间',
    deleted            BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mall_spu_tenant_code_del (tenant_id, spu_code, deleted),
    KEY idx_ext_mall_spu_tenant_sale (tenant_id, sale_status, is_recommended, sort),
    KEY idx_ext_mall_spu_tenant_cat (tenant_id, category_id, sale_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商城商品SPU主表';

CREATE TABLE IF NOT EXISTS ext_mall_sku (
    id               BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id        BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    spu_id           BIGINT        NOT NULL COMMENT '所属SPU主键',
    sku_code         VARCHAR(64)   NOT NULL COMMENT 'SKU编码（租户内未删唯一，留空生成SKU+雪花ID）',
    spec_label       VARCHAR(160)  NOT NULL COMMENT '规格拼接展示文案（单规格为“默认规格”）',
    spec_values_json VARCHAR(512)  NOT NULL COMMENT '规格键值数组JSON（单规格为[]）',
    price            DECIMAL(12,2) NOT NULL COMMENT '销售单价（元）',
    market_price     DECIMAL(12,2) NULL COMMENT '划线参考价（元）',
    stock            INT           NOT NULL DEFAULT 0 COMMENT '可售原子扣减库存（无冗余locked_stock）',
    sold_count       INT           NOT NULL DEFAULT 0 COMMENT '净已售计数（支付加/退款减，下限0）',
    image_url        VARCHAR(512)  NULL COMMENT 'SKU专属图相对对象键或HTTPS外链',
    status           TINYINT       NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    version          INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by        VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time      DATETIME      NOT NULL COMMENT '创建时间',
    update_by        VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time      DATETIME      NOT NULL COMMENT '更新时间',
    deleted          BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mall_sku_tenant_code_del (tenant_id, sku_code, deleted),
    KEY idx_ext_mall_sku_tenant_spu (tenant_id, spu_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商城商品规格SKU表';

CREATE TABLE IF NOT EXISTS ext_mall_cart_item (
    id          BIGINT      NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id   BIGINT      NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    member_id   BIGINT      NOT NULL COMMENT '会员ID（ext_member_user.id）',
    spu_id      BIGINT      NOT NULL COMMENT '所属SPU主键',
    sku_id      BIGINT      NOT NULL COMMENT '规格SKU主键',
    qty         INT         NOT NULL COMMENT '加购数量（1~99）',
    selected    TINYINT     NOT NULL DEFAULT 1 COMMENT '是否勾选（0否 1是）',
    create_by   VARCHAR(64) NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time DATETIME    NOT NULL COMMENT '创建时间',
    update_by   VARCHAR(64) NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time DATETIME    NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mall_cart_member_sku (tenant_id, member_id, sku_id),
    KEY idx_ext_mall_cart_member_time (tenant_id, member_id, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商城会员购物车表（无软删物理表）';

CREATE TABLE IF NOT EXISTS ext_mall_address (
    id             BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id      BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    member_id      BIGINT       NOT NULL COMMENT '会员ID（ext_member_user.id）',
    receiver_name  VARCHAR(64)  NOT NULL COMMENT '收货人姓名',
    receiver_phone VARCHAR(128) NOT NULL COMMENT '收货手机号（DeterministicEncryptTypeHandler加密）',
    province_name  VARCHAR(64)  NOT NULL COMMENT '省份名称',
    province_code  VARCHAR(16)  NULL COMMENT '省份行政编码（可选）',
    city_name      VARCHAR(64)  NOT NULL COMMENT '城市名称',
    city_code      VARCHAR(16)  NULL COMMENT '城市行政编码（可选）',
    district_name  VARCHAR(64)  NOT NULL COMMENT '区县名称',
    district_code  VARCHAR(16)  NULL COMMENT '区县行政编码（可选）',
    detail_address VARCHAR(255) NOT NULL COMMENT '详细门牌地址',
    is_default     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否默认地址（0否 1是）',
    create_by      VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time    DATETIME     NOT NULL COMMENT '创建时间',
    update_by      VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time    DATETIME     NOT NULL COMMENT '更新时间',
    deleted        BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    KEY idx_ext_mall_addr_member_def (tenant_id, member_id, is_default)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商城会员收货地址表';

CREATE TABLE IF NOT EXISTS ext_mall_order (
    id                BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    order_no          VARCHAR(64)   NOT NULL COMMENT '全局唯一商城订单号（MO+雪花ID）',
    member_id         BIGINT        NOT NULL COMMENT '下单会员ID',
    status            VARCHAR(24)   NOT NULL COMMENT '订单主状态（PENDING_PAY/PENDING_SHIP/SHIPPED/COMPLETED/CLOSED）',
    after_sale_status VARCHAR(24)   NOT NULL DEFAULT 'NONE' COMMENT '正交售后状态（NONE/IN_PROGRESS/REFUNDED）',
    goods_amount      DECIMAL(12,2) NOT NULL COMMENT '商品总金额（元）',
    freight_amount    DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '运费金额（首期固定0.00默认包邮）',
    pay_amount        DECIMAL(12,2) NOT NULL COMMENT '实付/应付总金额（元）',
    receiver_name     VARCHAR(64)   NOT NULL COMMENT '收货人姓名快照',
    receiver_phone    VARCHAR(128)  NOT NULL COMMENT '收货手机号快照（DeterministicEncryptTypeHandler加密）',
    receiver_region   VARCHAR(192)  NOT NULL COMMENT '省市区拼接快照',
    receiver_address  VARCHAR(255)  NOT NULL COMMENT '详细地址快照',
    buyer_remark      VARCHAR(255)  NULL COMMENT '买家留言',
    merchant_remark   VARCHAR(500)  NULL COMMENT '后台商家备注',
    pay_order_no      VARCHAR(64)   NULL COMMENT '当前关联ext_pay支付单号',
    pay_channel       VARCHAR(32)   NULL COMMENT '支付渠道（WECHAT_PAY / MOCK 等）',
    pay_time          DATETIME      NULL COMMENT '支付成功时间',
    pay_anomaly       TINYINT       NOT NULL DEFAULT 0 COMMENT '极端迟到支付异常标记（0正常 1需人工核退）',
    expire_time       DATETIME      NOT NULL COMMENT '未支付自动关单截止时间',
    ship_company      VARCHAR(64)   NULL COMMENT '物流公司名称',
    ship_no           VARCHAR(64)   NULL COMMENT '物流运单号',
    ship_time         DATETIME      NULL COMMENT '商家发货时间',
    receive_time      DATETIME      NULL COMMENT '确认收货完成时间',
    close_time        DATETIME      NULL COMMENT '订单关闭时间',
    close_reason      VARCHAR(255)  NULL COMMENT '关单原因（取消/超时/售后退款完成）',
    version           INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by         VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time       DATETIME      NOT NULL COMMENT '创建时间',
    update_by         VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time       DATETIME      NOT NULL COMMENT '更新时间',
    deleted           BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mall_ord_no (order_no),
    KEY idx_ext_mall_ord_tenant_mem (tenant_id, member_id, create_time),
    KEY idx_ext_mall_ord_tenant_stat (tenant_id, status, after_sale_status, create_time),
    KEY idx_ext_mall_ord_expire_scan (status, expire_time, id),
    KEY idx_ext_mall_ord_auto_recv (status, after_sale_status, ship_time, id),
    KEY idx_ext_mall_ord_pay_no (tenant_id, pay_order_no),
    KEY idx_ext_mall_ord_phone (tenant_id, receiver_phone)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商城订单主表';

CREATE TABLE IF NOT EXISTS ext_mall_order_item (
    id          BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id   BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    order_id    BIGINT        NOT NULL COMMENT '所属订单主键',
    order_no    VARCHAR(64)   NOT NULL COMMENT '所属订单号快照',
    spu_id      BIGINT        NOT NULL COMMENT '商品SPU主键快照',
    sku_id      BIGINT        NOT NULL COMMENT '规格SKU主键快照',
    spu_name    VARCHAR(160)  NOT NULL COMMENT '下单时商品标题快照',
    spec_label  VARCHAR(160)  NOT NULL COMMENT '下单时规格文案快照',
    image_url   VARCHAR(512)  NOT NULL COMMENT '下单时主图相对对象键或HTTPS外链快照',
    unit_price  DECIMAL(12,2) NOT NULL COMMENT '下单时单价快照（元）',
    qty         INT           NOT NULL COMMENT '购买数量',
    subtotal    DECIMAL(12,2) NOT NULL COMMENT '小计金额快照（元）',
    PRIMARY KEY (id),
    KEY idx_ext_mall_oi_tenant_ord (tenant_id, order_id),
    KEY idx_ext_mall_oi_tenant_spu (tenant_id, spu_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商城订单明细不可变快照表（无软删）';

CREATE TABLE IF NOT EXISTS ext_mall_after_sale (
    id                  BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id           BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    after_sale_no       VARCHAR(64)   NOT NULL COMMENT '全局唯一售后单号（MA+雪花ID）',
    order_id            BIGINT        NOT NULL COMMENT '关联商城订单主键',
    order_no            VARCHAR(64)   NOT NULL COMMENT '关联商城订单号',
    member_id           BIGINT        NOT NULL COMMENT '申请会员ID',
    after_sale_type     VARCHAR(24)   NOT NULL COMMENT '售后类型（REFUND_ONLY / RETURN_REFUND）',
    status              VARCHAR(24)   NOT NULL COMMENT '售后状态（APPLIED/APPROVED/REJECTED/REFUNDING/REFUNDED/CANCELED）',
    refund_amount       DECIMAL(12,2) NOT NULL COMMENT '整单申请退款金额（元）',
    reason              VARCHAR(255)  NOT NULL COMMENT '申请原因',
    description         VARCHAR(500)  NULL COMMENT '补充说明',
    evidence_json       TEXT          NOT NULL COMMENT '私有凭证图对象键数组JSON（最多6张）',
    return_instructions VARCHAR(500)  NULL COMMENT '商家退货收件地址与寄回说明',
    return_company      VARCHAR(64)   NULL COMMENT '买家回填退货物流公司',
    return_no           VARCHAR(64)   NULL COMMENT '买家回填退货物流单号',
    audit_remark        VARCHAR(500)  NULL COMMENT '商家审核意见或驳回原因',
    audit_time          DATETIME      NULL COMMENT '审核时间',
    pay_refund_no       VARCHAR(64)   NULL COMMENT '关联ext_pay退款单号',
    out_refund_biz_no   VARCHAR(96)   NULL COMMENT '当前重试幂等流水号（{afterSaleNo}-R{retrySeq}）',
    retry_seq           INT           NOT NULL DEFAULT 0 COMMENT '退款发起重试序号',
    refund_fail_reason  VARCHAR(500)  NULL COMMENT '退款失败原因摘要',
    refund_time         DATETIME      NULL COMMENT '退款完成时间',
    version             INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by           VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time         DATETIME      NOT NULL COMMENT '创建时间',
    update_by           VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time         DATETIME      NOT NULL COMMENT '更新时间',
    deleted             BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mall_as_no (after_sale_no),
    KEY idx_ext_mall_as_tenant_ord (tenant_id, order_id, status),
    KEY idx_ext_mall_as_tenant_mem (tenant_id, member_id, create_time),
    KEY idx_ext_mall_as_tenant_stat (tenant_id, status, create_time),
    KEY idx_ext_mall_as_refund_scan (status, update_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商城整单售后退款台账表';

-- ----------------------------------------------------------------------------
-- ext-mall 确定性菜单与按钮权限种子（67000 ~ 67504，全量 platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67000, 0, 'M', '商城管理', 'ExtMall', '/ext/mall', NULL, '/ext/mall/products', NULL, 'ShoppingBag',
       65, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67100, 67000, 'C', '首页配置', 'ExtMallBanners', '/ext/mall/banners', 'ext/mall/banners/index', NULL, 'ext:mall:banner:list', 'Image',
       1, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67100);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67101, 67100, 'F', '新增轮播', NULL, NULL, NULL, NULL, 'ext:mall:banner:create', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67101);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67102, 67100, 'F', '编辑与启停轮播', NULL, NULL, NULL, NULL, 'ext:mall:banner:update', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67102);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67103, 67100, 'F', '删除轮播', NULL, NULL, NULL, NULL, 'ext:mall:banner:delete', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67103);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67200, 67000, 'C', '商品分类', 'ExtMallCategories', '/ext/mall/categories', 'ext/mall/categories/index', NULL, 'ext:mall:category:list', 'FolderTree',
       2, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67200);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67201, 67200, 'F', '新增分类', NULL, NULL, NULL, NULL, 'ext:mall:category:create', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67201);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67202, 67200, 'F', '编辑与启停分类', NULL, NULL, NULL, NULL, 'ext:mall:category:update', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67202);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67203, 67200, 'F', '删除分类', NULL, NULL, NULL, NULL, 'ext:mall:category:delete', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67203);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67300, 67000, 'C', '商品管理', 'ExtMallProducts', '/ext/mall/products', 'ext/mall/products/index', NULL, 'ext:mall:product:list', 'Package',
       3, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67300);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67301, 67300, 'F', '新增商品', NULL, NULL, NULL, NULL, 'ext:mall:product:create', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67301);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67302, 67300, 'F', '编辑商品', NULL, NULL, NULL, NULL, 'ext:mall:product:update', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67302);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67303, 67300, 'F', '删除商品', NULL, NULL, NULL, NULL, 'ext:mall:product:delete', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67303);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67304, 67300, 'F', '商品上下架', NULL, NULL, NULL, NULL, 'ext:mall:product:status', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67304);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67305, 67300, 'F', '快捷调库存', NULL, NULL, NULL, NULL, 'ext:mall:product:stock', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67305);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67400, 67000, 'C', '订单管理', 'ExtMallOrders', '/ext/mall/orders', 'ext/mall/orders/index', NULL, 'ext:mall:order:list', 'ReceiptText',
       4, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67400);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67401, 67400, 'F', '订单详情查询', NULL, NULL, NULL, NULL, 'ext:mall:order:query', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67401);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67402, 67400, 'F', '订单发货与改物流', NULL, NULL, NULL, NULL, 'ext:mall:order:ship', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67402);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67403, 67400, 'F', '订单商家备注', NULL, NULL, NULL, NULL, 'ext:mall:order:remark', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67403);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67500, 67000, 'C', '售后退款', 'ExtMallAfterSales', '/ext/mall/after-sales', 'ext/mall/after-sales/index', NULL, 'ext:mall:after-sale:list', 'RotateCcw',
       5, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67500);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67501, 67500, 'F', '售后详情查询', NULL, NULL, NULL, NULL, 'ext:mall:after-sale:query', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67501);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67502, 67500, 'F', '售后审核', NULL, NULL, NULL, NULL, 'ext:mall:after-sale:audit', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67502);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67503, 67500, 'F', '确认退货并退款', NULL, NULL, NULL, NULL, 'ext:mall:after-sale:confirm-receive', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67503);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 67504, 67500, 'F', '同步退款状态', NULL, NULL, NULL, NULL, 'ext:mall:after-sale:sync-refund', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 67504);
