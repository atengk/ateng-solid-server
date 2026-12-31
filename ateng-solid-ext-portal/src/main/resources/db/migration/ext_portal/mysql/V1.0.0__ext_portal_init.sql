-- ============================================================================
-- ateng-solid-ext-portal 企业官网与多租户 CMS 内容门户初始化脚本（MySQL 8.x · V1.0.0）
-- 独占 12 张行级租户表（全量携带 tenant_id BIGINT NOT NULL DEFAULT 0）：
--   8 张无软删表：ext_portal_site、ext_portal_site_i18n、ext_portal_site_domain、
--                ext_portal_nav、ext_portal_page_block、ext_portal_page_block_i18n、
--                ext_portal_entry_i18n、ext_portal_lead_log
--   4 张逻辑删除表：ext_portal_category、ext_portal_entry、ext_portal_download、ext_portal_lead
-- 种子数据：平台默认租户 0 最小可运行默认站点骨架 + 确定性菜单权限种子 70000 ~ 70605（37 条，全部 platform_only=0）
-- ============================================================================

-- 1. 门户站点配置主表（1:1 租户站点，无软删，下线走 status=0）
CREATE TABLE IF NOT EXISTS ext_portal_site (
    id                         BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                  BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    site_code                  VARCHAR(32)  NOT NULL COMMENT '全局唯一站点编码（默认对齐 tenant_code，用于 /s/:siteCode 兜底）',
    primary_domain             VARCHAR(255) NULL COMMENT '权威主域名冗余快照（Canonical 与 Sitemap 唯一真源）',
    status                     TINYINT      NOT NULL DEFAULT 1 COMMENT '站点状态（1在线 0维护下线）',
    default_locale             VARCHAR(16)  NOT NULL DEFAULT 'zh-CN' COMMENT '默认语种（BCP-47）',
    enabled_locales_json       TEXT         NOT NULL COMMENT '已启用语种数组 JSON（如 ["zh-CN","en-US"]）',
    theme_primary_color        VARCHAR(16)  NULL COMMENT '动态主题主色（#RRGGBB）',
    default_color_mode         VARCHAR(16)  NOT NULL DEFAULT 'system' COMMENT '默认配色模式（system / light / dark）',
    logo_key                   VARCHAR(512) NULL COMMENT '浅色 Logo 对象键或 HTTPS 外链',
    dark_logo_key              VARCHAR(512) NULL COMMENT '深色 Logo 对象键或 HTTPS 外链',
    favicon_key                VARCHAR(512) NULL COMMENT '站点 Favicon 对象键或 HTTPS 外链',
    icp_number                 VARCHAR(128) NULL COMMENT 'ICP 备案号',
    icp_url                    VARCHAR(255) NULL COMMENT 'ICP 备案跳转链接',
    police_number              VARCHAR(128) NULL COMMENT '公网安备号',
    police_url                 VARCHAR(255) NULL COMMENT '公网安备跳转链接',
    contact_email              VARCHAR(128) NULL COMMENT '对外联系邮箱',
    contact_phone              VARCHAR(64)  NULL COMMENT '对外联系电话',
    social_links_json          TEXT         NULL COMMENT '社媒外链数组 JSON',
    lead_notify_user_ids_json  TEXT         NULL COMMENT '新留资站内信接收人用户ID数组 JSON',
    lead_message_template_code VARCHAR(64)  NULL COMMENT '新留资外部消息触达模板编码',
    lead_message_receivers_json TEXT        NULL COMMENT '新留资外部消息接收目标 JSON',
    site_version               BIGINT       NOT NULL DEFAULT 1 COMMENT '缓存与 ETag 乐观递增版本号',
    create_by                  VARCHAR(64)  NULL COMMENT '创建人',
    create_time                DATETIME     NULL COMMENT '创建时间',
    update_by                  VARCHAR(64)  NULL COMMENT '更新人',
    update_time                DATETIME     NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ep_site_tenant (tenant_id),
    UNIQUE KEY uk_ep_site_code (site_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户站点配置主表（1:1 租户，无软删）';

-- 2. 门户站点多语种从表（无软删）
CREATE TABLE IF NOT EXISTS ext_portal_site_i18n (
    id               BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id        BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    site_id          BIGINT       NOT NULL COMMENT '关联站点主键ID',
    locale_code      VARCHAR(16)  NOT NULL COMMENT '语种编码（BCP-47）',
    site_name        VARCHAR(128) NOT NULL COMMENT '站点名称',
    site_tagline     VARCHAR(255) NULL COMMENT '站点短定位副标',
    slogan           VARCHAR(255) NULL COMMENT '品牌口号',
    seo_title_suffix VARCHAR(128) NULL COMMENT 'SEO 标题后缀',
    seo_description  VARCHAR(512) NULL COMMENT '默认 SEO 描述',
    seo_keywords     VARCHAR(512) NULL COMMENT '默认 SEO 关键词',
    contact_address  VARCHAR(255) NULL COMMENT '办公地址',
    copyright_text   VARCHAR(255) NULL COMMENT '页脚版权声明',
    footer_summary   VARCHAR(512) NULL COMMENT '页脚品牌简介',
    create_by        VARCHAR(64)  NULL COMMENT '创建人',
    create_time      DATETIME     NULL COMMENT '创建时间',
    update_by        VARCHAR(64)  NULL COMMENT '更新人',
    update_time      DATETIME     NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ep_site_i18n_pair (site_id, locale_code),
    KEY idx_ep_site_i18n_tenant (tenant_id, site_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户站点多语种品牌与 SEO 从表（无软删）';

-- 3. 门户独立域名映射表（物理删除支持即时解绑重绑）
CREATE TABLE IF NOT EXISTS ext_portal_site_domain (
    id          BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    site_id     BIGINT       NOT NULL COMMENT '关联站点主键ID',
    domain      VARCHAR(255) NOT NULL COMMENT '小写规范 FQDN 域名（全局唯一）',
    is_primary  TINYINT      NOT NULL DEFAULT 0 COMMENT '是否权威主域名（1是 0否）',
    status      TINYINT      NOT NULL DEFAULT 1 COMMENT '状态（1启用 0停用）',
    remark      VARCHAR(255) NULL COMMENT '备注说明',
    create_by   VARCHAR(64)  NULL COMMENT '创建人',
    create_time DATETIME     NULL COMMENT '创建时间',
    update_by   VARCHAR(64)  NULL COMMENT '更新人',
    update_time DATETIME     NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ep_dom_domain (domain),
    KEY idx_ep_dom_tenant_site (tenant_id, site_id, is_primary)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户独立域名映射表（无软删物理删除）';

-- 4. 门户页头/页脚 2 级导航树表（物理删除）
CREATE TABLE IF NOT EXISTS ext_portal_nav (
    id              BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id       BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    site_id         BIGINT       NOT NULL COMMENT '关联站点主键ID',
    position        VARCHAR(16)  NOT NULL COMMENT '导航位置（HEADER / FOOTER）',
    parent_id       BIGINT       NOT NULL DEFAULT 0 COMMENT '父节点ID（0为顶层，最多2级）',
    title_i18n_json TEXT         NOT NULL COMMENT '多语种导航标题 JSON',
    link_type       VARCHAR(16)  NOT NULL DEFAULT 'INTERNAL' COMMENT '链接类型（INTERNAL / EXTERNAL / GROUP）',
    link_url        VARCHAR(512) NULL COMMENT '目标路径或安全 HTTPS/HTTP 外链',
    open_new_tab    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否新窗口打开（1是 0否）',
    sort            INT          NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    visible         TINYINT      NOT NULL DEFAULT 1 COMMENT '是否显示（1显示 0隐藏）',
    create_by       VARCHAR(64)  NULL COMMENT '创建人',
    create_time     DATETIME     NULL COMMENT '创建时间',
    update_by       VARCHAR(64)  NULL COMMENT '更新人',
    update_time     DATETIME     NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ep_nav_site_pos (tenant_id, site_id, position, parent_id, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户页头与页脚 2 级导航树表（无软删）';

-- 5. 门户首页结构化区块主表（物理删除）
CREATE TABLE IF NOT EXISTS ext_portal_page_block (
    id          BIGINT      NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id   BIGINT      NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    site_id     BIGINT      NOT NULL COMMENT '关联站点主键ID',
    page_key    VARCHAR(32) NOT NULL DEFAULT 'HOME' COMMENT '所属页面标识（默认 HOME）',
    block_type  VARCHAR(32) NOT NULL COMMENT '10 类白名单结构化区块类型',
    block_code  VARCHAR(64) NOT NULL COMMENT '区块唯一编码',
    status      VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT '状态（DRAFT / PUBLISHED）',
    enabled     TINYINT     NOT NULL DEFAULT 1 COMMENT '是否启用展示（1启用 0隐藏）',
    sort        INT         NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    config_json TEXT        NOT NULL COMMENT '语言无关结构化配置 JSON（<=64KB）',
    create_by   VARCHAR(64) NULL COMMENT '创建人',
    create_time DATETIME    NULL COMMENT '创建时间',
    update_by   VARCHAR(64) NULL COMMENT '更新人',
    update_time DATETIME    NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ep_blk_code (tenant_id, site_id, page_key, block_code),
    KEY idx_ep_blk_order (tenant_id, site_id, page_key, status, enabled, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户受控结构化区块主表（无软删）';

-- 6. 门户首页结构化区块多语种从表（物理删除）
CREATE TABLE IF NOT EXISTS ext_portal_page_block_i18n (
    id           BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id    BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    block_id     BIGINT       NOT NULL COMMENT '关联区块主键ID',
    locale_code  VARCHAR(16)  NOT NULL COMMENT '语种编码（BCP-47）',
    title        VARCHAR(255) NULL COMMENT '区块主标题',
    subtitle     VARCHAR(512) NULL COMMENT '区块副标题',
    content_json TEXT         NOT NULL COMMENT '多语区块文案/CTA/指标/FAQ JSON（<=64KB）',
    create_by    VARCHAR(64)  NULL COMMENT '创建人',
    create_time  DATETIME     NULL COMMENT '创建时间',
    update_by    VARCHAR(64)  NULL COMMENT '更新人',
    update_time  DATETIME     NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ep_blk_i18n_pair (block_id, locale_code),
    KEY idx_ep_blk_i18n_tenant (tenant_id, block_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户结构化区块多语种文案从表（无软删）';

-- 7. 门户内容分类与多级文档目录树表（逻辑删除）
CREATE TABLE IF NOT EXISTS ext_portal_category (
    id             BIGINT      NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id      BIGINT      NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    entry_type     VARCHAR(16) NOT NULL COMMENT '所属域类型（PRODUCT / CASE / NEWS / NOTICE / DOC / DOWNLOAD）',
    parent_id      BIGINT      NOT NULL DEFAULT 0 COMMENT '父分类ID（DOC 支持多级树，其余默认 0）',
    code           VARCHAR(64) NOT NULL COMMENT '分类唯一编码',
    name_i18n_json TEXT        NOT NULL COMMENT '多语种分类名称 JSON',
    desc_i18n_json TEXT        NULL COMMENT '多语种分类简介 JSON',
    sort           INT         NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    status         TINYINT     NOT NULL DEFAULT 1 COMMENT '状态（1启用 0停用）',
    create_by      VARCHAR(64) NULL COMMENT '创建人',
    create_time    DATETIME    NULL COMMENT '创建时间',
    update_by      VARCHAR(64) NULL COMMENT '更新人',
    update_time    DATETIME    NULL COMMENT '更新时间',
    deleted        BIGINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ep_cat_code_del (tenant_id, entry_type, code, deleted),
    KEY idx_ep_cat_tree (tenant_id, entry_type, parent_id, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户内容分类与帮助文档多级目录树表';

-- 8. 门户统一 6 类公开内容聚合主表（逻辑删除）
CREATE TABLE IF NOT EXISTS ext_portal_entry (
    id           BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id    BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    entry_type   VARCHAR(16)  NOT NULL COMMENT '内容类型（PAGE / PRODUCT / CASE / NEWS / NOTICE / DOC）',
    category_id  BIGINT       NULL COMMENT '所属分类或文档目录ID',
    slug         VARCHAR(128) NOT NULL COMMENT '语义化 URL Slug（同类型下唯一）',
    cover_key    VARCHAR(512) NULL COMMENT '封面图相对对象键或 HTTPS 外链',
    status       VARCHAR(16)  NOT NULL DEFAULT 'DRAFT' COMMENT '状态机（DRAFT / SCHEDULED / PUBLISHED / OFFLINE）',
    publish_time DATETIME     NULL COMMENT '计划或实际发布时间',
    is_pinned    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否置顶（1是 0否）',
    is_featured  TINYINT      NOT NULL DEFAULT 0 COMMENT '是否精选推荐（1是 0否）',
    sort         INT          NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    view_count   BIGINT       NOT NULL DEFAULT 0 COMMENT '累计阅读量（异步批写回库）',
    extra_json   TEXT         NULL COMMENT '语种无关结构化扩展 JSON（关联案例/产品/下载ID与外链）',
    create_by    VARCHAR(64)  NULL COMMENT '创建人',
    create_time  DATETIME     NULL COMMENT '创建时间',
    update_by    VARCHAR(64)  NULL COMMENT '更新人',
    update_time  DATETIME     NULL COMMENT '更新时间',
    deleted      BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ep_ent_slug_del (tenant_id, entry_type, slug, deleted),
    KEY idx_ep_ent_list (tenant_id, entry_type, status, is_pinned, sort, publish_time),
    KEY idx_ep_ent_sched (status, publish_time),
    KEY idx_ep_ent_cat (tenant_id, category_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户统一 6 类公开内容聚合主表';

-- 9. 门户内容多语种正文与 SEO 从表（物理删除防重建冲突）
CREATE TABLE IF NOT EXISTS ext_portal_entry_i18n (
    id              BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id       BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    entry_id        BIGINT        NOT NULL COMMENT '关联内容条目主键ID',
    locale_code     VARCHAR(16)   NOT NULL COMMENT '语种编码（BCP-47）',
    title           VARCHAR(255)  NOT NULL COMMENT '标题',
    summary         VARCHAR(1000) NULL COMMENT '摘要',
    content_md      MEDIUMTEXT    NOT NULL COMMENT '规范纯 Markdown 权威正文（<=512KB）',
    extra_i18n_json TEXT          NULL COMMENT '本地化扩展 JSON（产品规格/案例客户与指标/新闻标签来源）',
    seo_title       VARCHAR(255)  NULL COMMENT 'SEO 覆盖标题',
    seo_description VARCHAR(512)  NULL COMMENT 'SEO 描述',
    seo_keywords    VARCHAR(512)  NULL COMMENT 'SEO 关键词',
    create_by       VARCHAR(64)   NULL COMMENT '创建人',
    create_time     DATETIME      NULL COMMENT '创建时间',
    update_by       VARCHAR(64)   NULL COMMENT '更新人',
    update_time     DATETIME      NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ep_ent_i18n_pair (entry_id, locale_code),
    KEY idx_ep_ent_i18n_tenant_loc (tenant_id, locale_code, entry_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户内容条目多语种正文与 SEO 从表（无软删）';

-- 10. 门户公开资料下载台账表（逻辑删除）
CREATE TABLE IF NOT EXISTS ext_portal_download (
    id                BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    category_id       BIGINT       NULL COMMENT '关联 DOWNLOAD 分类ID',
    title_i18n_json   TEXT         NOT NULL COMMENT '多语种资料标题 JSON',
    summary_i18n_json TEXT         NULL COMMENT '多语种资料简介 JSON',
    cover_key         VARCHAR(512) NULL COMMENT '封面图对象键或 HTTPS 外链',
    file_key          VARCHAR(512) NOT NULL COMMENT '公开下载文件相对对象键或 HTTPS 外链',
    file_name         VARCHAR(255) NOT NULL COMMENT '原始下载文件名',
    file_ext          VARCHAR(16)  NOT NULL COMMENT '文件扩展名（pdf / docx / xlsx / pptx / zip）',
    file_size         BIGINT       NOT NULL DEFAULT 0 COMMENT '文件字节大小',
    version_label     VARCHAR(32)  NULL COMMENT '资料版本标签（如 v1.6）',
    status            TINYINT      NOT NULL DEFAULT 1 COMMENT '状态（1已发布 0下线）',
    sort              INT          NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    download_count    BIGINT       NOT NULL DEFAULT 0 COMMENT '累计下载次数（异步批写回库）',
    create_by         VARCHAR(64)  NULL COMMENT '创建人',
    create_time       DATETIME     NULL COMMENT '创建时间',
    update_by         VARCHAR(64)  NULL COMMENT '更新人',
    update_time       DATETIME     NULL COMMENT '更新时间',
    deleted           BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删，删除后回填主键ID）',
    PRIMARY KEY (id),
    KEY idx_ep_dl_list (tenant_id, status, category_id, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户公开资料下载台账表';

-- 11. 门户匿名商机留资主表（逻辑删除）
CREATE TABLE IF NOT EXISTS ext_portal_lead (
    id               BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id        BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    lead_type        VARCHAR(16)   NOT NULL DEFAULT 'DEMO' COMMENT '咨询类型（DEMO / LICENSE / CUSTOM / OTHER）',
    product_entry_id BIGINT        NULL COMMENT '关联意向产品条目ID',
    product_slug     VARCHAR(128)  NULL COMMENT '意向产品 Slug 快照',
    contact_name     VARCHAR(64)   NOT NULL COMMENT '联系人姓名',
    company_name     VARCHAR(128)  NOT NULL COMMENT '企业或组织名称',
    phone            VARCHAR(255)  NULL COMMENT '联系电话（确定性密文落库）',
    email            VARCHAR(255)  NULL COMMENT '企业邮箱（确定性密文落库）',
    contact_hash     VARCHAR(64)   NOT NULL COMMENT '归一化手机/邮箱 SHA-256 摘要（防轰炸频控）',
    requirement      VARCHAR(2000) NULL COMMENT '业务需求简述',
    source_page      VARCHAR(255)  NULL COMMENT '来源页面路径',
    source_locale    VARCHAR(16)   NULL COMMENT '提交语种',
    utm_source       VARCHAR(64)   NULL COMMENT 'UTM 来源',
    utm_medium       VARCHAR(64)   NULL COMMENT 'UTM 媒介',
    utm_campaign     VARCHAR(64)   NULL COMMENT 'UTM 活动',
    client_ip        VARCHAR(64)   NULL COMMENT '来源客户端 IP',
    status           VARCHAR(16)   NOT NULL DEFAULT 'NEW' COMMENT '跟进状态（NEW / FOLLOWING / CONVERTED / INVALID）',
    assignee_user_id BIGINT        NULL COMMENT '指派销售跟进人用户ID',
    assignee_name    VARCHAR(64)   NULL COMMENT '指派跟进人姓名快照',
    last_follow_time DATETIME      NULL COMMENT '最近一次跟进时间',
    create_by        VARCHAR(64)   NULL COMMENT '创建人',
    create_time      DATETIME      NULL COMMENT '创建时间',
    update_by        VARCHAR(64)   NULL COMMENT '更新人',
    update_time      DATETIME      NULL COMMENT '更新时间',
    deleted          BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删，删除后回填主键ID）',
    PRIMARY KEY (id),
    KEY idx_ep_lead_status (tenant_id, status, create_time),
    KEY idx_ep_lead_hash (tenant_id, contact_hash, create_time),
    KEY idx_ep_lead_assignee (tenant_id, assignee_user_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户商机留资台账主表';

-- 12. 门户商机留资跟进时间线审计表（只追加无软删）
CREATE TABLE IF NOT EXISTS ext_portal_lead_log (
    id               BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id        BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    lead_id          BIGINT        NOT NULL COMMENT '关联留资主键ID',
    action_type      VARCHAR(24)   NOT NULL COMMENT '动作类型（CREATE / STATUS_CHANGE / ASSIGN / FOLLOW_NOTE）',
    from_status      VARCHAR(16)   NULL COMMENT '变更前状态',
    to_status        VARCHAR(16)   NULL COMMENT '变更后状态',
    operator_user_id BIGINT        NULL COMMENT '操作人用户ID',
    operator_name    VARCHAR(64)   NULL COMMENT '操作人姓名快照',
    content          VARCHAR(1000) NOT NULL COMMENT '跟进说明或系统记录',
    create_by        VARCHAR(64)   NULL COMMENT '创建人',
    create_time      DATETIME      NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_ep_llog_lead (tenant_id, lead_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业门户商机留资跟进时间线只追加审计表（无软删）';

-- ----------------------------------------------------------------------------
-- 平台默认租户 0 最小可运行默认站点骨架与示范首页区块（幂等写入）
-- ----------------------------------------------------------------------------

INSERT INTO ext_portal_site (
    id, tenant_id, site_code, primary_domain, status, default_locale, enabled_locales_json,
    theme_primary_color, default_color_mode, site_version,
    create_by, create_time, update_by, update_time
)
SELECT 700001, 0, '000000', NULL, 1, 'zh-CN', '["zh-CN","en-US"]',
       '#1D4ED8', 'system', 1,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_site WHERE tenant_id = 0);

INSERT INTO ext_portal_site_i18n (
    id, tenant_id, site_id, locale_code, site_name, site_tagline, slogan,
    seo_title_suffix, seo_description, copyright_text,
    create_by, create_time, update_by, update_time
)
SELECT 700011, 0, 700001, 'zh-CN', 'Ateng Solid', '企业级全端底座',
       '一套稳定内核，驱动全端企业应用长期演进',
       'Ateng Solid 企业官网', '可插拔、同源双装配的全端企业级应用框架',
       'Copyright © 2026 Ateng Solid. All rights reserved.',
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_site_i18n WHERE site_id = 700001 AND locale_code = 'zh-CN');

INSERT INTO ext_portal_site_i18n (
    id, tenant_id, site_id, locale_code, site_name, site_tagline, slogan,
    seo_title_suffix, seo_description, copyright_text,
    create_by, create_time, update_by, update_time
)
SELECT 700012, 0, 700001, 'en-US', 'Ateng Solid', 'Enterprise Suite',
       'One Stable Kernel. Every Enterprise Client Ready to Scale.',
       'Ateng Solid Portal', 'Pluggable dual-assembly full-stack enterprise application framework',
       'Copyright © 2026 Ateng Solid. All rights reserved.',
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_site_i18n WHERE site_id = 700001 AND locale_code = 'en-US');

INSERT INTO ext_portal_page_block (
    id, tenant_id, site_id, page_key, block_type, block_code, status, enabled, sort, config_json,
    create_by, create_time, update_by, update_time
)
SELECT 700101, 0, 700001, 'HOME', 'hero', 'default-hero', 'PUBLISHED', 1, 10, '{}',
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (
    SELECT 1 FROM ext_portal_page_block
    WHERE tenant_id = 0 AND site_id = 700001 AND page_key = 'HOME' AND block_code = 'default-hero'
);

INSERT INTO ext_portal_page_block_i18n (
    id, tenant_id, block_id, locale_code, title, subtitle, content_json,
    create_by, create_time, update_by, update_time
)
SELECT 700111, 0, 700101, 'zh-CN',
       '一套稳定内核，驱动全端企业应用长期演进',
       '基于 Java 21 同源双装配架构，支持多租户企业官网与 23 项官方可插拔扩展。',
       '{"primaryCta":{"label":"预约演示","href":"/contact"},"secondaryCta":{"label":"浏览文档","href":"/docs"}}',
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_page_block_i18n WHERE block_id = 700101 AND locale_code = 'zh-CN');

INSERT INTO ext_portal_page_block_i18n (
    id, tenant_id, block_id, locale_code, title, subtitle, content_json,
    create_by, create_time, update_by, update_time
)
SELECT 700112, 0, 700101, 'en-US',
       'One Stable Kernel. Every Enterprise Client Ready to Scale.',
       'Built on Java 21 dual-assembly architecture with multi-tenant SSR portal and pluggable extensions.',
       '{"primaryCta":{"label":"Book a Demo","href":"/contact"},"secondaryCta":{"label":"Read Docs","href":"/docs"}}',
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_page_block_i18n WHERE block_id = 700101 AND locale_code = 'en-US');

INSERT INTO ext_portal_page_block (
    id, tenant_id, site_id, page_key, block_type, block_code, status, enabled, sort, config_json,
    create_by, create_time, update_by, update_time
)
SELECT 700102, 0, 700001, 'HOME', 'cta_banner', 'default-cta', 'PUBLISHED', 1, 100, '{}',
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (
    SELECT 1 FROM ext_portal_page_block
    WHERE tenant_id = 0 AND site_id = 700001 AND page_key = 'HOME' AND block_code = 'default-cta'
);

INSERT INTO ext_portal_page_block_i18n (
    id, tenant_id, block_id, locale_code, title, subtitle, content_json,
    create_by, create_time, update_by, update_time
)
SELECT 700121, 0, 700102, 'zh-CN',
       '立即体验企业级多租户内容门户',
       '预约架构师演示或下载完整产品架构白皮书。',
       '{"primaryCta":{"label":"联系商务","href":"/contact"},"secondaryCta":{"label":"下载白皮书","href":"/downloads"}}',
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_page_block_i18n WHERE block_id = 700102 AND locale_code = 'zh-CN');

INSERT INTO ext_portal_page_block_i18n (
    id, tenant_id, block_id, locale_code, title, subtitle, content_json,
    create_by, create_time, update_by, update_time
)
SELECT 700122, 0, 700102, 'en-US',
       'Ready to Launch Your Enterprise Portal',
       'Schedule an architecture walkthrough or download our technical whitepapers.',
       '{"primaryCta":{"label":"Contact Sales","href":"/contact"},"secondaryCta":{"label":"Downloads","href":"/downloads"}}',
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_page_block_i18n WHERE block_id = 700102 AND locale_code = 'en-US');

-- ----------------------------------------------------------------------------
-- ext-portal 确定性菜单与三段式权限种子（70000 ~ 70605，37 条，全部 platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70000, 0, 'M', '门户管理', 'ExtPortal', '/ext/portal', NULL, '/ext/portal/site', NULL, 'Globe', 82, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70000);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70100, 70000, 'C', '站点配置', 'ExtPortalSite', '/ext/portal/site', 'ext/portal/site/index', NULL, 'ext:portal:site:view', 'Setting', 1, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70100);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70101, 70100, 'F', '站点查看', NULL, NULL, NULL, NULL, 'ext:portal:site:view', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70101);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70102, 70100, 'F', '站点编辑', NULL, NULL, NULL, NULL, 'ext:portal:site:update', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70102);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70103, 70100, 'F', '域名管理', NULL, NULL, NULL, NULL, 'ext:portal:domain:manage', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70103);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70104, 70100, 'F', '导航管理', NULL, NULL, NULL, NULL, 'ext:portal:nav:manage', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70104);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70200, 70000, 'C', '首页编排', 'ExtPortalBlocks', '/ext/portal/blocks', 'ext/portal/blocks/index', NULL, 'ext:portal:block:list', 'Grid', 2, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70200);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70201, 70200, 'F', '区块查询', NULL, NULL, NULL, NULL, 'ext:portal:block:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70201);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70202, 70200, 'F', '新增区块', NULL, NULL, NULL, NULL, 'ext:portal:block:create', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70202);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70203, 70200, 'F', '编辑区块', NULL, NULL, NULL, NULL, 'ext:portal:block:update', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70203);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70204, 70200, 'F', '发布区块', NULL, NULL, NULL, NULL, 'ext:portal:block:publish', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70204);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70205, 70200, 'F', '删除区块', NULL, NULL, NULL, NULL, 'ext:portal:block:delete', NULL, 5, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70205);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70206, 70200, 'F', '生成草稿预览', NULL, NULL, NULL, NULL, 'ext:portal:preview:create', NULL, 6, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70206);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70300, 70000, 'C', '内容管理', 'ExtPortalEntries', '/ext/portal/entries', 'ext/portal/entries/index', NULL, 'ext:portal:entry:list', 'Document', 3, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70300);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70301, 70300, 'F', '内容查询', NULL, NULL, NULL, NULL, 'ext:portal:entry:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70301);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70302, 70300, 'F', '新增内容', NULL, NULL, NULL, NULL, 'ext:portal:entry:create', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70302);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70303, 70300, 'F', '编辑内容', NULL, NULL, NULL, NULL, 'ext:portal:entry:update', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70303);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70304, 70300, 'F', '发布与下线内容', NULL, NULL, NULL, NULL, 'ext:portal:entry:publish', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70304);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70305, 70300, 'F', '删除内容', NULL, NULL, NULL, NULL, 'ext:portal:entry:delete', NULL, 5, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70305);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70306, 70300, 'F', '分类管理', NULL, NULL, NULL, NULL, 'ext:portal:category:manage', NULL, 6, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70306);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70400, 70000, 'C', '帮助文档', 'ExtPortalDocs', '/ext/portal/docs', 'ext/portal/docs/index', NULL, 'ext:portal:doc:list', 'Reading', 4, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70400);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70401, 70400, 'F', '文档查询', NULL, NULL, NULL, NULL, 'ext:portal:doc:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70401);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70402, 70400, 'F', '新增文档', NULL, NULL, NULL, NULL, 'ext:portal:doc:create', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70402);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70403, 70400, 'F', '编辑文档', NULL, NULL, NULL, NULL, 'ext:portal:doc:update', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70403);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70404, 70400, 'F', '发布与下线文档', NULL, NULL, NULL, NULL, 'ext:portal:doc:publish', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70404);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70405, 70400, 'F', '删除文档', NULL, NULL, NULL, NULL, 'ext:portal:doc:delete', NULL, 5, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70405);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70500, 70000, 'C', '资料下载', 'ExtPortalDownloads', '/ext/portal/downloads', 'ext/portal/downloads/index', NULL, 'ext:portal:download:list', 'Download', 5, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70500);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70501, 70500, 'F', '资料查询', NULL, NULL, NULL, NULL, 'ext:portal:download:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70501);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70502, 70500, 'F', '新增资料', NULL, NULL, NULL, NULL, 'ext:portal:download:create', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70502);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70503, 70500, 'F', '编辑资料', NULL, NULL, NULL, NULL, 'ext:portal:download:update', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70503);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70504, 70500, 'F', '删除资料', NULL, NULL, NULL, NULL, 'ext:portal:download:delete', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70504);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70600, 70000, 'C', '留资线索', 'ExtPortalLeads', '/ext/portal/leads', 'ext/portal/leads/index', NULL, 'ext:portal:lead:list', 'ChatLineSquare', 6, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70600);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70601, 70600, 'F', '线索查询', NULL, NULL, NULL, NULL, 'ext:portal:lead:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70601);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70602, 70600, 'F', '线索详情', NULL, NULL, NULL, NULL, 'ext:portal:lead:detail', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70602);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70603, 70600, 'F', '线索跟进与分配', NULL, NULL, NULL, NULL, 'ext:portal:lead:follow', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70603);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70604, 70600, 'F', '线索删除', NULL, NULL, NULL, NULL, 'ext:portal:lead:delete', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70604);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70605, 70600, 'F', '线索导出', NULL, NULL, NULL, NULL, 'ext:portal:lead:export', NULL, 5, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70605);
