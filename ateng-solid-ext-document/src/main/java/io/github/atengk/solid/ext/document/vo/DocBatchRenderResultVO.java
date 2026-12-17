package io.github.atengk.solid.ext.document.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 批量套打同步打包或异步任务提交响应视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocBatchRenderResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 是否已转入异步任务中心执行（false 表示已同步完成打包归档）
     */
    private boolean asyncSubmitted;

    /**
     * 异步任务主键（仅 asyncSubmitted 为 true 时非空）
     */
    private Long asyncTaskId;

    /**
     * 批量处理总份数
     */
    private int totalCount;

    /**
     * 同步完成时的归档台账与产物摘要（异步模式为 null）
     */
    private DocOperationResultVO record;
}
