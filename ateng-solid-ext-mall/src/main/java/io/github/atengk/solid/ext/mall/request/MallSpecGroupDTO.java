package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 商品多规格维度定义 DTO（如“颜色：黑 / 白”）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallSpecGroupDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 规格维度名称
     */
    @NotBlank(message = "规格维度名称不能为空")
    @Size(max = 32, message = "规格维度名称长度不能超过 32")
    private String name;

    /**
     * 规格可选值列表
     */
    @NotEmpty(message = "规格可选值不能为空")
    private List<String> values;
}
