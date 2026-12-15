package io.github.atengk.solid.ext.workflow.attachment;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 精确有界计数输入流（用于 {@code SERVER_PROXY} 原始二进制分片上传），
 * 实时拦截超出或不足 {@code expectedLength} 的恶意或损坏分片流并抛出 {@code 120018}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class ExactLengthWorkflowInputStream extends FilterInputStream {

    private final long expectedLength;
    private long bytesRead;

    /**
     * 构造精确长度受限输入流。
     *
     * @param in             原始请求输入流
     * @param expectedLength 预期精确读取字节数（须 >= 1）
     */
    public ExactLengthWorkflowInputStream(InputStream in, long expectedLength) {
        super(in);
        if (in == null) {
            throw new IllegalArgumentException("输入流不能为空");
        }
        if (expectedLength <= 0L) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID, "分片预期字节数必须大于 0");
        }
        this.expectedLength = expectedLength;
    }

    @Override
    public int read() throws IOException {
        if (bytesRead >= expectedLength) {
            int probe = super.read();
            if (probe != -1) {
                throw new BusinessException(
                        ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID, "上传分片实际字节超出声明长度");
            }
            return -1;
        }
        int next = super.read();
        if (next == -1) {
            if (bytesRead != expectedLength) {
                throw new BusinessException(
                        ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID, "上传分片实际字节不足声明长度");
            }
            return -1;
        }
        bytesRead++;
        return next;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) {
            return 0;
        }
        long remaining = expectedLength - bytesRead;
        if (remaining <= 0L) {
            int probe = super.read();
            if (probe != -1) {
                throw new BusinessException(
                        ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID, "上传分片实际字节超出声明长度");
            }
            return -1;
        }
        int maxRead = (int) Math.min(len, remaining + 1L);
        int count = super.read(b, off, maxRead);
        if (count == -1) {
            if (bytesRead != expectedLength) {
                throw new BusinessException(
                        ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID, "上传分片实际字节不足声明长度");
            }
            return -1;
        }
        bytesRead += count;
        if (bytesRead > expectedLength) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID, "上传分片实际字节超出声明长度");
        }
        return count;
    }
}
