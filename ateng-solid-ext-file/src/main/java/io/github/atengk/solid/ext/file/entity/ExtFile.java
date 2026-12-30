package io.github.atengk.solid.ext.file.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 不可变附件台账持久层实体，映射 {@code ext_file} 表并严格受工作租户隔离约束。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_file")
public class ExtFile extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 原始文件名
     */
    private String originalName;

    /**
     * 对象存储相对路径键（{private|public}/{tenantId}/{yyyy}/{MM}/{dd}/{uuid32}.{ext}）
     */
    private String objectKey;

    /**
     * 存储驱动类型（s3 / local）
     */
    private String storageType;

    /**
     * 规范化小写扩展名（不含前导点）
     */
    private String fileExt;

    /**
     * 文件分类编码（IMAGE / DOCUMENT / TEXT / ARCHIVE / OTHER）
     */
    private String fileCategory;

    /**
     * 文件 MIME 内容类型
     */
    private String contentType;

    /**
     * 文件字节大小
     */
    private Long fileSize;

    /**
     * 访问级别（PRIVATE / PUBLIC，入库后不可变更）
     */
    private String accessLevel;

    /**
     * 对象存储 ETag
     */
    private String etag;

    /**
     * 文件内容 SHA-256 摘要（小写 64 位十六进制，服务端验真后入库或异步回填）
     */
    private String contentSha256;

    /**
     * 业务空间域（LEDGER=后台台账，PERSONAL_DROP=个人快传）
     */
    private String bizScope;

    /**
     * 上传人用户主键
     */
    private Long uploadUserId;

    /**
     * 上传人账号冗余快照（零跨模块 JOIN）
     */
    private String uploadUserName;

    /**
     * 可选业务类型标识
     */
    private String bizType;

    /**
     * 可选业务关联主键
     */
    private String bizId;

    /**
     * 备注
     */
    private String remark;
}
