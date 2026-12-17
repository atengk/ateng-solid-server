package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.ai.entity.ExtAiMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 单线对话消息无软删物理表 {@code ext_ai_message} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiMessageMapper extends BaseMapper<ExtAiMessage> {

    /**
     * 查询会话下全部未被末尾重生成替换的有效消息（按时间与主键升序）。
     *
     * @param tenantId  所属租户主键
     * @param sessionId 所属会话主键
     * @param userId    归属用户主键
     * @return 有效消息列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_message WHERE tenant_id = #{tenantId} AND session_id = #{sessionId} "
            + "AND user_id = #{userId} AND replaced = 0 ORDER BY create_time ASC, id ASC")
    List<ExtAiMessage> selectActiveBySession(
            @Param("tenantId") Long tenantId,
            @Param("sessionId") Long sessionId,
            @Param("userId") Long userId
    );

    /**
     * 将目标助手消息原子标记为已被重生成替换（仅允许替换未替换状态的消息）。
     *
     * @param id        消息主键
     * @param tenantId  所属租户主键
     * @param sessionId 所属会话主键
     * @param userId    归属用户主键
     * @return 影响行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE ext_ai_message SET replaced = 1 "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND session_id = #{sessionId} "
            + "AND user_id = #{userId} AND replaced = 0")
    int markReplaced(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("sessionId") Long sessionId,
            @Param("userId") Long userId
    );

    /**
     * 原子收敛并落库流式生成的助手消息最终内容、思考链、引用与 Token 消耗指标。
     *
     * @param id                消息主键
     * @param tenantId          所属租户主键
     * @param status            目标状态（COMPLETED / CANCELLED / FAILED）
     * @param content           正文内容
     * @param reasoningContent  思考链正文（可空）
     * @param citationsJson     引用溯源 JSON（可空）
     * @param modelId           命中模型主键（可空）
     * @param modelNameSnapshot 命中模型名称快照（可空）
     * @param promptTokens      输入 Token 数
     * @param completionTokens  输出 Token 数
     * @param totalTokens       总 Token 数
     * @param durationMs        总耗时毫秒数
     * @param errorMessage      错误摘要（可空）
     * @return 影响行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE ext_ai_message SET status = #{status,jdbcType=VARCHAR}, "
            + "content = #{content,jdbcType=VARCHAR}, "
            + "reasoning_content = #{reasoningContent,jdbcType=VARCHAR}, "
            + "citations_json = #{citationsJson,jdbcType=VARCHAR}, "
            + "model_id = #{modelId,jdbcType=BIGINT}, "
            + "model_name_snapshot = #{modelNameSnapshot,jdbcType=VARCHAR}, "
            + "prompt_tokens = #{promptTokens,jdbcType=INTEGER}, "
            + "completion_tokens = #{completionTokens,jdbcType=INTEGER}, "
            + "total_tokens = #{totalTokens,jdbcType=INTEGER}, "
            + "duration_ms = #{durationMs,jdbcType=BIGINT}, "
            + "error_message = #{errorMessage,jdbcType=VARCHAR} "
            + "WHERE id = #{id} AND tenant_id = #{tenantId}")
    int finalizeAssistantMessage(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("status") String status,
            @Param("content") String content,
            @Param("reasoningContent") String reasoningContent,
            @Param("citationsJson") String citationsJson,
            @Param("modelId") Long modelId,
            @Param("modelNameSnapshot") String modelNameSnapshot,
            @Param("promptTokens") int promptTokens,
            @Param("completionTokens") int completionTokens,
            @Param("totalTokens") int totalTokens,
            @Param("durationMs") long durationMs,
            @Param("errorMessage") String errorMessage
    );
}
