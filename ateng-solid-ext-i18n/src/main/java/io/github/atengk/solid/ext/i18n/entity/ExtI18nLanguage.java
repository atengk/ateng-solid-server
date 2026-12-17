package io.github.atengk.solid.ext.i18n.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 多语言平台全局语种物理实体（映射 {@code ext_i18n_language}，无软删列，全局共享无 {@code tenant_id}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_i18n_language")
public class ExtI18nLanguage extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 归一化 BCP-47 语种标签（如 {@code zh-CN}、{@code en-US}，创建后不可修改）
     */
    private String localeCode;

    /**
     * 母语展示名称（如 {@code 简体中文}、{@code English}）
     */
    private String displayName;

    /**
     * 英文辅助名称
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String englishName;

    /**
     * 是否系统默认语种（0=否，1=是；任意时刻仅一条启用默认）
     */
    private Integer isDefault;

    /**
     * 显示排序号（升序）
     */
    private Integer sort;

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
