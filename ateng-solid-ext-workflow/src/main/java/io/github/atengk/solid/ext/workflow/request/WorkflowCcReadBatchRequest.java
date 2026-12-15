package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量标记抄送已读请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowCcReadBatchRequest {

    /**
     * 待标记已读的抄送记录主键集合
     */
    @NotEmpty(message = "抄送记录主键列表不能为空")
    private List<Long> ccIds = new ArrayList<>();
}
