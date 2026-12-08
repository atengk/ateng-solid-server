-- ============================================================================
-- ateng-solid-ext-auth-social 初始化建表脚本（PostgreSQL 15+/18 & H2 PG 模式，零菜单种子）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_user_social (
    id                BIGINT       NOT NULL,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    user_id           BIGINT       NOT NULL,
    provider_key      VARCHAR(64)  NOT NULL,
    provider_type     VARCHAR(32)  NOT NULL,
    external_scope    VARCHAR(255) NOT NULL DEFAULT '',
    external_user_id  VARCHAR(191) NOT NULL,
    external_union_id VARCHAR(191) NULL,
    external_open_id  VARCHAR(191) NULL,
    external_username VARCHAR(128) NULL,
    external_nickname VARCHAR(128) NULL,
    external_avatar   VARCHAR(512) NULL,
    bound_time        TIMESTAMP    NOT NULL,
    last_login_time   TIMESTAMP    NULL,
    create_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time       TIMESTAMP    NOT NULL,
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time       TIMESTAMP    NOT NULL,
    deleted           BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_user_social_identity_deleted
    ON ext_user_social (tenant_id, provider_key, external_scope, external_user_id, deleted);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_user_social_user_provider_deleted
    ON ext_user_social (tenant_id, user_id, provider_key, deleted);

COMMENT ON TABLE ext_user_social IS '管理端用户第三方社交账号绑定表';
COMMENT ON COLUMN ext_user_social.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_user_social.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_user_social.user_id IS '关联 sys_user 主键ID';
COMMENT ON COLUMN ext_user_social.provider_key IS '社交渠道配置键（小写，如 github/wecom-main/oidc-keycloak）';
COMMENT ON COLUMN ext_user_social.provider_type IS '社交平台协议类型（WECOM/DINGTALK/FEISHU/WECHAT_OPEN/GITHUB/GITEE/OIDC）';
COMMENT ON COLUMN ext_user_social.external_scope IS '归一化外部作用域（企微corpid/OIDC iss/飞书tenant_key/其余空串）';
COMMENT ON COLUMN ext_user_social.external_user_id IS '归一化不可变外部主标识（微信优先unionid退openid）';
COMMENT ON COLUMN ext_user_social.external_union_id IS '原始跨应用联合标识（可选溯源列）';
COMMENT ON COLUMN ext_user_social.external_open_id IS '原始应用级开放标识（可选溯源列）';
COMMENT ON COLUMN ext_user_social.external_username IS '外部登录名展示快照';
COMMENT ON COLUMN ext_user_social.external_nickname IS '外部昵称展示快照';
COMMENT ON COLUMN ext_user_social.external_avatar IS '外部头像安全URL快照（仅限http/https）';
COMMENT ON COLUMN ext_user_social.bound_time IS '首次绑定时间';
COMMENT ON COLUMN ext_user_social.last_login_time IS '最近一次社交登录时间';
COMMENT ON COLUMN ext_user_social.create_by IS '创建人';
COMMENT ON COLUMN ext_user_social.create_time IS '创建时间';
COMMENT ON COLUMN ext_user_social.update_by IS '更新人';
COMMENT ON COLUMN ext_user_social.update_time IS '更新时间';
COMMENT ON COLUMN ext_user_social.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';
