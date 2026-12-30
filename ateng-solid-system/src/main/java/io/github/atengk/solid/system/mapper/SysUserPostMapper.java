package io.github.atengk.solid.system.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.system.entity.SysUserPost;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

/**
 * 用户与岗位关联表持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Mapper
public interface SysUserPostMapper extends AtengBaseMapper<SysUserPost> {

    /**
     * 查询指定租户下用户关联的正常启用岗位名称列表（用于个人中心展示）。
     *
     * @param tenantId 租户主键
     * @param userId   用户主键
     * @return 启用中的岗位名称列表
     */
    @Select("""
            SELECT p.post_name
            FROM sys_user_post up
            INNER JOIN sys_post p ON p.id = up.post_id AND p.tenant_id = up.tenant_id
            WHERE up.tenant_id = #{tenantId}
              AND up.user_id = #{userId}
              AND p.status = 0
              AND p.deleted = 0
            ORDER BY p.sort ASC, p.id ASC
            """)
    List<String> selectActivePostNamesByUserId(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 批量统计当前租户下仍被未删除用户占用的岗位主键列表。
     *
     * @param tenantId 租户主键
     * @param postIds  待检测的岗位主键集合
     * @return 被活跃用户占用的岗位主键列表
     */
    @Select("""
            <script>
            SELECT DISTINCT up.post_id
            FROM sys_user_post up
            INNER JOIN sys_user u ON u.id = up.user_id AND u.tenant_id = up.tenant_id
            WHERE up.tenant_id = #{tenantId}
              AND u.deleted = 0
              <choose>
                <when test="postIds != null and !postIds.isEmpty()">
                  AND up.post_id IN
                  <foreach collection="postIds" item="postId" open="(" separator="," close=")">
                    #{postId}
                  </foreach>
                </when>
                <otherwise>
                  AND 1 = 0
                </otherwise>
              </choose>
            </script>
            """)
    List<Long> selectReferencedPostIds(@Param("tenantId") Long tenantId, @Param("postIds") List<Long> postIds);

    /**
     * 查询指定租户下用户关联的未删除岗位主键列表。
     *
     * @param tenantId 租户主键
     * @param userId   用户主键
     * @return 岗位主键列表
     */
    @Select("""
            SELECT up.post_id
            FROM sys_user_post up
            INNER JOIN sys_post p ON p.id = up.post_id AND p.tenant_id = up.tenant_id
            WHERE up.tenant_id = #{tenantId}
              AND up.user_id = #{userId}
              AND p.deleted = 0
            ORDER BY p.sort ASC, p.id ASC
            """)
    List<Long> selectPostIdsByUserId(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 按用户主键集合批量查询指定租户下各用户关联的正常启用未删岗位名称列表（消除同事通讯录分页 N+1）。
     *
     * @param tenantId 租户主键
     * @param userIds  用户主键集合
     * @return 按用户主键与岗位排序权重有序排列的岗位名称行列表
     */
    @Results({
            @Result(column = "user_id", property = "userId"),
            @Result(column = "post_name", property = "postName")
    })
    @Select("""
            <script>
            SELECT up.user_id AS user_id, p.post_name AS post_name
            FROM sys_user_post up
            INNER JOIN sys_post p ON p.id = up.post_id AND p.tenant_id = up.tenant_id
            WHERE up.tenant_id = #{tenantId}
              AND p.status = 0
              AND p.deleted = 0
              <choose>
                <when test="userIds != null and !userIds.isEmpty()">
                  AND up.user_id IN
                  <foreach collection="userIds" item="userId" open="(" separator="," close=")">
                    #{userId}
                  </foreach>
                </when>
                <otherwise>
                  AND 1 = 0
                </otherwise>
              </choose>
            ORDER BY up.user_id ASC, p.sort ASC, p.id ASC
            </script>
            """)
    List<UserPostNameRow> selectActivePostNamesByUserIds(
            @Param("tenantId") Long tenantId,
            @Param("userIds") Collection<Long> userIds
    );
}
