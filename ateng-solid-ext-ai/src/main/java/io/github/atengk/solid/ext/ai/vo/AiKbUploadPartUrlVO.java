package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 三模分片直传签名分片条目视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbUploadPartUrlVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Integer partNumber;
    private String uploadUrl;
}
