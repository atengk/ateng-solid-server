package io.github.atengk.solid.ext.member.storage.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.DeterministicEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * C 端会员主表实体（映射 {@code ext_member_user}，与后台 {@code sys_user} 物理隔离，手机号采用确定性透明加密）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"phone"})
@TableName(value = "ext_member_user", autoResultMap = true)
public class ExtMemberUser extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 全局唯一会员编号（M + 雪花ID）
     */
    private String memberNo;

    /**
     * 会员手机号（可空，确定性加密存储，允许多条 NULL 不撞唯一键）
     */
    @FieldEncrypt(deterministic = true)
    @TableField(typeHandler = DeterministicEncryptTypeHandler.class)
    private String phone;

    /**
     * 会员昵称
     */
    private String nickname;

    /**
     * 会员头像相对对象键或外部 HTTPS 直链
     */
    private String avatarUrl;

    /**
     * 性别（0男 1女 2未知）
     */
    private Integer gender;

    /**
     * 状态（0正常 1停用）
     */
    private Integer status;

    /**
     * 注册渠道（WECHAT_MP / SMS / MOCK）
     */
    private String registerChannel;

    /**
     * 最近登录时间
     */
    private LocalDateTime lastLoginTime;

    /**
     * 最近登录客户端 IP
     */
    private String lastLoginIp;

    /**
     * 后台客服备注
     */
    private String remark;
}
