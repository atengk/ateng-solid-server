package io.github.atengk.solid.ext.open.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhook;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 开放平台出站 Webhook 订阅端点持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface ExtOpenWebhookMapper extends BaseMapper<ExtOpenWebhook> {

    /**
     * 在端点处于 {@code CIRCUIT_OPEN} 熔断状态时原子递增静默跳过计数，避免落库刷爆日志表。
     *
     * @param id  Webhook 订阅端点主键
     * @param now 当前时间戳
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_open_webhook
            SET skipped_count = skipped_count + 1,
                last_skipped_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND deleted = 0
              AND status = 'CIRCUIT_OPEN'
            """)
    int incrementSkippedCount(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * 正式投递（含重试与人工重放）成功后原子清零连续失败计数并刷新最近投递时间。
     *
     * @param id  Webhook 订阅端点主键
     * @param now 当前时间戳
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_open_webhook
            SET consecutive_failures = 0,
                last_delivery_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND deleted = 0
            """)
    int recordFormalDeliverySuccess(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * 正式投递失败后原子递增连续失败计数并刷新最近投递时间。
     *
     * @param id  Webhook 订阅端点主键
     * @param now 当前时间戳
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_open_webhook
            SET consecutive_failures = consecutive_failures + 1,
                last_delivery_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND deleted = 0
            """)
    int incrementConsecutiveFailures(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * 当连续失败次数达到熔断阈值且端点仍为 {@code ACTIVE} 时原子 CAS 切换为 {@code CIRCUIT_OPEN}。
     *
     * @param id        Webhook 订阅端点主键
     * @param threshold 触发熔断的连续失败次数阈值
     * @param now       当前时间戳
     * @return 受影响行数（仅首次成功触发熔断时返回 1）
     */
    @Update("""
            UPDATE ext_open_webhook
            SET status = 'CIRCUIT_OPEN',
                circuit_opened_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND deleted = 0
              AND status = 'ACTIVE'
              AND consecutive_failures >= #{threshold}
            """)
    int tripCircuitBreakerIfThresholdReached(
            @Param("id") Long id,
            @Param("threshold") int threshold,
            @Param("now") LocalDateTime now
    );
}
