package io.github.atengk.solid.system.mapper;

import lombok.Data;

/**
 * 用户与启用岗位名称批量联查投影对象（显式绑定列别名以兼顾 MySQL、PostgreSQL 与 H2）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class UserPostNameRow {

    /**
     * 用户主键
     */
    private Long userId;

    /**
     * 启用态岗位名称
     */
    private String postName;
}
