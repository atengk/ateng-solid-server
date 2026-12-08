package io.github.atengk.solid.ext.job.local.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 白名单定时任务处理器下拉选项视图对象。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobHandlerOptionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 处理器唯一编码
     */
    private String handlerCode;

    /**
     * 控制台展示名称
     */
    private String displayName;

    /**
     * 功能与参数说明
     */
    private String description;

    /**
     * 参数 JSON 对象示例模板
     */
    private String defaultParamsExample;
}
