package io.github.atengk.solid.system.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 全员只读脱敏同事通讯录分页查询跨模块契约入参。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ColleagueDirectoryQueryDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 默认每页条数
     */
    public static final long DEFAULT_PAGE_SIZE = 20L;

    /**
     * 单页最大允许条数上限（防止大页拖垮通讯录查询）
     */
    public static final long MAX_PAGE_SIZE = 100L;

    /**
     * 显式定界的租户主键（必填，严禁为空）
     */
    private Long tenantId;

    /**
     * 可选部门主键筛选条件（命中后自动递归包含启用中的子孙部门）
     */
    private Long deptId;

    /**
     * 可选检索关键字（支持账号/昵称模糊检索；输入 11 位手机号或含 {@code @} 邮箱形态时额外附加确定性密文精确命中）
     */
    private String keyword;

    /**
     * 当前页码（从 1 开始，小于 1 时自动归一为 1）
     */
    @Builder.Default
    private long current = 1L;

    /**
     * 每页返回条数（小于 1 时回落 {@link #DEFAULT_PAGE_SIZE}，超过上限夹逼至 {@link #MAX_PAGE_SIZE}）
     */
    @Builder.Default
    private long size = DEFAULT_PAGE_SIZE;

    /**
     * 返回安全归一化后的当前页码（不小于 1）。
     *
     * @return 安全页码
     */
    public long safeCurrent() {
        return current < 1L ? 1L : current;
    }

    /**
     * 返回安全夹逼后的每页条数（落在 {@code [1, 100]} 区间）。
     *
     * @return 安全每页条数
     */
    public long safeSize() {
        if (size < 1L) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }
}
