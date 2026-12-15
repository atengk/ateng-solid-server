package io.github.atengk.solid.ext.taskcenter.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.Map;

/**
 * 分片预签名直传调度地址视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskUploadPartUrlVO {

    /**
     * 1-based 分片序号
     */
    private Integer partNumber;

    /**
     * 预签名分片上传地址
     */
    private String uploadUrl;

    /**
     * 直传安全请求头
     */
    @Builder.Default
    private Map<String, String> headers = Collections.emptyMap();
}
