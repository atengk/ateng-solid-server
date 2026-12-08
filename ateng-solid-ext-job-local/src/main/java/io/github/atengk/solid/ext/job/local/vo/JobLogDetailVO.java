package io.github.atengk.solid.ext.job.local.vo;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.util.Collections;
import java.util.List;

/**
 * 定时任务执行日志详情视图对象（在列表基础上补齐异常堆栈与实时执行日志行）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class JobLogDetailVO extends JobLogVO {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 有界截断异常完整堆栈（上限 64KB）
     */
    private String errorStack;

    /**
     * 实时执行日志按行拆分列表
     */
    private List<String> logs = Collections.emptyList();
}
