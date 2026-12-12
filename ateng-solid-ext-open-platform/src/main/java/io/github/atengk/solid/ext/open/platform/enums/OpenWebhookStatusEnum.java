package io.github.atengk.solid.ext.open.platform.enums;

import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 出站 Webhook 订阅端点运行状态枚举。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@AllArgsConstructor
public enum OpenWebhookStatusEnum implements IBaseEnum<String> {

    /**
     * 正常启用并接收事件投递
     */
    ACTIVE("ACTIVE", "正常启用"),

    /**
     * 管理员手动停用
     */
    DISABLED("DISABLED", "已停用"),

    /**
     * 连续失败达到阈值自动进入熔断态（静默计数 skipped_count，待手动重置）
     */
    CIRCUIT_OPEN("CIRCUIT_OPEN", "已熔断");

    /**
     * 状态编码
     */
    private final String code;

    /**
     * 中文展示名称
     */
    private final String label;
}
