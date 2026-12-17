package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.ai.entity.ExtAiSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 强隐私个人对话会话表 {@code ext_ai_session} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiSessionMapper extends BaseMapper<ExtAiSession> {

    /**
     * 精确按租户与归属用户查询单条未删会话（强制隐私隔离防线）。
     *
     * @param id       会话主键
     * @param tenantId 所属租户主键
     * @param userId   唯一归属用户主键
     * @return 会话实体；不存在或非本人返回 {@code null}
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_session WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId} AND deleted = 0 LIMIT 1")
    ExtAiSession selectOwnedSession(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("userId") Long userId
    );

    /**
     * 原子累加会话有效消息计数并刷新最近交互时间。
     *
     * @param id       会话主键
     * @param tenantId 所属租户主键
     * @param userId   归属用户主键
     * @param delta    增量条数
     * @param now      当前时间
     * @return 影响行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE ext_ai_session SET message_count = message_count + #{delta}, "
            + "last_message_time = #{now}, update_time = #{now} "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId} AND deleted = 0")
    int incrementMessageCountAndTouch(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("userId") Long userId,
            @Param("delta") int delta,
            @Param("now") LocalDateTime now
    );
}
