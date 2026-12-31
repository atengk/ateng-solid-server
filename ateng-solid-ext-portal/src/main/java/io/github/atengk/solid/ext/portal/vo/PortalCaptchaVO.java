package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 门户公开留资场景隔离图形验证码响应视图对象（{@code GET /portal/captcha}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalCaptchaVO {

    private String captchaKey;
    private String imageBase64;
    private long expireSeconds;
}
