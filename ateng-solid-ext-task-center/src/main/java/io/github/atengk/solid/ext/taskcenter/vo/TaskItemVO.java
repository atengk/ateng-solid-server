package io.github.atengk.solid.ext.taskcenter.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Map;

/**
 * 异步任务列表行与抽屉摘要视图对象（永不包含加密原始业务参数 {@code paramsJson}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskItemVO {

    /**
     * 任务台账主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    /**
     * 所属工作租户主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long tenantId;

    /**
     * 重跑来源任务主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long rerunFromTaskId;

    /**
     * 任务处理器编码
     */
    private String taskCode;

    /**
     * 任务展示名称
     */
    private String taskName;

    /**
     * 任务类型（IMPORT / EXPORT / BATCH）
     */
    private String taskType;

    /**
     * 提交模式
     */
    private String commitMode;

    /**
     * 6 态纯净执行状态
     */
    private String status;

    /**
     * 执行进度百分比（0~100）
     */
    private Integer progress;

    /**
     * 当前阶段提示文案
     */
    private String stageMessage;

    /**
     * 总条数
     */
    private Long totalCount;

    /**
     * 已处理条数
     */
    private Long processedCount;

    /**
     * 成功条数
     */
    private Long successCount;

    /**
     * 失败条数
     */
    private Long failCount;

    /**
     * 终态错误码
     */
    private String errorCode;

    /**
     * 终态脱敏错误摘要
     */
    private String errorMessage;

    /**
     * 提交操作人用户主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long operatorUserId;

    /**
     * 提交操作人账号快照
     */
    private String operatorUsername;

    /**
     * 脱敏后的可读参数摘要映射
     */
    @Builder.Default
    private Map<String, Object> paramsDisplay = Collections.emptyMap();

    /**
     * 导入源文件原始文件名
     */
    private String sourceFilename;

    /**
     * 导入源文件字节大小
     */
    private Long sourceFileSize;

    /**
     * 产物或纠错清单显示文件名
     */
    private String artifactFilename;

    /**
     * 产物字节大小
     */
    private Long artifactFileSize;

    /**
     * 产物过期时间
     */
    private LocalDateTime artifactExpireTime;

    /**
     * 产物是否已被清理或过期
     */
    private Boolean artifactCleaned;

    /**
     * 当前任务是否实际生成了产物记录
     */
    private Boolean hasArtifact;

    /**
     * 是否允许执行取消动作
     */
    private Boolean canCancel;

    /**
     * 是否允许下载产物（全租户治理视角恒为 false）
     */
    private Boolean canDownload;

    /**
     * 是否允许发起不可变重跑（全租户治理视角恒为 false）
     */
    private Boolean canRerun;

    /**
     * 开始执行时间
     */
    private LocalDateTime startedAt;

    /**
     * 终态结束时间
     */
    private LocalDateTime finishedAt;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;
}
