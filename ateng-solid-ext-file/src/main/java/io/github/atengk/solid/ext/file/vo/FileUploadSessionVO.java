package io.github.atengk.solid.ext.file.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 断点续传会话状态与剩余分片预签名续签响应视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileUploadSessionVO {

    /**
     * 上传会话令牌
     */
    private String uploadToken;

    /**
     * 裁决后的上传模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
     */
    private String uploadMode;

    /**
     * 绑定的业务空间域（LEDGER / PERSONAL_DROP）
     */
    private String bizScope;

    /**
     * 规划的对象存储相对键
     */
    private String objectKey;

    /**
     * 原始文件名
     */
    private String originalName;

    /**
     * 文件总字节大小
     */
    private Long fileSize;

    /**
     * 分片字节大小
     */
    private Long partSize;

    /**
     * 总分片数
     */
    private Integer totalParts;

    /**
     * 已确认上传完成的分片序号升序列表（1-based）
     */
    @Builder.Default
    private List<Integer> uploadedParts = Collections.emptyList();

    /**
     * 单文件预签名重签地址（仅 {@code PRESIGNED_SINGLE} 模式非空）
     */
    private String uploadUrl;

    /**
     * 单文件预签名直传请求头（已剔除浏览器禁用头）
     */
    @Builder.Default
    private Map<String, String> uploadHeaders = Collections.emptyMap();

    /**
     * 剩余未上传分片的续签预签名地址列表（仅 {@code PRESIGNED_MULTIPART} 模式非空）
     */
    @Builder.Default
    private List<FileUploadPartUrlVO> remainingPartUrls = Collections.emptyList();

    /**
     * 原上传会话绝对过期时间（Asia/Shanghai，续签预签名 URL 绝不延长原会话 TTL）
     */
    private LocalDateTime expireAt;
}
