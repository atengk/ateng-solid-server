package io.github.atengk.solid.system.mapper;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysUserRole;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

/**
 * 用户与角色关联表持久层 Mapper。
 * <p>
 * 因单租户默认关闭态（{@code ateng.solid.tenant.enabled=false}）下不装配 {@code AtengTenantLineInnerInterceptor}，
 * 各连表查询均刻意保留显式 {@code tenant_id} 条件作为纵深防御基线（详见 {@code ADR-0002}），严禁当作冗余盲删。
 * </p>
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Mapper
public interface SysUserRoleMapper extends AtengBaseMapper<SysUserRole> {

    /**
     * 统计指定租户与角色下处于未删除状态的有效绑定用户数（用于超级管理员幂等引导检测）。
     *
     * @param tenantId 租户主键
     * @param roleId   角色主键
     * @return 有效绑定用户数量
     */
    @Select("""
            SELECT COUNT(1)
            FROM sys_user_role ur
            INNER JOIN sys_user u ON u.id = ur.user_id AND u.tenant_id = ur.tenant_id
            WHERE ur.tenant_id = #{tenantId}
              AND ur.role_id = #{roleId}
              AND u.deleted = 0
            """)
    int countBoundActiveUsersByRole(@Param("tenantId") Long tenantId, @Param("roleId") Long roleId);

    /**
     * 查询指定租户下用户关联的全部正常启用角色核心摘要（ID、编码与名称），按排序升序返回。
     *
     * @param tenantId 租户主键
     * @param userId   用户主键
     * @return 启用中的角色列表
     */
    @Select("""
            SELECT r.id, r.role_key, r.role_name, r.data_scope
            FROM sys_user_role ur
            INNER JOIN sys_role r ON r.id = ur.role_id AND r.tenant_id = ur.tenant_id
            WHERE ur.tenant_id = #{tenantId}
              AND ur.user_id = #{userId}
              AND r.status = 0
              AND r.deleted = 0
            ORDER BY r.sort ASC, r.id ASC
            """)
    List<SysRole> selectActiveRolesByUserId(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 批量统计当前租户下仍被未删除用户占用的角色主键列表。
     *
     * @param tenantId 租户主键
     * @param roleIds  待检测的角色主键集合
     * @return 被活跃用户占用的角色主键列表
     */
    @Select("""
            <script>
            SELECT DISTINCT ur.role_id
            FROM sys_user_role ur
            INNER JOIN sys_user u ON u.id = ur.user_id AND u.tenant_id = ur.tenant_id
            WHERE ur.tenant_id = #{tenantId}
              AND u.deleted = 0
              <choose>
                <when test="roleIds != null and !roleIds.isEmpty()">
                  AND ur.role_id IN
                  <foreach collection="roleIds" item="roleId" open="(" separator="," close=")">
                    #{roleId}
                  </foreach>
                </when>
                <otherwise>
                  AND 1 = 0
                </otherwise>
              </choose>
            </script>
            """)
    List<Long> selectReferencedRoleIds(@Param("tenantId") Long tenantId, @Param("roleIds") List<Long> roleIds);

    /**
     * 查询指定租户下用户已分配的有效角色主键列表。
     *
     * @param tenantId 租户主键
     * @param userId   用户主键
     * @return 角色主键列表
     */
    @Select("""
            SELECT ur.role_id
            FROM sys_user_role ur
            INNER JOIN sys_role r ON r.id = ur.role_id AND r.tenant_id = ur.tenant_id
            WHERE ur.tenant_id = #{tenantId}
              AND ur.user_id = #{userId}
              AND r.deleted = 0
            ORDER BY r.sort ASC, r.id ASC
            """)
    List<Long> selectRoleIdsByUserId(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 批量识别目标用户集合中持有内置超级管理员角色的用户主键列表（用于行保护置灰与越权拦截）。
     *
     * @param tenantId 租户主键
     * @param userIds  待识别的用户主键集合
     * @return 持有超级管理员角色的用户主键列表
     */
    @Select("""
            <script>
            SELECT DISTINCT ur.user_id
            FROM sys_user_role ur
            INNER JOIN sys_role r ON r.id = ur.role_id AND r.tenant_id = ur.tenant_id
            WHERE ur.tenant_id = #{tenantId}
              AND r.deleted = 0
              AND (r.id = 1 OR r.role_key = 'super_admin')
              <choose>
                <when test="userIds != null and !userIds.isEmpty()">
                  AND ur.user_id IN
                  <foreach collection="userIds" item="userId" open="(" separator="," close=")">
                    #{userId}
                  </foreach>
                </when>
                <otherwise>
                  AND 1 = 0
                </otherwise>
              </choose>
            </script>
            """)
    List<Long> selectSuperAdminUserIds(@Param("tenantId") Long tenantId, @Param("userIds") java.util.Collection<Long> userIds);

    /**
     * 按角色主键集合游标分批展开指定租户内正常启用且未删除角色关联的有效启用用户主键。
     *
     * @param page     MyBatis-Plus 分页对象（单批上限受全局 max-limit 约束）
     * @param tenantId 租户主键
     * @param status   启用状态编码
     * @param roleIds  角色主键集合
     * @param afterId  游标起始用户主键（为空从头扫描）
     * @return 去重且有序的有效用户主键分页切片
     */
    @Select("""
            <script>
            SELECT DISTINCT u.id
            FROM sys_user_role ur
            INNER JOIN sys_role r ON r.id = ur.role_id AND r.tenant_id = ur.tenant_id
            INNER JOIN sys_user u ON u.id = ur.user_id AND u.tenant_id = ur.tenant_id
            WHERE ur.tenant_id = #{tenantId}
              AND r.deleted = 0
              AND r.status = #{status}
              AND u.deleted = 0
              AND u.status = #{status}
              <choose>
                <when test="roleIds != null and !roleIds.isEmpty()">
                  AND ur.role_id IN
                  <foreach collection="roleIds" item="roleId" open="(" separator="," close=")">
                    #{roleId}
                  </foreach>
                </when>
                <otherwise>
                  AND 1 = 0
                </otherwise>
              </choose>
              <if test="afterId != null">
                AND u.id &gt; #{afterId}
              </if>
            ORDER BY u.id ASC
            </script>
            """)
    Page<Long> selectActiveUserIdsByRoleIdsAfter(
            Page<Long> page,
            @Param("tenantId") Long tenantId,
            @Param("status") Integer status,
            @Param("roleIds") Collection<Long> roleIds,
            @Param("afterId") Long afterId
    );
}
