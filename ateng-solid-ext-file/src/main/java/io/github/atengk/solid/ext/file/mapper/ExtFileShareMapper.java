package io.github.atengk.solid.ext.file.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.file.entity.ExtFileShare;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 受控文件外链分享持久层访问接口（含并发原子扣减与离职批量撤销语句）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Mapper
public interface ExtFileShareMapper extends BaseMapper<ExtFileShare> {

    /**
     * 在单条原子条件 SQL 内核验状态有效、未过期与未达上限后递增下载计数，彻底消除并发超发竞态。
     *
     * @param tenantId 归属租户主键
     * @param id       分享记录主键
     * @param now      当前时间
     * @return 更新行数（{@code 1} 表示成功扣减，{@code 0} 表示已超限或已失效）
     */
    @Update("""
            UPDATE ext_file_share
            SET download_count = download_count + 1, update_time = #{now}
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND status = 0
              AND (expire_time IS NULL OR expire_time > #{now})
              AND (max_downloads IS NULL OR download_count < max_downloads)
            """)
    int incrementDownloadCountAtomically(
            @Param("tenantId") Long tenantId,
            @Param("id") Long id,
            @Param("now") LocalDateTime now
    );

    /**
     * 批量撤销指定创建人名下全部仍处于生效态（{@code status = 0}）的外链分享（用于员工离职删人联动）。
     *
     * @param tenantId      归属租户主键
     * @param creatorUserId 创建人用户主键
     * @param now           撤销时间
     * @param operator      操作人标识
     * @return 实际撤销条数
     */
    @Update("""
            UPDATE ext_file_share
            SET status = 1, revoked_time = #{now}, update_by = #{operator}, update_time = #{now}
            WHERE tenant_id = #{tenantId}
              AND creator_user_id = #{creatorUserId}
              AND status = 0
            """)
    int revokeActiveSharesByCreator(
            @Param("tenantId") Long tenantId,
            @Param("creatorUserId") Long creatorUserId,
            @Param("now") LocalDateTime now,
            @Param("operator") String operator
    );
}
