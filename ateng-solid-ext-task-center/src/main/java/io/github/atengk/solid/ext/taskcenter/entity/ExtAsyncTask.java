package io.github.atengk.solid.ext.taskcenter.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 异步任务台账实体（映射 {@code ext_async_task}，无软删与乐观锁列，{@code paramsJson} 启用严格加密存储）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"paramsJson"})
@TableName(value = "ext_async_task", autoResultMap = true)
public class ExtAsyncTask extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 任务所属工作租户主键
     */
    private Long tenantId;

    /**
     * 业务处理器唯一编码
     */
    private String taskCode;

    /**
     * 面向用户的任务展示名称
     */
    private String taskName;

    /**
     * 任务业务大类（IMPORT / EXPORT / BATCH）
     */
    private String taskType;

    /**
     * 提交模式（PARTIAL_COMMIT / VALIDATE_ALL_FIRST / READ_ONLY）
     */
    private String commitMode;

    /**
     * 重跑来源任务主键（仅不可变重跑新建时回填）
     */
    private Long rerunFromTaskId;

    /**
     * 6 态执行状态（PENDING / RUNNING / SUCCESS / PARTIAL_SUCCESS / FAILED / CANCELLED）
     */
    private String status;

    /**
     * 执行进度百分比（0~100）
     */
    private Integer progress;

    /**
     * 当前阶段可读提示文案
     */
    private String stageMessage;

    /**
     * 总数据条数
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
     * 终态失败错误码
     */
    private String errorCode;

    /**
     * 终态脱敏错误摘要
     */
    private String errorMessage;

    /**
     * 提交操作人用户主键
     */
    private Long operatorUserId;

    /**
     * 提交操作人账号快照
     */
    private String operatorUsername;

    /**
     * 提交操作人自身归属租户主键（用于开跑前安全复核）
     */
    private Long operatorOwnerTenantId;

    /**
     * 提交瞬间是否平台超级管理员（0 否 1 是）
     */
    private Integer operatorSuperAdmin;

    /**
     * 严格加密的规范化业务参数 JSON（永不出库至 VO）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String paramsJson;

    /**
     * 脱敏后的可读参数摘要 JSON
     */
    private String paramsDisplayJson;

    /**
     * 结构化执行结果摘要 JSON（含前 200 条脱敏纠错预览）
     */
    private String resultSummaryJson;

    /**
     * 导入源文件对象存储键
     */
    private String sourceObjectKey;

    /**
     * 导入源文件原始文件名
     */
    private String sourceFilename;

    /**
     * 导入源文件字节大小
     */
    private Long sourceFileSize;

    /**
     * 导入源文件是否已物理清理（0 否 1 是）
     */
    private Integer sourceCleaned;

    /**
     * 产物或纠错清单对象存储键
     */
    private String artifactObjectKey;

    /**
     * 产物下载显示文件名
     */
    private String artifactFilename;

    /**
     * 产物 MIME 内容类型
     */
    private String artifactContentType;

    /**
     * 产物文件字节大小
     */
    private Long artifactFileSize;

    /**
     * 产物过期时间（与 status 正交）
     */
    private LocalDateTime artifactExpireTime;

    /**
     * 产物文件是否已物理清理（0 未清理 1 已清理/过期）
     */
    private Integer artifactCleaned;

    /**
     * 当前持有租约的执行节点标识
     */
    private String workerNode;

    /**
     * 运行中租约过期时间
     */
    private LocalDateTime leaseExpireTime;

    /**
     * 实际开始执行时间
     */
    private LocalDateTime startedAt;

    /**
     * 进入终态时间
     */
    private LocalDateTime finishedAt;

    /**
     * 提交请求链路追踪标识
     */
    private String traceId;

    /**
     * 创建人账号快照
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
