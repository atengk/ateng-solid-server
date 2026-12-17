package io.github.atengk.solid.ext.document.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.math.BigDecimal;

/**
 * 文档中心双域视觉印章素材实体（映射 {@code ext_doc_seal}，严禁跨租户共享）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_doc_seal")
public class ExtDocSeal extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 印章编码（创建后不可变）
     */
    private String sealCode;

    /**
     * 印章名称
     */
    private String sealName;

    /**
     * 印章作用域（TENANT_PUBLIC / PERSONAL）
     */
    private String sealScope;

    /**
     * 归属用户主键（TENANT_PUBLIC 恒 0，PERSONAL 锁定上传本人）
     */
    private Long ownerUserId;

    /**
     * 印章图片对象存储键（doc/seal/...）
     */
    private String objectKey;

    /**
     * 规范化图片 MIME 类型（image/png 或 image/webp）
     */
    private String contentType;

    /**
     * 图片文件字节数（<= 2MB）
     */
    private Long fileSize;

    /**
     * 图片实测像素宽度
     */
    private Integer imageWidth;

    /**
     * 图片实测像素高度
     */
    private Integer imageHeight;

    /**
     * 图片 SHA-256 摘要
     */
    private String fileSha256;

    /**
     * PDF 默认盖章宽度（单位：pt）
     */
    private BigDecimal defaultWidthPt;

    /**
     * PDF 默认盖章高度（单位：pt）
     */
    private BigDecimal defaultHeightPt;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
