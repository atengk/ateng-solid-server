package io.github.atengk.solid.ext.member.storage.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * C 端会员外部渠道身份绑定实体（映射物理表 {@code ext_member_identity}，无软删列，严禁持久化 {@code session_key}）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"revokeToken"})
@TableName(value = "ext_member_identity", autoResultMap = true)
public class ExtMemberIdentity extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 关联会员主键ID（ext_member_user.id）
     */
    private Long memberId;

    /**
     * 渠道类型（WECHAT_MP / WECHAT_APP / APPLE / ALIPAY_MP）
     */
    private String channelType;

    /**
     * 外部客户端应用 AppID
     */
    private String appId;

    /**
     * 渠道应用下唯一 OpenID
     */
    private String openId;

    /**
     * 跨应用联合 UnionID
     */
    private String unionId;

    /**
     * 首次绑定时间
     */
    private LocalDateTime boundTime;

    /**
     * 最近经该身份登录时间
     */
    private LocalDateTime lastLoginTime;

    /**
     * Apple 注销吊销专用加密刷新令牌（仅限 Apple refresh_token，严禁存放微信 session_key）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String revokeToken;
}
