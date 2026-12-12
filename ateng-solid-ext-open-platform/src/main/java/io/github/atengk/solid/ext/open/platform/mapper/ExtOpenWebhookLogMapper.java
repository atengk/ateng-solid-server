package io.github.atengk.solid.ext.open.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhookLog;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 开放平台出站 Webhook 投递台账与死信重试持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface ExtOpenWebhookLogMapper extends BaseMapper<ExtOpenWebhookLog> {

    /**
     * 以数据库 CAS 原子抢占到期退避重试任务或已超时滞留的 {@code RETRYING} 租约，防止多副本重复投递。
     *
     * @param id         投递日志主键
     * @param now        当前时间戳
     * @param leaseUntil 新独占租约过期时间
     * @return 受影响行数（返回 1 表示当前节点独占抢占成功）
     */
    @Update("""
            UPDATE ext_open_webhook_log
            SET delivery_status = 'RETRYING',
                lock_until = #{leaseUntil},
                update_time = #{now}
            WHERE id = #{id}
              AND (
                    (delivery_status = 'PENDING_RETRY' AND next_retry_time <= #{now})
                 OR (delivery_status = 'RETRYING' AND lock_until < #{now})
              )
            """)
    int claimForRetry(
            @Param("id") Long id,
            @Param("now") LocalDateTime now,
            @Param("leaseUntil") LocalDateTime leaseUntil
    );
}
