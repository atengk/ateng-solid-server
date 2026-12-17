package io.github.atengk.solid.ext.ai.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 可选启用提示词编码下拉选项视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiPromptOptionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String promptCode;
    private String promptName;
    private String category;
    private String activeLabel;
    private Integer activeVersionNo;
    private Boolean platformShared;

    @JsonProperty("isShared")
    private Boolean shared;
}
