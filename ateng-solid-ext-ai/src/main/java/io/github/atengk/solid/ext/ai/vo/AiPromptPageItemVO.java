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
 * 版本化提示词分组分页列表展示视图（聚合同一编码的当前生效版本与版本计数）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiPromptPageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private String promptCode;
    private String promptName;
    private String category;
    private Integer activeVersionNo;
    private String activeLabel;
    private Integer totalVersions;
    private String contentPreview;
    private List<AiPromptVariableSchema> variablesSchema;
    private Boolean platformShared;

    @JsonProperty("isShared")
    private Boolean shared;

    private Boolean canManage;
    private Integer status;
    private Boolean enabled;
    private LocalDateTime updateTime;
}
