package io.github.atengk.solid.ext.i18n.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 词条双视角合并视图行响应对象（统一承载平台基线对照、租户覆写合成与缺失补译状态）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nMessageMergedVO {

    /**
     * 当前生效行主键（存在本租户覆写时为覆写行 ID，否则为平台基线行 ID；目标语种缺失时为 {@code null}）
     */
    private Long id;

    /**
     * 生效行所属租户主键
     */
    private Long tenantId;

    /**
     * 平台基线行主键（若存在）
     */
    private Long platformMessageId;

    /**
     * 当前租户覆写或专属行主键（若存在）
     */
    private Long overrideMessageId;

    /**
     * 目标语种标签
     */
    private String localeCode;

    /**
     * 基准对照语种标签
     */
    private String baseLocale;

    /**
     * 词条分类（UI / ERROR / MENU / DICT / ENUM）
     */
    private String category;

    /**
     * 词条键名
     */
    private String messageKey;

    /**
     * 来源标识（{@code PLATFORM} / {@code OVERRIDE} / {@code TENANT_ONLY}）
     */
    private String source;

    /**
     * 基准语种对照译文（供翻译参考）
     */
    private String baselineValue;

    /**
     * 目标语种平台基线译文
     */
    private String platformValue;

    /**
     * 目标语种当前租户覆写译文
     */
    private String overrideValue;

    /**
     * 当前工作租户最终生效译文
     */
    private String effectiveValue;

    /**
     * 目标语种当前生效译文是否缺失或为空白
     */
    private boolean missing;

    /**
     * 生效行启停状态（0=启用，1=停用）
     */
    private Integer status;

    /**
     * 生效行备注
     */
    private String remark;

    /**
     * 当前操作者是否允许编辑该键
     */
    private boolean canEdit;

    /**
     * 当前工作租户下是否允许执行“还原基线”（存在本租户覆写/专属行时为 {@code true}）
     */
    private boolean canRestoreBaseline;

    /**
     * 最近更新时间
     */
    private LocalDateTime updateTime;
}
