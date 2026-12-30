package io.github.atengk.solid.ext.workspace.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.workspace.entity.ExtWsTodo;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 个人三列待办看板持久层 Mapper，提供绕过 {@code @TableLogic} 的墓碑显式查询、LWW 更新、
 * 单语句墓碑推进及离职物理清理能力。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Mapper
public interface ExtWsTodoMapper extends BaseMapper<ExtWsTodo> {

    /**
     * 按归属租户、员工与客户端幂等键查询待办记录（绕过 {@code @TableLogic}，同时命中活跃行与墓碑）。
     *
     * @param tenantId    归属租户主键
     * @param ownerUserId 员工主键
     * @param clientUid   客户端幂等键
     * @return 命中记录或 {@code null}
     */
    @Select("""
            SELECT id, tenant_id, owner_user_id, client_uid, title, description, status, priority,
                   due_time, sort_order, completed_time, client_updated_at, sync_seq, deleted_at,
                   version, deleted, create_by, create_time, update_by, update_time
            FROM ext_ws_todo
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND client_uid = #{clientUid}
            """)
    ExtWsTodo selectIncludingDeletedByOwnerAndClientUid(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId,
            @Param("clientUid") String clientUid
    );

    /**
     * 按游标升序拉取当前用户的增量待办变更（显式绕过 {@code @TableLogic} 返回活跃行与删除墓碑）。
     *
     * @param tenantId    归属租户主键
     * @param ownerUserId 员工主键
     * @param cursor      已消费游标（严格大于）
     * @param limit       最大拉取条数
     * @return 按 {@code sync_seq} 升序排列的变更集合
     */
    @Select("""
            SELECT id, tenant_id, owner_user_id, client_uid, title, description, status, priority,
                   due_time, sort_order, completed_time, client_updated_at, sync_seq, deleted_at,
                   version, deleted, create_by, create_time, update_by, update_time
            FROM ext_ws_todo
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND sync_seq > #{cursor}
            ORDER BY sync_seq ASC
            LIMIT #{limit}
            """)
    List<ExtWsTodo> selectSyncChangesAfterSeq(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId,
            @Param("cursor") long cursor,
            @Param("limit") int limit
    );

    /**
     * 统计当前用户在归属租户下的活跃（未删除）待办数量，用于单用户配额护栏校验。
     *
     * @param tenantId    归属租户主键
     * @param ownerUserId 员工主键
     * @return 活跃待办条数
     */
    @Select("""
            SELECT COUNT(*)
            FROM ext_ws_todo
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND deleted = 0
            """)
    long countActiveByOwner(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId
    );

    /**
     * 按标题不区分大小写检索本人归属租户下未删待办（供全局聚合检索消费，已转义 LIKE 通配符）。
     *
     * @param tenantId         归属租户主键
     * @param ownerUserId      员工主键
     * @param lowerLikePattern 小写且经 {@code !} 转义的包含匹配模式
     * @param limit            最大返回条数
     * @return 按最近更新时间倒序排列的活跃待办列表
     */
    @Select("""
            SELECT id, tenant_id, owner_user_id, client_uid, title, status, priority, due_time,
                   sort_order, client_updated_at, sync_seq, version, create_time, update_time
            FROM ext_ws_todo
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND deleted = 0
              AND LOWER(title) LIKE #{lowerLikePattern} ESCAPE '!'
            ORDER BY update_time DESC, id DESC
            LIMIT #{limit}
            """)
    List<ExtWsTodo> searchActiveByTitle(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId,
            @Param("lowerLikePattern") String lowerLikePattern,
            @Param("limit") int limit
    );

    /**
     * 原子更新活跃待办内容并推进同步游标与版本号。
     *
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_ws_todo
            SET title = #{title},
                description = #{description,jdbcType=VARCHAR},
                status = #{status},
                priority = #{priority},
                due_time = #{dueTime,jdbcType=TIMESTAMP},
                sort_order = #{sortOrder},
                completed_time = #{completedTime,jdbcType=TIMESTAMP},
                client_updated_at = #{clientUpdatedAt},
                sync_seq = #{syncSeq},
                version = #{nextVersion},
                update_by = #{updateBy,jdbcType=VARCHAR},
                update_time = #{updateTime}
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND deleted = 0
              AND version = #{expectedVersion}
            """)
    int updateActiveWithVersion(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId,
            @Param("title") String title,
            @Param("description") String description,
            @Param("status") String status,
            @Param("priority") String priority,
            @Param("dueTime") LocalDateTime dueTime,
            @Param("sortOrder") Integer sortOrder,
            @Param("completedTime") LocalDateTime completedTime,
            @Param("clientUpdatedAt") LocalDateTime clientUpdatedAt,
            @Param("syncSeq") long syncSeq,
            @Param("expectedVersion") int expectedVersion,
            @Param("nextVersion") int nextVersion,
            @Param("updateBy") String updateBy,
            @Param("updateTime") LocalDateTime updateTime
    );

    /**
     * 原子推进活跃待办为同步删除墓碑（{@code deleted = id}），同步写入 {@code deleted_at}、新版本与新游标。
     *
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_ws_todo
            SET deleted = id,
                deleted_at = #{deletedAt},
                client_updated_at = #{clientUpdatedAt},
                sync_seq = #{syncSeq},
                version = #{nextVersion},
                update_by = #{updateBy,jdbcType=VARCHAR},
                update_time = #{updateTime}
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND deleted = 0
              AND version = #{expectedVersion}
            """)
    int logicalDeleteWithVersion(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId,
            @Param("deletedAt") LocalDateTime deletedAt,
            @Param("clientUpdatedAt") LocalDateTime clientUpdatedAt,
            @Param("syncSeq") long syncSeq,
            @Param("expectedVersion") int expectedVersion,
            @Param("nextVersion") int nextVersion,
            @Param("updateBy") String updateBy,
            @Param("updateTime") LocalDateTime updateTime
    );

    /**
     * 响应 {@code UserDeletedEvent} 物理清空离职用户在指定租户下的全部待办数据（含活跃行与墓碑行）。
     *
     * @param tenantId 归属租户主键
     * @param userIds  被删除员工主键集合（调用方保证非空）
     * @return 实际物理删除行数
     */
    @Delete("""
            <script>
            DELETE FROM ext_ws_todo
            WHERE tenant_id = #{tenantId}
              AND owner_user_id IN
              <foreach collection="userIds" item="uid" open="(" separator="," close=")">
                  #{uid}
              </foreach>
            </script>
            """)
    int physicalDeleteByOwnerUsers(
            @Param("tenantId") Long tenantId,
            @Param("userIds") List<Long> userIds
    );
}
