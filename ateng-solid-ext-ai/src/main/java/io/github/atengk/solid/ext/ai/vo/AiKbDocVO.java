package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 知识库文档分页与状态详情视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbDocVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private Long kbId;
    private String sourceType;
    private String docName;
    private String fileFormat;
    private String objectKey;
    private Long fileSize;
    private String docHash;
    private String parseStatus;
    private Integer chunkCount;
    private String errorMessage;
    private Integer indexVersion;
    private LocalDateTime leaseExpireAt;
    private String createBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
