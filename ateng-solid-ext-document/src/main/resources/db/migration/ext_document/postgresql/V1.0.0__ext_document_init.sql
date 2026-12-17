-- ============================================================================
-- ext-document 文档模板套打与 PDF 治理中心 PostgreSQL 初始化脚本 (V1.0.0)
-- 独占 3 张租户隔离表与 63000 ~ 63012 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_doc_template (
    id                       BIGINT       NOT NULL,
    tenant_id                BIGINT       NOT NULL DEFAULT 0,
    template_code            VARCHAR(64)  NOT NULL,
    template_name            VARCHAR(120) NOT NULL,
    template_type            VARCHAR(32)  NOT NULL,
    category                 VARCHAR(64)  NULL,
    description              VARCHAR(500) NULL,
    object_key               VARCHAR(255) NOT NULL,
    original_filename        VARCHAR(255) NOT NULL,
    file_size                BIGINT       NOT NULL DEFAULT 0,
    file_sha256              VARCHAR(64)  NOT NULL,
    template_revision        INT          NOT NULL DEFAULT 1,
    field_schema_json        TEXT         NOT NULL,
    default_retention_policy VARCHAR(32)  NOT NULL DEFAULT 'STANDARD',
    platform_shared          SMALLINT     NOT NULL DEFAULT 0,
    status                   SMALLINT     NOT NULL DEFAULT 0,
    version                  INT          NOT NULL DEFAULT 0,
    create_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time              TIMESTAMP    NOT NULL,
    update_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time              TIMESTAMP    NOT NULL,
    deleted                  BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_doc_tpl_code_deleted ON ext_doc_template (tenant_id, template_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_doc_tpl_shared ON ext_doc_template (platform_shared, status, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_doc_tpl_tenant_type ON ext_doc_template (tenant_id, template_type, status);

COMMENT ON TABLE ext_doc_template IS '文档中心多租户模板定义表';
COMMENT ON COLUMN ext_doc_template.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_doc_template.tenant_id IS '所属租户主键';
COMMENT ON COLUMN ext_doc_template.template_code IS '租户内唯一模板编码（创建后不可变）';
COMMENT ON COLUMN ext_doc_template.template_type IS '模板格式类型（WORD_DOCX / PDF_FORM）';
COMMENT ON COLUMN ext_doc_template.template_revision IS '模板文件版本号（每次覆写上传递增）';
COMMENT ON COLUMN ext_doc_template.field_schema_json IS '逆向抽取与配置后的变量元数据JSON数组';
COMMENT ON COLUMN ext_doc_template.platform_shared IS '是否向租户只读共享（0否 1是，仅平台tenant_id=0可设）';

CREATE TABLE IF NOT EXISTS ext_doc_seal (
    id                BIGINT        NOT NULL,
    tenant_id         BIGINT        NOT NULL DEFAULT 0,
    seal_code         VARCHAR(64)   NOT NULL,
    seal_name         VARCHAR(120)  NOT NULL,
    seal_scope        VARCHAR(32)   NOT NULL,
    owner_user_id     BIGINT        NOT NULL DEFAULT 0,
    object_key        VARCHAR(255)  NOT NULL,
    content_type      VARCHAR(64)   NOT NULL,
    file_size         BIGINT        NOT NULL DEFAULT 0,
    image_width       INT           NOT NULL DEFAULT 0,
    image_height      INT           NOT NULL DEFAULT 0,
    file_sha256       VARCHAR(64)   NOT NULL,
    default_width_pt  NUMERIC(8, 2) NOT NULL DEFAULT 119.00,
    default_height_pt NUMERIC(8, 2) NOT NULL DEFAULT 119.00,
    status            SMALLINT      NOT NULL DEFAULT 0,
    remark            VARCHAR(500)  NULL,
    version           INT           NOT NULL DEFAULT 0,
    create_by         VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time       TIMESTAMP     NOT NULL,
    update_by         VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time       TIMESTAMP     NOT NULL,
    deleted           BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_doc_seal_owner_code_del ON ext_doc_seal (tenant_id, seal_scope, owner_user_id, seal_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_doc_seal_owner ON ext_doc_seal (tenant_id, owner_user_id, seal_scope, status);

COMMENT ON TABLE ext_doc_seal IS '文档中心双域视觉印章素材表';
COMMENT ON COLUMN ext_doc_seal.seal_scope IS '印章作用域（TENANT_PUBLIC租户公章 / PERSONAL个人签名章）';
COMMENT ON COLUMN ext_doc_seal.owner_user_id IS '归属用户ID（TENANT_PUBLIC恒0；PERSONAL锁定本人）';
COMMENT ON COLUMN ext_doc_seal.content_type IS '规范化MIME类型（image/png或image/webp）';

CREATE TABLE IF NOT EXISTS ext_doc_record (
    id                    BIGINT       NOT NULL,
    tenant_id             BIGINT       NOT NULL DEFAULT 0,
    record_no             VARCHAR(64)  NOT NULL,
    biz_type              VARCHAR(64)  NULL,
    biz_no                VARCHAR(64)  NULL,
    operation_type        VARCHAR(32)  NOT NULL,
    template_id           BIGINT       NULL,
    template_code         VARCHAR(64)  NULL,
    template_name         VARCHAR(120) NULL,
    template_revision     INT          NULL,
    source_record_id      BIGINT       NULL,
    operator_user_id      BIGINT       NOT NULL DEFAULT 0,
    operator_username     VARCHAR(64)  NOT NULL,
    source_filename       VARCHAR(255) NULL,
    source_sha256         VARCHAR(64)  NULL,
    source_file_size      BIGINT       NULL,
    artifact_object_key   VARCHAR(255) NULL,
    artifact_filename     VARCHAR(255) NULL,
    artifact_content_type VARCHAR(128) NULL,
    artifact_file_size    BIGINT       NOT NULL DEFAULT 0,
    artifact_sha256       VARCHAR(64)  NULL,
    page_count            INT          NOT NULL DEFAULT 0,
    retention_policy      VARCHAR(32)  NOT NULL,
    artifact_expire_time  TIMESTAMP    NULL,
    artifact_cleaned      SMALLINT     NOT NULL DEFAULT 0,
    params_snapshot_json  TEXT         NULL,
    status                VARCHAR(32)  NOT NULL,
    error_message         VARCHAR(500) NULL,
    duration_ms           BIGINT       NOT NULL DEFAULT 0,
    trace_id              VARCHAR(64)  NULL,
    create_time           TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_doc_rec_no ON ext_doc_record (record_no);
CREATE INDEX IF NOT EXISTS idx_ext_doc_rec_tenant_time ON ext_doc_record (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_doc_rec_operator ON ext_doc_record (tenant_id, operator_user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_doc_rec_op_status ON ext_doc_record (tenant_id, operation_type, status);
CREATE INDEX IF NOT EXISTS idx_ext_doc_rec_clean_exp ON ext_doc_record (artifact_cleaned, retention_policy, artifact_expire_time);
CREATE INDEX IF NOT EXISTS idx_ext_doc_rec_ret_time ON ext_doc_record (retention_policy, create_time);

COMMENT ON TABLE ext_doc_record IS '文档生成与治理只读不可篡改归档台账表';
COMMENT ON COLUMN ext_doc_record.record_no IS '全局唯一记录编号';
COMMENT ON COLUMN ext_doc_record.artifact_cleaned IS '产物是否已清理（0有效 1已清理，不篡改status）';
COMMENT ON COLUMN ext_doc_record.retention_policy IS '保留策略（TRIAL_TEMP / STANDARD / PERMANENT）';

-- ----------------------------------------------------------------------------
-- ext-document 确定性菜单与按钮权限种子（63000 ~ 63012，挂于 2000 基础配置目录，platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63000, 2000, 'C', '文档中心', 'ExtDocument', '/ext/document', 'ext/document/index', NULL, NULL, 'Document',
       11, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63001, 63000, 'F', '模板查询', NULL, NULL, NULL, NULL, 'ext:document:template:query', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63002, 63000, 'F', '模板管理', NULL, NULL, NULL, NULL, 'ext:document:template:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63003, 63000, 'F', '套打与批量生成', NULL, NULL, NULL, NULL, 'ext:document:template:render', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63004, 63000, 'F', '印章查询', NULL, NULL, NULL, NULL, 'ext:document:seal:query', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63005, 63000, 'F', '个人印章自管', NULL, NULL, NULL, NULL, 'ext:document:seal:personal', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63006, 63000, 'F', '租户公章管理', NULL, NULL, NULL, NULL, 'ext:document:seal:manage', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63006);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63007, 63000, 'F', 'PDF 保护治理', NULL, NULL, NULL, NULL, 'ext:document:govern:execute', NULL,
       7, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63007);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63008, 63000, 'F', 'PDF 去密操作', NULL, NULL, NULL, NULL, 'ext:document:govern:decrypt', NULL,
       8, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63008);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63009, 63000, 'F', '本人记录与下载', NULL, NULL, NULL, NULL, 'ext:document:record:query', NULL,
       9, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63009);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63010, 63000, 'F', '全租户台账审计', NULL, NULL, NULL, NULL, 'ext:document:record:list-all', NULL,
       10, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63010);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63011, 63000, 'F', '跨人产物下载', NULL, NULL, NULL, NULL, 'ext:document:record:download-any', NULL,
       11, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63011);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63012, 63000, 'F', '永久归档授权', NULL, NULL, NULL, NULL, 'ext:document:record:permanent', NULL,
       12, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63012);
