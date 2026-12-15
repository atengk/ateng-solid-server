package io.github.atengk.solid.ext.taskcenter.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 顶栏任务中心轻量抽屉近期概览视图对象（活跃数 + 进行中优先近期列表）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskRecentOverviewVO {

    /**
     * 当前用户在当前工作租户下的未决（PENDING + RUNNING）任务总数
     */
    private Long runningCount;

    /**
     * 进行中优先 + 创建时间倒序排列的近期任务列表
     */
    @Builder.Default
    private List<TaskItemVO> items = Collections.emptyList();
}
