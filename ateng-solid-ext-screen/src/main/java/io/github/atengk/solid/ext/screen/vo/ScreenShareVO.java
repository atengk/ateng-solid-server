package io.github.atengk.solid.ext.screen.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 大屏投屏分享脱敏列表视图（永久脱敏，绝不返还完整明文分享令牌与口令原文）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenShareVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 分享主键
     */
    private Long id;

    /**
     * 关联大屏主键
     */
    private Long screenId;

    /**
     * 分享名称
     */
    private String shareName;

    /**
     * 脱敏展示令牌前缀（如 scr_ab12****）
     */
    private String tokenPrefix;

    /**
     * 是否要求查看口令
     */
    private Boolean passcodeRequired;

    /**
     * 有效期截止时间（为空表示永不过期）
     */
    private LocalDateTime expireTime;

    /**
     * 是否已被手动撤销
     */
    private Boolean revoked;

    /**
     * 最近一次成功解锁时间
     */
    private LocalDateTime lastAccessTime;

    /**
     * 当前该分享逻辑主体的在线投屏连接数
     */
    private Long onlineCount;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;
}
