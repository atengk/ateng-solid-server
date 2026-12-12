package io.github.atengk.solid.ext.screen.request;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 新建实时数据大屏请求模型。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 大屏名称
     */
    @NotBlank(message = "大屏名称不能为空")
    @Size(max = 120, message = "大屏名称长度不能超过 120")
    private String screenName;

    /**
     * 大屏编码（租户内唯一，仅允许字母、数字、下划线或连字符）
     */
    @NotBlank(message = "大屏编码不能为空")
    @Size(max = 64, message = "大屏编码长度不能超过 64")
    @Pattern(regexp = "^[a-zA-Z0-9][a-zA-Z0-9_-]{1,63}$", message = "大屏编码仅允许字母数字开头及下划线连字符")
    private String screenCode;

    /**
     * 大屏说明
     */
    @Size(max = 500, message = "大屏说明长度不能超过 500")
    private String description;

    /**
     * 基准设计宽度（px，默认 1920）
     */
    @Min(value = 640, message = "画布宽度不能小于 640")
    @Max(value = 7680, message = "画布宽度不能超过 7680")
    private Integer canvasWidth = 1920;

    /**
     * 基准设计高度（px，默认 1080）
     */
    @Min(value = 480, message = "画布高度不能小于 480")
    @Max(value = 4320, message = "画布高度不能超过 4320")
    private Integer canvasHeight = 1080;

    /**
     * 画布主题编码
     */
    @Size(max = 64, message = "主题编码长度不能超过 64")
    private String themeCode = "ateng-screen-dark";

    /**
     * 未传入自定义草稿结构时是否自动套用开箱预设模板
     */
    private Boolean applyDefaultTemplate = Boolean.FALSE;

    /**
     * 可选自定义初始草稿画布结构
     */
    @JsonAlias("schema")
    private ScreenSchema draftSchema;
}
