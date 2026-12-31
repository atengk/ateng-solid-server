package io.github.atengk.solid.ext.portal.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 门户内容分类与多级帮助文档目录树实体（映射逻辑删除表 {@code ext_portal_category}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_category")
public class ExtPortalCategory extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 分类归属域类型（{@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}/{@code DOC}/{@code DOWNLOAD}）
     */
    private String entryType;

    /**
     * 父分类主键（0 为顶层，仅 DOC 支持多级目录树）
     */
    private Long parentId;

    /**
     * 分类唯一编码（同租户同归属域下未删唯一）
     */
    private String code;

    /**
     * 多语种分类名称 JSON
     */
    private String nameI18nJson;

    /**
     * 多语种分类简介 JSON
     */
    private String descI18nJson;

    /**
     * 排序号（升序）
     */
    private Integer sort;

    /**
     * 状态（1启用 0停用）
     */
    private Integer status;
}
