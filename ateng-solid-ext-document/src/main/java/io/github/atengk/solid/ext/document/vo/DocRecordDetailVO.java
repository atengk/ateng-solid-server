package io.github.atengk.solid.ext.document.vo;

import io.github.atengk.solid.ext.document.model.DocPrintPresetDTO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 文档生成与治理归档台账详情视图（含脱敏截断后的 {@code paramsSnapshotJson}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocRecordDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String recordNo;
    private String bizType;
    private String bizNo;
    private String operationType;
    private Long templateId;
    private String templateCode;
    private String templateName;
    private Integer templateRevision;
    private Long sourceRecordId;
    private Long operatorUserId;
    private String operatorUsername;
    private String sourceFilename;
    private String sourceSha256;
    private Long sourceFileSize;
    private String artifactFilename;
    private String artifactContentType;
    private Long artifactFileSize;
    private String artifactSha256;
    private Integer pageCount;
    private String retentionPolicy;
    private LocalDateTime artifactExpireTime;
    private Boolean artifactCleaned;
    private Integer printCount;
    private LocalDateTime lastPrintedAt;
    private String lastPrintedBy;
    private DocPrintPresetDTO printPreset;
    private String paramsSnapshotJson;
    private String status;
    private String errorMessage;
    private Long durationMs;
    private String traceId;
    private LocalDateTime createTime;
    private Boolean canPreview;
    private Boolean canDownload;
    private Boolean canRegovern;
    private String previewUrl;
}
