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
 * 上传初始化响应模型，承载裁决后的传输模式、直传地址或分片签名列表及会话过期时间。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileUploadInitVO {

    /**
     * 上传会话令牌
     */
    private String uploadToken;

    /**
     * 裁决后的上传模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
     */
    private String uploadMode;

    /**
     * 规划的对象存储相对键
     */
    private String objectKey;

    /**
     * 分片字节大小
     */
    private Long partSize;

    /**
     * 总分片数（单片为 1）
     */
    private Integer totalParts;

    /**
     * 单文件预签名直传地址（PRESIGNED_SINGLE 时非空）
     */
    private String uploadUrl;

    /**
     * 单文件预签名直传请求头（已剔除 Content-Length 等浏览器禁用头）
     */
    @Builder.Default
    private Map<String, String> uploadHeaders = Collections.emptyMap();

    /**
     * 分片预签名直传地址列表（PRESIGNED_MULTIPART 时非空）
     */
    @Builder.Default
    private List<FileUploadPartUrlVO> partUrls = Collections.emptyList();

    /**
     * 会话过期时间（Asia/Shanghai）
     */
    private LocalDateTime expireAt;

    /**
     * 是否命中服务端受控复制秒传并已在初始化阶段一步入库完成
     */
    @Builder.Default
    private Boolean instantUploaded = Boolean.FALSE;

    /**
     * 秒传命中后一步入库生成的独立附件档案视图（仅 {@code instantUploaded=true} 时非空）
     */
    private ExtFileVO file;
}
