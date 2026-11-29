-- ============================================================================
-- ateng-solid-system 初始化建表脚本（全库 17 张表）
-- 兼容 PostgreSQL 15+/18 与 H2 2.2.224 (MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE)
-- 约束：零物理外键、所有索引带表简名前缀防 H2 Schema 全局索引重名、
--       软删表显式 deleted BIGINT NOT NULL DEFAULT 0、开关列统一 SMALLINT (0/1)
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. 平台共享表（6 张，多租户 ignore-tables 豁免）
-- ----------------------------------------------------------------------------

CREATE TABLE sys_tenant (
    id            BIGINT       NOT NULL,
    tenant_code   VARCHAR(32)  NOT NULL,
    tenant_name   VARCHAR(50)  NOT NULL,
    package_id    BIGINT       NULL,
    expire_time   TIMESTAMP    NULL,
    account_count INT          NOT NULL DEFAULT -1,
    status        SMALLINT     NOT NULL DEFAULT 0,
    remark        VARCHAR(500) NULL,
    create_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time   TIMESTAMP    NOT NULL,
    update_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time   TIMESTAMP    NOT NULL,
    deleted       BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_tenant_code_deleted ON sys_tenant (tenant_code, deleted);
CREATE INDEX idx_tenant_package_id ON sys_tenant (package_id);
CREATE INDEX idx_tenant_status ON sys_tenant (status);
COMMENT ON TABLE sys_tenant IS '租户信息表';
COMMENT ON COLUMN sys_tenant.id IS '主键ID（平台默认租户固定为0，其余为雪花ID）';
COMMENT ON COLUMN sys_tenant.tenant_code IS '租户业务编码（平台默认租户固定为000000）';
COMMENT ON COLUMN sys_tenant.tenant_name IS '租户名称';
COMMENT ON COLUMN sys_tenant.package_id IS '关联租户套餐ID（平台默认租户0为NULL）';
COMMENT ON COLUMN sys_tenant.expire_time IS '过期时间（NULL表示永久有效）';
COMMENT ON COLUMN sys_tenant.account_count IS '账号配额上限（-1不限；>=1限制有效用户总数）';
COMMENT ON COLUMN sys_tenant.status IS '状态（0正常 1停用）';
COMMENT ON COLUMN sys_tenant.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE sys_tenant_package (
    id                  BIGINT       NOT NULL,
    package_name        VARCHAR(50)  NOT NULL,
    menu_check_strictly SMALLINT     NOT NULL DEFAULT 1,
    status              SMALLINT     NOT NULL DEFAULT 0,
    remark              VARCHAR(500) NULL,
    create_by           VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time         TIMESTAMP    NOT NULL,
    update_by           VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time         TIMESTAMP    NOT NULL,
    deleted             BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_tenant_pkg_name_deleted ON sys_tenant_package (package_name, deleted);
CREATE INDEX idx_tenant_pkg_status ON sys_tenant_package (status);
COMMENT ON TABLE sys_tenant_package IS '租户套餐表';
COMMENT ON COLUMN sys_tenant_package.package_name IS '套餐名称（全局未删唯一）';
COMMENT ON COLUMN sys_tenant_package.menu_check_strictly IS '菜单树是否父子联动（1联动 0独立）';

CREATE TABLE sys_tenant_package_menu (
    id         BIGINT NOT NULL,
    package_id BIGINT NOT NULL,
    menu_id    BIGINT NOT NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_pkg_menu_pair ON sys_tenant_package_menu (package_id, menu_id);
CREATE INDEX idx_pkg_menu_menu_id ON sys_tenant_package_menu (menu_id);
COMMENT ON TABLE sys_tenant_package_menu IS '租户套餐与菜单关联表';

CREATE TABLE sys_menu (
    id            BIGINT       NOT NULL,
    parent_id     BIGINT       NOT NULL DEFAULT 0,
    menu_type     CHAR(1)      NOT NULL,
    title         VARCHAR(50)  NOT NULL,
    name          VARCHAR(64)  NULL,
    path          VARCHAR(255) NULL,
    component     VARCHAR(255) NULL,
    redirect      VARCHAR(255) NULL,
    perms         VARCHAR(100) NULL,
    icon          VARCHAR(64)  NULL,
    sort          INT          NOT NULL DEFAULT 0,
    visible       SMALLINT     NOT NULL DEFAULT 0,
    status        SMALLINT     NOT NULL DEFAULT 0,
    keep_alive    SMALLINT     NOT NULL DEFAULT 1,
    is_external   SMALLINT     NOT NULL DEFAULT 0,
    platform_only SMALLINT     NOT NULL DEFAULT 0,
    create_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time   TIMESTAMP    NOT NULL,
    update_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time   TIMESTAMP    NOT NULL,
    deleted       BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_menu_name_deleted ON sys_menu (name, deleted);
CREATE INDEX idx_menu_parent_sort ON sys_menu (parent_id, sort);
CREATE INDEX idx_menu_perms ON sys_menu (perms);
CREATE INDEX idx_menu_platform_status ON sys_menu (platform_only, status);
COMMENT ON TABLE sys_menu IS '菜单与按钮权限表';
COMMENT ON COLUMN sys_menu.menu_type IS '菜单类型（M目录 C菜单 F按钮）';
COMMENT ON COLUMN sys_menu.keep_alive IS '页面是否缓存（1缓存 0不缓存）';
COMMENT ON COLUMN sys_menu.is_external IS '是否外链（0否 1是）';
COMMENT ON COLUMN sys_menu.platform_only IS '是否平台专属（1仅平台租户0可见维护且禁止入选套餐）';

CREATE TABLE sys_dict_type (
    id          BIGINT       NOT NULL,
    dict_name   VARCHAR(50)  NOT NULL,
    dict_type   VARCHAR(64)  NOT NULL,
    status      SMALLINT     NOT NULL DEFAULT 0,
    remark      VARCHAR(500) NULL,
    create_by   VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time TIMESTAMP    NOT NULL,
    update_by   VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time TIMESTAMP    NOT NULL,
    deleted     BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_dict_type_code_deleted ON sys_dict_type (dict_type, deleted);
CREATE INDEX idx_dict_type_status ON sys_dict_type (status);
COMMENT ON TABLE sys_dict_type IS '动态字典类型表';

CREATE TABLE sys_dict_data (
    id          BIGINT       NOT NULL,
    dict_type   VARCHAR(64)  NOT NULL,
    dict_label  VARCHAR(64)  NOT NULL,
    dict_value  VARCHAR(64)  NOT NULL,
    tag_type    VARCHAR(32)  NOT NULL DEFAULT '',
    css_class   VARCHAR(100) NULL,
    sort        INT          NOT NULL DEFAULT 0,
    is_default  SMALLINT     NOT NULL DEFAULT 0,
    status      SMALLINT     NOT NULL DEFAULT 0,
    remark      VARCHAR(500) NULL,
    create_by   VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time TIMESTAMP    NOT NULL,
    update_by   VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time TIMESTAMP    NOT NULL,
    deleted     BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_dict_data_type_value_deleted ON sys_dict_data (dict_type, dict_value, deleted);
CREATE INDEX idx_dict_data_type_sort ON sys_dict_data (dict_type, sort);
COMMENT ON TABLE sys_dict_data IS '动态字典数据表';

-- ----------------------------------------------------------------------------
-- 2. 租户隔离核心表（5 张，均含 tenant_id BIGINT NOT NULL DEFAULT 0）
-- ----------------------------------------------------------------------------

CREATE TABLE sys_dept (
    id             BIGINT       NOT NULL,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    parent_id      BIGINT       NOT NULL DEFAULT 0,
    ancestors      VARCHAR(500) NOT NULL DEFAULT '0',
    dept_name      VARCHAR(50)  NOT NULL,
    sort           INT          NOT NULL DEFAULT 0,
    leader_user_id BIGINT       NULL,
    phone          VARCHAR(128) NULL,
    email          VARCHAR(255) NULL,
    status         SMALLINT     NOT NULL DEFAULT 0,
    create_by      VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time    TIMESTAMP    NOT NULL,
    update_by      VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time    TIMESTAMP    NOT NULL,
    deleted        BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_dept_tenant_parent_name_deleted ON sys_dept (tenant_id, parent_id, dept_name, deleted);
CREATE INDEX idx_dept_tenant_parent_sort ON sys_dept (tenant_id, parent_id, sort);
CREATE INDEX idx_dept_tenant_ancestors ON sys_dept (tenant_id, ancestors);
COMMENT ON TABLE sys_dept IS '部门表';

CREATE TABLE sys_post (
    id          BIGINT       NOT NULL,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    post_code   VARCHAR(64)  NOT NULL,
    post_name   VARCHAR(50)  NOT NULL,
    sort        INT          NOT NULL DEFAULT 0,
    status      SMALLINT     NOT NULL DEFAULT 0,
    remark      VARCHAR(500) NULL,
    create_by   VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time TIMESTAMP    NOT NULL,
    update_by   VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time TIMESTAMP    NOT NULL,
    deleted     BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_post_tenant_code_deleted ON sys_post (tenant_id, post_code, deleted);
CREATE UNIQUE INDEX uk_post_tenant_name_deleted ON sys_post (tenant_id, post_name, deleted);
CREATE INDEX idx_post_tenant_sort ON sys_post (tenant_id, sort);
COMMENT ON TABLE sys_post IS '岗位表';

CREATE TABLE sys_role (
    id                  BIGINT       NOT NULL,
    tenant_id           BIGINT       NOT NULL DEFAULT 0,
    role_name           VARCHAR(50)  NOT NULL,
    role_key            VARCHAR(64)  NOT NULL,
    data_scope          SMALLINT     NOT NULL DEFAULT 1,
    menu_check_strictly SMALLINT     NOT NULL DEFAULT 1,
    dept_check_strictly SMALLINT     NOT NULL DEFAULT 0,
    sort                INT          NOT NULL DEFAULT 0,
    status              SMALLINT     NOT NULL DEFAULT 0,
    remark              VARCHAR(500) NULL,
    create_by           VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time         TIMESTAMP    NOT NULL,
    update_by           VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time         TIMESTAMP    NOT NULL,
    deleted             BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_role_tenant_key_deleted ON sys_role (tenant_id, role_key, deleted);
CREATE INDEX idx_role_tenant_sort ON sys_role (tenant_id, sort);
COMMENT ON TABLE sys_role IS '角色表';
COMMENT ON COLUMN sys_role.menu_check_strictly IS '菜单权限树是否父子联动（1联动 0独立）';
COMMENT ON COLUMN sys_role.dept_check_strictly IS '自定部门树是否父子联动（0独立勾选 1联动）';

CREATE TABLE sys_user (
    id              BIGINT       NOT NULL,
    tenant_id       BIGINT       NOT NULL DEFAULT 0,
    dept_id         BIGINT       NULL,
    username        VARCHAR(64)  NOT NULL,
    nickname        VARCHAR(64)  NOT NULL,
    password        VARCHAR(128) NOT NULL,
    pwd_update_time TIMESTAMP    NULL,
    email           VARCHAR(255) NULL,
    phone           VARCHAR(128) NULL,
    gender          VARCHAR(16)  NOT NULL DEFAULT '2',
    avatar          VARCHAR(500) NULL,
    status          SMALLINT     NOT NULL DEFAULT 0,
    login_ip        VARCHAR(64)  NULL,
    login_date      TIMESTAMP    NULL,
    remark          VARCHAR(500) NULL,
    create_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time     TIMESTAMP    NOT NULL,
    update_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time     TIMESTAMP    NOT NULL,
    deleted         BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_user_tenant_username_deleted ON sys_user (tenant_id, username, deleted);
CREATE UNIQUE INDEX uk_user_tenant_phone_deleted ON sys_user (tenant_id, phone, deleted);
CREATE UNIQUE INDEX uk_user_tenant_email_deleted ON sys_user (tenant_id, email, deleted);
CREATE INDEX idx_user_tenant_dept ON sys_user (tenant_id, dept_id);
CREATE INDEX idx_user_tenant_status ON sys_user (tenant_id, status);
CREATE INDEX idx_user_tenant_create_time ON sys_user (tenant_id, create_time);
COMMENT ON TABLE sys_user IS '用户表';

CREATE TABLE sys_config (
    id           BIGINT        NOT NULL,
    tenant_id    BIGINT        NOT NULL DEFAULT 0,
    config_name  VARCHAR(100)  NOT NULL,
    config_key   VARCHAR(100)  NOT NULL,
    config_value VARCHAR(2000) NOT NULL,
    config_type  CHAR(1)       NOT NULL DEFAULT 'N',
    remark       VARCHAR(500)  NULL,
    create_by    VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time  TIMESTAMP     NOT NULL,
    update_by    VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time  TIMESTAMP     NOT NULL,
    deleted      BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_config_tenant_key_deleted ON sys_config (tenant_id, config_key, deleted);
CREATE INDEX idx_config_tenant_type ON sys_config (tenant_id, config_type);
COMMENT ON TABLE sys_config IS '系统参数表';

-- ----------------------------------------------------------------------------
-- 3. 租户隔离多对多关联表（4 张）
-- ----------------------------------------------------------------------------

CREATE TABLE sys_user_role (
    id        BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    user_id   BIGINT NOT NULL,
    role_id   BIGINT NOT NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_user_role_pair ON sys_user_role (tenant_id, user_id, role_id);
CREATE INDEX idx_user_role_tenant_role ON sys_user_role (tenant_id, role_id);
COMMENT ON TABLE sys_user_role IS '用户与角色关联表';

CREATE TABLE sys_user_post (
    id        BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    user_id   BIGINT NOT NULL,
    post_id   BIGINT NOT NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_user_post_pair ON sys_user_post (tenant_id, user_id, post_id);
CREATE INDEX idx_user_post_tenant_post ON sys_user_post (tenant_id, post_id);
COMMENT ON TABLE sys_user_post IS '用户与岗位关联表';

CREATE TABLE sys_role_menu (
    id        BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    role_id   BIGINT NOT NULL,
    menu_id   BIGINT NOT NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_role_menu_pair ON sys_role_menu (tenant_id, role_id, menu_id);
CREATE INDEX idx_role_menu_menu_id ON sys_role_menu (menu_id);
CREATE INDEX idx_role_menu_tenant_menu ON sys_role_menu (tenant_id, menu_id);
COMMENT ON TABLE sys_role_menu IS '角色与菜单关联表';

CREATE TABLE sys_role_dept (
    id        BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    role_id   BIGINT NOT NULL,
    dept_id   BIGINT NOT NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_role_dept_pair ON sys_role_dept (tenant_id, role_id, dept_id);
CREATE INDEX idx_role_dept_tenant_dept ON sys_role_dept (tenant_id, dept_id);
COMMENT ON TABLE sys_role_dept IS '角色与自定部门关联表';

-- ----------------------------------------------------------------------------
-- 4. 租户隔离只追加审计日志表（2 张）
-- ----------------------------------------------------------------------------

CREATE TABLE sys_oper_log (
    id               BIGINT       NOT NULL,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    trace_id         VARCHAR(64)  NULL,
    user_id          BIGINT       NULL,
    user_name        VARCHAR(64)  NULL,
    module           VARCHAR(64)  NOT NULL DEFAULT '',
    operate_type     INT          NOT NULL DEFAULT 0,
    description      VARCHAR(255) NULL,
    request_method   VARCHAR(16)  NULL,
    request_url      VARCHAR(500) NULL,
    client_ip        VARCHAR(64)  NULL,
    operate_location VARCHAR(128) NULL,
    browser          VARCHAR(64)  NULL,
    os               VARCHAR(64)  NULL,
    request_params   TEXT         NULL,
    response_result  TEXT         NULL,
    status           SMALLINT     NOT NULL DEFAULT 0,
    cost_time        BIGINT       NOT NULL DEFAULT 0,
    error_msg        TEXT         NULL,
    extra_json       TEXT         NULL,
    operate_time     TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_oper_log_tenant_time ON sys_oper_log (tenant_id, operate_time);
CREATE INDEX idx_oper_log_tenant_trace ON sys_oper_log (tenant_id, trace_id);
CREATE INDEX idx_oper_log_tenant_user_time ON sys_oper_log (tenant_id, user_id, operate_time);
CREATE INDEX idx_oper_log_tenant_module_type ON sys_oper_log (tenant_id, module, operate_type);
COMMENT ON TABLE sys_oper_log IS '操作审计日志表';

CREATE TABLE sys_login_log (
    id             BIGINT       NOT NULL,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    trace_id       VARCHAR(64)  NULL,
    username       VARCHAR(64)  NOT NULL DEFAULT '',
    login_type     VARCHAR(32)  NOT NULL DEFAULT 'admin',
    client_ip      VARCHAR(64)  NULL,
    login_location VARCHAR(128) NULL,
    browser        VARCHAR(64)  NULL,
    os             VARCHAR(64)  NULL,
    status         SMALLINT     NOT NULL DEFAULT 0,
    msg            VARCHAR(500) NULL,
    login_time     TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_login_log_tenant_time ON sys_login_log (tenant_id, login_time);
CREATE INDEX idx_login_log_tenant_trace ON sys_login_log (tenant_id, trace_id);
CREATE INDEX idx_login_log_tenant_user_time ON sys_login_log (tenant_id, username, login_time);
COMMENT ON TABLE sys_login_log IS '登录审计日志表';
