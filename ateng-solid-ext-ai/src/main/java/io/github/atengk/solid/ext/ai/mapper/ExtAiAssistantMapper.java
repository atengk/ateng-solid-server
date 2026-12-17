package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.ai.entity.ExtAiAssistant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 企业 AI 助手表 {@code ext_ai_assistant} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiAssistantMapper extends BaseMapper<ExtAiAssistant> {

    /**
     * 按租户与编码精确查询未删除助手。
     *
     * @param tenantId      所属租户主键
     * @param assistantCode 助手编码
     * @return 助手实体；不存在或已删返回 {@code null}
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_assistant WHERE tenant_id = #{tenantId} AND assistant_code = #{assistantCode} AND deleted = 0 LIMIT 1")
    ExtAiAssistant selectByTenantAndCode(@Param("tenantId") Long tenantId, @Param("assistantCode") String assistantCode);

    /**
     * 按租户与主键查询未删除助手。
     *
     * @param id       助手主键
     * @param tenantId 所属租户主键
     * @return 助手实体；不存在或已删返回 {@code null}
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_assistant WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0 LIMIT 1")
    ExtAiAssistant selectActiveByIdAndTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
