-- ============================================================================
-- ateng-solid-ext-workspace 个人效率工作空间初始化脚本（MySQL 8.x · V1.0.0）
-- 独占 3+1 表（全表严格按 (tenant_id, owner_user_id) 隔离，零 sys_menu 种子，预留 69000~69999 空白）：
--   1. ext_ws_note        ：个人 Markdown 便签表（长文本乐观锁版本校验 + 墓碑冲突保护）
--   2. ext_ws_todo        ：个人三列待办看板表（墓碑优先 + client_updated_at LWW 收敛）
--   3. ext_ws_snippet     ：个人常用文本片段表（墓碑优先 + client_updated_at LWW 收敛）
--   4. ext_ws_sync_cursor ：个人单调同步游标表（无软删，推送事务内行锁分配 3 表共享无间隙 sync_seq）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_ws_note (
    id                BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    owner_user_id     BIGINT        NOT NULL COMMENT '所属内部员工 sys_user 主键ID',
    client_uid        VARCHAR(64)   NOT NULL COMMENT '客户端离线幂等键（同用户唯一）',
    title             VARCHAR(200)  NOT NULL COMMENT '便签标题',
    content           MEDIUMTEXT    NOT NULL COMMENT 'Markdown 正文内容',
    pinned            TINYINT       NOT NULL DEFAULT 0 COMMENT '是否置顶（0否 1是）',
    tags_json         VARCHAR(512)  NULL COMMENT '标签 JSON 数组（最多 10 项、单项不超过 32 字符）',
    client_updated_at DATETIME      NOT NULL COMMENT '客户端最近修改时间',
    sync_seq          BIGINT        NOT NULL COMMENT '用户级全局单调同步游标序号',
    deleted_at        DATETIME      NULL COMMENT '逻辑删除墓碑时间（活跃态为空）',
    version           INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    deleted           BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    create_by         VARCHAR(64)   NULL COMMENT '创建人',
    create_time       DATETIME      NULL COMMENT '创建时间',
    update_by         VARCHAR(64)   NULL COMMENT '更新人',
    update_time       DATETIME      NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ws_note_owner_uid (tenant_id, owner_user_id, client_uid),
    KEY idx_ext_ws_note_sync (tenant_id, owner_user_id, sync_seq),
    KEY idx_ext_ws_note_active (tenant_id, owner_user_id, deleted, pinned, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人效率空间 Markdown 便签表';

CREATE TABLE IF NOT EXISTS ext_ws_todo (
    id                BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    owner_user_id     BIGINT        NOT NULL COMMENT '所属内部员工 sys_user 主键ID',
    client_uid        VARCHAR(64)   NOT NULL COMMENT '客户端离线幂等键（同用户唯一）',
    title             VARCHAR(200)  NOT NULL COMMENT '待办标题',
    description       VARCHAR(2000) NULL COMMENT '待办补充描述',
    status            VARCHAR(16)   NOT NULL DEFAULT 'TODO' COMMENT '看板状态（TODO / DOING / DONE）',
    priority          VARCHAR(16)   NOT NULL DEFAULT 'MEDIUM' COMMENT '优先级（LOW / MEDIUM / HIGH）',
    due_time          DATETIME      NULL COMMENT '截止时间',
    sort_order        INT           NOT NULL DEFAULT 0 COMMENT '同列排序权重',
    completed_time    DATETIME      NULL COMMENT '完成时间',
    client_updated_at DATETIME      NOT NULL COMMENT '客户端最近修改时间（LWW 裁决基准）',
    sync_seq          BIGINT        NOT NULL COMMENT '用户级全局单调同步游标序号',
    deleted_at        DATETIME      NULL COMMENT '逻辑删除墓碑时间（活跃态为空）',
    version           INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    deleted           BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    create_by         VARCHAR(64)   NULL COMMENT '创建人',
    create_time       DATETIME      NULL COMMENT '创建时间',
    update_by         VARCHAR(64)   NULL COMMENT '更新人',
    update_time       DATETIME      NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ws_todo_owner_uid (tenant_id, owner_user_id, client_uid),
    KEY idx_ext_ws_todo_sync (tenant_id, owner_user_id, sync_seq),
    KEY idx_ext_ws_todo_active (tenant_id, owner_user_id, deleted, status, sort_order)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人效率空间三列待办看板表';

CREATE TABLE IF NOT EXISTS ext_ws_snippet (
    id                BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    owner_user_id     BIGINT        NOT NULL COMMENT '所属内部员工 sys_user 主键ID',
    client_uid        VARCHAR(64)   NOT NULL COMMENT '客户端离线幂等键（同用户唯一）',
    title             VARCHAR(128)  NOT NULL COMMENT '文本片段标题',
    shortcut          VARCHAR(64)   NULL COMMENT '快捷触发词（如 /mail-sig）',
    category          VARCHAR(64)   NULL COMMENT '自定义分组分类',
    content           TEXT          NOT NULL COMMENT '片段正文内容',
    use_count         INT           NOT NULL DEFAULT 0 COMMENT '累计使用次数',
    client_updated_at DATETIME      NOT NULL COMMENT '客户端最近修改时间（LWW 裁决基准）',
    sync_seq          BIGINT        NOT NULL COMMENT '用户级全局单调同步游标序号',
    deleted_at        DATETIME      NULL COMMENT '逻辑删除墓碑时间（活跃态为空）',
    version           INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    deleted           BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    create_by         VARCHAR(64)   NULL COMMENT '创建人',
    create_time       DATETIME      NULL COMMENT '创建时间',
    update_by         VARCHAR(64)   NULL COMMENT '更新人',
    update_time       DATETIME      NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ws_snip_owner_uid (tenant_id, owner_user_id, client_uid),
    KEY idx_ext_ws_snip_sync (tenant_id, owner_user_id, sync_seq),
    KEY idx_ext_ws_snip_active (tenant_id, owner_user_id, deleted, category, use_count)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人效率空间常用文本片段表';

CREATE TABLE IF NOT EXISTS ext_ws_sync_cursor (
    id            BIGINT      NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id     BIGINT      NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    owner_user_id BIGINT      NOT NULL COMMENT '所属内部员工 sys_user 主键ID',
    last_seq      BIGINT      NOT NULL DEFAULT 0 COMMENT '当前用户最新已分配的单调同步游标序号',
    create_by     VARCHAR(64) NULL COMMENT '创建人',
    create_time   DATETIME    NULL COMMENT '创建时间',
    update_by     VARCHAR(64) NULL COMMENT '更新人',
    update_time   DATETIME    NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_ws_cursor_owner (tenant_id, owner_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人效率空间单调同步游标序列表（无软删）';
