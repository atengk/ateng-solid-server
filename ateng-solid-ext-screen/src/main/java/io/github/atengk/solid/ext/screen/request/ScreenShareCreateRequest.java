package io.github.atengk.solid.ext.screen.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 创建大屏免登录受控投屏分享请求模型。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenShareCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 分享展示名称
     */
    @NotBlank(message = "分享名称不能为空")
    @Size(max = 120, message = "分享名称长度不能超过 120")
    private String shareName;

    /**
     * 可选查看口令（为空表示免口令两步静默解锁；非空时长度 4 ~ 32）
     */
    @Size(min = 4, max = 32, message = "查看口令长度必须为 4 ~ 32 位")
    private String passcode;

    /**
     * 可选过期时间（为空表示永不过期，非空必须晚于当前时间）
     */
    private LocalDateTime expireTime;
}
