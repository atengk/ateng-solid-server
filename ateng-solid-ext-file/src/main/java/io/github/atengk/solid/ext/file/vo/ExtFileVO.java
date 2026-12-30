package io.github.atengk.solid.ext.file.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 不可变附件台账列表与详情视图对象。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExtFileVO {

    /**
     * 附件主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 原始文件名
     */
    private String originalName;

    /**
     * 对象存储相对键
     */
    private String objectKey;

    /**
     * 存储驱动类型（s3 / local）
     */
    private String storageType;

    /**
     * 规范化小写扩展名
     */
    private String fileExt;

    /**
     * 文件分类编码（IMAGE / DOCUMENT / TEXT / ARCHIVE / OTHER）
     */
    private String fileCategory;

    /**
     * MIME 内容类型
     */
    private String contentType;

    /**
     * 文件字节大小
     */
    private Long fileSize;

    /**
     * 访问级别（PRIVATE / PUBLIC）
     */
    private String accessLevel;

    /**
     * 对象存储 ETag
     */
    private String etag;

    /**
     * 文件内容 SHA-256 摘要（服务端验真后落库或异步回填）
     */
    private String contentSha256;

    /**
     * 业务空间域（LEDGER / PERSONAL_DROP）
     */
    private String bizScope;

    /**
     * 上传人用户主键
     */
    private Long uploadUserId;

    /**
     * 上传人账号冗余快照
     */
    private String uploadUserName;

    /**
     * 业务类型标识
     */
    private String bizType;

    /**
     * 业务关联主键
     */
    private String bizId;

    /**
     * 备注
     */
    private String remark;

    /**
     * 创建时间（即上传确认入库时间）
     */
    private LocalDateTime createTime;
}
