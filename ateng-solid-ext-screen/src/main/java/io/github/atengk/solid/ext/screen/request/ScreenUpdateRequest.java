package io.github.atengk.solid.ext.screen.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 编辑实时数据大屏基础元信息请求模型（支持乐观锁版本比对）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 大屏名称
     */
    @NotBlank(message = "大屏名称不能为空")
    @Size(max = 120, message = "大屏名称长度不能超过 120")
    private String screenName;

    /**
     * 大屏业务说明
     */
    @Size(max = 500, message = "大屏说明长度不能超过 500")
    private String description;

    /**
     * 基准设计宽度（px）
     */
    @Min(value = 640, message = "画布宽度不能小于 640")
    @Max(value = 7680, message = "画布宽度不能超过 7680")
    private Integer canvasWidth;

    /**
     * 基准设计高度（px）
     */
    @Min(value = 480, message = "画布高度不能小于 480")
    @Max(value = 4320, message = "画布高度不能超过 4320")
    private Integer canvasHeight;

    /**
     * 画布主题编码
     */
    @Size(max = 64, message = "主题编码长度不能超过 64")
    private String themeCode;

    /**
     * 乐观锁预期版本号（传入且与库内不一致时立即触发 117020）
     */
    private Integer version;
}
