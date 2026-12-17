-- ============================================================================
-- ext-i18n 企业动态多语言国际化治理 MySQL 建表脚本 (V1.0.0)
-- 独占 2 张无软删物理表（无 deleted 列，变更由操作审计留存；状态与开关统一小整型 0/1）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_i18n_language (
    id           BIGINT       NOT NULL COMMENT '主键ID（雪花ID或确定性种子64101+）',
    locale_code  VARCHAR(32)  NOT NULL COMMENT '归一化BCP-47语种标签（如zh-CN、en-US、ja-JP）',
    display_name VARCHAR(64)  NOT NULL COMMENT '母语展示名称（如简体中文、English）',
    english_name VARCHAR(64)  NULL COMMENT '英文辅助名称（如Chinese (Simplified)）',
    is_default   TINYINT      NOT NULL DEFAULT 0 COMMENT '是否系统默认语种（0否 1是，任意时刻仅一条启用默认）',
    sort         INT          NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    status       TINYINT      NOT NULL DEFAULT 0 COMMENT '启停状态（0启用 1停用，对齐CommonStatusEnum）',
    remark       VARCHAR(255) NULL COMMENT '备注',
    create_by    VARCHAR(64)  NULL COMMENT '创建人',
    create_time  DATETIME     NULL COMMENT '创建时间',
    update_by    VARCHAR(64)  NULL COMMENT '更新人',
    update_time  DATETIME     NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_i18n_lang_code (locale_code),
    KEY idx_ext_i18n_lang_status_sort (status, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='多语言平台全局语种表（无软删物理表）';

CREATE TABLE IF NOT EXISTS ext_i18n_message (
    id            BIGINT       NOT NULL COMMENT '主键ID（雪花ID或确定性种子64200+）',
    tenant_id     BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID（0为平台基线，>0为租户覆写或租户自建UI词条）',
    locale_code   VARCHAR(32)  NOT NULL COMMENT '归一化BCP-47语种标签（逻辑关联ext_i18n_language.locale_code）',
    category      VARCHAR(16)  NOT NULL COMMENT '词条分类（UI / ERROR / MENU / DICT / ENUM）',
    message_key   VARCHAR(191) NOT NULL COMMENT '扁平唯一词条键名（同tenant_id+locale_code唯一）',
    message_value TEXT         NOT NULL COMMENT '译文内容（应用层限长<=4000字符）',
    status        TINYINT      NOT NULL DEFAULT 0 COMMENT '启停状态（0启用 1停用，对齐CommonStatusEnum）',
    remark        VARCHAR(255) NULL COMMENT '备注',
    create_by     VARCHAR(64)  NULL COMMENT '创建人',
    create_time   DATETIME     NULL COMMENT '创建时间',
    update_by     VARCHAR(64)  NULL COMMENT '更新人',
    update_time   DATETIME     NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_i18n_msg_tenant_locale_key (tenant_id, locale_code, message_key),
    KEY idx_ext_i18n_msg_tenant_locale_cat (tenant_id, locale_code, category, status),
    KEY idx_ext_i18n_msg_locale_key (locale_code, message_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='多语言平台基线与租户覆写词条表（无软删物理表）';
