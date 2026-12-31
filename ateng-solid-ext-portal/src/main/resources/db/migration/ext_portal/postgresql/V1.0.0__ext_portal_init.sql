-- ============================================================================
-- ateng-solid-ext-portal 企业官网与多租户 CMS 内容门户初始化脚本（PostgreSQL · V1.0.0）
-- 独占 12 张行级租户表（全量携带 tenant_id BIGINT NOT NULL DEFAULT 0）：
--   8 张无软删表：ext_portal_site、ext_portal_site_i18n、ext_portal_site_domain、
--                ext_portal_nav、ext_portal_page_block、ext_portal_page_block_i18n、
--                ext_portal_entry_i18n、ext_portal_lead_log
--   4 张逻辑删除表：ext_portal_category、ext_portal_entry、ext_portal_download、ext_portal_lead
-- 种子数据：平台默认租户 0 最小可运行默认站点骨架 + 确定性菜单权限种子 70000 ~ 70605（37 条，全部 platform_only=0）
-- ============================================================================

-- 1. 门户站点配置主表（1:1 租户站点，无软删，下线走 status=0）
CREATE TABLE IF NOT EXISTS ext_portal_site (
    id                          BIGINT       NOT NULL,
    tenant_id                   BIGINT       NOT NULL DEFAULT 0,
    site_code                   VARCHAR(32)  NOT NULL,
    primary_domain              VARCHAR(255) NULL,
    status                      SMALLINT     NOT NULL DEFAULT 1,
    default_locale              VARCHAR(16)  NOT NULL DEFAULT 'zh-CN',
    enabled_locales_json        TEXT         NOT NULL,
    theme_primary_color         VARCHAR(16)  NULL,
    default_color_mode          VARCHAR(16)  NOT NULL DEFAULT 'system',
    logo_key                    VARCHAR(512) NULL,
    dark_logo_key               VARCHAR(512) NULL,
    favicon_key                 VARCHAR(512) NULL,
    icp_number                  VARCHAR(128) NULL,
    icp_url                     VARCHAR(255) NULL,
    police_number               VARCHAR(128) NULL,
    police_url                  VARCHAR(255) NULL,
    contact_email               VARCHAR(128) NULL,
    contact_phone               VARCHAR(64)  NULL,
    social_links_json           TEXT         NULL,
    lead_notify_user_ids_json   TEXT         NULL,
    lead_message_template_code  VARCHAR(64)  NULL,
    lead_message_receivers_json TEXT         NULL,
    site_version                BIGINT       NOT NULL DEFAULT 1,
    create_by                   VARCHAR(64)  NULL,
    create_time                 TIMESTAMP    NULL,
    update_by                   VARCHAR(64)  NULL,
    update_time                 TIMESTAMP    NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ep_site_tenant UNIQUE (tenant_id),
    CONSTRAINT uk_ep_site_code UNIQUE (site_code)
);

COMMENT ON TABLE ext_portal_site IS '企业门户站点配置主表（1:1 租户，无软删）';

-- 2. 门户站点多语种从表（无软删）
CREATE TABLE IF NOT EXISTS ext_portal_site_i18n (
    id               BIGINT       NOT NULL,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    site_id          BIGINT       NOT NULL,
    locale_code      VARCHAR(16)  NOT NULL,
    site_name        VARCHAR(128) NOT NULL,
    site_tagline     VARCHAR(255) NULL,
    slogan           VARCHAR(255) NULL,
    seo_title_suffix VARCHAR(128) NULL,
    seo_description  VARCHAR(512) NULL,
    seo_keywords     VARCHAR(512) NULL,
    contact_address  VARCHAR(255) NULL,
    copyright_text   VARCHAR(255) NULL,
    footer_summary   VARCHAR(512) NULL,
    create_by        VARCHAR(64)  NULL,
    create_time      TIMESTAMP    NULL,
    update_by        VARCHAR(64)  NULL,
    update_time      TIMESTAMP    NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ep_site_i18n_pair UNIQUE (site_id, locale_code)
);

CREATE INDEX IF NOT EXISTS idx_ep_site_i18n_tenant
    ON ext_portal_site_i18n (tenant_id, site_id);

COMMENT ON TABLE ext_portal_site_i18n IS '企业门户站点多语种品牌与 SEO 从表（无软删）';

-- 3. 门户独立域名映射表（物理删除支持即时解绑重绑）
CREATE TABLE IF NOT EXISTS ext_portal_site_domain (
    id          BIGINT       NOT NULL,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    site_id     BIGINT       NOT NULL,
    domain      VARCHAR(255) NOT NULL,
    is_primary  SMALLINT     NOT NULL DEFAULT 0,
    status      SMALLINT     NOT NULL DEFAULT 1,
    remark      VARCHAR(255) NULL,
    create_by   VARCHAR(64)  NULL,
    create_time TIMESTAMP    NULL,
    update_by   VARCHAR(64)  NULL,
    update_time TIMESTAMP    NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ep_dom_domain UNIQUE (domain)
);

CREATE INDEX IF NOT EXISTS idx_ep_dom_tenant_site
    ON ext_portal_site_domain (tenant_id, site_id, is_primary);

COMMENT ON TABLE ext_portal_site_domain IS '企业门户独立域名映射表（无软删物理删除）';

-- 4. 门户页头/页脚 2 级导航树表（物理删除）
CREATE TABLE IF NOT EXISTS ext_portal_nav (
    id              BIGINT       NOT NULL,
    tenant_id       BIGINT       NOT NULL DEFAULT 0,
    site_id         BIGINT       NOT NULL,
    position        VARCHAR(16)  NOT NULL,
    parent_id       BIGINT       NOT NULL DEFAULT 0,
    title_i18n_json TEXT         NOT NULL,
    link_type       VARCHAR(16)  NOT NULL DEFAULT 'INTERNAL',
    link_url        VARCHAR(512) NULL,
    open_new_tab    SMALLINT     NOT NULL DEFAULT 0,
    sort            INT          NOT NULL DEFAULT 0,
    visible         SMALLINT     NOT NULL DEFAULT 1,
    create_by       VARCHAR(64)  NULL,
    create_time     TIMESTAMP    NULL,
    update_by       VARCHAR(64)  NULL,
    update_time     TIMESTAMP    NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ep_nav_site_pos
    ON ext_portal_nav (tenant_id, site_id, position, parent_id, sort);

COMMENT ON TABLE ext_portal_nav IS '企业门户页头与页脚 2 级导航树表（无软删）';

-- 5. 门户首页结构化区块主表（物理删除）
CREATE TABLE IF NOT EXISTS ext_portal_page_block (
    id          BIGINT      NOT NULL,
    tenant_id   BIGINT      NOT NULL DEFAULT 0,
    site_id     BIGINT      NOT NULL,
    page_key    VARCHAR(32) NOT NULL DEFAULT 'HOME',
    block_type  VARCHAR(32) NOT NULL,
    block_code  VARCHAR(64) NOT NULL,
    status      VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    enabled     SMALLINT    NOT NULL DEFAULT 1,
    sort        INT         NOT NULL DEFAULT 0,
    config_json TEXT        NOT NULL,
    create_by   VARCHAR(64) NULL,
    create_time TIMESTAMP   NULL,
    update_by   VARCHAR(64) NULL,
    update_time TIMESTAMP   NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ep_blk_code UNIQUE (tenant_id, site_id, page_key, block_code)
);

CREATE INDEX IF NOT EXISTS idx_ep_blk_order
    ON ext_portal_page_block (tenant_id, site_id, page_key, status, enabled, sort);

COMMENT ON TABLE ext_portal_page_block IS '企业门户受控结构化区块主表（无软删）';

-- 6. 门户首页结构化区块多语种从表（物理删除）
CREATE TABLE IF NOT EXISTS ext_portal_page_block_i18n (
    id           BIGINT       NOT NULL,
    tenant_id    BIGINT       NOT NULL DEFAULT 0,
    block_id     BIGINT       NOT NULL,
    locale_code  VARCHAR(16)  NOT NULL,
    title        VARCHAR(255) NULL,
    subtitle     VARCHAR(512) NULL,
    content_json TEXT         NOT NULL,
    create_by    VARCHAR(64)  NULL,
    create_time  TIMESTAMP    NULL,
    update_by    VARCHAR(64)  NULL,
    update_time  TIMESTAMP    NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ep_blk_i18n_pair UNIQUE (block_id, locale_code)
);

CREATE INDEX IF NOT EXISTS idx_ep_blk_i18n_tenant
    ON ext_portal_page_block_i18n (tenant_id, block_id);

COMMENT ON TABLE ext_portal_page_block_i18n IS '企业门户结构化区块多语种文案从表（无软删）';

-- 7. 门户内容分类与多级文档目录树表（逻辑删除）
CREATE TABLE IF NOT EXISTS ext_portal_category (
    id             BIGINT      NOT NULL,
    tenant_id      BIGINT      NOT NULL DEFAULT 0,
    entry_type     VARCHAR(16) NOT NULL,
    parent_id      BIGINT      NOT NULL DEFAULT 0,
    code           VARCHAR(64) NOT NULL,
    name_i18n_json TEXT        NOT NULL,
    desc_i18n_json TEXT        NULL,
    sort           INT         NOT NULL DEFAULT 0,
    status         SMALLINT    NOT NULL DEFAULT 1,
    create_by      VARCHAR(64) NULL,
    create_time    TIMESTAMP   NULL,
    update_by      VARCHAR(64) NULL,
    update_time    TIMESTAMP   NULL,
    deleted        BIGINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_ep_cat_code_del UNIQUE (tenant_id, entry_type, code, deleted)
);

CREATE INDEX IF NOT EXISTS idx_ep_cat_tree
    ON ext_portal_category (tenant_id, entry_type, parent_id, sort);

COMMENT ON TABLE ext_portal_category IS '企业门户内容分类与帮助文档多级目录树表';

-- 8. 门户统一 6 类公开内容聚合主表（逻辑删除）
CREATE TABLE IF NOT EXISTS ext_portal_entry (
    id           BIGINT       NOT NULL,
    tenant_id    BIGINT       NOT NULL DEFAULT 0,
    entry_type   VARCHAR(16)  NOT NULL,
    category_id  BIGINT       NULL,
    slug         VARCHAR(128) NOT NULL,
    cover_key    VARCHAR(512) NULL,
    status       VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    publish_time TIMESTAMP    NULL,
    is_pinned    SMALLINT     NOT NULL DEFAULT 0,
    is_featured  SMALLINT     NOT NULL DEFAULT 0,
    sort         INT          NOT NULL DEFAULT 0,
    view_count   BIGINT       NOT NULL DEFAULT 0,
    extra_json   TEXT         NULL,
    create_by    VARCHAR(64)  NULL,
    create_time  TIMESTAMP    NULL,
    update_by    VARCHAR(64)  NULL,
    update_time  TIMESTAMP    NULL,
    deleted      BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_ep_ent_slug_del UNIQUE (tenant_id, entry_type, slug, deleted)
);

CREATE INDEX IF NOT EXISTS idx_ep_ent_list
    ON ext_portal_entry (tenant_id, entry_type, status, is_pinned, sort, publish_time);

CREATE INDEX IF NOT EXISTS idx_ep_ent_sched
    ON ext_portal_entry (status, publish_time);

CREATE INDEX IF NOT EXISTS idx_ep_ent_cat
    ON ext_portal_entry (tenant_id, category_id, status);

COMMENT ON TABLE ext_portal_entry IS '企业门户统一 6 类公开内容聚合主表';

-- 9. 门户内容多语种正文与 SEO 从表（物理删除防重建冲突）
CREATE TABLE IF NOT EXISTS ext_portal_entry_i18n (
    id              BIGINT        NOT NULL,
    tenant_id       BIGINT        NOT NULL DEFAULT 0,
    entry_id        BIGINT        NOT NULL,
    locale_code     VARCHAR(16)   NOT NULL,
    title           VARCHAR(255)  NOT NULL,
    summary         VARCHAR(1000) NULL,
    content_md      TEXT          NOT NULL,
    extra_i18n_json TEXT          NULL,
    seo_title       VARCHAR(255)  NULL,
    seo_description VARCHAR(512)  NULL,
    seo_keywords    VARCHAR(512)  NULL,
    create_by       VARCHAR(64)   NULL,
    create_time     TIMESTAMP     NULL,
    update_by       VARCHAR(64)   NULL,
    update_time     TIMESTAMP     NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ep_ent_i18n_pair UNIQUE (entry_id, locale_code)
);

CREATE INDEX IF NOT EXISTS idx_ep_ent_i18n_tenant_loc
    ON ext_portal_entry_i18n (tenant_id, locale_code, entry_id);

COMMENT ON TABLE ext_portal_entry_i18n IS '企业门户内容条目多语种正文与 SEO 从表（无软删）';

-- 10. 门户公开资料下载台账表（逻辑删除）
CREATE TABLE IF NOT EXISTS ext_portal_download (
    id                BIGINT       NOT NULL,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    category_id       BIGINT       NULL,
    title_i18n_json   TEXT         NOT NULL,
    summary_i18n_json TEXT         NULL,
    cover_key         VARCHAR(512) NULL,
    file_key          VARCHAR(512) NOT NULL,
    file_name         VARCHAR(255) NOT NULL,
    file_ext          VARCHAR(16)  NOT NULL,
    file_size         BIGINT       NOT NULL DEFAULT 0,
    version_label     VARCHAR(32)  NULL,
    status            SMALLINT     NOT NULL DEFAULT 1,
    sort              INT          NOT NULL DEFAULT 0,
    download_count    BIGINT       NOT NULL DEFAULT 0,
    create_by         VARCHAR(64)  NULL,
    create_time       TIMESTAMP    NULL,
    update_by         VARCHAR(64)  NULL,
    update_time       TIMESTAMP    NULL,
    deleted           BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ep_dl_list
    ON ext_portal_download (tenant_id, status, category_id, sort);

COMMENT ON TABLE ext_portal_download IS '企业门户公开资料下载台账表';

-- 11. 门户匿名商机留资主表（逻辑删除）
CREATE TABLE IF NOT EXISTS ext_portal_lead (
    id               BIGINT        NOT NULL,
    tenant_id        BIGINT        NOT NULL DEFAULT 0,
    lead_type        VARCHAR(16)   NOT NULL DEFAULT 'DEMO',
    product_entry_id BIGINT        NULL,
    product_slug     VARCHAR(128)  NULL,
    contact_name     VARCHAR(64)   NOT NULL,
    company_name     VARCHAR(128)  NOT NULL,
    phone            VARCHAR(255)  NULL,
    email            VARCHAR(255)  NULL,
    contact_hash     VARCHAR(64)   NOT NULL,
    requirement      VARCHAR(2000) NULL,
    source_page      VARCHAR(255)  NULL,
    source_locale    VARCHAR(16)   NULL,
    utm_source       VARCHAR(64)   NULL,
    utm_medium       VARCHAR(64)   NULL,
    utm_campaign     VARCHAR(64)   NULL,
    client_ip        VARCHAR(64)   NULL,
    status           VARCHAR(16)   NOT NULL DEFAULT 'NEW',
    assignee_user_id BIGINT        NULL,
    assignee_name    VARCHAR(64)   NULL,
    last_follow_time TIMESTAMP     NULL,
    create_by        VARCHAR(64)   NULL,
    create_time      TIMESTAMP     NULL,
    update_by        VARCHAR(64)   NULL,
    update_time      TIMESTAMP     NULL,
    deleted          BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ep_lead_status
    ON ext_portal_lead (tenant_id, status, create_time);

CREATE INDEX IF NOT EXISTS idx_ep_lead_hash
    ON ext_portal_lead (tenant_id, contact_hash, create_time);

CREATE INDEX IF NOT EXISTS idx_ep_lead_assignee
    ON ext_portal_lead (tenant_id, assignee_user_id, status);

COMMENT ON TABLE ext_portal_lead IS '企业门户商机留资台账主表';

-- 12. 门户商机留资跟进时间线审计表（只追加无软删）
CREATE TABLE IF NOT EXISTS ext_portal_lead_log (
    id               BIGINT        NOT NULL,
    tenant_id        BIGINT        NOT NULL DEFAULT 0,
    lead_id          BIGINT        NOT NULL,
    action_type      VARCHAR(24)   NOT NULL,
    from_status      VARCHAR(16)   NULL,
    to_status        VARCHAR(16)   NULL,
    operator_user_id BIGINT        NULL,
    operator_name    VARCHAR(64)   NULL,
    content          VARCHAR(1000) NOT NULL,
    create_by        VARCHAR(64)   NULL,
    create_time      TIMESTAMP     NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ep_llog_lead
    ON ext_portal_lead_log (tenant_id, lead_id, create_time);

COMMENT ON TABLE ext_portal_lead_log IS '企业门户商机留资跟进时间线只追加审计表（无软删）';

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
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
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
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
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
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_site_i18n WHERE site_id = 700001 AND locale_code = 'en-US');

INSERT INTO ext_portal_page_block (
    id, tenant_id, site_id, page_key, block_type, block_code, status, enabled, sort, config_json,
    create_by, create_time, update_by, update_time
)
SELECT 700101, 0, 700001, 'HOME', 'hero', 'default-hero', 'PUBLISHED', 1, 10, '{}',
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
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
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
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
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_page_block_i18n WHERE block_id = 700101 AND locale_code = 'en-US');

INSERT INTO ext_portal_page_block (
    id, tenant_id, site_id, page_key, block_type, block_code, status, enabled, sort, config_json,
    create_by, create_time, update_by, update_time
)
SELECT 700102, 0, 700001, 'HOME', 'cta_banner', 'default-cta', 'PUBLISHED', 1, 100, '{}',
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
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
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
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
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_portal_page_block_i18n WHERE block_id = 700102 AND locale_code = 'en-US');

-- ----------------------------------------------------------------------------
-- ext-portal 确定性菜单与三段式权限种子（70000 ~ 70605，37 条，全部 platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70000, 0, 'M', '门户管理', 'ExtPortal', '/ext/portal', NULL, '/ext/portal/site', NULL, 'Globe', 82, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70000);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70100, 70000, 'C', '站点配置', 'ExtPortalSite', '/ext/portal/site', 'ext/portal/site/index', NULL, 'ext:portal:site:view', 'Setting', 1, 0, 0, 1, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70100);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70101, 70100, 'F', '站点查看', NULL, NULL, NULL, NULL, 'ext:portal:site:view', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70101);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70102, 70100, 'F', '站点编辑', NULL, NULL, NULL, NULL, 'ext:portal:site:update', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70102);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70103, 70100, 'F', '域名管理', NULL, NULL, NULL, NULL, 'ext:portal:domain:manage', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70103);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70104, 70100, 'F', '导航管理', NULL, NULL, NULL, NULL, 'ext:portal:nav:manage', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70104);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70200, 70000, 'C', '首页编排', 'ExtPortalBlocks', '/ext/portal/blocks', 'ext/portal/blocks/index', NULL, 'ext:portal:block:list', 'Grid', 2, 0, 0, 1, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70200);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70201, 70200, 'F', '区块查询', NULL, NULL, NULL, NULL, 'ext:portal:block:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70201);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70202, 70200, 'F', '新增区块', NULL, NULL, NULL, NULL, 'ext:portal:block:create', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70202);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70203, 70200, 'F', '编辑区块', NULL, NULL, NULL, NULL, 'ext:portal:block:update', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70203);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70204, 70200, 'F', '发布区块', NULL, NULL, NULL, NULL, 'ext:portal:block:publish', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70204);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70205, 70200, 'F', '删除区块', NULL, NULL, NULL, NULL, 'ext:portal:block:delete', NULL, 5, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70205);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70206, 70200, 'F', '生成草稿预览', NULL, NULL, NULL, NULL, 'ext:portal:preview:create', NULL, 6, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70206);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70300, 70000, 'C', '内容管理', 'ExtPortalEntries', '/ext/portal/entries', 'ext/portal/entries/index', NULL, 'ext:portal:entry:list', 'Document', 3, 0, 0, 1, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70300);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70301, 70300, 'F', '内容查询', NULL, NULL, NULL, NULL, 'ext:portal:entry:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70301);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70302, 70300, 'F', '新增内容', NULL, NULL, NULL, NULL, 'ext:portal:entry:create', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70302);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70303, 70300, 'F', '编辑内容', NULL, NULL, NULL, NULL, 'ext:portal:entry:update', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70303);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70304, 70300, 'F', '发布与下线内容', NULL, NULL, NULL, NULL, 'ext:portal:entry:publish', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70304);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70305, 70300, 'F', '删除内容', NULL, NULL, NULL, NULL, 'ext:portal:entry:delete', NULL, 5, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70305);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70306, 70300, 'F', '分类管理', NULL, NULL, NULL, NULL, 'ext:portal:category:manage', NULL, 6, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70306);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70400, 70000, 'C', '帮助文档', 'ExtPortalDocs', '/ext/portal/docs', 'ext/portal/docs/index', NULL, 'ext:portal:doc:list', 'Reading', 4, 0, 0, 1, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70400);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70401, 70400, 'F', '文档查询', NULL, NULL, NULL, NULL, 'ext:portal:doc:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70401);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70402, 70400, 'F', '新增文档', NULL, NULL, NULL, NULL, 'ext:portal:doc:create', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70402);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70403, 70400, 'F', '编辑文档', NULL, NULL, NULL, NULL, 'ext:portal:doc:update', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70403);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70404, 70400, 'F', '发布与下线文档', NULL, NULL, NULL, NULL, 'ext:portal:doc:publish', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70404);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70405, 70400, 'F', '删除文档', NULL, NULL, NULL, NULL, 'ext:portal:doc:delete', NULL, 5, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70405);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70500, 70000, 'C', '资料下载', 'ExtPortalDownloads', '/ext/portal/downloads', 'ext/portal/downloads/index', NULL, 'ext:portal:download:list', 'Download', 5, 0, 0, 1, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70500);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70501, 70500, 'F', '资料查询', NULL, NULL, NULL, NULL, 'ext:portal:download:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70501);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70502, 70500, 'F', '新增资料', NULL, NULL, NULL, NULL, 'ext:portal:download:create', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70502);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70503, 70500, 'F', '编辑资料', NULL, NULL, NULL, NULL, 'ext:portal:download:update', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70503);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70504, 70500, 'F', '删除资料', NULL, NULL, NULL, NULL, 'ext:portal:download:delete', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70504);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70600, 70000, 'C', '留资线索', 'ExtPortalLeads', '/ext/portal/leads', 'ext/portal/leads/index', NULL, 'ext:portal:lead:list', 'ChatLineSquare', 6, 0, 0, 1, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70600);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70601, 70600, 'F', '线索查询', NULL, NULL, NULL, NULL, 'ext:portal:lead:list', NULL, 1, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70601);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70602, 70600, 'F', '线索详情', NULL, NULL, NULL, NULL, 'ext:portal:lead:detail', NULL, 2, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70602);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70603, 70600, 'F', '线索跟进与分配', NULL, NULL, NULL, NULL, 'ext:portal:lead:follow', NULL, 3, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70603);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70604, 70600, 'F', '线索删除', NULL, NULL, NULL, NULL, 'ext:portal:lead:delete', NULL, 4, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70604);

INSERT INTO sys_menu (id, parent_id, menu_type, title, name, path, component, redirect, perms, icon, sort, visible, status, keep_alive, is_external, platform_only, create_by, create_time, update_by, update_time, deleted)
SELECT 70605, 70600, 'F', '线索导出', NULL, NULL, NULL, NULL, 'ext:portal:lead:export', NULL, 5, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 70605);
