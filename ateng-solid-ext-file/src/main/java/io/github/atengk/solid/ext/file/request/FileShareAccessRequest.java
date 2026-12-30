package io.github.atengk.solid.ext.file.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 公开外链匿名提取校验请求模型（{@code extractCode} 已纳入三壳操作日志脱敏清单）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class FileShareAccessRequest {

    /**
     * 提取码（开启提取码保护的外链必填）
     */
    @Size(max = 16, message = "提取码长度不能超过 16 个字符")
    private String extractCode;
}
