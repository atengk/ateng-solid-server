-- ============================================================================
-- ext-member 菜单图标对齐双端 Element Plus 契约 (V1.0.1)
-- 将 V1.0.0 误填的 Lucide 图标名修正为 @element-plus/icons-vue 与 ep:* 共存图标
-- ============================================================================

UPDATE sys_menu SET icon = 'Avatar', update_by = 'SYSTEM' WHERE id = 66000 AND icon = 'UserRound';
UPDATE sys_menu SET icon = 'UserFilled', update_by = 'SYSTEM' WHERE id = 66100 AND icon = 'Users';
UPDATE sys_menu SET icon = 'Cellphone', update_by = 'SYSTEM' WHERE id = 66200 AND icon = 'Smartphone';
