-- ============================================================================
-- ext-i18n 企业动态多语言国际化治理 PostgreSQL 确定性基线种子脚本 (V1.0.1)
-- 含 sys_menu 64000~64009、ext_i18n_language 64101~64102 与 ext_i18n_message 64200~64528
-- ============================================================================

-- 1. sys_menu 确定性菜单与按钮权限种子（64000 ~ 64009，挂于 2000 基础配置）
INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64000, 2000, 'C', '多语言管理', 'ExtI18n', '/ext/i18n', 'ext/i18n/index', NULL, NULL, 'Guide',
       8, 0, 0, 1, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64001, 64000, 'F', '语种查询', NULL, NULL, NULL, NULL, 'ext:i18n:lang-list', NULL,
       1, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64002, 64000, 'F', '语种管理', NULL, NULL, NULL, NULL, 'ext:i18n:lang-manage', NULL,
       2, 0, 0, 0, 0, 1, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64003, 64000, 'F', '词条查询', NULL, NULL, NULL, NULL, 'ext:i18n:message-list', NULL,
       3, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64004, 64000, 'F', '词条新增', NULL, NULL, NULL, NULL, 'ext:i18n:message-create', NULL,
       4, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64005, 64000, 'F', '词条修改', NULL, NULL, NULL, NULL, 'ext:i18n:message-update', NULL,
       5, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64006, 64000, 'F', '词条删除', NULL, NULL, NULL, NULL, 'ext:i18n:message-delete', NULL,
       6, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64006);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64007, 64000, 'F', '词条导入', NULL, NULL, NULL, NULL, 'ext:i18n:message-import', NULL,
       7, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64007);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64008, 64000, 'F', '词条导出', NULL, NULL, NULL, NULL, 'ext:i18n:message-export', NULL,
       8, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64008);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 64009, 64000, 'F', '缓存刷新', NULL, NULL, NULL, NULL, 'ext:i18n:cache-refresh', NULL,
       9, 0, 0, 0, 0, 0, 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 64009);

-- 2. 语种种子（64101 ~ 64102）
INSERT INTO ext_i18n_language (
    id, locale_code, display_name, english_name, is_default, sort, status, remark,
    create_by, create_time, update_by, update_time
)
SELECT 64101, 'zh-CN', '简体中文', 'Chinese (Simplified)', 1, 1, 0, '系统默认基准语种',
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_i18n_language WHERE id = 64101 OR locale_code = 'zh-CN');

INSERT INTO ext_i18n_language (
    id, locale_code, display_name, english_name, is_default, sort, status, remark,
    create_by, create_time, update_by, update_time
)
SELECT 64102, 'en-US', 'English', 'English (US)', 0, 2, 0, '系统内置英文语种',
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM ext_i18n_language WHERE id = 64102 OR locale_code = 'en-US');

-- 3. Day-1 平台基线词条种子（tenant_id = 0，IDs 64200 ~ 64528）
INSERT INTO ext_i18n_message (
    id, tenant_id, locale_code, category, message_key, message_value, status, remark,
    create_by, create_time, update_by, update_time
)
SELECT s.id, 0, s.locale_code, s.category, s.message_key, s.message_value, 0, s.remark,
       'SYSTEM', TIMESTAMP '2026-01-01 00:00:00', 'SYSTEM', TIMESTAMP '2026-01-01 00:00:00'
FROM (
    -- ERROR (en-US, 64200 ~ 64241)
    SELECT CAST(64200 AS BIGINT) AS id, 'en-US' AS locale_code, 'ERROR' AS category, 'error.400' AS message_key, 'Invalid request parameters' AS message_value, 'CommonResultCode.BAD_REQUEST' AS remark
    UNION ALL SELECT 64201, 'en-US', 'ERROR', 'error.401', 'Unauthorized or session expired', 'CommonResultCode.UNAUTHORIZED'
    UNION ALL SELECT 64202, 'en-US', 'ERROR', 'error.403', 'Access denied', 'CommonResultCode.FORBIDDEN'
    UNION ALL SELECT 64203, 'en-US', 'ERROR', 'error.404', 'Requested resource not found', 'CommonResultCode.NOT_FOUND'
    UNION ALL SELECT 64204, 'en-US', 'ERROR', 'error.409', 'Data conflict or version mismatch', 'CommonResultCode.CONFLICT'
    UNION ALL SELECT 64205, 'en-US', 'ERROR', 'error.429', 'Too many requests, please try again later', 'CommonResultCode.TOO_MANY_REQUESTS'
    UNION ALL SELECT 64206, 'en-US', 'ERROR', 'error.500', 'Internal server error', 'CommonResultCode.INTERNAL_SERVER_ERROR'

    UNION ALL SELECT 64207, 'en-US', 'ERROR', 'error.100001', 'Invalid business parameter or constraint', 'CommonBizResultCode.PARAM_INVALID'
    UNION ALL SELECT 64208, 'en-US', 'ERROR', 'error.100002', 'Target tenant does not exist, is disabled, or has expired', 'CommonBizResultCode.INVALID_TENANT_SWITCH'
    UNION ALL SELECT 64209, 'en-US', 'ERROR', 'error.100003', 'Invalid data scope configuration or limit exceeded', 'CommonBizResultCode.DATA_SCOPE_ERROR'
    UNION ALL SELECT 64210, 'en-US', 'ERROR', 'error.100004', 'Uploaded file format is invalid or exceeds size limit', 'CommonBizResultCode.FILE_GUARD_REJECTED'
    UNION ALL SELECT 64211, 'en-US', 'ERROR', 'error.100005', 'Excel format, header, or row count validation failed', 'CommonBizResultCode.EXCEL_VALIDATION_FAILED'

    UNION ALL SELECT 64212, 'en-US', 'ERROR', 'error.101001', 'Invalid or expired captcha, please try again', 'AuthResultCode.CAPTCHA_INVALID'
    UNION ALL SELECT 64213, 'en-US', 'ERROR', 'error.101002', 'Invalid username or password', 'AuthResultCode.BAD_CREDENTIALS'
    UNION ALL SELECT 64214, 'en-US', 'ERROR', 'error.101003', 'Account has been disabled', 'AuthResultCode.ACCOUNT_DISABLED'
    UNION ALL SELECT 64215, 'en-US', 'ERROR', 'error.101004', 'Too many failed login attempts, account is temporarily locked', 'AuthResultCode.LOGIN_LOCKED'
    UNION ALL SELECT 64216, 'en-US', 'ERROR', 'error.101005', 'Tenant does not exist, is disabled, or has expired', 'AuthResultCode.TENANT_UNAVAILABLE'
    UNION ALL SELECT 64217, 'en-US', 'ERROR', 'error.101006', 'Current password is incorrect', 'AuthResultCode.OLD_PASSWORD_MISMATCH'
    UNION ALL SELECT 64218, 'en-US', 'ERROR', 'error.101007', 'Cannot revoke the active current session', 'AuthResultCode.CANNOT_KICKOUT_SELF'

    UNION ALL SELECT 64219, 'en-US', 'ERROR', 'error.102001', 'Target record not found', 'SystemResultCode.RECORD_NOT_FOUND'
    UNION ALL SELECT 64220, 'en-US', 'ERROR', 'error.102002', 'Code or unique identifier already exists', 'SystemResultCode.DUPLICATE_RESOURCE'
    UNION ALL SELECT 64221, 'en-US', 'ERROR', 'error.102003', 'Platform default tenant is protected and cannot be modified or deleted', 'SystemResultCode.PLATFORM_TENANT_PROTECTED'
    UNION ALL SELECT 64222, 'en-US', 'ERROR', 'error.102004', 'Reserved role key super_admin or admin is forbidden', 'SystemResultCode.RESERVED_ROLE_KEY'
    UNION ALL SELECT 64223, 'en-US', 'ERROR', 'error.102005', 'Resource has child records or active references and cannot be disabled or deleted', 'SystemResultCode.RESOURCE_IN_USE'
    UNION ALL SELECT 64224, 'en-US', 'ERROR', 'error.102006', 'Tenant package account quota or menu permission scope exceeded', 'SystemResultCode.TENANT_QUOTA_OR_SCOPE_EXCEEDED'
    UNION ALL SELECT 64225, 'en-US', 'ERROR', 'error.102007', 'System built-in resources or current logged-in user cannot be disabled or deleted', 'SystemResultCode.SYSTEM_BUILTIN_PROTECTED'

    UNION ALL SELECT 64226, 'en-US', 'ERROR', 'error.125001', 'Target language does not exist', 'ExtI18nResultCode.LANGUAGE_NOT_FOUND'
    UNION ALL SELECT 64227, 'en-US', 'ERROR', 'error.125002', 'Invalid locale code; expected a valid BCP-47 tag such as zh-CN or en-US', 'ExtI18nResultCode.INVALID_LOCALE_CODE'
    UNION ALL SELECT 64228, 'en-US', 'ERROR', 'error.125003', 'Locale code already exists', 'ExtI18nResultCode.LANGUAGE_ALREADY_EXISTS'
    UNION ALL SELECT 64229, 'en-US', 'ERROR', 'error.125004', 'Default language is protected and cannot be disabled or deleted', 'ExtI18nResultCode.DEFAULT_LANGUAGE_PROTECTED'
    UNION ALL SELECT 64230, 'en-US', 'ERROR', 'error.125005', 'Disabled language cannot be set as default', 'ExtI18nResultCode.DISABLED_LANGUAGE_CANNOT_BE_DEFAULT'
    UNION ALL SELECT 64231, 'en-US', 'ERROR', 'error.125006', 'Language still has associated messages and cannot be deleted', 'ExtI18nResultCode.LANGUAGE_IN_USE'
    UNION ALL SELECT 64232, 'en-US', 'ERROR', 'error.125007', 'Only the platform default tenant (non-observing mode) may manage languages', 'ExtI18nResultCode.PLATFORM_LANGUAGE_ONLY'
    UNION ALL SELECT 64233, 'en-US', 'ERROR', 'error.125008', 'Target message entry does not exist', 'ExtI18nResultCode.MESSAGE_NOT_FOUND'
    UNION ALL SELECT 64234, 'en-US', 'ERROR', 'error.125009', 'Invalid message key or forbidden prototype pollution segment', 'ExtI18nResultCode.INVALID_MESSAGE_KEY'
    UNION ALL SELECT 64235, 'en-US', 'ERROR', 'error.125010', 'Message key prefix does not match the selected category', 'ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH'
    UNION ALL SELECT 64236, 'en-US', 'ERROR', 'error.125011', 'Message key already exists in the current locale and scope', 'ExtI18nResultCode.MESSAGE_ALREADY_EXISTS'
    UNION ALL SELECT 64237, 'en-US', 'ERROR', 'error.125012', 'Regular or observing tenants cannot modify or delete platform baseline messages', 'ExtI18nResultCode.PLATFORM_MESSAGE_PROTECTED'
    UNION ALL SELECT 64238, 'en-US', 'ERROR', 'error.125013', 'Target language is disabled and cannot accept imports or updates', 'ExtI18nResultCode.LANGUAGE_DISABLED'
    UNION ALL SELECT 64239, 'en-US', 'ERROR', 'error.125014', 'Import file size, nesting depth, or row count exceeds safety limits', 'ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED'
    UNION ALL SELECT 64240, 'en-US', 'ERROR', 'error.125015', 'Import JSON or Excel payload is invalid or failed validation', 'ExtI18nResultCode.INVALID_IMPORT_PAYLOAD'
    UNION ALL SELECT 64241, 'en-US', 'ERROR', 'error.125016', 'At least one enabled language must remain active', 'ExtI18nResultCode.LAST_ENABLED_LANGUAGE_PROTECTED'

    -- MENU (en-US, 64260 ~ 64276)
    UNION ALL SELECT 64260, 'en-US', 'MENU', 'menu.1000.title', 'Organization & Access', '系统目录'
    UNION ALL SELECT 64261, 'en-US', 'MENU', 'menu.1100.title', 'Users', '用户管理'
    UNION ALL SELECT 64262, 'en-US', 'MENU', 'menu.1200.title', 'Roles', '角色管理'
    UNION ALL SELECT 64263, 'en-US', 'MENU', 'menu.1300.title', 'Menus', '菜单管理'
    UNION ALL SELECT 64264, 'en-US', 'MENU', 'menu.1400.title', 'Departments', '部门管理'
    UNION ALL SELECT 64265, 'en-US', 'MENU', 'menu.1500.title', 'Posts', '岗位管理'
    UNION ALL SELECT 64266, 'en-US', 'MENU', 'menu.2000.title', 'System Settings', '基础配置'
    UNION ALL SELECT 64267, 'en-US', 'MENU', 'menu.2100.title', 'Dictionaries', '数据字典'
    UNION ALL SELECT 64268, 'en-US', 'MENU', 'menu.2200.title', 'Parameters', '系统参数'
    UNION ALL SELECT 64269, 'en-US', 'MENU', 'menu.3000.title', 'Multi-Tenant', '多租户治理'
    UNION ALL SELECT 64270, 'en-US', 'MENU', 'menu.3100.title', 'Tenants', '租户管理'
    UNION ALL SELECT 64271, 'en-US', 'MENU', 'menu.3200.title', 'Tenant Packages', '租户套餐'
    UNION ALL SELECT 64272, 'en-US', 'MENU', 'menu.4000.title', 'Audit & Security', '审计安全'
    UNION ALL SELECT 64273, 'en-US', 'MENU', 'menu.4100.title', 'Operation Logs', '操作日志'
    UNION ALL SELECT 64274, 'en-US', 'MENU', 'menu.4200.title', 'Login Logs', '登录日志'
    UNION ALL SELECT 64275, 'en-US', 'MENU', 'menu.4300.title', 'Online Sessions', '在线会话'
    UNION ALL SELECT 64276, 'en-US', 'MENU', 'menu.64000.title', 'Multilingual', '多语言管理'

    -- DICT (en-US, 64300 ~ 64304)
    UNION ALL SELECT 64300, 'en-US', 'DICT', 'dict.sys_user_gender.0', 'Male', '用户性别-男'
    UNION ALL SELECT 64301, 'en-US', 'DICT', 'dict.sys_user_gender.1', 'Female', '用户性别-女'
    UNION ALL SELECT 64302, 'en-US', 'DICT', 'dict.sys_user_gender.2', 'Unknown', '用户性别-未知'
    UNION ALL SELECT 64303, 'en-US', 'DICT', 'dict.sys_yes_no.Y', 'Yes', '系统是否-是'
    UNION ALL SELECT 64304, 'en-US', 'DICT', 'dict.sys_yes_no.N', 'No', '系统是否-否'

    -- ENUM (en-US, 64330 ~ 64345)
    UNION ALL SELECT 64330, 'en-US', 'ENUM', 'enum.CommonStatusEnum.NORMAL', 'Normal', '通用状态-正常'
    UNION ALL SELECT 64331, 'en-US', 'ENUM', 'enum.CommonStatusEnum.DISABLED', 'Disabled', '通用状态-停用'
    UNION ALL SELECT 64332, 'en-US', 'ENUM', 'enum.LogStatusEnum.SUCCESS', 'Success', '日志状态-成功'
    UNION ALL SELECT 64333, 'en-US', 'ENUM', 'enum.LogStatusEnum.FAIL', 'Failed', '日志状态-失败'
    UNION ALL SELECT 64334, 'en-US', 'ENUM', 'enum.ConfigTypeEnum.SYSTEM', 'System Built-in', '参数类型-系统内置'
    UNION ALL SELECT 64335, 'en-US', 'ENUM', 'enum.ConfigTypeEnum.BUSINESS', 'Business Custom', '参数类型-业务自建'
    UNION ALL SELECT 64336, 'en-US', 'ENUM', 'enum.MenuTypeEnum.DIRECTORY', 'Directory', '菜单类型-目录'
    UNION ALL SELECT 64337, 'en-US', 'ENUM', 'enum.MenuTypeEnum.MENU', 'Menu', '菜单类型-菜单'
    UNION ALL SELECT 64338, 'en-US', 'ENUM', 'enum.MenuTypeEnum.BUTTON', 'Button', '菜单类型-按钮'
    UNION ALL SELECT 64339, 'en-US', 'ENUM', 'enum.VisibleStatusEnum.VISIBLE', 'Visible', '显隐状态-显示'
    UNION ALL SELECT 64340, 'en-US', 'ENUM', 'enum.VisibleStatusEnum.HIDDEN', 'Hidden', '显隐状态-隐藏'
    UNION ALL SELECT 64341, 'en-US', 'ENUM', 'enum.DataScopeType.ALL', 'All Data', '数据范围-全部'
    UNION ALL SELECT 64342, 'en-US', 'ENUM', 'enum.DataScopeType.CUSTOM', 'Custom Departments', '数据范围-自定部门'
    UNION ALL SELECT 64343, 'en-US', 'ENUM', 'enum.DataScopeType.DEPT', 'Department Only', '数据范围-本部门'
    UNION ALL SELECT 64344, 'en-US', 'ENUM', 'enum.DataScopeType.DEPT_AND_CHILD', 'Department and Sub-departments', '数据范围-本部门及以下'
    UNION ALL SELECT 64345, 'en-US', 'ENUM', 'enum.DataScopeType.SELF', 'Self Only', '数据范围-仅本人'

    -- UI (zh-CN, 64400 ~ 64428)
    UNION ALL SELECT 64400, 'zh-CN', 'UI', 'ui.login.title', '欢迎登录', '登录页标题'
    UNION ALL SELECT 64401, 'zh-CN', 'UI', 'ui.login.subtitle', '企业级多租户管理后台', '登录页副标题'
    UNION ALL SELECT 64402, 'zh-CN', 'UI', 'ui.login.usernamePlaceholder', '请输入账号', '账号输入占位'
    UNION ALL SELECT 64403, 'zh-CN', 'UI', 'ui.login.passwordPlaceholder', '请输入密码', '密码输入占位'
    UNION ALL SELECT 64404, 'zh-CN', 'UI', 'ui.login.captchaPlaceholder', '请输入验证码', '验证码输入占位'
    UNION ALL SELECT 64405, 'zh-CN', 'UI', 'ui.login.tenantPlaceholder', '请输入租户编码', '租户编码占位'
    UNION ALL SELECT 64406, 'zh-CN', 'UI', 'ui.login.submit', '立即登录', '登录按钮'
    UNION ALL SELECT 64407, 'zh-CN', 'UI', 'ui.i18n.switcher.tooltip', '切换语言', '语言切换器提示'
    UNION ALL SELECT 64408, 'zh-CN', 'UI', 'ui.i18n.switcher.switched', '语言已切换', '切语成功提示'
    UNION ALL SELECT 64409, 'zh-CN', 'UI', 'ui.i18n.switcher.loadFailed', '语言包加载失败，已使用本地回退文案', '语言包加载失败提示'
    UNION ALL SELECT 64410, 'zh-CN', 'UI', 'ui.i18n.page.title', '多语言管理', '多语言页标题'
    UNION ALL SELECT 64411, 'zh-CN', 'UI', 'ui.i18n.tab.languages', '语种管理', '语种页签'
    UNION ALL SELECT 64412, 'zh-CN', 'UI', 'ui.i18n.tab.messages', '词条管理', '词条页签'
    UNION ALL SELECT 64413, 'zh-CN', 'UI', 'ui.i18n.lang.create', '新增语种', '新增语种按钮'
    UNION ALL SELECT 64414, 'zh-CN', 'UI', 'ui.i18n.lang.setDefault', '设为默认', '设默认按钮'
    UNION ALL SELECT 64415, 'zh-CN', 'UI', 'ui.i18n.lang.platformOnlyTip', '仅平台默认租户（非观察态）可维护全局语种配置，当前为只读视图', '语种只读提示'
    UNION ALL SELECT 64416, 'zh-CN', 'UI', 'ui.i18n.msg.create', '新增词条', '新增词条按钮'
    UNION ALL SELECT 64417, 'zh-CN', 'UI', 'ui.i18n.msg.missingOnly', '仅看缺失', '缺失筛查开关'
    UNION ALL SELECT 64418, 'zh-CN', 'UI', 'ui.i18n.msg.override', '租户覆写', '租户覆写按钮'
    UNION ALL SELECT 64419, 'zh-CN', 'UI', 'ui.i18n.msg.restoreBaseline', '还原基线', '还原基线按钮'
    UNION ALL SELECT 64420, 'zh-CN', 'UI', 'ui.i18n.msg.importJson', '导入 JSON', 'JSON导入按钮'
    UNION ALL SELECT 64421, 'zh-CN', 'UI', 'ui.i18n.msg.exportJson', '导出 JSON', 'JSON导出按钮'
    UNION ALL SELECT 64422, 'zh-CN', 'UI', 'ui.i18n.msg.importExcel', '导入 Excel', 'Excel导入按钮'
    UNION ALL SELECT 64423, 'zh-CN', 'UI', 'ui.i18n.msg.exportExcel', '导出 Excel', 'Excel导出按钮'
    UNION ALL SELECT 64424, 'zh-CN', 'UI', 'ui.i18n.msg.exportMissing', '导出缺失模板', '缺失模板按钮'
    UNION ALL SELECT 64425, 'zh-CN', 'UI', 'ui.i18n.msg.refreshCache', '刷新缓存', '刷新缓存按钮'
    UNION ALL SELECT 64426, 'zh-CN', 'UI', 'ui.i18n.msg.sourcePlatform', '平台基线', '来源标签-平台'
    UNION ALL SELECT 64427, 'zh-CN', 'UI', 'ui.i18n.msg.sourceOverride', '租户覆写', '来源标签-覆写'
    UNION ALL SELECT 64428, 'zh-CN', 'UI', 'ui.i18n.msg.sourceTenantOnly', '租户专属', '来源标签-专属'

    -- UI (en-US, 64500 ~ 64528)
    UNION ALL SELECT 64500, 'en-US', 'UI', 'ui.login.title', 'Sign In', 'Login title'
    UNION ALL SELECT 64501, 'en-US', 'UI', 'ui.login.subtitle', 'Enterprise Multi-Tenant Admin Console', 'Login subtitle'
    UNION ALL SELECT 64502, 'en-US', 'UI', 'ui.login.usernamePlaceholder', 'Enter username', 'Username placeholder'
    UNION ALL SELECT 64503, 'en-US', 'UI', 'ui.login.passwordPlaceholder', 'Enter password', 'Password placeholder'
    UNION ALL SELECT 64504, 'en-US', 'UI', 'ui.login.captchaPlaceholder', 'Enter captcha', 'Captcha placeholder'
    UNION ALL SELECT 64505, 'en-US', 'UI', 'ui.login.tenantPlaceholder', 'Enter tenant code', 'Tenant placeholder'
    UNION ALL SELECT 64506, 'en-US', 'UI', 'ui.login.submit', 'Sign In', 'Submit button'
    UNION ALL SELECT 64507, 'en-US', 'UI', 'ui.i18n.switcher.tooltip', 'Switch Language', 'Switcher tooltip'
    UNION ALL SELECT 64508, 'en-US', 'UI', 'ui.i18n.switcher.switched', 'Language switched', 'Switched toast'
    UNION ALL SELECT 64509, 'en-US', 'UI', 'ui.i18n.switcher.loadFailed', 'Failed to load language pack; using fallback messages', 'Load failed toast'
    UNION ALL SELECT 64510, 'en-US', 'UI', 'ui.i18n.page.title', 'Multilingual Management', 'Page title'
    UNION ALL SELECT 64511, 'en-US', 'UI', 'ui.i18n.tab.languages', 'Languages', 'Languages tab'
    UNION ALL SELECT 64512, 'en-US', 'UI', 'ui.i18n.tab.messages', 'Messages', 'Messages tab'
    UNION ALL SELECT 64513, 'en-US', 'UI', 'ui.i18n.lang.create', 'Add Language', 'Add language button'
    UNION ALL SELECT 64514, 'en-US', 'UI', 'ui.i18n.lang.setDefault', 'Set Default', 'Set default button'
    UNION ALL SELECT 64515, 'en-US', 'UI', 'ui.i18n.lang.platformOnlyTip', 'Only the platform default tenant (non-observing mode) may manage languages; read-only view active', 'Language read-only tip'
    UNION ALL SELECT 64516, 'en-US', 'UI', 'ui.i18n.msg.create', 'Add Message', 'Add message button'
    UNION ALL SELECT 64517, 'en-US', 'UI', 'ui.i18n.msg.missingOnly', 'Missing Only', 'Missing only toggle'
    UNION ALL SELECT 64518, 'en-US', 'UI', 'ui.i18n.msg.override', 'Override', 'Tenant override button'
    UNION ALL SELECT 64519, 'en-US', 'UI', 'ui.i18n.msg.restoreBaseline', 'Restore Baseline', 'Restore baseline button'
    UNION ALL SELECT 64520, 'en-US', 'UI', 'ui.i18n.msg.importJson', 'Import JSON', 'Import JSON button'
    UNION ALL SELECT 64521, 'en-US', 'UI', 'ui.i18n.msg.exportJson', 'Export JSON', 'Export JSON button'
    UNION ALL SELECT 64522, 'en-US', 'UI', 'ui.i18n.msg.importExcel', 'Import Excel', 'Import Excel button'
    UNION ALL SELECT 64523, 'en-US', 'UI', 'ui.i18n.msg.exportExcel', 'Export Excel', 'Export Excel button'
    UNION ALL SELECT 64524, 'en-US', 'UI', 'ui.i18n.msg.exportMissing', 'Export Missing Template', 'Export missing template button'
    UNION ALL SELECT 64525, 'en-US', 'UI', 'ui.i18n.msg.refreshCache', 'Refresh Cache', 'Refresh cache button'
    UNION ALL SELECT 64526, 'en-US', 'UI', 'ui.i18n.msg.sourcePlatform', 'Platform', 'Source badge platform'
    UNION ALL SELECT 64527, 'en-US', 'UI', 'ui.i18n.msg.sourceOverride', 'Override', 'Source badge override'
    UNION ALL SELECT 64528, 'en-US', 'UI', 'ui.i18n.msg.sourceTenantOnly', 'Tenant Only', 'Source badge tenant only'
) s
WHERE NOT EXISTS (
    SELECT 1 FROM ext_i18n_message m
    WHERE m.id = s.id OR (m.tenant_id = 0 AND m.locale_code = s.locale_code AND m.message_key = s.message_key)
);
