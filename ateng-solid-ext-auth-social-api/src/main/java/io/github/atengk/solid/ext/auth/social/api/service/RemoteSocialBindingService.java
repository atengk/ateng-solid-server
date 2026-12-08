package io.github.atengk.solid.ext.auth.social.api.service;

import io.github.atengk.solid.ext.auth.social.api.command.BindSocialAccountCommand;
import io.github.atengk.solid.ext.auth.social.api.command.TouchSocialLoginCommand;
import io.github.atengk.solid.ext.auth.social.api.dto.SocialBindingDTO;

/**
 * 社交账号绑定持久化与查询跨切片远程服务契约（认证切片仅消费本契约，严禁直连存储或 OAuth 密钥跨壳外泄）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public interface RemoteSocialBindingService {

    /**
     * 按租户与归一化外部身份三元组精确查询有效绑定记录。
     *
     * @param tenantId       显式定界的租户主键，不可为 {@code null}
     * @param providerKey    社交渠道配置键（小写），不可为空白
     * @param externalScope  归一化外部作用域（无作用域平台固定空串 {@code ""}，为 {@code null} 时按空串处理）
     * @param externalUserId 归一化不可变外部用户主标识，不可为空白
     * @return 绑定摘要；未匹配时返回 {@code null}
     */
    SocialBindingDTO findByIdentity(
            Long tenantId,
            String providerKey,
            String externalScope,
            String externalUserId
    );

    /**
     * 原子绑定本地用户与外部社交身份（内部强校同租户双唯一冲突，同身份幂等刷新展示快照并保持原始绑定时间）。
     *
     * @param command 绑定命令，不可为 {@code null}
     * @return 生效后的绑定摘要
     */
    SocialBindingDTO bind(BindSocialAccountCommand command);

    /**
     * 社交直登成功后 best-effort 刷新展示快照与最近登录时间。
     *
     * @param command 刷新命令，不可为 {@code null}
     */
    void touchLoginSnapshot(TouchSocialLoginCommand command);
}
