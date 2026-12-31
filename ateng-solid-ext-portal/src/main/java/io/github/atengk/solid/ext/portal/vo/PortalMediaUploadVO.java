package io.github.atengk.solid.ext.portal.vo;

/**
 * 门户公开图片上传成功响应视图。
 *
 * @param objectKey  持久化相对对象键（写入业务表的唯一真源）
 * @param previewUrl 前端即时渲染预览地址（公开基址直链或 2 小时内联预签名）
 * @param fileSize   文件字节大小
 * @param mimeType   魔数检测后的 MIME 类型
 * @author Ateng
 * @since 2026-12-31
 */
public record PortalMediaUploadVO(
        String objectKey,
        String previewUrl,
        Long fileSize,
        String mimeType
) {
}
