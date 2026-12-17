package io.github.atengk.solid.common.spi.document;

import java.io.Serial;
import java.io.Serializable;

/**
 * 统一文档操作结果（涵盖归档台账定位、文件校验摘要及可选有界字节载荷；覆写 {@link #toString()} 严禁输出字节明细）。
 *
 * @param available       文档服务当前是否启用可用
 * @param recordId        持久化归档台账主键（未持久化时为 {@code null}）
 * @param recordNo        持久化归档记录唯一编号
 * @param objectKey       产物对象存储键（未持久化时为 {@code null}）
 * @param filename        产物展示文件名
 * @param contentType     产物 MIME 类型
 * @param fileSize        产物字节大小
 * @param sha256          产物 SHA-256 摘要
 * @param pageCount       PDF 页数（非 PDF 产物为 {@code 0}）
 * @param retentionPolicy 命中的产物保留策略
 * @param content         可选返回的有界产物字节数组（仅当请求 {@code returnBytes=true} 时填充）
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentOperationResult(
        boolean available,
        Long recordId,
        String recordNo,
        String objectKey,
        String filename,
        String contentType,
        long fileSize,
        String sha256,
        int pageCount,
        DocumentRetentionPolicy retentionPolicy,
        byte[] content
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 构造文档服务未启用或被物理裁剪时的统一不可用结果。
     *
     * @return 不可用空结果
     */
    public static DocumentOperationResult unavailable() {
        return new DocumentOperationResult(
                false, null, null, null, null, null, 0L, null, 0, null, null);
    }

    @Override
    public String toString() {
        return "DocumentOperationResult[available=" + available
                + ", recordId=" + recordId
                + ", recordNo=" + recordNo
                + ", objectKey=" + objectKey
                + ", filename=" + filename
                + ", contentType=" + contentType
                + ", fileSize=" + fileSize
                + ", sha256=" + sha256
                + ", pageCount=" + pageCount
                + ", retentionPolicy=" + retentionPolicy
                + ", contentLength=" + (content != null ? content.length : 0) + "]";
    }
}
