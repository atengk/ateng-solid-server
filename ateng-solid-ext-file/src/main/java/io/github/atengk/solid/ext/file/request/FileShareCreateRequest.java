package io.github.atengk.solid.ext.file.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 创建受控文件外链分享请求模型。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class FileShareCreateRequest {

    /**
     * 目标附件主键（{@code ext_file.id}）
     */
    @NotNull(message = "文件主键不能为空")
    private Long fileId;

    /**
     * 有效天数（可选；留空时默认 7 天，不得超过服务端 {@code shareMaxExpireDays} 上限）
     */
    private Integer expireDays;

    /**
     * 显式指定过期时间（可选；优先于 {@code expireDays}，不得早于当前时间或超过最大有效天数上限）
     */
    private LocalDateTime expireTime;

    /**
     * 是否申请永不过期（默认 false；仅服务端显式开启 {@code shareAllowPermanent=true} 时允许）
     */
    private Boolean permanent;

    /**
     * 可选提取码（留空表示免提取码；非空时须为 4~8 位字母或数字）
     */
    @Size(max = 16, message = "提取码长度不能超过 16 个字符")
    private String extractCode;

    /**
     * 可选最大下载次数上限（留空表示不限次数；非空时须位于 {@code [1, shareMaxDownloadsCap]}）
     */
    private Integer maxDownloads;
}
