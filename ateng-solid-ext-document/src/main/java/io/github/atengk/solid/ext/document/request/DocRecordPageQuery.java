package io.github.atengk.solid.ext.document.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 文档生成与治理归档台账分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class DocRecordPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 记录编号模糊关键字
     */
    @Size(max = 64, message = "记录编号长度不能超过 64")
    private String recordNo;

    /**
     * 操作类型筛选（TEMPLATE_RENDER / TEMPLATE_TRIAL / BATCH_RENDER / DOCX_TO_PDF / PDF_GOVERN / PDF_DECRYPT）
     */
    @Size(max = 32, message = "操作类型长度不能超过 32")
    private String operationType;

    /**
     * 模板编码或源文件名模糊检索
     */
    @Size(max = 120, message = "关键词长度不能超过 120")
    private String keyword;

    /**
     * 执行状态筛选（SUCCESS / FAILED）
     */
    @Size(max = 32, message = "状态长度不能超过 32")
    private String status;

    /**
     * 保留策略筛选（TRIAL_TEMP / STANDARD / PERMANENT）
     */
    @Size(max = 32, message = "保留策略长度不能超过 32")
    private String retentionPolicy;

    /**
     * 产物是否已清理筛选（0 有效，1 已清理）
     */
    @Min(value = 0, message = "清理状态只能为 0 或 1")
    @Max(value = 1, message = "清理状态只能为 0 或 1")
    private Integer artifactCleaned;

    /**
     * 创建时间起
     */
    private LocalDateTime beginTime;

    /**
     * 创建时间止
     */
    private LocalDateTime endTime;
}
