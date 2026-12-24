package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 商品纯结构化详情图文块视图对象（IMAGE 块同时返回持久化键与可渲染地址）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallDetailBlockVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String type;
    private String content;
    private String imageKey;
    private String imageUrl;
    private String caption;
}
