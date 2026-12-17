package io.github.atengk.solid.ext.document.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 分片直传（{@code PRESIGNED_MULTIPART}）单片预签名地址条目。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocGovernUploadPartUrlVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 分片序号（1-based）
     */
    private int partNumber;

    /**
     * 分片预签名上传地址
     */
    private String uploadUrl;
}
