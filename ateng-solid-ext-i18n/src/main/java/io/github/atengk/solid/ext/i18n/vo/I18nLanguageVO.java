package io.github.atengk.solid.ext.i18n.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 多语言语种响应视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nLanguageVO {

    /**
     * 语种主键
     */
    private Long id;

    /**
     * 归一化 BCP-47 语种标签
     */
    private String localeCode;

    /**
     * 母语展示名称
     */
    private String displayName;

    /**
     * 英文辅助名称
     */
    private String englishName;

    /**
     * 是否系统默认语种
     */
    private Boolean isDefault;

    /**
     * 排序号（升序）
     */
    private Integer sort;

    /**
     * 启停状态（0=启用，1=停用）
     */
    private Integer status;

    /**
     * 备注
     */
    private String remark;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
