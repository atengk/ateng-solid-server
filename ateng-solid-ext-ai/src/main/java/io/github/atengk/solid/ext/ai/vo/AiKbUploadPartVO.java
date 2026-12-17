package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 服务端代理模式二进制分片上传回执视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbUploadPartVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String uploadToken;
    private Integer partNumber;
    private Integer partSize;
}
