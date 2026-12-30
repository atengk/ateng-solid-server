package io.github.atengk.solid.ext.notice.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 用户跨端通知免打扰偏好持久层实体，映射无软删表 {@code ext_notice_user_pref}。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_notice_user_pref")
public class ExtNoticeUserPref extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属归属租户主键
     */
    private Long tenantId;

    /**
     * 用户主键
     */
    private Long userId;

    /**
     * 是否启用免打扰（0否 1是）
     */
    private Integer dndEnabled;

    /**
     * 免打扰开始时间（HH:mm，可空）
     */
    private String dndStartTime;

    /**
     * 免打扰结束时间（HH:mm，可空）
     */
    private String dndEndTime;

    /**
     * 静音的通知体裁编码 JSON 数组（如 {@code ["ANNOUNCEMENT"]}，可空）
     */
    private String mutedTypesJson;

    /**
     * 是否允许紧急级别（URGENT）穿透免打扰（0否 1是，默认 1）
     */
    private Integer allowUrgentBreakthrough;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
