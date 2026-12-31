package io.github.atengk.solid.ext.portal.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 门户首页结构化区块多语种文案从表实体（映射无软删物理删除表 {@code ext_portal_page_block_i18n}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_page_block_i18n")
public class ExtPortalPageBlockI18n extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联区块主键
     */
    private Long blockId;

    /**
     * 语种编码（BCP-47）
     */
    private String localeCode;

    /**
     * 区块主标题
     */
    private String title;

    /**
     * 区块副标题
     */
    private String subtitle;

    /**
     * 多语区块文案、指标、CTA、FAQ 与证言结构 JSON（上限 64KB）
     */
    private String contentJson;
}
