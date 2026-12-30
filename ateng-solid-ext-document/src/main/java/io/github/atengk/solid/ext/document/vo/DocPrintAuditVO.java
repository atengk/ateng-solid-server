package io.github.atengk.solid.ext.document.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 文档单据本机打印防重审计回执视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocPrintAuditVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 归档台账主键
     */
    private Long recordId;

    /**
     * 本次上报完成后的累计打印总份数
     */
    private Integer printCount;

    /**
     * 关联模板配置的最大打印份数硬上限（无模板、模板已删或未设上限时为 {@code null}）
     */
    private Integer maxPrintCount;

    /**
     * 本次上报前该单据是否已存在历史打印记录（供桌面端补打/重打防重提示）
     */
    private Boolean alreadyPrintedBefore;

    /**
     * 最近一次打印回执时间
     */
    private LocalDateTime lastPrintedAt;

    /**
     * 最近一次打印回执操作人账号
     */
    private String lastPrintedBy;
}
