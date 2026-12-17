package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 知识库文档与摄取租约表 {@code ext_ai_kb_doc} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiKbDocMapper extends BaseMapper<ExtAiKbDoc> {

    /**
     * 原子 CAS 抢占文档异步摄取租约（仅允许 PENDING、FAILED 或租约已过期的 INDEXING 进入新一轮解析）。
     *
     * @param docId         文档主键
     * @param tenantId      所属租户主键
     * @param leaseOwner    当前节点实例标识
     * @param leaseExpireAt 租约过期时刻
     * @param now           当前时间
     * @return 影响行数（1 表示成功抢占，0 表示已被活跃节点抢先处理或文档已删）
     */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE ext_ai_kb_doc SET parse_status = 'INDEXING', lease_owner = #{leaseOwner}, "
            + "lease_expire_at = #{leaseExpireAt}, error_message = NULL, update_time = #{now} "
            + "WHERE id = #{docId} AND tenant_id = #{tenantId} AND deleted = 0 "
            + "AND (parse_status IN ('PENDING', 'FAILED') OR (parse_status = 'INDEXING' AND (lease_expire_at IS NULL OR lease_expire_at < #{now})))")
    int tryAcquireIndexingLease(
            @Param("docId") Long docId,
            @Param("tenantId") Long tenantId,
            @Param("leaseOwner") String leaseOwner,
            @Param("leaseExpireAt") LocalDateTime leaseExpireAt,
            @Param("now") LocalDateTime now
    );

    /**
     * 跨租户巡检查询已超出 5 分钟租约窗口仍卡在 {@code INDEXING} 的孤儿文档（限批防止大扫表）。
     *
     * @param now   当前参考时刻
     * @param limit 单批巡检上限
     * @return 超时未决文档列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_kb_doc WHERE parse_status = 'INDEXING' AND lease_expire_at IS NOT NULL "
            + "AND lease_expire_at < #{now} AND deleted = 0 ORDER BY lease_expire_at ASC LIMIT #{limit}")
    List<ExtAiKbDoc> selectExpiredIndexingDocs(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /**
     * 将租约已超时的单个孤儿文档 CAS 翻为 {@code FAILED}（绝不自动循环重跑）。
     *
     * @param docId        文档主键
     * @param tenantId     所属租户主键
     * @param now          当前时间
     * @param errorMessage 失败提示说明
     * @return 影响行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE ext_ai_kb_doc SET parse_status = 'FAILED', error_message = #{errorMessage}, "
            + "lease_owner = NULL, lease_expire_at = NULL, update_time = #{now} "
            + "WHERE id = #{docId} AND tenant_id = #{tenantId} AND deleted = 0 "
            + "AND parse_status = 'INDEXING' AND lease_expire_at IS NOT NULL AND lease_expire_at < #{now}")
    int markLeaseExpiredAsFailed(
            @Param("docId") Long docId,
            @Param("tenantId") Long tenantId,
            @Param("now") LocalDateTime now,
            @Param("errorMessage") String errorMessage
    );
}
