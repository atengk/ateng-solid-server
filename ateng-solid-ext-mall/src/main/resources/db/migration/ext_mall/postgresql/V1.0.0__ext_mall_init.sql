-- ============================================================================
-- ext-mall 精简示范精品商城 PostgreSQL 初始化脚本 (V1.0.0)
-- 独占 9 张租户隔离表与 67000 ~ 67504 确定性菜单权限种子（platform_only=0）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_mall_banner (
    id           BIGINT       NOT NULL,
    tenant_id    BIGINT       NOT NULL DEFAULT 0,
    title        VARCHAR(120) NOT NULL,
    image_url    VARCHAR(512) NOT NULL,
    link_type    VARCHAR(32)  NOT NULL DEFAULT 'NONE',
    link_target  VARCHAR(64)  NULL,
    sort         INT          NOT NULL DEFAULT 0,
    status       SMALLINT     NOT NULL DEFAULT 0,
    create_by    VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time  TIMESTAMP    NOT NULL,
    update_by    VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time  TIMESTAMP    NOT NULL,
    deleted      BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_mall_bnr_tenant_sort ON ext_mall_banner (tenant_id, status, sort);

COMMENT ON TABLE ext_mall_banner IS '商城首页轮播配置表';
COMMENT ON COLUMN ext_mall_banner.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_mall_banner.tenant_id IS '所属租户ID';
COMMENT ON COLUMN ext_mall_banner.title IS '轮播标题';
COMMENT ON COLUMN ext_mall_banner.image_url IS '图片相对对象键或HTTPS外链';
COMMENT ON COLUMN ext_mall_banner.link_type IS '站内白名单跳转类型（PRODUCT / CATEGORY / NONE）';
COMMENT ON COLUMN ext_mall_banner.link_target IS '跳转目标ID（SPU或分类雪花ID字符串）';
COMMENT ON COLUMN ext_mall_banner.status IS '状态（0启用 1停用）';
COMMENT ON COLUMN ext_mall_banner.deleted IS '逻辑删除标识';

CREATE TABLE IF NOT EXISTS ext_mall_category (
    id            BIGINT       NOT NULL,
    tenant_id     BIGINT       NOT NULL DEFAULT 0,
    parent_id     BIGINT       NOT NULL DEFAULT 0,
    category_name VARCHAR(64)  NOT NULL,
    icon_url      VARCHAR(512) NULL,
    sort          INT          NOT NULL DEFAULT 0,
    status        SMALLINT     NOT NULL DEFAULT 0,
    create_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time   TIMESTAMP    NOT NULL,
    update_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time   TIMESTAMP    NOT NULL,
    deleted       BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mall_cat_parent_name_del ON ext_mall_category (tenant_id, parent_id, category_name, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_mall_cat_tenant_parent ON ext_mall_category (tenant_id, parent_id, status, sort);

COMMENT ON TABLE ext_mall_category IS '商城两级商品分类表';
COMMENT ON COLUMN ext_mall_category.parent_id IS '父分类ID（0为一级分类，最多两级）';
COMMENT ON COLUMN ext_mall_category.category_name IS '分类名称';
COMMENT ON COLUMN ext_mall_category.icon_url IS '图标相对对象键或HTTPS外链';
COMMENT ON COLUMN ext_mall_category.status IS '状态（0启用 1停用）';
COMMENT ON COLUMN ext_mall_category.deleted IS '逻辑删除标识';

CREATE TABLE IF NOT EXISTS ext_mall_spu (
    id                 BIGINT        NOT NULL,
    tenant_id          BIGINT        NOT NULL DEFAULT 0,
    spu_code           VARCHAR(64)   NOT NULL,
    spu_name           VARCHAR(160)  NOT NULL,
    subtitle           VARCHAR(255)  NULL,
    category_id        BIGINT        NOT NULL,
    spec_mode          VARCHAR(16)   NOT NULL DEFAULT 'SINGLE',
    spec_schema_json   TEXT          NOT NULL,
    cover_url          VARCHAR(512)  NOT NULL,
    slider_images_json TEXT          NOT NULL,
    detail_blocks_json TEXT          NOT NULL,
    min_price          DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    max_price          DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    sales_count        INT           NOT NULL DEFAULT 0,
    is_recommended     SMALLINT      NOT NULL DEFAULT 0,
    sale_status        VARCHAR(16)   NOT NULL DEFAULT 'DRAFT',
    sort               INT           NOT NULL DEFAULT 0,
    version            INT           NOT NULL DEFAULT 0,
    create_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time        TIMESTAMP     NOT NULL,
    update_by          VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time        TIMESTAMP     NOT NULL,
    deleted            BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mall_spu_tenant_code_del ON ext_mall_spu (tenant_id, spu_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_mall_spu_tenant_sale ON ext_mall_spu (tenant_id, sale_status, is_recommended, sort);
CREATE INDEX IF NOT EXISTS idx_ext_mall_spu_tenant_cat ON ext_mall_spu (tenant_id, category_id, sale_status);

COMMENT ON TABLE ext_mall_spu IS '商城商品SPU主表';
COMMENT ON COLUMN ext_mall_spu.spu_code IS '商品编码（租户内未删唯一，留空生成SPU+雪花ID）';
COMMENT ON COLUMN ext_mall_spu.spec_mode IS '规格模式（SINGLE / MULTI）';
COMMENT ON COLUMN ext_mall_spu.detail_blocks_json IS '纯结构化详情图文块JSON（禁存HTML）';
COMMENT ON COLUMN ext_mall_spu.sales_count IS '净销量展示快照（支付加/退款减，下限0）';
COMMENT ON COLUMN ext_mall_spu.is_recommended IS '是否首页推荐（0否 1是）';
COMMENT ON COLUMN ext_mall_spu.sale_status IS '上架状态（DRAFT / ON_SALE / OFF_SALE）';
COMMENT ON COLUMN ext_mall_spu.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_mall_spu.deleted IS '逻辑删除标识';

CREATE TABLE IF NOT EXISTS ext_mall_sku (
    id               BIGINT        NOT NULL,
    tenant_id        BIGINT        NOT NULL DEFAULT 0,
    spu_id           BIGINT        NOT NULL,
    sku_code         VARCHAR(64)   NOT NULL,
    spec_label       VARCHAR(160)  NOT NULL,
    spec_values_json VARCHAR(512)  NOT NULL,
    price            DECIMAL(12,2) NOT NULL,
    market_price     DECIMAL(12,2) NULL,
    stock            INT           NOT NULL DEFAULT 0,
    sold_count       INT           NOT NULL DEFAULT 0,
    image_url        VARCHAR(512)  NULL,
    status           SMALLINT      NOT NULL DEFAULT 0,
    version          INT           NOT NULL DEFAULT 0,
    create_by        VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time      TIMESTAMP     NOT NULL,
    update_by        VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time      TIMESTAMP     NOT NULL,
    deleted          BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mall_sku_tenant_code_del ON ext_mall_sku (tenant_id, sku_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_mall_sku_tenant_spu ON ext_mall_sku (tenant_id, spu_id, status);

COMMENT ON TABLE ext_mall_sku IS '商城商品规格SKU表';
COMMENT ON COLUMN ext_mall_sku.stock IS '可售原子扣减库存（无冗余locked_stock）';
COMMENT ON COLUMN ext_mall_sku.sold_count IS '净已售计数（支付加/退款减，下限0）';
COMMENT ON COLUMN ext_mall_sku.status IS '状态（0启用 1停用）';
COMMENT ON COLUMN ext_mall_sku.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_mall_sku.deleted IS '逻辑删除标识';

CREATE TABLE IF NOT EXISTS ext_mall_cart_item (
    id          BIGINT      NOT NULL,
    tenant_id   BIGINT      NOT NULL DEFAULT 0,
    member_id   BIGINT      NOT NULL,
    spu_id      BIGINT      NOT NULL,
    sku_id      BIGINT      NOT NULL,
    qty         INT         NOT NULL,
    selected    SMALLINT    NOT NULL DEFAULT 1,
    create_by   VARCHAR(64) NOT NULL DEFAULT 'SYSTEM',
    create_time TIMESTAMP   NOT NULL,
    update_by   VARCHAR(64) NOT NULL DEFAULT 'SYSTEM',
    update_time TIMESTAMP   NOT NULL,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mall_cart_member_sku ON ext_mall_cart_item (tenant_id, member_id, sku_id);
CREATE INDEX IF NOT EXISTS idx_ext_mall_cart_member_time ON ext_mall_cart_item (tenant_id, member_id, update_time);

COMMENT ON TABLE ext_mall_cart_item IS '商城会员购物车表（无软删物理表）';
COMMENT ON COLUMN ext_mall_cart_item.selected IS '是否勾选（0否 1是）';

CREATE TABLE IF NOT EXISTS ext_mall_address (
    id             BIGINT       NOT NULL,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    member_id      BIGINT       NOT NULL,
    receiver_name  VARCHAR(64)  NOT NULL,
    receiver_phone VARCHAR(128) NOT NULL,
    province_name  VARCHAR(64)  NOT NULL,
    province_code  VARCHAR(16)  NULL,
    city_name      VARCHAR(64)  NOT NULL,
    city_code      VARCHAR(16)  NULL,
    district_name  VARCHAR(64)  NOT NULL,
    district_code  VARCHAR(16)  NULL,
    detail_address VARCHAR(255) NOT NULL,
    is_default     SMALLINT     NOT NULL DEFAULT 0,
    create_by      VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time    TIMESTAMP    NOT NULL,
    update_by      VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time    TIMESTAMP    NOT NULL,
    deleted        BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_mall_addr_member_def ON ext_mall_address (tenant_id, member_id, is_default);

COMMENT ON TABLE ext_mall_address IS '商城会员收货地址表';
COMMENT ON COLUMN ext_mall_address.receiver_phone IS '收货手机号（DeterministicEncryptTypeHandler加密）';
COMMENT ON COLUMN ext_mall_address.is_default IS '是否默认地址（0否 1是）';
COMMENT ON COLUMN ext_mall_address.deleted IS '逻辑删除标识';

CREATE TABLE IF NOT EXISTS ext_mall_order (
    id                BIGINT        NOT NULL,
    tenant_id         BIGINT        NOT NULL DEFAULT 0,
    order_no          VARCHAR(64)   NOT NULL,
    member_id         BIGINT        NOT NULL,
    status            VARCHAR(24)   NOT NULL,
    after_sale_status VARCHAR(24)   NOT NULL DEFAULT 'NONE',
    goods_amount      DECIMAL(12,2) NOT NULL,
    freight_amount    DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    pay_amount        DECIMAL(12,2) NOT NULL,
    receiver_name     VARCHAR(64)   NOT NULL,
    receiver_phone    VARCHAR(128)  NOT NULL,
    receiver_region   VARCHAR(192)  NOT NULL,
    receiver_address  VARCHAR(255)  NOT NULL,
    buyer_remark      VARCHAR(255)  NULL,
    merchant_remark   VARCHAR(500)  NULL,
    pay_order_no      VARCHAR(64)   NULL,
    pay_channel       VARCHAR(32)   NULL,
    pay_time          TIMESTAMP     NULL,
    pay_anomaly       SMALLINT      NOT NULL DEFAULT 0,
    expire_time       TIMESTAMP     NOT NULL,
    ship_company      VARCHAR(64)   NULL,
    ship_no           VARCHAR(64)   NULL,
    ship_time         TIMESTAMP     NULL,
    receive_time      TIMESTAMP     NULL,
    close_time        TIMESTAMP     NULL,
    close_reason      VARCHAR(255)  NULL,
    version           INT           NOT NULL DEFAULT 0,
    create_by         VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time       TIMESTAMP     NOT NULL,
    update_by         VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time       TIMESTAMP     NOT NULL,
    deleted           BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mall_ord_no ON ext_mall_order (order_no);
CREATE INDEX IF NOT EXISTS idx_ext_mall_ord_tenant_mem ON ext_mall_order (tenant_id, member_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_mall_ord_tenant_stat ON ext_mall_order (tenant_id, status, after_sale_status, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_mall_ord_expire_scan ON ext_mall_order (status, expire_time, id);
CREATE INDEX IF NOT EXISTS idx_ext_mall_ord_auto_recv ON ext_mall_order (status, after_sale_status, ship_time, id);
CREATE INDEX IF NOT EXISTS idx_ext_mall_ord_pay_no ON ext_mall_order (tenant_id, pay_order_no);
CREATE INDEX IF NOT EXISTS idx_ext_mall_ord_phone ON ext_mall_order (tenant_id, receiver_phone);

COMMENT ON TABLE ext_mall_order IS '商城订单主表';
COMMENT ON COLUMN ext_mall_order.status IS '订单主状态（PENDING_PAY/PENDING_SHIP/SHIPPED/COMPLETED/CLOSED）';
COMMENT ON COLUMN ext_mall_order.after_sale_status IS '正交售后状态（NONE/IN_PROGRESS/REFUNDED）';
COMMENT ON COLUMN ext_mall_order.freight_amount IS '运费金额（首期固定0.00默认包邮）';
COMMENT ON COLUMN ext_mall_order.receiver_phone IS '收货手机号快照（DeterministicEncryptTypeHandler加密）';
COMMENT ON COLUMN ext_mall_order.pay_anomaly IS '极端迟到支付异常标记（0正常 1需人工核退）';
COMMENT ON COLUMN ext_mall_order.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_mall_order.deleted IS '逻辑删除标识';

CREATE TABLE IF NOT EXISTS ext_mall_order_item (
    id          BIGINT        NOT NULL,
    tenant_id   BIGINT        NOT NULL DEFAULT 0,
    order_id    BIGINT        NOT NULL,
    order_no    VARCHAR(64)   NOT NULL,
    spu_id      BIGINT        NOT NULL,
    sku_id      BIGINT        NOT NULL,
    spu_name    VARCHAR(160)  NOT NULL,
    spec_label  VARCHAR(160)  NOT NULL,
    image_url   VARCHAR(512)  NOT NULL,
    unit_price  DECIMAL(12,2) NOT NULL,
    qty         INT           NOT NULL,
    subtotal    DECIMAL(12,2) NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_mall_oi_tenant_ord ON ext_mall_order_item (tenant_id, order_id);
CREATE INDEX IF NOT EXISTS idx_ext_mall_oi_tenant_spu ON ext_mall_order_item (tenant_id, spu_id);

COMMENT ON TABLE ext_mall_order_item IS '商城订单明细不可变快照表（无软删）';

CREATE TABLE IF NOT EXISTS ext_mall_after_sale (
    id                  BIGINT        NOT NULL,
    tenant_id           BIGINT        NOT NULL DEFAULT 0,
    after_sale_no       VARCHAR(64)   NOT NULL,
    order_id            BIGINT        NOT NULL,
    order_no            VARCHAR(64)   NOT NULL,
    member_id           BIGINT        NOT NULL,
    after_sale_type     VARCHAR(24)   NOT NULL,
    status              VARCHAR(24)   NOT NULL,
    refund_amount       DECIMAL(12,2) NOT NULL,
    reason              VARCHAR(255)  NOT NULL,
    description         VARCHAR(500)  NULL,
    evidence_json       TEXT          NOT NULL,
    return_instructions VARCHAR(500)  NULL,
    return_company      VARCHAR(64)   NULL,
    return_no           VARCHAR(64)   NULL,
    audit_remark        VARCHAR(500)  NULL,
    audit_time          TIMESTAMP     NULL,
    pay_refund_no       VARCHAR(64)   NULL,
    out_refund_biz_no   VARCHAR(96)   NULL,
    retry_seq           INT           NOT NULL DEFAULT 0,
    refund_fail_reason  VARCHAR(500)  NULL,
    refund_time         TIMESTAMP     NULL,
    version             INT           NOT NULL DEFAULT 0,
    create_by           VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time         TIMESTAMP     NOT NULL,
    update_by           VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time         TIMESTAMP     NOT NULL,
    deleted             BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mall_as_no ON ext_mall_after_sale (after_sale_no);
CREATE INDEX IF NOT EXISTS idx_ext_mall_as_tenant_ord ON ext_mall_after_sale (tenant_id, order_id, status);
CREATE INDEX IF NOT EXISTS idx_ext_mall_as_tenant_mem ON ext_mall_after_sale (tenant_id, member_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_mall_as_tenant_stat ON ext_mall_after_sale (tenant_id, status, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_mall_as_refund_scan ON ext_mall_after_sale (status, update_time, id);

COMMENT ON TABLE ext_mall_after_sale IS '商城整单售后退款台账表';
COMMENT ON COLUMN ext_mall_after_sale.after_sale_type IS '售后类型（REFUND_ONLY / RETURN_REFUND）';
COMMENT ON COLUMN ext_mall_after_sale.status IS '售后状态（APPLIED/APPROVED/REJECTED/REFUNDING/REFUNDED/CANCELED）';
COMMENT ON COLUMN ext_mall_after_sale.evidence_json IS '私有凭证图对象键数组JSON（最多6张）';
COMMENT ON COLUMN ext_mall_after_sale.out_refund_biz_no IS '当前重试幂等流水号（{afterSaleNo}-R{retrySeq}）';
COMMENT ON COLUMN ext_mall_after_sale.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_mall_after_sale.deleted IS '逻辑删除标识';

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
