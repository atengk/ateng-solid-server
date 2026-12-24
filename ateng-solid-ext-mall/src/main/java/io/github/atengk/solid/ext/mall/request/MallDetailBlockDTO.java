package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 商品纯结构化详情图文块 DTO（仅支持 {@code TEXT} 与 {@code IMAGE}，严禁包含 HTML 标签）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallDetailBlockDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 块类型（仅允许 TEXT / IMAGE）
     */
    @NotBlank(message = "详情块类型不能为空")
    private String type;

    /**
     * 纯文本内容（TEXT 块必填，严禁包含 HTML 标签）
     */
    @Size(max = 2000, message = "文本块内容长度不能超过 2000")
    private String content;

    /**
     * 图片相对对象键或 HTTPS 外链（IMAGE 块必填）
     */
    @Size(max = 512, message = "图片引用长度不能超过 512")
    private String imageUrl;

    /**
     * 图片可选说明文字（严禁包含 HTML 标签）
     */
    @Size(max = 200, message = "图片说明长度不能超过 200")
    private String caption;
}
