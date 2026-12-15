package io.github.atengk.solid.common.spi.audit;

/**
 * 核心系统域标准字段变更审计业务类型编码常量（非 {@code IBaseEnum}，避免污染内核静态枚举接口）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public final class AuditDiffBizTypes {

    /**
     * 系统用户业务类型编码
     */
    public static final String SYS_USER = "sys_user";

    /**
     * 系统角色业务类型编码
     */
    public static final String SYS_ROLE = "sys_role";

    /**
     * 系统菜单业务类型编码
     */
    public static final String SYS_MENU = "sys_menu";

    /**
     * 系统部门业务类型编码
     */
    public static final String SYS_DEPT = "sys_dept";

    /**
     * 系统岗位业务类型编码
     */
    public static final String SYS_POST = "sys_post";

    /**
     * 系统租户业务类型编码
     */
    public static final String SYS_TENANT = "sys_tenant";

    /**
     * 系统租户套餐业务类型编码
     */
    public static final String SYS_TENANT_PACKAGE = "sys_tenant_package";

    /**
     * 系统参数配置业务类型编码
     */
    public static final String SYS_CONFIG = "sys_config";

    /**
     * 字典类型业务类型编码
     */
    public static final String SYS_DICT_TYPE = "sys_dict_type";

    /**
     * 字典数据业务类型编码
     */
    public static final String SYS_DICT_DATA = "sys_dict_data";

    private AuditDiffBizTypes() {
    }
}
