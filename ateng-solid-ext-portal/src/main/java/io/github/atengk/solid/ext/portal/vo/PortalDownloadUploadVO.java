package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 门户公开资料原始二进制流上传成功响应视图对象（仅持久化 {@code objectKey}，不落盘临时签名 URL）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@AllArgsConstructor
public class PortalDownloadUploadVO {

    /**
     * 相对对象存储键（{@code public/{tenantId}/portal/downloads/{uuid}.{ext}}）
     */
    private final String objectKey;

    /**
     * 清洗后的原始下载文件名
     */
    private final String fileName;

    /**
     * 规范小写扩展名（{@code pdf}/{@code docx}/{@code xlsx}/{@code pptx}/{@code zip}）
     */
    private final String fileExt;

    /**
     * 实际接收并校验通过的文件字节体积
     */
    private final Long fileSize;

    /**
     * 即时预览或测试下载地址（直链或 30 分钟预签名地址）
     */
    private final String previewUrl;
}
