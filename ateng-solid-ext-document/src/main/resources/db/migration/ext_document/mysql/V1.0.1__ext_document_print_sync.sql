-- ============================================================================
-- ext-document 桌面端本机打印预设与防重审计回执 MySQL 增量脚本 (V1.0.1)
-- ============================================================================

ALTER TABLE ext_doc_template
    ADD COLUMN print_preset_json TEXT NULL COMMENT '模板级本机打印预设 JSON（纸张、方向、毫米边距、默认份数与可选打印次数硬上限）';

ALTER TABLE ext_doc_record
    ADD COLUMN print_count INT NOT NULL DEFAULT 0 COMMENT '累计已上报本机打印份数（只追加运行态观测列，绝不改写历史终态）';

ALTER TABLE ext_doc_record
    ADD COLUMN last_printed_at DATETIME NULL COMMENT '最近一次本机打印回执时间（只追加运行态观测列）';

ALTER TABLE ext_doc_record
    ADD COLUMN last_printed_by VARCHAR(64) NULL COMMENT '最近一次本机打印回执操作人账号（只追加运行态观测列）';
