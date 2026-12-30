package io.github.atengk.solid.ext.workspace.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.workspace.entity.ExtWsSyncCursor;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 个人单调同步游标表（{@code ext_ws_sync_cursor}）持久层 Mapper，
 * 提供用户级悲观行锁（{@code FOR UPDATE}）、游标写回及离职物理清理能力。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Mapper
public interface ExtWsSyncCursorMapper extends BaseMapper<ExtWsSyncCursor> {

    /**
     * 无锁查询当前用户在归属租户下的最新游标行（未写入过时返回 {@code null}）。
     *
     * @param tenantId    归属租户主键
     * @param ownerUserId 员工主键
     * @return 游标记录或 {@code null}
     */
    @Select("""
            SELECT id, tenant_id, owner_user_id, last_seq,
                   create_by, create_time, update_by, update_time
            FROM ext_ws_sync_cursor
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
            """)
    ExtWsSyncCursor selectByOwner(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId
    );

    /**
     * 在推送事务内按用户级悲观行锁查询游标记录，确保同一用户的 3 张业务表变更严格串行并分配无间隙单调 {@code sync_seq}。
     *
     * @param tenantId    归属租户主键
     * @param ownerUserId 员工主键
     * @return 已加行锁的游标记录或 {@code null}
     */
    @Select("""
            SELECT id, tenant_id, owner_user_id, last_seq,
                   create_by, create_time, update_by, update_time
            FROM ext_ws_sync_cursor
            WHERE tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
            FOR UPDATE
            """)
    ExtWsSyncCursor selectForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId
    );

    /**
     * 写回当前用户事务内最新推进的单调游标值。
     *
     * @param id          游标主键
     * @param tenantId    归属租户主键
     * @param ownerUserId 员工主键
     * @param lastSeq     新游标序号
     * @param updateBy    修改人
     * @param updateTime  修改时间
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_ws_sync_cursor
            SET last_seq = #{lastSeq},
                update_by = #{updateBy,jdbcType=VARCHAR},
                update_time = #{updateTime}
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND owner_user_id = #{ownerUserId}
            """)
    int updateLastSeq(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("ownerUserId") Long ownerUserId,
            @Param("lastSeq") long lastSeq,
            @Param("updateBy") String updateBy,
            @Param("updateTime") LocalDateTime updateTime
    );

    /**
     * 响应 {@code UserDeletedEvent} 物理清空离职用户在指定租户下的同步游标记录。
     *
     * @param tenantId 归属租户主键
     * @param userIds  被删除员工主键集合（调用方保证非空）
     * @return 实际物理删除行数
     */
    @Delete("""
            <script>
            DELETE FROM ext_ws_sync_cursor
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
