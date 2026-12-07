package io.github.atengk.solid.ext.auth.otp.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 匿名发码接口（{@code POST /admin/ext/auth-otp/send}）请求载荷。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "target")
public class SendOtpRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 发送通道（仅允许 {@code sms} 或 {@code email}，忽略大小写）
     */
    @NotBlank(message = "验证码通道不能为空")
    @Size(max = 16, message = "验证码通道长度不能超过 16 个字符")
    private String channel;

    /**
     * 手机号码或电子邮箱（进入核心服务后按通道规则强校验并归一化）
     */
    @NotBlank(message = "接收账号不能为空")
    @Size(max = 64, message = "接收账号长度不能超过 64 个字符")
    private String target;

    /**
     * 多租户编码（可选，空白时回落解析 {@code X-Tenant-Id} 请求头或默认租户 {@code 000000}）
     */
    @Size(max = 32, message = "租户编码长度不能超过 32 个字符")
    private String tenantCode;

    /**
     * 图形验证码唯一流水键（全局开启图形验证码时必填）
     */
    @Size(max = 128, message = "图形验证码标识长度不能超过 128 个字符")
    private String captchaKey;

    /**
     * 用户输入的图形验证码文本（全局开启图形验证码时必填）
     */
    @Size(max = 32, message = "图形验证码内容长度不能超过 32 个字符")
    private String captchaCode;
}
