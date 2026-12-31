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
 * 门户公开资料下载台账表实体（映射逻辑删除表 {@code ext_portal_download}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_download")
public class ExtPortalDownload extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联 {@code DOWNLOAD} 分类主键
     */
    private Long categoryId;

    /**
     * 多语种资料标题 JSON
     */
    private String titleI18nJson;

    /**
     * 多语种资料简介 JSON
     */
    private String summaryI18nJson;

    /**
     * 封面图对象键或 HTTPS 外链
     */
    private String coverKey;

    /**
     * 公开下载文件相对对象键或 HTTPS 外链
     */
    private String fileKey;

    /**
     * 原始下载文件名
     */
    private String fileName;

    /**
     * 文件扩展名（{@code pdf}/{@code docx}/{@code xlsx}/{@code pptx}/{@code zip}）
     */
    private String fileExt;

    /**
     * 文件字节大小
     */
    private Long fileSize;

    /**
     * 资料版本标签（如 {@code v1.6}）
     */
    private String versionLabel;

    /**
     * 状态（1已发布 0下线）
     */
    private Integer status;

    /**
     * 排序号（升序）
     */
    private Integer sort;

    /**
     * 累计下载次数（由异步计数引擎批量回库）
     */
    private Long downloadCount;
}
