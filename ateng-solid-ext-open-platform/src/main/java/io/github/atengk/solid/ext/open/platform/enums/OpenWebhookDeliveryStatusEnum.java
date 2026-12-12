package io.github.atengk.solid.ext.open.platform.enums;

import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 出站 Webhook 投递台账状态枚举。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@AllArgsConstructor
public enum OpenWebhookDeliveryStatusEnum implements IBaseEnum<String> {

    /**
     * 投递成功（远端返回 HTTP 2xx）
     */
    SUCCESS("SUCCESS", "投递成功"),

    /**
     * 等待后台退避重试
     */
    PENDING_RETRY("PENDING_RETRY", "待退避重试"),

    /**
     * 已被调度节点经 CAS 租约抢占执行投递中
     */
    RETRYING("RETRYING", "重试投递中"),

    /**
     * 达到最大重试上限或遭遇 SSRF / 不可重试 4xx 转入死信
     */
    DEAD_LETTER("DEAD_LETTER", "死信");

    /**
     * 投递状态编码
     */
    private final String code;

    /**
     * 中文展示名称
     */
    private final String label;
}
