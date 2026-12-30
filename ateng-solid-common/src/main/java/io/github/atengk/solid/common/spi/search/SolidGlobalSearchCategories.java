package io.github.atengk.solid.common.spi.search;

/**
 * 跨扩展全局聚合检索的标准业务类别常量（不实现 {@code IBaseEnum}，避免污染纯内核静态枚举字典端点）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
public final class SolidGlobalSearchCategories {

    /**
     * 全员只读脱敏同事通讯录类别
     */
    public static final String COLLEAGUE = "COLLEAGUE";

    /**
     * 通知公告与站内信收件箱类别
     */
    public static final String NOTICE = "NOTICE";

    /**
     * 审批工作流待办与流程实例类别
     */
    public static final String WORKFLOW = "WORKFLOW";

    /**
     * 文件中心个人快传与台账类别
     */
    public static final String FILE = "FILE";

    /**
     * 文档中心模板与生成记录类别
     */
    public static final String DOCUMENT = "DOCUMENT";

    /**
     * 个人效率工作空间（备忘录/待办/快捷项）类别
     */
    public static final String WORKSPACE = "WORKSPACE";

    private SolidGlobalSearchCategories() {
    }
}
