package io.github.atengk.solid.ext.file.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 受控文件外链分享分页查询请求模型。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class FileSharePageQueryRequest extends PageQuery {

    /**
     * 外链状态筛选（ACTIVE / REVOKED 或 0 / 1）
     */
    @Size(max = 16, message = "外链状态长度不能超过 16 个字符")
    private String status;

    /**
     * 关联原始文件名关键字（模糊匹配）
     */
    @Size(max = 128, message = "文件名关键字长度不能超过 128 个字符")
    private String originalName;

    /**
     * 公开分享短码筛选（精确匹配）
     */
    @Size(max = 32, message = "分享短码长度不能超过 32 个字符")
    private String shareCode;

    /**
     * 关联文件主键筛选
     */
    private Long fileId;
}
