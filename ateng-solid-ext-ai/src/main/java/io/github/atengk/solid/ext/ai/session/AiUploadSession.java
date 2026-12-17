package io.github.atengk.solid.ext.ai.session;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 知识库文档三模自适应上传会话状态载体（强绑定工作租户、知识库主键与操作人用户主键）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiUploadSession implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 高熵上传令牌
     */
    private String uploadToken;

    /**
     * 归属工作租户主键
     */
    private Long tenantId;

    /**
     * 所属知识库主键
     */
    private Long kbId;

    /**
     * 发起操作人用户主键
     */
    private Long operatorUserId;

    /**
     * 净化后的原始文件名
     */
    private String originalFilename;

    /**
     * 规范文件扩展名（pdf / docx / xlsx / txt / md）
     */
    private String formatCode;

    /**
     * 暂存对象存储键（{@code ext-ai/tmp/{tenantId}/{yyyyMM}/{uuid}.{ext}}）
     */
    private String tmpObjectKey;

    /**
     * 底层存储类型（local / s3）
     */
    private String storageType;

    /**
     * 生效上传协议模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
     */
    private String uploadMode;

    /**
     * 客户端申报文件总字节数
     */
    private long declaredSize;

    /**
     * 分片大小（字节）
     */
    private long partSize;

    /**
     * 分片总片数
     */
    private int totalParts;

    /**
     * 底层分片上传会话 ID（仅多分片模式非空）
     */
    private String multipartUploadId;

    /**
     * 已登记完成的分片序号集合（1-based）
     */
    @Builder.Default
    private Set<Integer> uploadedParts = new LinkedHashSet<>();

    /**
     * 当前原子状态
     */
    @Builder.Default
    private AiUploadSessionStatus status = AiUploadSessionStatus.INIT;

    /**
     * 创建时间戳（毫秒）
     */
    private long createdAtEpochMs;

    /**
     * 过期时间戳（毫秒）
     */
    private long expireAtEpochMs;
}
