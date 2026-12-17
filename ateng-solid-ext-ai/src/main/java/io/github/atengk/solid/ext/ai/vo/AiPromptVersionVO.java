package io.github.atengk.solid.ext.ai.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.atengk.solid.ext.ai.request.AiPromptVariableSchema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 提示词单行历史版本详情视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiPromptVersionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private String promptCode;
    private String promptName;
    private String category;
    private Integer versionNo;
    private String label;
    private String content;
    private List<AiPromptVariableSchema> variablesSchema;
    private Boolean platformShared;

    @JsonProperty("isShared")
    private Boolean shared;

    private Boolean canManage;
    private Integer status;
    private Boolean enabled;
    private String remark;
    private Integer version;
    private String createBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
