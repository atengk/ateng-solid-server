package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * AI 模型表 {@code ext_ai_model} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiModelMapper extends BaseMapper<ExtAiModel> {

    /**
     * 按主键跨租户上下文查询未删模型（用于只读判定平台共享模型及运行期注册表按 ID 加载）。
     *
     * @param id 模型主键
     * @return 模型实体；不存在或已删除返回 {@code null}
     */
    default ExtAiModel selectActiveByIdWithoutTenant(Long id) {
        if (id == null || id <= 0L) {
            return null;
        }
        // 复用 BaseMapper.selectById 确保 StrictEncryptTypeHandler 密文字段正常触发 autoResultMap 解密
        return TenantContextHolder.runWithoutTenant(() -> selectById(id));
    }

    /**
     * 统计未删除知识库中引用目标模型的数量（跨租户安全检查，防止误删被租户引用的平台共享模型）。
     *
     * @param modelId 模型主键
     * @return 引用数量
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(1) FROM ext_ai_kb WHERE embedding_model_id = #{modelId} AND deleted = 0")
    long countActiveKbReferences(@Param("modelId") Long modelId);

    /**
     * 统计未删除助手中引用目标模型的数量（含对话模型与精排模型引用）。
     *
     * @param modelId 模型主键
     * @return 引用数量
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(1) FROM ext_ai_assistant WHERE (chat_model_id = #{modelId} OR rerank_model_id = #{modelId}) AND deleted = 0")
    long countActiveAssistantReferences(@Param("modelId") Long modelId);

    /**
     * 统计配额策略表中引用目标模型的数量。
     *
     * @param modelId 模型主键
     * @return 引用数量
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(1) FROM ext_ai_quota_policy WHERE model_id = #{modelId}")
    long countQuotaPolicyReferences(@Param("modelId") Long modelId);
}
