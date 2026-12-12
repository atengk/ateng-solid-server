package io.github.atengk.solid.ext.screen.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 公开免登录投屏元信息前置响应视图（解锁前严格禁止下发画布结构与业务指标）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class PublicScreenMetaVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 分享名称
     */
    private String shareName;

    /**
     * 大屏名称
     */
    private String screenName;

    /**
     * 是否需要输入查看口令
     */
    private Boolean passcodeRequired;

    /**
     * 基准设计宽度（px）
     */
    private Integer canvasWidth;

    /**
     * 基准设计高度（px）
     */
    private Integer canvasHeight;

    /**
     * 画布主题编码
     */
    private String themeCode;
}
