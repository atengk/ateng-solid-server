package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台实时生成微信小程序码请求参数（结果以 {@code image/png} 字节流返回，不落库不入对象存储）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class MemberClientQrCodeRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 场景参数（必填，不超过 32 个字符）
     */
    @NotBlank(message = "scene 参数不能为空")
    @Size(max = 32, message = "scene 参数长度不能超过 32")
    private String scene;

    /**
     * 可选目标小程序页面路径（如 {@code pages/home/index}）
     */
    @Size(max = 128, message = "page 路径长度不能超过 128")
    private String page;

    /**
     * 小程序版本（{@code release} / {@code trial} / {@code develop}）
     */
    @Size(max = 16, message = "envVersion 长度不能超过 16")
    private String envVersion;

    /**
     * 二维码宽度像素（280 ~ 1280，可选）
     */
    @Min(value = 280, message = "二维码宽度不能小于 280")
    @Max(value = 1280, message = "二维码宽度不能大于 1280")
    private Integer width;
}
