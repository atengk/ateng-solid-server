package io.github.atengk.solid.ext.auth.otp.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 验证码重发冷却异常（{@code 112005}）附带的结构化倒计时负载，便于前端刷新后精准恢复按钮倒计时。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OtpCooldownDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 距离下次允许发码的剩余秒数（JSON 数值类型，规避 Long-to-String 序列化影响前端数学倒计时）
     */
    @JsonFormat(shape = JsonFormat.Shape.NUMBER)
    private long retryAfterSeconds;
}
