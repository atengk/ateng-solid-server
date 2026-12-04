package io.github.atengk.solid.ext.file.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.Map;

/**
 * 分片预签名直传地址视图对象。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileUploadPartUrlVO {

    /**
     * 1-based 分片序号
     */
    private Integer partNumber;

    /**
     * 预签名分片上传地址
     */
    private String uploadUrl;

    /**
     * 分片直传请求头（已剔除 Content-Length 等浏览器禁用头）
     */
    @Builder.Default
    private Map<String, String> headers = Collections.emptyMap();
}
