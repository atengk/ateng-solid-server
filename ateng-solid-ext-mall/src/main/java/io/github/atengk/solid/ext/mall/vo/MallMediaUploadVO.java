package io.github.atengk.solid.ext.mall.vo;

/**
 * 商城媒体上传响应视图（同时返回持久化相对对象键与当前可预览地址）。
 *
 * @param objectKey 落盘相对对象键（数据库持久化唯一真源）
 * @param url       当前可直接渲染的公开直链或 2 小时 inline 预签名地址
 * @author Ateng
 * @since 2026-12-25
 */
public record MallMediaUploadVO(String objectKey, String url) {
}
