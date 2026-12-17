package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.ai.entity.ExtAiAuditLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 调用永久脱敏审计流水表 {@code ext_ai_audit_log} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiAuditLogMapper extends BaseMapper<ExtAiAuditLog> {

    /**
     * 跨租户分批查询超出保留期限的过期审计流水主键（供凌晨低峰定时批删复用，双库兼容）。
     *
     * @param cutoff 截止时刻（创建时间严格早于此值）
     * @param limit  单批上限行数
     * @return 主键列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT id FROM ext_ai_audit_log WHERE create_time < #{cutoff} ORDER BY create_time ASC LIMIT #{limit}")
    List<Long> selectExpiredIds(@Param("cutoff") LocalDateTime cutoff, @Param("limit") int limit);

    /**
     * 汇总查询指定工作租户在筛选条件下的调用次数、Token 消耗及估算费用总量。
     *
     * @param tenantId     工作租户主键
     * @param startTime    起始时间（可空）
     * @param endTime      截止时间（可空）
     * @param userId       指定用户主键（可空）
     * @param modelId      指定模型主键（可空）
     * @param invokeSource 指定调用来源（可空）
     * @return 聚合统计行
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("<script>"
            + "SELECT "
            + "COUNT(1) AS totalRequests, "
            + "COALESCE(SUM(CASE WHEN status = 'SUCCESS' THEN 1 ELSE 0 END), 0) AS successRequests, "
            + "COALESCE(SUM(CASE WHEN status IN ('CANCELLED', 'CLIENT_ABORTED') THEN 1 ELSE 0 END), 0) AS cancelledRequests, "
            + "COALESCE(SUM(CASE WHEN status = 'ERROR' THEN 1 ELSE 0 END), 0) AS errorRequests, "
            + "COALESCE(SUM(prompt_tokens), 0) AS totalPromptTokens, "
            + "COALESCE(SUM(completion_tokens), 0) AS totalCompletionTokens, "
            + "COALESCE(SUM(total_tokens), 0) AS totalTokens, "
            + "COALESCE(SUM(estimated_cost), 0) AS totalEstimatedCost "
            + "FROM ext_ai_audit_log "
            + "WHERE tenant_id = #{tenantId} "
            + "<if test='startTime != null'> AND create_time &gt;= #{startTime} </if>"
            + "<if test='endTime != null'> AND create_time &lt;= #{endTime} </if>"
            + "<if test='userId != null'> AND user_id = #{userId} </if>"
            + "<if test='modelId != null'> AND model_id = #{modelId} </if>"
            + "<if test='invokeSource != null and invokeSource != \"\"'> AND invoke_source = #{invokeSource} </if>"
            + "</script>")
    AuditSummaryRow selectTenantSummary(
            @Param("tenantId") Long tenantId,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            @Param("userId") Long userId,
            @Param("modelId") Long modelId,
            @Param("invokeSource") String invokeSource
    );

    /**
     * 审计统计聚合 SQL 投影类。
     *
     * @param totalRequests         总调用次数
     * @param successRequests       成功次数
     * @param cancelledRequests     主动取消或断线次数
     * @param errorRequests         失败次数
     * @param totalPromptTokens     总输入 Token 数
     * @param totalCompletionTokens 总输出 Token 数
     * @param totalTokens           总合计 Token 数
     * @param totalEstimatedCost    总估算费用
     */
    record AuditSummaryRow(
            Long totalRequests,
            Long successRequests,
            Long cancelledRequests,
            Long errorRequests,
            Long totalPromptTokens,
            Long totalCompletionTokens,
            Long totalTokens,
            BigDecimal totalEstimatedCost
    ) {
    }
}
