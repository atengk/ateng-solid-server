-- ============================================================================
-- ateng-solid-ext-workspace 个人效率工作空间初始化脚本（PostgreSQL · V1.0.0）
-- 独占 3+1 表（全表严格按 (tenant_id, owner_user_id) 隔离，零 sys_menu 种子，预留 69000~69999 空白）：
--   1. ext_ws_note        ：个人 Markdown 便签表（长文本乐观锁版本校验 + 墓碑冲突保护）
--   2. ext_ws_todo        ：个人三列待办看板表（墓碑优先 + client_updated_at LWW 收敛）
--   3. ext_ws_snippet     ：个人常用文本片段表（墓碑优先 + client_updated_at LWW 收敛）
--   4. ext_ws_sync_cursor ：个人单调同步游标表（无软删，推送事务内行锁分配 3 表共享无间隙 sync_seq）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_ws_note (
    id                BIGINT        NOT NULL,
    tenant_id         BIGINT        NOT NULL DEFAULT 0,
    owner_user_id     BIGINT        NOT NULL,
    client_uid        VARCHAR(64)   NOT NULL,
    title             VARCHAR(200)  NOT NULL,
    content           TEXT          NOT NULL,
    pinned            SMALLINT      NOT NULL DEFAULT 0,
    tags_json         VARCHAR(512)  NULL,
    client_updated_at TIMESTAMP     NOT NULL,
    sync_seq          BIGINT        NOT NULL,
    deleted_at        TIMESTAMP     NULL,
    version           INT           NOT NULL DEFAULT 0,
    deleted           BIGINT        NOT NULL DEFAULT 0,
    create_by         VARCHAR(64)   NULL,
    create_time       TIMESTAMP     NULL,
    update_by         VARCHAR(64)   NULL,
    update_time       TIMESTAMP     NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ext_ws_note_owner_uid UNIQUE (tenant_id, owner_user_id, client_uid)
);

CREATE INDEX IF NOT EXISTS idx_ext_ws_note_sync
    ON ext_ws_note (tenant_id, owner_user_id, sync_seq);

CREATE INDEX IF NOT EXISTS idx_ext_ws_note_active
    ON ext_ws_note (tenant_id, owner_user_id, deleted, pinned, update_time);

COMMENT ON TABLE ext_ws_note IS '个人效率空间 Markdown 便签表';
COMMENT ON COLUMN ext_ws_note.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_ws_note.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_ws_note.owner_user_id IS '所属内部员工 sys_user 主键ID';
COMMENT ON COLUMN ext_ws_note.client_uid IS '客户端离线幂等键（同用户唯一）';
COMMENT ON COLUMN ext_ws_note.title IS '便签标题';
COMMENT ON COLUMN ext_ws_note.content IS 'Markdown 正文内容';
COMMENT ON COLUMN ext_ws_note.pinned IS '是否置顶（0否 1是）';
COMMENT ON COLUMN ext_ws_note.tags_json IS '标签 JSON 数组（最多 10 项、单项不超过 32 字符）';
COMMENT ON COLUMN ext_ws_note.client_updated_at IS '客户端最近修改时间';
COMMENT ON COLUMN ext_ws_note.sync_seq IS '用户级全局单调同步游标序号';
COMMENT ON COLUMN ext_ws_note.deleted_at IS '逻辑删除墓碑时间（活跃态为空）';
COMMENT ON COLUMN ext_ws_note.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_ws_note.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_ws_todo (
    id                BIGINT        NOT NULL,
    tenant_id         BIGINT        NOT NULL DEFAULT 0,
    owner_user_id     BIGINT        NOT NULL,
    client_uid        VARCHAR(64)   NOT NULL,
    title             VARCHAR(200)  NOT NULL,
    description       VARCHAR(2000) NULL,
    status            VARCHAR(16)   NOT NULL DEFAULT 'TODO',
    priority          VARCHAR(16)   NOT NULL DEFAULT 'MEDIUM',
    due_time          TIMESTAMP     NULL,
    sort_order        INT           NOT NULL DEFAULT 0,
    completed_time    TIMESTAMP     NULL,
    client_updated_at TIMESTAMP     NOT NULL,
    sync_seq          BIGINT        NOT NULL,
    deleted_at        TIMESTAMP     NULL,
    version           INT           NOT NULL DEFAULT 0,
    deleted           BIGINT        NOT NULL DEFAULT 0,
    create_by         VARCHAR(64)   NULL,
    create_time       TIMESTAMP     NULL,
    update_by         VARCHAR(64)   NULL,
    update_time       TIMESTAMP     NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ext_ws_todo_owner_uid UNIQUE (tenant_id, owner_user_id, client_uid)
);

CREATE INDEX IF NOT EXISTS idx_ext_ws_todo_sync
    ON ext_ws_todo (tenant_id, owner_user_id, sync_seq);

CREATE INDEX IF NOT EXISTS idx_ext_ws_todo_active
    ON ext_ws_todo (tenant_id, owner_user_id, deleted, status, sort_order);

COMMENT ON TABLE ext_ws_todo IS '个人效率空间三列待办看板表';
COMMENT ON COLUMN ext_ws_todo.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_ws_todo.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_ws_todo.owner_user_id IS '所属内部员工 sys_user 主键ID';
COMMENT ON COLUMN ext_ws_todo.client_uid IS '客户端离线幂等键（同用户唯一）';
COMMENT ON COLUMN ext_ws_todo.title IS '待办标题';
COMMENT ON COLUMN ext_ws_todo.description IS '待办补充描述';
COMMENT ON COLUMN ext_ws_todo.status IS '看板状态（TODO / DOING / DONE）';
COMMENT ON COLUMN ext_ws_todo.priority IS '优先级（LOW / MEDIUM / HIGH）';
COMMENT ON COLUMN ext_ws_todo.due_time IS '截止时间';
COMMENT ON COLUMN ext_ws_todo.sort_order IS '同列排序权重';
COMMENT ON COLUMN ext_ws_todo.completed_time IS '完成时间';
COMMENT ON COLUMN ext_ws_todo.client_updated_at IS '客户端最近修改时间（LWW 裁决基准）';
COMMENT ON COLUMN ext_ws_todo.sync_seq IS '用户级全局单调同步游标序号';
COMMENT ON COLUMN ext_ws_todo.deleted_at IS '逻辑删除墓碑时间（活跃态为空）';
COMMENT ON COLUMN ext_ws_todo.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_ws_todo.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_ws_snippet (
    id                BIGINT        NOT NULL,
    tenant_id         BIGINT        NOT NULL DEFAULT 0,
    owner_user_id     BIGINT        NOT NULL,
    client_uid        VARCHAR(64)   NOT NULL,
    title             VARCHAR(128)  NOT NULL,
    shortcut          VARCHAR(64)   NULL,
    category          VARCHAR(64)   NULL,
    content           TEXT          NOT NULL,
    use_count         INT           NOT NULL DEFAULT 0,
    client_updated_at TIMESTAMP     NOT NULL,
    sync_seq          BIGINT        NOT NULL,
    deleted_at        TIMESTAMP     NULL,
    version           INT           NOT NULL DEFAULT 0,
    deleted           BIGINT        NOT NULL DEFAULT 0,
    create_by         VARCHAR(64)   NULL,
    create_time       TIMESTAMP     NULL,
    update_by         VARCHAR(64)   NULL,
    update_time       TIMESTAMP     NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ext_ws_snip_owner_uid UNIQUE (tenant_id, owner_user_id, client_uid)
);

CREATE INDEX IF NOT EXISTS idx_ext_ws_snip_sync
    ON ext_ws_snippet (tenant_id, owner_user_id, sync_seq);

CREATE INDEX IF NOT EXISTS idx_ext_ws_snip_active
    ON ext_ws_snippet (tenant_id, owner_user_id, deleted, category, use_count);

COMMENT ON TABLE ext_ws_snippet IS '个人效率空间常用文本片段表';
COMMENT ON COLUMN ext_ws_snippet.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_ws_snippet.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_ws_snippet.owner_user_id IS '所属内部员工 sys_user 主键ID';
COMMENT ON COLUMN ext_ws_snippet.client_uid IS '客户端离线幂等键（同用户唯一）';
COMMENT ON COLUMN ext_ws_snippet.title IS '文本片段标题';
COMMENT ON COLUMN ext_ws_snippet.shortcut IS '快捷触发词（如 /mail-sig）';
COMMENT ON COLUMN ext_ws_snippet.category IS '自定义分组分类';
COMMENT ON COLUMN ext_ws_snippet.content IS '片段正文内容';
COMMENT ON COLUMN ext_ws_snippet.use_count IS '累计使用次数';
COMMENT ON COLUMN ext_ws_snippet.client_updated_at IS '客户端最近修改时间（LWW 裁决基准）';
COMMENT ON COLUMN ext_ws_snippet.sync_seq IS '用户级全局单调同步游标序号';
COMMENT ON COLUMN ext_ws_snippet.deleted_at IS '逻辑删除墓碑时间（活跃态为空）';
COMMENT ON COLUMN ext_ws_snippet.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_ws_snippet.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_ws_sync_cursor (
    id            BIGINT      NOT NULL,
    tenant_id     BIGINT      NOT NULL DEFAULT 0,
    owner_user_id BIGINT      NOT NULL,
    last_seq      BIGINT      NOT NULL DEFAULT 0,
    create_by     VARCHAR(64) NULL,
    create_time   TIMESTAMP   NULL,
    update_by     VARCHAR(64) NULL,
    update_time   TIMESTAMP   NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ext_ws_cursor_owner UNIQUE (tenant_id, owner_user_id)
);

COMMENT ON TABLE ext_ws_sync_cursor IS '个人效率空间单调同步游标序列表（无软删）';
COMMENT ON COLUMN ext_ws_sync_cursor.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_ws_sync_cursor.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_ws_sync_cursor.owner_user_id IS '所属内部员工 sys_user 主键ID';
COMMENT ON COLUMN ext_ws_sync_cursor.last_seq IS '当前用户最新已分配的单调同步游标序号';
