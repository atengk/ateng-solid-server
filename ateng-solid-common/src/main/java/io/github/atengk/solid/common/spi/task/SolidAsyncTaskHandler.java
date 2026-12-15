package io.github.atengk.solid.common.spi.task;

import java.util.Set;

/**
 * 业务域异步任务处理器 SPI（实现类注册为 Spring Bean 后自动纳入异步任务中心白名单）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface SolidAsyncTaskHandler {

    /**
     * 默认源文件物理体积上限（50MB）
     */
    long DEFAULT_MAX_SOURCE_FILE_BYTES = 50L * 1024 * 1024;

    /**
     * 默认单任务最大业务数据行数上限（100,000 行）
     */
    int DEFAULT_MAX_ROWS = 100_000;

    /**
     * 获取全局唯一的任务编码（小写字母、数字与下划线，如 {@code "sys_user_export"}）。
     *
     * @return 非空任务编码
     */
    String getTaskCode();

    /**
     * 获取面向管理台展示的任务类型名称。
     *
     * @return 非空展示名称
     */
    String getDisplayName();

    /**
     * 获取任务业务大类。
     *
     * @return 任务类型枚举
     */
    AsyncTaskType getTaskType();

    /**
     * 获取事务提交模式。
     *
     * @return 提交模式枚举
     */
    AsyncTaskCommitMode getCommitMode();

    /**
     * 获取发起、重跑及开跑前实时复核所需的业务权限标识（如 {@code "system:user:export"}）。
     *
     * @return 非空三段式权限标识
     */
    String getRequiredPermission();

    /**
     * 判断是否允许发起人对终态任务按原加密参数新建不可变重跑（默认仅只读导出任务允许）。
     *
     * @return 允许重跑返回 {@code true}
     */
    default boolean isRerunnable() {
        return getTaskType() == AsyncTaskType.EXPORT && getCommitMode() == AsyncTaskCommitMode.READ_ONLY;
    }

    /**
     * 判断提交该任务时是否必须预先上传源文件（默认导入任务必填）。
     *
     * @return 必须提供源文件返回 {@code true}
     */
    default boolean isSourceFileRequired() {
        return getTaskType() == AsyncTaskType.IMPORT;
    }

    /**
     * 获取允许上传的源文件小写扩展名白名单（不含前导点）。
     *
     * @return 允许的扩展名集合
     */
    default Set<String> getAllowedSourceExtensions() {
        return Set.of("xlsx");
    }

    /**
     * 获取允许上传的源文件字节数上限。
     *
     * @return 单文件最大字节数
     */
    default long getMaxSourceFileBytes() {
        return DEFAULT_MAX_SOURCE_FILE_BYTES;
    }

    /**
     * 获取单任务允许处理的最大数据行数。
     *
     * @return 最大数据行数
     */
    default int getMaxRows() {
        return DEFAULT_MAX_ROWS;
    }

    /**
     * 提交前校验并规范化业务 JSON 参数，返回待加密落库的规范化 JSON；参数非法时应抛出业务异常。
     *
     * @param rawParamsJson 原始请求参数 JSON
     * @return 规范化参数 JSON
     */
    default String normalizeAndValidateParams(String rawParamsJson) {
        return rawParamsJson == null || rawParamsJson.isBlank() ? "{}" : rawParamsJson;
    }

    /**
     * 基于规范化参数生成供个人与全租户治理界面展示的脱敏摘要 JSON（严禁保留手机号、邮箱或密钥明文）。
     *
     * @param tenantId             工作租户主键
     * @param normalizedParamsJson 已规范化的业务参数 JSON
     * @return 脱敏展示参数摘要 JSON
     */
    default String formatDisplayParams(Long tenantId, String normalizedParamsJson) {
        return "{}";
    }

    /**
     * 执行异步任务核心业务逻辑（实现体内严禁调用 {@code StpUtil} 或 {@code LoginHelper}）。
     *
     * @param context 受控异步任务执行上下文
     * @throws Exception 任务执行失败或被取消中断时抛出
     */
    void execute(SolidAsyncTaskContext context) throws Exception;
}
