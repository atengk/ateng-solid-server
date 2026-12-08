-- ============================================================================
-- ateng-solid-ext-auth-social 初始化建表脚本（MySQL 8.x & H2 MySQL 模式，零菜单种子）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_user_social (
    id                BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    user_id           BIGINT       NOT NULL COMMENT '关联 sys_user 主键ID',
    provider_key      VARCHAR(64)  NOT NULL COMMENT '社交渠道配置键（小写，如 github/wecom-main/oidc-keycloak）',
    provider_type     VARCHAR(32)  NOT NULL COMMENT '社交平台协议类型（WECOM/DINGTALK/FEISHU/WECHAT_OPEN/GITHUB/GITEE/OIDC）',
    external_scope    VARCHAR(255) NOT NULL DEFAULT '' COMMENT '归一化外部作用域（企微corpid/OIDC iss/飞书tenant_key/其余空串）',
    external_user_id  VARCHAR(191) NOT NULL COMMENT '归一化不可变外部主标识（微信优先unionid退openid）',
    external_union_id VARCHAR(191) NULL COMMENT '原始跨应用联合标识（可选溯源列）',
    external_open_id  VARCHAR(191) NULL COMMENT '原始应用级开放标识（可选溯源列）',
    external_username VARCHAR(128) NULL COMMENT '外部登录名展示快照',
    external_nickname VARCHAR(128) NULL COMMENT '外部昵称展示快照',
    external_avatar   VARCHAR(512) NULL COMMENT '外部头像安全URL快照（仅限http/https）',
    bound_time        DATETIME     NOT NULL COMMENT '首次绑定时间',
    last_login_time   DATETIME     NULL COMMENT '最近一次社交登录时间',
    create_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time       DATETIME     NOT NULL COMMENT '创建时间',
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time       DATETIME     NOT NULL COMMENT '更新时间',
    deleted           BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_user_social_identity_deleted (tenant_id, provider_key, external_scope, external_user_id, deleted),
    UNIQUE KEY uk_ext_user_social_user_provider_deleted (tenant_id, user_id, provider_key, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='管理端用户第三方社交账号绑定表';
