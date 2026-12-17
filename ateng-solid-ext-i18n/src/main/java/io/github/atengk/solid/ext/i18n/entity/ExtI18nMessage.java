package io.github.atengk.solid.ext.i18n.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 多语言平台基线与租户覆写词条物理实体（映射 {@code ext_i18n_message}，无软删列，物理删除支持无冲突还原与再覆写）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_i18n_message")
public class ExtI18nMessage extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（{@code 0} 为平台基线词条，{@code > 0} 为租户覆写或自建词条）
     */
    private Long tenantId;

    /**
     * 归一化 BCP-47 语种标签
     */
    private String localeCode;

    /**
     * 词条分类（UI / ERROR / MENU / DICT / ENUM）
     */
    private String category;

    /**
     * 扁平唯一词条键名（最长 191）
     */
    private String messageKey;

    /**
     * 译文内容（应用层限长 <= 4000 字符）
     */
    private String messageValue;

    /**
     * 启停状态（0=启用，1=停用，对齐 {@code CommonStatusEnum}）
     */
    private Integer status;

    /**
     * 备注
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
