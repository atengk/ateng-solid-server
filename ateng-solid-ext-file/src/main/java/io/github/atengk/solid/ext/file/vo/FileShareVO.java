package io.github.atengk.solid.ext.file.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 受控文件外链分享列表与创建视图对象。
 * <p>
 * {@code extractCode} 字段仅在个人空间列表或创建人当次创建响应中回显；
 * 后台全租户管理列表一律置 {@code null}，仅透出 {@code hasExtractCode} 布尔保护态。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileShareVO {

    /**
     * 外链分享主键
     */
    private Long id;

    /**
     * 关联附件主键
     */
    private Long fileId;

    /**
     * 关联原始文件名（源文件已删除时可能为空）
     */
    private String originalName;

    /**
     * 关联文件字节大小
     */
    private Long fileSize;

    /**
     * 关联文件小写扩展名
     */
    private String fileExt;

    /**
     * 关联文件业务空间域（LEDGER / PERSONAL_DROP）
     */
    private String bizScope;

    /**
     * 源文件是否已被删除（为 {@code true} 时外链对外即时失效）
     */
    private Boolean fileDeleted;

    /**
     * 12 位公开分享短码
     */
    private String shareCode;

    /**
     * 是否启用提取码保护
     */
    private Boolean hasExtractCode;

    /**
     * 提取码明文（仅本人列表与创建当次回显，后台管理列表恒为 {@code null}）
     */
    private String extractCode;

    /**
     * 外链过期时间
     */
    private LocalDateTime expireTime;

    /**
     * 最大允许下载次数（空表示不限）
     */
    private Integer maxDownloads;

    /**
     * 已成功签发下载次数
     */
    private Integer downloadCount;

    /**
     * 外链状态（ACTIVE / REVOKED）
     */
    private String status;

    /**
     * 撤销时间
     */
    private LocalDateTime revokedTime;

    /**
     * 创建人用户主键
     */
    private Long creatorUserId;

    /**
     * 创建人账号快照
     */
    private String creatorUserName;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;
}
