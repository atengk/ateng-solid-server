package io.github.atengk.solid.ext.taskcenter.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.Set;

/**
 * 当前登录用户有权发起的异步任务处理器元数据视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskHandlerMetaVO {

    /**
     * 全局唯一任务编码
     */
    private String taskCode;

    /**
     * 展示名称
     */
    private String displayName;

    /**
     * 任务业务大类
     */
    private String taskType;

    /**
     * 提交模式
     */
    private String commitMode;

    /**
     * 是否支持终态按原参数不可变重跑
     */
    private Boolean rerunnable;

    /**
     * 提交时是否要求预先上传源文件
     */
    private Boolean sourceFileRequired;

    /**
     * 允许的源文件小写扩展名白名单
     */
    @Builder.Default
    private Set<String> allowedSourceExtensions = Collections.emptySet();

    /**
     * 单源文件物理字节上限
     */
    private Long maxSourceFileBytes;

    /**
     * 单任务最大允许业务数据行数
     */
    private Integer maxRows;
}
