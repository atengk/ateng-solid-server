package io.github.atengk.solid.ext.i18n.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 单条多语言词条物理记录详情视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nMessageDetailVO {

    /**
     * 词条主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 语种标签
     */
    private String localeCode;

    /**
     * 词条分类
     */
    private String category;

    /**
     * 词条键名
     */
    private String messageKey;

    /**
     * 译文内容
     */
    private String messageValue;

    /**
     * 启停状态（0=启用，1=停用）
     */
    private Integer status;

    /**
     * 备注
     */
    private String remark;

    /**
     * 创建人
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新人
     */
    private String updateBy;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
