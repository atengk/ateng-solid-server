package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 知识库文档三模上传初始化响应视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbUploadInitVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String uploadToken;
    private String uploadMode;
    private String formatCode;
    private Long partSize;
    private Integer totalParts;
    private String uploadUrl;

    @Builder.Default
    private Map<String, String> uploadHeaders = Collections.emptyMap();

    @Builder.Default
    private List<AiKbUploadPartUrlVO> partUrls = Collections.emptyList();

    private LocalDateTime expireAt;
}
