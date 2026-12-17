package io.github.atengk.solid.ext.document.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 模板渲染、PDF 治理或独立去密完成后的标准结果摘要视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocOperationResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 新建归档台账主键
     */
    private Long recordId;

    /**
     * 全局唯一记录编号
     */
    private String recordNo;

    /**
     * 操作类型
     */
    private String operationType;

    /**
     * 产物展示文件名
     */
    private String filename;

    /**
     * 产物 MIME 类型
     */
    private String contentType;

    /**
     * 产物字节数
     */
    private long fileSize;

    /**
     * 产物 SHA-256 摘要
     */
    private String sha256;

    /**
     * PDF 页数（非 PDF 为 0）
     */
    private int pageCount;

    /**
     * 保留策略
     */
    private String retentionPolicy;

    /**
     * 产物到期时间（PERMANENT 为 null）
     */
    private LocalDateTime artifactExpireTime;

    /**
     * 同源鉴权预览相对地址（零令牌）
     */
    private String previewUrl;
}
