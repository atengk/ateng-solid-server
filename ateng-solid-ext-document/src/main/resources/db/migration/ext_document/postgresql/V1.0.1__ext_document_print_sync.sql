-- ============================================================================
-- ext-document 桌面端本机打印预设与防重审计回执 PostgreSQL 增量脚本 (V1.0.1)
-- ============================================================================

ALTER TABLE ext_doc_template
    ADD COLUMN IF NOT EXISTS print_preset_json TEXT NULL;

COMMENT ON COLUMN ext_doc_template.print_preset_json IS '模板级本机打印预设 JSON（纸张、方向、毫米边距、默认份数与可选打印次数硬上限）';

ALTER TABLE ext_doc_record
    ADD COLUMN IF NOT EXISTS print_count INT NOT NULL DEFAULT 0;

ALTER TABLE ext_doc_record
    ADD COLUMN IF NOT EXISTS last_printed_at TIMESTAMP NULL;

ALTER TABLE ext_doc_record
    ADD COLUMN IF NOT EXISTS last_printed_by VARCHAR(64) NULL;

COMMENT ON COLUMN ext_doc_record.print_count IS '累计已上报本机打印份数（只追加运行态观测列，绝不改写历史终态）';
COMMENT ON COLUMN ext_doc_record.last_printed_at IS '最近一次本机打印回执时间（只追加运行态观测列）';
COMMENT ON COLUMN ext_doc_record.last_printed_by IS '最近一次本机打印回执操作人账号（只追加运行态观测列）';
