package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.ai.entity.ExtAiPrompt;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 版本化提示词表 {@code ext_ai_prompt} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiPromptMapper extends BaseMapper<ExtAiPrompt> {

    /**
     * 在当前事务内按租户与编码锁定同组全部未删除版本（保障版本递增与唯一 PROD 切换并发安全）。
     *
     * @param tenantId   所属租户主键
     * @param promptCode 提示词编码
     * @return 版本倒序列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_prompt WHERE tenant_id = #{tenantId} AND prompt_code = #{promptCode} AND deleted = 0 ORDER BY version_no DESC FOR UPDATE")
    List<ExtAiPrompt> lockByTenantAndCode(@Param("tenantId") Long tenantId, @Param("promptCode") String promptCode);

    /**
     * 物理删除草稿行（杜绝软删后同编码同版本号唯一索引二次碰撞）。
     *
     * @param id       提示词行主键
     * @param tenantId 所属租户主键
     * @return 影响行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Delete("DELETE FROM ext_ai_prompt WHERE id = #{id} AND tenant_id = #{tenantId} AND label = 'DRAFT'")
    int physicalDeleteDraftById(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 统计指定租户下正在启用且绑定目标提示词编码的未删助手数量。
     *
     * @param tenantId   所属租户主键
     * @param promptCode 提示词编码
     * @return 启用助手数量
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(1) FROM ext_ai_assistant WHERE tenant_id = #{tenantId} AND prompt_code = #{promptCode} AND status = 0 AND deleted = 0")
    long countActiveAssistantsByPromptCode(@Param("tenantId") Long tenantId, @Param("promptCode") String promptCode);

    /**
     * 统计全平台任意租户下正在启用且绑定目标提示词编码的未删助手数量（用于平台共享提示词防删空保护）。
     *
     * @param promptCode 提示词编码
     * @return 启用助手数量
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(1) FROM ext_ai_assistant WHERE prompt_code = #{promptCode} AND status = 0 AND deleted = 0")
    long countAnyActiveAssistantsByPromptCode(@Param("promptCode") String promptCode);

    /**
     * 按租户与编码查询全部启用版本（供提示词注册表热加载）。
     *
     * @param tenantId   所属租户主键
     * @param promptCode 提示词编码
     * @return 版本倒序列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_prompt WHERE tenant_id = #{tenantId} AND prompt_code = #{promptCode} AND status = 0 AND deleted = 0 ORDER BY version_no DESC")
    List<ExtAiPrompt> selectActiveByTenantAndCode(@Param("tenantId") Long tenantId, @Param("promptCode") String promptCode);

    /**
     * 查询平台共享启用提示词版本（供全局共享 scope 回调加载）。
     *
     * @param promptCode 提示词编码
     * @return 版本倒序列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_prompt WHERE tenant_id = 0 AND platform_shared = 1 AND prompt_code = #{promptCode} AND status = 0 AND deleted = 0 ORDER BY version_no DESC")
    List<ExtAiPrompt> selectActivePlatformSharedByCode(@Param("promptCode") String promptCode);

    /**
     * 批量加载全库已启用提示词（供 {@code PromptRegistry} 初始化）。
     *
     * @return 已启用提示词列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_prompt WHERE status = 0 AND deleted = 0 ORDER BY tenant_id ASC, prompt_code ASC, version_no DESC")
    List<ExtAiPrompt> selectAllActiveForRegistry();
}
