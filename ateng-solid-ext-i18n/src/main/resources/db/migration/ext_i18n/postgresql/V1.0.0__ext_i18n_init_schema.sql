-- ============================================================================
-- ext-i18n 企业动态多语言国际化治理 PostgreSQL 建表脚本 (V1.0.0)
-- 独占 2 张无软删物理表（无 deleted 列，变更由操作审计留存；状态与开关统一小整型 0/1）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_i18n_language (
    id           BIGINT       NOT NULL,
    locale_code  VARCHAR(32)  NOT NULL,
    display_name VARCHAR(64)  NOT NULL,
    english_name VARCHAR(64)  NULL,
    is_default   SMALLINT     NOT NULL DEFAULT 0,
    sort         INTEGER      NOT NULL DEFAULT 0,
    status       SMALLINT     NOT NULL DEFAULT 0,
    remark       VARCHAR(255) NULL,
    create_by    VARCHAR(64)  NULL,
    create_time  TIMESTAMP    NULL,
    update_by    VARCHAR(64)  NULL,
    update_time  TIMESTAMP    NULL,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_i18n_lang_code ON ext_i18n_language (locale_code);
CREATE INDEX IF NOT EXISTS idx_ext_i18n_lang_status_sort ON ext_i18n_language (status, sort);

COMMENT ON TABLE ext_i18n_language IS '多语言平台全局语种表（无软删物理表）';
COMMENT ON COLUMN ext_i18n_language.id IS '主键ID（雪花ID或确定性种子64101+）';
COMMENT ON COLUMN ext_i18n_language.locale_code IS '归一化BCP-47语种标签（如zh-CN、en-US、ja-JP）';
COMMENT ON COLUMN ext_i18n_language.display_name IS '母语展示名称（如简体中文、English）';
COMMENT ON COLUMN ext_i18n_language.english_name IS '英文辅助名称';
COMMENT ON COLUMN ext_i18n_language.is_default IS '是否系统默认语种（0否 1是，任意时刻仅一条启用默认）';
COMMENT ON COLUMN ext_i18n_language.sort IS '排序号（升序）';
COMMENT ON COLUMN ext_i18n_language.status IS '启停状态（0启用 1停用，对齐CommonStatusEnum）';

CREATE TABLE IF NOT EXISTS ext_i18n_message (
    id            BIGINT       NOT NULL,
    tenant_id     BIGINT       NOT NULL DEFAULT 0,
    locale_code   VARCHAR(32)  NOT NULL,
    category      VARCHAR(16)  NOT NULL,
    message_key   VARCHAR(191) NOT NULL,
    message_value TEXT         NOT NULL,
    status        SMALLINT     NOT NULL DEFAULT 0,
    remark        VARCHAR(255) NULL,
    create_by     VARCHAR(64)  NULL,
    create_time   TIMESTAMP    NULL,
    update_by     VARCHAR(64)  NULL,
    update_time   TIMESTAMP    NULL,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_i18n_msg_tenant_locale_key ON ext_i18n_message (tenant_id, locale_code, message_key);
CREATE INDEX IF NOT EXISTS idx_ext_i18n_msg_tenant_locale_cat ON ext_i18n_message (tenant_id, locale_code, category, status);
CREATE INDEX IF NOT EXISTS idx_ext_i18n_msg_locale_key ON ext_i18n_message (locale_code, message_key);

COMMENT ON TABLE ext_i18n_message IS '多语言平台基线与租户覆写词条表（无软删物理表）';
COMMENT ON COLUMN ext_i18n_message.id IS '主键ID（雪花ID或确定性种子64200+）';
COMMENT ON COLUMN ext_i18n_message.tenant_id IS '租户ID（0为平台基线，>0为租户覆写或租户自建UI词条）';
COMMENT ON COLUMN ext_i18n_message.locale_code IS '归一化BCP-47语种标签（逻辑关联ext_i18n_language.locale_code）';
COMMENT ON COLUMN ext_i18n_message.category IS '词条分类（UI / ERROR / MENU / DICT / ENUM）';
COMMENT ON COLUMN ext_i18n_message.message_key IS '扁平唯一词条键名（同tenant_id+locale_code唯一）';
COMMENT ON COLUMN ext_i18n_message.message_value IS '译文内容（应用层限长<=4000字符）';
COMMENT ON COLUMN ext_i18n_message.status IS '启停状态（0启用 1停用，对齐CommonStatusEnum）';
