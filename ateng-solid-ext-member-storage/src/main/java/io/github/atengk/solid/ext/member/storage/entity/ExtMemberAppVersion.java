package io.github.atengk.solid.ext.member.storage.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * C 端原生 App 三态版本发布实体（映射物理表 {@code ext_member_app_version}）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("ext_member_app_version")
public class ExtMemberAppVersion extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID（独立品牌取归属租户，聚合态固定 0）
     */
    private Long tenantId;

    /**
     * 运行平台（ANDROID / IOS）
     */
    private String platform;

    /**
     * 展示版本号（如 1.2.0）
     */
    private String versionName;

    /**
     * 正整数构建号（递增比较基线）
     */
    private Integer versionCode;

    /**
     * 最低兼容构建号（正整数且小于等于 {@code versionCode}）
     */
    private Integer minSupportedCode;

    /**
     * 更新日志说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String updateLog;

    /**
     * 商店或合规下载外链（仅限 {@code https://} / {@code itms-apps://} / {@code market://}）
     */
    private String downloadUrl;

    /**
     * 状态（0已发布 1草稿或下线）
     */
    private Integer status;

    /**
     * 最近发布时间
     */
    private LocalDateTime publishTime;

    /**
     * 内部备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
