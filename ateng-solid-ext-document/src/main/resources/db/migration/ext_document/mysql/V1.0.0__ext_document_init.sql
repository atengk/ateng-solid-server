-- ============================================================================
-- ext-document 文档模板套打与 PDF 治理中心 MySQL 初始化脚本 (V1.0.0)
-- 独占 3 张租户隔离表与 63000 ~ 63012 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_doc_template (
    id                       BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户主键',
    template_code            VARCHAR(64)  NOT NULL COMMENT '租户内唯一模板编码（创建后不可变）',
    template_name            VARCHAR(120) NOT NULL COMMENT '模板显示名称',
    template_type            VARCHAR(32)  NOT NULL COMMENT '模板格式类型（WORD_DOCX / PDF_FORM，创建后不可变）',
    category                 VARCHAR(64)  NULL COMMENT '业务分类标签（如合同、证明、票据）',
    description              VARCHAR(500) NULL COMMENT '说明摘要',
    object_key               VARCHAR(255) NOT NULL COMMENT '模板源对象存储键（doc/template/...）',
    original_filename        VARCHAR(255) NOT NULL COMMENT '原始上传文件名',
    file_size                BIGINT       NOT NULL DEFAULT 0 COMMENT '源文件字节数',
    file_sha256              VARCHAR(64)  NOT NULL COMMENT '源文件SHA-256摘要',
    template_revision        INT          NOT NULL DEFAULT 1 COMMENT '模板文件版本号（每次覆写上传递增）',
    field_schema_json        TEXT         NOT NULL COMMENT '逆向抽取与配置后的变量元数据JSON数组',
    default_retention_policy VARCHAR(32)  NOT NULL DEFAULT 'STANDARD' COMMENT '默认生成产物保留策略（TRIAL_TEMP / STANDARD / PERMANENT）',
    platform_shared          TINYINT      NOT NULL DEFAULT 0 COMMENT '是否向租户只读共享（0否 1是，仅平台tenant_id=0可设）',
    status                   TINYINT      NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    version                  INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time              DATETIME     NOT NULL COMMENT '创建时间',
    update_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time              DATETIME     NOT NULL COMMENT '更新时间',
    deleted                  BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_doc_tpl_code_deleted (tenant_id, template_code, deleted),
    KEY idx_ext_doc_tpl_shared (platform_shared, status, deleted),
    KEY idx_ext_doc_tpl_tenant_type (tenant_id, template_type, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文档中心多租户模板定义表';

CREATE TABLE IF NOT EXISTS ext_doc_seal (
    id                BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户主键（严禁跨租户platform_shared）',
    seal_code         VARCHAR(64)   NOT NULL COMMENT '印章编码（创建后不可变）',
    seal_name         VARCHAR(120)  NOT NULL COMMENT '印章名称',
    seal_scope        VARCHAR(32)   NOT NULL COMMENT '印章作用域（TENANT_PUBLIC租户公章 / PERSONAL个人签名章）',
    owner_user_id     BIGINT        NOT NULL DEFAULT 0 COMMENT '归属用户ID（TENANT_PUBLIC恒0；PERSONAL锁定本人）',
    object_key        VARCHAR(255)  NOT NULL COMMENT '印章图片对象存储键（doc/seal/...）',
    content_type      VARCHAR(64)   NOT NULL COMMENT '规范化MIME类型（image/png或image/webp）',
    file_size         BIGINT        NOT NULL DEFAULT 0 COMMENT '印章文件字节数（<=2MB）',
    image_width       INT           NOT NULL DEFAULT 0 COMMENT '像素宽度（服务端ImageIO实测写入）',
    image_height      INT           NOT NULL DEFAULT 0 COMMENT '像素高度（服务端ImageIO实测写入）',
    file_sha256       VARCHAR(64)   NOT NULL COMMENT '印章图片SHA-256摘要',
    default_width_pt  DECIMAL(8, 2) NOT NULL DEFAULT 119.00 COMMENT 'PDF默认盖章宽度（磅）',
    default_height_pt DECIMAL(8, 2) NOT NULL DEFAULT 119.00 COMMENT 'PDF默认盖章高度（磅）',
    status            TINYINT       NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    remark            VARCHAR(500)  NULL COMMENT '备注说明',
    version           INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by         VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time       DATETIME      NOT NULL COMMENT '创建时间',
    update_by         VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time       DATETIME      NOT NULL COMMENT '更新时间',
    deleted           BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_doc_seal_owner_code_del (tenant_id, seal_scope, owner_user_id, seal_code, deleted),
    KEY idx_ext_doc_seal_owner (tenant_id, owner_user_id, seal_scope, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文档中心双域视觉印章素材表';

CREATE TABLE IF NOT EXISTS ext_doc_record (
    id                    BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id             BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户主键',
    record_no             VARCHAR(64)  NOT NULL COMMENT '全局唯一记录编号',
    biz_type              VARCHAR(64)  NULL COMMENT '关联业务域标签',
    biz_no                VARCHAR(64)  NULL COMMENT '关联业务单据号',
    operation_type        VARCHAR(32)  NOT NULL COMMENT '操作类型（TEMPLATE_RENDER / TEMPLATE_TRIAL / BATCH_RENDER / DOCX_TO_PDF / PDF_GOVERN / PDF_DECRYPT）',
    template_id           BIGINT       NULL COMMENT '关联模板主键快照',
    template_code         VARCHAR(64)  NULL COMMENT '模板编码快照',
    template_name         VARCHAR(120) NULL COMMENT '模板名称快照',
    template_revision     INT          NULL COMMENT '命中模板版本号快照',
    source_record_id      BIGINT       NULL COMMENT '二次治理来源记录主键',
    operator_user_id      BIGINT       NOT NULL DEFAULT 0 COMMENT '发起操作人用户主键',
    operator_username     VARCHAR(64)  NOT NULL COMMENT '发起操作人账号快照',
    source_filename       VARCHAR(255) NULL COMMENT '治理源文件名',
    source_sha256         VARCHAR(64)  NULL COMMENT '治理源文件SHA-256摘要',
    source_file_size      BIGINT       NULL COMMENT '治理源文件字节数',
    artifact_object_key   VARCHAR(255) NULL COMMENT '产物对象存储键（doc/artifact/...）',
    artifact_filename     VARCHAR(255) NULL COMMENT '产物展示文件名',
    artifact_content_type VARCHAR(128) NULL COMMENT '产物MIME类型',
    artifact_file_size    BIGINT       NOT NULL DEFAULT 0 COMMENT '产物字节数',
    artifact_sha256       VARCHAR(64)  NULL COMMENT '产物SHA-256摘要',
    page_count            INT          NOT NULL DEFAULT 0 COMMENT 'PDF页数（非PDF为0）',
    retention_policy      VARCHAR(32)  NOT NULL COMMENT '保留策略（TRIAL_TEMP / STANDARD / PERMANENT）',
    artifact_expire_time  DATETIME     NULL COMMENT '产物到期时间（PERMANENT为NULL永不过期）',
    artifact_cleaned      TINYINT      NOT NULL DEFAULT 0 COMMENT '产物是否已清理（0有效 1已清理，不篡改status）',
    params_snapshot_json  TEXT         NULL COMMENT '剥离口令后的脱敏截断参数摘要JSON',
    status                VARCHAR(32)  NOT NULL COMMENT '执行状态（SUCCESS / FAILED）',
    error_message         VARCHAR(500) NULL COMMENT '失败摘要',
    duration_ms           BIGINT       NOT NULL DEFAULT 0 COMMENT '处理耗时（毫秒）',
    trace_id              VARCHAR(64)  NULL COMMENT '全链路追踪号',
    create_time           DATETIME     NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_doc_rec_no (record_no),
    KEY idx_ext_doc_rec_tenant_time (tenant_id, create_time),
    KEY idx_ext_doc_rec_operator (tenant_id, operator_user_id, create_time),
    KEY idx_ext_doc_rec_op_status (tenant_id, operation_type, status),
    KEY idx_ext_doc_rec_clean_exp (artifact_cleaned, retention_policy, artifact_expire_time),
    KEY idx_ext_doc_rec_ret_time (retention_policy, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文档生成与治理只读不可篡改归档台账表';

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
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63001, 63000, 'F', '模板查询', NULL, NULL, NULL, NULL, 'ext:document:template:query', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63002, 63000, 'F', '模板管理', NULL, NULL, NULL, NULL, 'ext:document:template:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63003, 63000, 'F', '套打与批量生成', NULL, NULL, NULL, NULL, 'ext:document:template:render', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63004, 63000, 'F', '印章查询', NULL, NULL, NULL, NULL, 'ext:document:seal:query', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63005, 63000, 'F', '个人印章自管', NULL, NULL, NULL, NULL, 'ext:document:seal:personal', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63006, 63000, 'F', '租户公章管理', NULL, NULL, NULL, NULL, 'ext:document:seal:manage', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63006);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63007, 63000, 'F', 'PDF 保护治理', NULL, NULL, NULL, NULL, 'ext:document:govern:execute', NULL,
       7, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63007);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63008, 63000, 'F', 'PDF 去密操作', NULL, NULL, NULL, NULL, 'ext:document:govern:decrypt', NULL,
       8, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63008);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63009, 63000, 'F', '本人记录与下载', NULL, NULL, NULL, NULL, 'ext:document:record:query', NULL,
       9, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63009);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63010, 63000, 'F', '全租户台账审计', NULL, NULL, NULL, NULL, 'ext:document:record:list-all', NULL,
       10, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63010);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63011, 63000, 'F', '跨人产物下载', NULL, NULL, NULL, NULL, 'ext:document:record:download-any', NULL,
       11, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63011);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 63012, 63000, 'F', '永久归档授权', NULL, NULL, NULL, NULL, 'ext:document:record:permanent', NULL,
       12, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 63012);
