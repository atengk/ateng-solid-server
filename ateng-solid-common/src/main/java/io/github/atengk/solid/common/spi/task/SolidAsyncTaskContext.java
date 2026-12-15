package io.github.atengk.solid.common.spi.task;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 异步任务受控执行上下文（隔离任务中心台账持久化与对象存储实现细节）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface SolidAsyncTaskContext {

    /**
     * 流式产物输出回调函数式接口。
     */
    @FunctionalInterface
    interface ArtifactWriter {

        /**
         * 向任务中心托管输出流写入产物内容。
         *
         * @param out 托管输出流
         * @throws Exception 写出失败或任务取消时抛出
         */
        void write(OutputStream out) throws Exception;
    }

    /**
     * 获取当前任务台账主键。
     *
     * @return 任务主键
     */
    Long getTaskId();

    /**
     * 获取任务所属工作租户主键。
     *
     * @return 工作租户主键
     */
    Long getTenantId();

    /**
     * 获取提交操作人用户主键。
     *
     * @return 操作人用户主键
     */
    Long getOperatorUserId();

    /**
     * 获取提交操作人账号快照。
     *
     * @return 操作人账号
     */
    String getOperatorUsername();

    /**
     * 获取提交操作人自身归属租户主键。
     *
     * @return 操作人归属租户主键
     */
    Long getOperatorOwnerTenantId();

    /**
     * 判断提交操作人在开跑前是否通过平台超级管理员实时复核。
     *
     * @return 平台超级管理员返回 {@code true}
     */
    boolean isOperatorSuperAdmin();

    /**
     * 获取任务处理器编码。
     *
     * @return 任务编码
     */
    String getTaskCode();

    /**
     * 获取解密还原后的规范化业务参数 JSON。
     *
     * @return 业务参数 JSON
     */
    String getParamsJson();

    /**
     * 获取导入源文件对象存储键。
     *
     * @return 对象存储键（无源文件时为 {@code null}）
     */
    String getSourceObjectKey();

    /**
     * 获取导入源文件原始文件名。
     *
     * @return 原始文件名
     */
    String getSourceFilename();

    /**
     * 获取导入源文件字节数。
     *
     * @return 源文件字节大小
     */
    long getSourceFileSize();

    /**
     * 实时探测任务是否已收到取消信号（结合线程中断、本地原子位与跨实例取消标帜）。
     *
     * @return 已取消返回 {@code true}
     */
    boolean isCancelled();

    /**
     * 若任务已收到取消信号则立即中断当前执行路径并抛出取消异常。
     */
    void throwIfCancelled();

    /**
     * 在前置预扫或查询得出精确总行数后回填总条数。
     *
     * @param totalCount 总数据条数
     */
    void reportTotal(long totalCount);

    /**
     * 上报当前执行进度与阶段提示文案（底层自动实现热缓存与数据库节流）。
     *
     * @param processedCount 已处理条数
     * @param successCount   成功条数
     * @param failCount      失败条数
     * @param stageMessage   当前阶段可读提示
     */
    void reportProgress(long processedCount, long successCount, long failCount, String stageMessage);

    /**
     * 打开导入源文件的只读流（调用方须负责关闭）。
     *
     * @return 源文件输入流
     * @throws IOException 对象读取失败时抛出
     */
    InputStream openSourceStream() throws IOException;

    /**
     * 托管写出任务产物（通过受控本地临时文件承载输出流，写出成功且未取消时按精确长度上传存储并立即清理临时文件）。
     *
     * @param filename    产物展示文件名
     * @param contentType 产物 MIME 类型
     * @param writer      流式写出回调
     * @throws Exception 写出失败、取消或上传失败时抛出
     */
    void writeArtifact(String filename, String contentType, ArtifactWriter writer) throws Exception;

    /**
     * 回填结构化任务结果摘要（含截断脱敏错误预览）。
     *
     * @param summary 结构化结果摘要
     */
    void setResultSummary(AsyncTaskResultSummary summary);
}
