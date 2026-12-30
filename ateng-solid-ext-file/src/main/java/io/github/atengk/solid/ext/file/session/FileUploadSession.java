package io.github.atengk.solid.ext.file.session;

import io.github.atengk.solid.ext.file.enums.ExtFileBizScope;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 上传会话模型，强绑定发起时的工作租户视角、发起人、目标对象键与上传模式。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileUploadSession implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 上传会话令牌（UUID32）
     */
    private String uploadToken;

    /**
     * 发起上传时的工作租户主键（跨租户切换后旧令牌立即失效）
     */
    private Long tenantId;

    /**
     * 发起人用户主键
     */
    private Long userId;

    /**
     * 发起人账号快照
     */
    private String userName;

    /**
     * 净化后的原始文件名
     */
    private String originalName;

    /**
     * 唯一对象存储相对键
     */
    private String objectKey;

    /**
     * 存储驱动类型（s3 / local）
     */
    private String storageType;

    /**
     * 小写扩展名（不含前导点）
     */
    private String fileExt;

    /**
     * 推导的文件分类编码
     */
    private String fileCategory;

    /**
     * 规范化 MIME 内容类型
     */
    private String contentType;

    /**
     * 初始化申报的总字节大小
     */
    private Long fileSize;

    /**
     * 访问级别（PRIVATE / PUBLIC）
     */
    private String accessLevel;

    /**
     * 本次会话实际裁决的上传模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
     */
    private String uploadMode;

    /**
     * 分片大小（字节）
     */
    private Long partSize;

    /**
     * 总分片数（单片为 1）
     */
    private Integer totalParts;

    /**
     * 底层存储分片上传任务标识（仅多片上传非空）
     */
    private String chunkUploadId;

    /**
     * 可选业务类型
     */
    private String bizType;

    /**
     * 可选业务主键
     */
    private String bizId;

    /**
     * 可选备注
     */
    private String remark;

    /**
     * 绑定的业务空间域（LEDGER / PERSONAL_DROP，严防跨视角串用会话令牌）
     */
    @Builder.Default
    private String bizScope = ExtFileBizScope.LEDGER;

    /**
     * 初始化阶段客户端声明的小写 64 位 SHA-256 摘要（可空，供 confirm 阶段服务端验真比对）
     */
    private String declaredSha256;

    /**
     * 当前会话状态
     */
    @Builder.Default
    private FileUploadSessionStatus status = FileUploadSessionStatus.UPLOADING;

    /**
     * 已通过代理上传完成的分片序号集合（1-based）
     */
    @Builder.Default
    private Set<Integer> uploadedParts = new LinkedHashSet<>();

    /**
     * 会话创建时间戳（毫秒）
     */
    private Long createdAtEpochMs;

    /**
     * 会话过期时间戳（毫秒）
     */
    private Long expireAtEpochMs;
}
