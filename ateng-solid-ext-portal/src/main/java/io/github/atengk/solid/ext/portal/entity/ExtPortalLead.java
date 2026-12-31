package io.github.atengk.solid.ext.portal.entity;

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
 * 门户匿名商机留资台账主表实体（映射逻辑删除表 {@code ext_portal_lead}，手机与邮箱采用确定性加密存储）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"phone", "email"})
@TableName(value = "ext_portal_lead", autoResultMap = true)
public class ExtPortalLead extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 咨询类型（{@code DEMO}/{@code LICENSE}/{@code CUSTOM}/{@code OTHER}）
     */
    private String leadType;

    /**
     * 关联意向产品内容主键（可空）
     */
    private Long productEntryId;

    /**
     * 意向产品 Slug 快照（可空）
     */
    private String productSlug;

    /**
     * 联系人姓名
     */
    private String contactName;

    /**
     * 企业或组织名称
     */
    private String companyName;

    /**
     * 联系电话（确定性密文落库，支持精确密文等值检索）
     */
    @FieldEncrypt(deterministic = true)
    @TableField(typeHandler = DeterministicEncryptTypeHandler.class)
    private String phone;

    /**
     * 企业邮箱（确定性密文落库，小写归一化，支持精确密文等值检索）
     */
    @FieldEncrypt(deterministic = true)
    @TableField(typeHandler = DeterministicEncryptTypeHandler.class)
    private String email;

    /**
     * 归一化联系方式 SHA-256 摘要（用于同目标防轰炸频控）
     */
    private String contactHash;

    /**
     * 业务需求简述
     */
    private String requirement;

    /**
     * 来源页面路径
     */
    private String sourcePage;

    /**
     * 提交语种
     */
    private String sourceLocale;

    /**
     * UTM 来源
     */
    private String utmSource;

    /**
     * UTM 媒介
     */
    private String utmMedium;

    /**
     * UTM 活动
     */
    private String utmCampaign;

    /**
     * 来源客户端 IP
     */
    private String clientIp;

    /**
     * 跟进状态（{@code NEW}/{@code FOLLOWING}/{@code CONVERTED}/{@code INVALID}）
     */
    private String status;

    /**
     * 指派销售跟进人用户主键
     */
    private Long assigneeUserId;

    /**
     * 指派销售跟进人姓名快照
     */
    private String assigneeName;

    /**
     * 最近一次跟进时间
     */
    private LocalDateTime lastFollowTime;
}
