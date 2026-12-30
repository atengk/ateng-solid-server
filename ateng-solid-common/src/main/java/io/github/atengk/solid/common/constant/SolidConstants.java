package io.github.atengk.solid.common.constant;

/**
 * 系统全局共享常量定义，统一收敛多租户默认标识、管理端多账号登录体系与平台超管角色编码。
 *
 * @author Ateng
 * @since 2026-11-19
 */
public final class SolidConstants {

    private SolidConstants() {
    }

    /**
     * 平台内置默认租户主键（与数据库 tenant_id BIGINT 默认值 0 对齐）
     */
    public static final Long DEFAULT_TENANT_ID = 0L;

    /**
     * 平台内置默认租户主键别名，明确平台租户语义
     */
    public static final Long PLATFORM_TENANT_ID = DEFAULT_TENANT_ID;

    /**
     * 平台内置默认租户主键字符串表示
     */
    public static final String PLATFORM_TENANT_ID_STR = "0";

    /**
     * 平台内置默认租户业务编码（用于登录页展示与编码检索）
     */
    public static final String DEFAULT_TENANT_CODE = "000000";

    /**
     * 平台内置默认租户业务编码别名
     */
    public static final String PLATFORM_TENANT_CODE = DEFAULT_TENANT_CODE;

    /**
     * 平台超级管理员角色主键（与确定性初始化种子一致）
     */
    public static final Long SUPER_ADMIN_ROLE_ID = 1L;

    /**
     * 平台超级管理员角色编码（禁止普通租户复用）
     */
    public static final String SUPER_ADMIN_ROLE = "super_admin";

    /**
     * 系统保留管理员角色编码（禁止用户自定义角色占用）
     */
    public static final String RESERVED_ADMIN_ROLE = "admin";

    /**
     * 平台默认根部门主键（与确定性初始化种子一致）
     */
    public static final Long DEFAULT_ROOT_DEPT_ID = 100L;

    /**
     * 管理端多账号登录体系标识（对应请求头 satoken-admin）
     */
    public static final String ADMIN_LOGIN_TYPE = "admin";

    /**
     * C 端消费端多账号登录体系标识（对应请求头 satoken-app）
     */
    public static final String APP_LOGIN_TYPE = "app";

    /**
     * 默认账号密码登录授权模式标识
     */
    public static final String DEFAULT_GRANT_TYPE = "password";

    /**
     * 新建用户默认初始密码系统参数键名
     */
    public static final String INIT_PASSWORD_CONFIG_KEY = "sys.user.initPassword";

    /**
     * 多租户请求头名称
     */
    public static final String TENANT_HEADER_NAME = "X-Tenant-Id";

    /**
     * 微信小程序客户端应用标识请求头名称
     */
    public static final String MP_APP_ID_HEADER_NAME = "X-Mp-App-Id";

    /**
     * C 端多终端通用客户端应用标识请求头名称（避开网关开放平台已占用的 X-App-Id）
     */
    public static final String CLIENT_APP_ID_HEADER_NAME = "X-Client-App-Id";

    /**
     * C 端多终端客户端渠道类型请求头名称（WECHAT_MP / WECHAT_APP / APPLE / MOBILE_APP）
     */
    public static final String CLIENT_CHANNEL_HEADER_NAME = "X-Client-Channel";

    /**
     * 原生 App 运行平台请求头名称（ANDROID / IOS）
     */
    public static final String APP_PLATFORM_HEADER_NAME = "X-App-Platform";

    /**
     * 原生 App 版本标识请求头名称
     */
    public static final String APP_VERSION_HEADER_NAME = "X-App-Version";

    /**
     * 管理端员工终端设备类型请求头名称（白名单：{@code WEB} / {@code DESKTOP}）
     */
    public static final String CLIENT_DEVICE_HEADER_NAME = "X-Client-Device";

    /**
     * 管理端员工终端持久设备指纹标识请求头名称（{@code DESKTOP} 端必传，严禁复用开放平台 {@code X-App-Id}/{@code X-App-Key}）
     */
    public static final String DEVICE_ID_HEADER_NAME = "X-Device-Id";

    /**
     * 管理端员工终端设备类型白名单值：浏览器 Web 端
     */
    public static final String CLIENT_DEVICE_WEB = "WEB";

    /**
     * 管理端员工终端设备类型白名单值：跨平台桌面工作台
     */
    public static final String CLIENT_DEVICE_DESKTOP = "DESKTOP";

    /**
     * 链路追踪请求头名称
     */
    public static final String TRACE_HEADER_NAME = "X-Trace-Id";

    /**
     * 密码慢哈希专用虚拟/平台线程池名称
     */
    public static final String PASSWORD_HASH_POOL_NAME = "password-hash";

    /**
     * 所属租户不存在、已停用或已过授权有效期的统一业务错误码（对齐 {@code AuthResultCode.TENANT_UNAVAILABLE}）
     */
    public static final int TENANT_UNAVAILABLE_CODE = 101005;

    /**
     * 所属租户不存在、已停用或已过授权有效期的默认错误提示文案
     */
    public static final String TENANT_UNAVAILABLE_MSG = "所属租户不存在、已停用或已过期，请联系平台管理员";

    /**
     * 用户账号已被停用的跨壳共享业务错误码（对齐 {@code AuthResultCode.ACCOUNT_DISABLED}）
     */
    public static final int ACCOUNT_DISABLED_CODE = 101003;

    /**
     * 用户账号已被停用的默认错误提示文案
     */
    public static final String ACCOUNT_DISABLED_MSG = "账号已被停用，请联系管理员处理";

    /**
     * 连续登录失败触发防爆破临时锁定的跨壳共享业务错误码（对齐 {@code AuthResultCode.LOGIN_LOCKED}）
     */
    public static final int LOGIN_LOCKED_CODE = 101004;

    /**
     * 连续登录失败触发防爆破临时锁定的默认错误提示文案
     */
    public static final String LOGIN_LOCKED_MSG = "连续登录失败次数过多，请稍后重试";
}
