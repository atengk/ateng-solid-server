package io.github.atengk.solid.ext.screen.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 公开免登录投屏口令解锁请求模型。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class PublicScreenUnlockRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 查看口令（无口令分享可空）
     */
    @Size(max = 64, message = "查看口令长度不能超过 64")
    private String passcode;
}
