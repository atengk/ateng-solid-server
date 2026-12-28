package io.github.atengk.solid.ext.member.storage.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 后台 C 端原生 App 版本发布分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MemberAppVersionPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 运行平台精确筛选（ANDROID / IOS）
     */
    @Size(max = 16, message = "运行平台长度不能超过 16")
    private String platform;

    /**
     * 发布状态筛选（0已发布 1草稿或下线）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 关键词（模糊匹配展示版本号、更新日志或备注）
     */
    @Size(max = 100, message = "关键词长度不能超过 100")
    private String keyword;
}
