package io.github.atengk.solid.ext.portal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.portal.entity.ExtPortalDownload;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 门户公开资料下载台账表数据访问接口（预置原子下载量增量回库方法供异步计数引擎复用）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
public interface ExtPortalDownloadMapper extends BaseMapper<ExtPortalDownload> {

    /**
     * 原子累加公开资料下载次数（供异步计数刷库引擎每 60 秒批量回写）。
     *
     * @param id       资料主键
     * @param tenantId 归属租户主键
     * @param delta    增量下载次数（正整数）
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_portal_download
            SET download_count = COALESCE(download_count, 0) + #{delta}
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND deleted = 0
            """)
    int incrementDownloadCount(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("delta") long delta
    );
}
