package io.github.atengk.solid.ext.document.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 套打或盖章下拉可用启用视觉印章选项视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocSealOptionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 印章主键
     */
    private Long id;

    /**
     * 印章编码
     */
    private String sealCode;

    /**
     * 印章名称
     */
    private String sealName;

    /**
     * 印章作用域（TENANT_PUBLIC / PERSONAL）
     */
    private String sealScope;

    /**
     * 图片 MIME 类型
     */
    private String contentType;

    /**
     * 像素宽度
     */
    private Integer imageWidth;

    /**
     * 像素高度
     */
    private Integer imageHeight;

    /**
     * PDF 默认盖章宽度（pt）
     */
    private BigDecimal defaultWidthPt;

    /**
     * PDF 默认盖章高度（pt）
     */
    private BigDecimal defaultHeightPt;

    /**
     * 同源鉴权预览图路径
     */
    private String imageUrl;

    /**
     * 视觉印章非电子签名法定效力澄清声明
     */
    private String visualSealDisclaimer;
}
