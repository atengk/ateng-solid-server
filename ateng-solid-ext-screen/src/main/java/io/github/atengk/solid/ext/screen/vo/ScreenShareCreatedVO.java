package io.github.atengk.solid.ext.screen.vo;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.io.Serial;

/**
 * 新建大屏分享一次性响应视图（仅生成瞬间唯一一次携带明文 {@code shareToken} 与完整前端拼装路径）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true, exclude = {"shareToken", "sharePath"})
public class ScreenShareCreatedVO extends ScreenShareVO {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 一次性明文分享令牌（scr_ 前缀，后端不保存明文）
     */
    private String shareToken;

    /**
     * 完整投屏相对路径（{@code /screen/share/{shareToken}}）
     */
    private String sharePath;
}
