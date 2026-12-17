package io.github.atengk.solid.ext.i18n.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 批量 JSON/Excel 词条导入汇总响应视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nImportResultVO {

    /**
     * 解析到的总词条条数
     */
    private int totalCount;

    /**
     * 实际处理成功条数（含新增、更新与策略跳过；整批存在错误回滚时为 {@code 0}）
     */
    private int successCount;

    /**
     * 本次新增写入条数
     */
    private int createdCount;

    /**
     * 本次覆盖更新条数
     */
    private int updatedCount;

    /**
     * 本次按 {@code SKIP} 策略跳过条数
     */
    private int skippedCount;

    /**
     * 校验失败条目数
     */
    private int failCount;

    /**
     * 失败明细列表（全量通过时返回空集合）
     */
    @Builder.Default
    private List<I18nImportErrorVO> errors = Collections.emptyList();

    /**
     * Excel 校验失败时生成的标红批注工作簿暂存令牌（15 分钟 TTL 且强校验操作人与租户归属）
     */
    private String feedbackToken;
}
