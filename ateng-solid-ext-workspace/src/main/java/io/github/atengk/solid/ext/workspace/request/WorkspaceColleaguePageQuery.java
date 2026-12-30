package io.github.atengk.solid.ext.workspace.request;

import lombok.Data;

/**
 * 全员只读脱敏同事通讯录分页查询入参（{@code GET /admin/ext/workspace/directory/colleagues/page}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class WorkspaceColleaguePageQuery {

    /**
     * 可选部门主键（自动递归包含正常启用的子孙部门）
     */
    private Long deptId;

    /**
     * 可选检索关键字（支持姓名/账号模糊匹配，或完整 11 位手机号/邮箱精确匹配）
     */
    private String keyword;

    /**
     * 当前页码（从 1 开始，缺省或非法时归一为 1）
     */
    private Long current;

    /**
     * 每页返回条数（默认 20，上限夹逼至 100）
     */
    private Long size;
}
