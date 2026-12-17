package io.github.atengk.solid.ext.document.session;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 待治理大 PDF 三模自适应上传会话状态对象（强绑定工作租户与发起操作人主键）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocUploadSession implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 随机高熵上传会话令牌
     */
    private String uploadToken;

    /**
     * 归属工作租户主键
     */
    private Long tenantId;

    /**
     * 发起操作人用户主键
     */
    private Long operatorUserId;

    /**
     * 原始净化文件名
     */
    private String originalFilename;

    /**
     * 临时源对象存储键（doc/tmp-input/...pdf）
     */
    private String objectKey;

    /**
     * 底层存储类型标识（s3 / local）
     */
    private String storageType;

    /**
     * 生效上传协议模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
     */
    private String uploadMode;

    /**
     * 客户端申报总字节数
     */
    private long declaredSize;

    /**
     * 分片大小（字节）
     */
    private long partSize;

    /**
     * 分片总数
     */
    private int totalParts;

    /**
     * 底层分片上传会话编号（仅多分片模式非空）
     */
    private String multipartUploadId;

    /**
     * 已登记完成的分片序号集合（1-based）
     */
    @Builder.Default
    private Set<Integer> uploadedParts = new LinkedHashSet<>();

    /**
     * 会话状态
     */
    @Builder.Default
    private DocUploadSessionStatus status = DocUploadSessionStatus.INIT;

    /**
     * 收敛核验后的真实文件字节数
     */
    private long verifiedFileSize;

    /**
     * 收敛核验后的 SHA-256 摘要
     */
    private String verifiedSha256;

    /**
     * 收敛核验后的总页数
     */
    private int verifiedPageCount;

    /**
     * 创建时间戳（毫秒）
     */
    private long createdAtEpochMs;

    /**
     * 过期时间戳（毫秒）
     */
    private long expireAtEpochMs;
}
