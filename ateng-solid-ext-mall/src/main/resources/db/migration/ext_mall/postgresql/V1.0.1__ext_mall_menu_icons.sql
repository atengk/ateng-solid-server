-- ============================================================================
-- ext-mall 菜单图标对齐双端 Element Plus 契约 (V1.0.1)
-- 将 V1.0.0 误填的 Lucide 图标名修正为 @element-plus/icons-vue 与 ep:* 共存图标
-- ============================================================================

UPDATE sys_menu SET icon = 'Picture', update_by = 'SYSTEM' WHERE id = 67100 AND icon = 'Image';
UPDATE sys_menu SET icon = 'Grid', update_by = 'SYSTEM' WHERE id = 67200 AND icon = 'FolderTree';
UPDATE sys_menu SET icon = 'Goods', update_by = 'SYSTEM' WHERE id = 67300 AND icon = 'Package';
UPDATE sys_menu SET icon = 'Tickets', update_by = 'SYSTEM' WHERE id = 67400 AND icon = 'ReceiptText';
UPDATE sys_menu SET icon = 'RefreshLeft', update_by = 'SYSTEM' WHERE id = 67500 AND icon = 'RotateCcw';
