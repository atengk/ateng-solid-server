package io.github.atengk.solid.ext.taskcenter.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 异步任务导入源文件三模上传初始化响应视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskUploadInitVO {

    /**
     * 上传会话令牌
     */
    private String uploadToken;

    /**
     * 裁决后的上传模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
     */
    private String uploadMode;

    /**
     * 对象存储相对键（task-center/input/...）
     */
    private String objectKey;

    /**
     * 分片字节大小
     */
    private Long partSize;

    /**
     * 总分片数
     */
    private Integer totalParts;

    /**
     * 单文件预签名直传地址（PRESIGNED_SINGLE 时非空）
     */
    private String uploadUrl;

    /**
     * 单文件直传附加安全请求头
     */
    @Builder.Default
    private Map<String, String> uploadHeaders = Collections.emptyMap();

    /**
     * 分片预签名直传地址列表（PRESIGNED_MULTIPART 时非空）
     */
    @Builder.Default
    private List<TaskUploadPartUrlVO> partUrls = Collections.emptyList();

    /**
     * 会话过期时间（Asia/Shanghai）
     */
    private LocalDateTime expireAt;
}
