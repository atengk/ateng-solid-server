package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.ai.entity.ExtAiQuotaPolicy;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * AI 双层硬配额无软删物理策略表 {@code ext_ai_quota_policy} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiQuotaPolicyMapper extends BaseMapper<ExtAiQuotaPolicy> {

    /**
     * 查询指定租户下全部启用状态的配额策略规则。
     *
     * @param tenantId 所属租户主键
     * @return 启用策略列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_quota_policy WHERE tenant_id = #{tenantId} AND status = 0 ORDER BY scope_type ASC, model_id ASC, id ASC")
    List<ExtAiQuotaPolicy> selectActiveByTenant(@Param("tenantId") Long tenantId);

    /**
     * 按租户唯一作用域键精确查询单条策略（用于幂等 upsert）。
     *
     * @param tenantId     所属租户主键
     * @param scopeType    策略作用域（TENANT_DEFAULT / USER_OVERRIDE）
     * @param targetUserId 目标用户主键
     * @param modelId      目标模型主键（0 表示全局）
     * @return 策略实体或 {@code null}
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_quota_policy WHERE tenant_id = #{tenantId} AND scope_type = #{scopeType} "
            + "AND target_user_id = #{targetUserId} AND model_id = #{modelId} LIMIT 1")
    ExtAiQuotaPolicy selectByUniqueScope(
            @Param("tenantId") Long tenantId,
            @Param("scopeType") String scopeType,
            @Param("targetUserId") Long targetUserId,
            @Param("modelId") Long modelId
    );

    /**
     * 按主键与工作租户执行物理删除（彻底移除特例覆盖并自然恢复租户默认基线）。
     *
     * @param id       策略主键
     * @param tenantId 所属租户主键
     * @return 影响行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Delete("DELETE FROM ext_ai_quota_policy WHERE id = #{id} AND tenant_id = #{tenantId}")
    int physicalDeleteByIdAndTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
