package io.github.atengk.solid.ext.auth.social.auth.store;

import java.time.Duration;

/**
 * 社交直登与首登实名绑定一次性票据存储 SPI（256-bit 随机令牌 + 原子单次消费）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public interface SocialTicketStore {

    /**
     * 签发一次性社交直登票据（{@code socialLoginTicket}）。
     *
     * @param payload 直登票据载荷，不可为 {@code null}
     * @param ttl     有效时长
     * @return 高熵随机票据令牌
     */
    String issueLoginTicket(SocialLoginTicketPayload payload, Duration ttl);

    /**
     * 原子读取并销毁一次性社交直登票据。
     *
     * @param ticket 待消费的直登票据令牌
     * @return 命中有效票据时返回载荷，过期或不存在时返回 {@code null}
     */
    SocialLoginTicketPayload consumeLoginTicket(String ticket);

    /**
     * 签发一次性社交首次绑定票据（{@code socialBindTicket}）。
     *
     * @param payload 绑定票据载荷，不可为 {@code null}
     * @param ttl     有效时长
     * @return 高熵随机票据令牌
     */
    String issueBindTicket(SocialBindTicketPayload payload, Duration ttl);

    /**
     * 原子读取并销毁一次性社交首次绑定票据。
     *
     * @param ticket 待消费的绑定票据令牌
     * @return 命中有效票据时返回载荷，过期或不存在时返回 {@code null}
     */
    SocialBindTicketPayload consumeBindTicket(String ticket);
}
