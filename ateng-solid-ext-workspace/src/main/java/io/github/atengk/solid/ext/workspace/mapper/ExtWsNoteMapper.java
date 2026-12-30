package io.github.atengk.solid.ext.workspace.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.workspace.entity.ExtWsNote;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 个人 Markdown 便签持久层 Mapper，提供绕过 {@code @TableLogic} 的墓碑显式查询、原子乐观锁更新、
 * 单语句墓碑推进及离职物理清理能力。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Mapper
public interface ExtWsNoteMapper extends BaseMapper<ExtWsNote> {

    /**
     * 按归属租户、员工与客户端幂等键查询记录（绕过 {@code @TableLogic}，同时命中活跃行与删除墓碑）。
     *
     * @param tenantId    归属租户主键
     * @param ownerUserId 员工主键
     * @param clientUid   客户端幂等键
     * @return 命中记录或 {@code null}
     */
    @Select("""
            SELECT id, tenant_id, owner_user_id, client_uid, title, content, pinned, tags_json,
                   client_updated_at, sync_seq, deleted_at, version, deleted,
                   create_by, create_time, update_by, update_time
            FROM ext_ws_note
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND client_uid = #{clientUid}
            """)
    ExtWsNote selectIncludingDeletedByOwnerAndClientUid(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId,
            @Param("clientUid") String clientUid
    );

    /**
     * 按游标升序拉取当前用户的增量便签变更（显式绕过 {@code @TableLogic} 返回活跃行与删除墓碑）。
     *
     * @param tenantId    归属租户主键
     * @param ownerUserId 员工主键
     * @param cursor      已消费游标（严格大于）
     * @param limit       最大拉取条数
     * @return 按 {@code sync_seq} 升序排列的变更集合
     */
    @Select("""
            SELECT id, tenant_id, owner_user_id, client_uid, title, content, pinned, tags_json,
                   client_updated_at, sync_seq, deleted_at, version, deleted,
                   create_by, create_time, update_by, update_time
            FROM ext_ws_note
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND sync_seq > #{cursor}
            ORDER BY sync_seq ASC
            LIMIT #{limit}
            """)
    List<ExtWsNote> selectSyncChangesAfterSeq(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId,
            @Param("cursor") long cursor,
            @Param("limit") int limit
    );

    /**
     * 统计当前用户在归属租户下的活跃（未删除）便签数量，用于单用户配额护栏校验。
     *
     * @param tenantId    归属租户主键
     * @param ownerUserId 员工主键
     * @return 活跃便签条数
     */
    @Select("""
            SELECT COUNT(*)
            FROM ext_ws_note
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND deleted = 0
            """)
    long countActiveByOwner(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId
    );

    /**
     * 按标题不区分大小写检索本人归属租户下未删便签（供全局聚合检索消费，已转义 LIKE 通配符）。
     *
     * @param tenantId         归属租户主键
     * @param ownerUserId      员工主键
     * @param lowerLikePattern 小写且经 {@code !} 转义的包含匹配模式
     * @param limit            最大返回条数
     * @return 按最近更新时间倒序排列的活跃便签列表
     */
    @Select("""
            SELECT id, tenant_id, owner_user_id, client_uid, title, pinned, tags_json,
                   client_updated_at, sync_seq, version, create_time, update_time
            FROM ext_ws_note
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
              AND deleted = 0
              AND LOWER(title) LIKE #{lowerLikePattern} ESCAPE '!'
            ORDER BY update_time DESC, id DESC
            LIMIT #{limit}
            """)
    List<ExtWsNote> searchActiveByTitle(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId,
            @Param("lowerLikePattern") String lowerLikePattern,
            @Param("limit") int limit
    );

    /**
     * 在版本号严格匹配且未删除的前提下原子更新活跃便签并推进同步游标与版本号。
     *
     * @return 受影响行数（为 1 表示更新成功）
     */
    @Update("""
            UPDATE ext_ws_note
            SET title = #{title},
                content = #{content},
                pinned = #{pinned},
                tags_json = #{tagsJson,jdbcType=VARCHAR},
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
            @Param("content") String content,
            @Param("pinned") Integer pinned,
            @Param("tagsJson") String tagsJson,
            @Param("clientUpdatedAt") LocalDateTime clientUpdatedAt,
            @Param("syncSeq") long syncSeq,
            @Param("expectedVersion") int expectedVersion,
            @Param("nextVersion") int nextVersion,
            @Param("updateBy") String updateBy,
            @Param("updateTime") LocalDateTime updateTime
    );

    /**
     * 原子推进活跃便签为同步删除墓碑（{@code deleted = id}），同步写入 {@code deleted_at}、新版本与新游标。
     *
     * @return 受影响行数（为 1 表示墓碑落盘成功）
     */
    @Update("""
            UPDATE ext_ws_note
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
     * 响应 {@code UserDeletedEvent} 物理清空离职用户在指定租户下的全部便签数据（含活跃行与墓碑行）。
     *
     * @param tenantId 归属租户主键
     * @param userIds  被删除员工主键集合（调用方保证非空）
     * @return 实际物理删除行数
     */
    @Delete("""
            <script>
            DELETE FROM ext_ws_note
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
