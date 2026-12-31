package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.Map;

/**
 * 门户公开资料下载台账新增与编辑请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalDownloadSaveRequest {

    /**
     * 可选所属 {@code DOWNLOAD} 分类主键
     */
    private Long categoryId;

    /**
     * 多语种资料标题字典（至少填写一种语种）
     */
    @NotEmpty(message = "多语种资料标题不能为空")
    private Map<String, String> titleI18n;

    /**
     * 可选多语种资料简介字典
     */
    private Map<String, String> summaryI18n;

    /**
     * 可选封面图相对对象键或合法无签名 HTTPS 外链
     */
    @Size(max = 512, message = "封面图键长度不能超过 512 个字符")
    private String coverKey;

    /**
     * 公开资料对象存储键（{@code public/{tenantId}/portal/downloads/...}）或合法无签名 HTTPS 外链
     */
    @NotBlank(message = "资料文件键不能为空")
    @Size(max = 512, message = "资料文件键长度不能超过 512 个字符")
    private String fileKey;

    /**
     * 原始下载文件名
     */
    @NotBlank(message = "原始下载文件名不能为空")
    @Size(max = 255, message = "原始文件名长度不能超过 255 个字符")
    private String fileName;

    /**
     * 文件扩展名（{@code pdf}/{@code docx}/{@code xlsx}/{@code pptx}/{@code zip}）
     */
    @NotBlank(message = "文件扩展名不能为空")
    @Size(max = 16, message = "文件扩展名长度不能超过 16 个字符")
    private String fileExt;

    /**
     * 文件字节大小（非负）
     */
    private Long fileSize = 0L;

    /**
     * 可选资料版本标签（如 {@code v1.6}）
     */
    @Size(max = 32, message = "版本标签长度不能超过 32 个字符")
    private String versionLabel;

    /**
     * 状态（1已发布 0下线，默认 1）
     */
    private Integer status = 1;

    /**
     * 排序号（升序，默认 0）
     */
    private Integer sort = 0;
}
