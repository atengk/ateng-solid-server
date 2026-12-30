package io.github.atengk.solid.ext.file.entity;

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
 * 受控文件外链分享持久层实体（映射无软删审计表 {@code ext_file_share}，提取码以随机 IV 密文存储）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = "extractCodeEnc")
@TableName(value = "ext_file_share", autoResultMap = true)
public class ExtFileShare extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联附件主键（{@code ext_file.id}）
     */
    private Long fileId;

    /**
     * 12 位随机公开分享短码（全局唯一）
     */
    private String shareCode;

    /**
     * 可选提取码随机 IV AES 加密密文（解密异常立即 Fail-Fast，永不写入日志）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String extractCodeEnc;

    /**
     * 是否启用提取码保护（0=否，1=是）
     */
    private Integer hasExtractCode;

    /**
     * 过期时间（为空表示永不过期，受服务端策略约束）
     */
    private LocalDateTime expireTime;

    /**
     * 可选最大下载次数上限（为空表示不限）
     */
    private Integer maxDownloads;

    /**
     * 已成功签发下载次数
     */
    private Integer downloadCount;

    /**
     * 外链状态（0=ACTIVE，1=REVOKED）
     */
    private Integer status;

    /**
     * 撤销时间
     */
    private LocalDateTime revokedTime;

    /**
     * 创建人用户主键
     */
    private Long creatorUserId;

    /**
     * 创建人账号冗余快照
     */
    private String creatorUserName;
}
