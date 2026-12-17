package io.github.atengk.solid.ext.document.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 双域视觉印章列表项与详情视图（不含任何对象存储底层路径）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocSealPageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 印章主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 印章编码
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
     * 归属用户主键（公章为 0，个人章为本人）
     */
    private Long ownerUserId;

    /**
     * 规范 MIME 类型（image/png / image/webp）
     */
    private String contentType;

    /**
     * 文件字节数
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
     * PDF 默认盖章宽度（pt）
     */
    private BigDecimal defaultWidthPt;

    /**
     * PDF 默认盖章高度（pt）
     */
    private BigDecimal defaultHeightPt;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 是否启用态
     */
    private Boolean enabled;

    /**
     * 备注说明
     */
    private String remark;

    /**
     * 当前操作人是否具备修改/删除该印章权限
     */
    private Boolean canManage;

    /**
     * 同源鉴权图片流访问地址（严禁附带令牌查询参数）
     */
    private String imageUrl;

    /**
     * 视觉印章非电子签名法定效力澄清声明
     */
    private String visualSealDisclaimer;

    /**
     * 乐观锁版本号
     */
    private Integer version;

    /**
     * 创建人
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
