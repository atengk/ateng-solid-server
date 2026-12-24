package io.github.atengk.solid.ext.member.storage.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * C 端外部终端应用配置实体（映射 {@code ext_member_client}，敏感凭据列启用严格加密解密保护）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"secretConfigJson"})
@TableName(value = "ext_member_client", autoResultMap = true)
public class ExtMemberClient extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 渠道类型（首期 WECHAT_MP，创建后不可变）
     */
    private String channelType;

    /**
     * 终端应用显示名称
     */
    private String clientName;

    /**
     * 外部应用 AppID（创建后不可变，全局未删唯一）
     */
    private String appId;

    /**
     * 非敏感公开配置 JSON（预留扩展参数）
     */
    private String publicConfigJson;

    /**
     * 严格加密密钥配置 JSON（含 appSecret，永不明文出网）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String secretConfigJson;

    /**
     * 不可逆脱敏密钥快照（如 ab12****ef89）
     */
    private String secretMasked;

    /**
     * 是否平台聚合共享（0否 1是，仅 tenant_id = 0 允许设为 1）
     */
    private Integer platformShared;

    /**
     * 是否租户内同渠道默认应用（0否 1是）
     */
    private Integer isDefault;

    /**
     * 状态（0启用 1停用）
     */
    private Integer status;

    /**
     * 备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
