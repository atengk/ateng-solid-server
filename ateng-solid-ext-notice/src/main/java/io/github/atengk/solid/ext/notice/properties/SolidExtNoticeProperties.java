package io.github.atengk.solid.ext.notice.properties;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 通知公告与站内信扩展（{@code ext-notice}）强类型配置属性与启动期 Fail-Fast 范围校验。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@Slf4j
@ConfigurationProperties(prefix = "ateng.solid.ext.notice")
public class SolidExtNoticeProperties implements InitializingBean {

    private static final int MIN_TARGET_USERS = 1;
    private static final int MAX_TARGET_USERS_UPPER_BOUND = 50000;
    private static final int MIN_RECEIPT_BATCH_SIZE = 1;
    private static final int MAX_RECEIPT_BATCH_SIZE = 1000;
    private static final int MIN_INBOX_RECENT_LIMIT = 1;
    private static final int MAX_INBOX_RECENT_LIMIT = 50;
    private static final int MIN_BATCH_DELETE_SIZE = 1;
    private static final int MAX_BATCH_DELETE_SIZE = 100;

    /**
     * 是否启用通知公告与站内信扩展（默认 false，双层可选）
     */
    private boolean enabled = false;

    /**
     * 是否启用 SSE 实时触达子开关（默认 false，仅在 enabled=true 时允许生效）
     */
    private boolean realtimeEnabled = false;

    /**
     * 单次定向发送允许展开的最大正常在职用户数（默认 5000，允许范围 1~50000）
     */
    private int maxTargetUsers = 5000;

    /**
     * 定时发布扫描轮询间隔（默认 30s，需大于 0）
     */
    private Duration schedulePollInterval = Duration.ofSeconds(30);

    /**
     * 定向回执分批幂等预写批大小（默认 500，允许范围 1~1000）
     */
    private int receiptBatchSize = 500;

    /**
     * 顶栏最近通知抽屉默认最大返回条数（默认 8，允许范围 1~50）
     */
    private int inboxRecentLimit = 8;

    /**
     * 单次批量逻辑删除最大允许通知条数（默认 50，允许范围 1~100）
     */
    private int batchDeleteMaxSize = 50;

    /**
     * 启动期 Fail-Fast 校验通知扩展强类型配置边界。
     */
    @Override
    public void afterPropertiesSet() {
        validate();
    }

    /**
     * 执行完整配置约束校验（供启动回调与单元测试复用）。
     */
    public void validate() {
        if (maxTargetUsers < MIN_TARGET_USERS || maxTargetUsers > MAX_TARGET_USERS_UPPER_BOUND) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.notice.max-target-users 必须介于 1 与 50000 之间: " + maxTargetUsers
            );
        }
        if (schedulePollInterval == null || schedulePollInterval.isZero() || schedulePollInterval.isNegative()) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.notice.schedule-poll-interval 必须大于 0"
            );
        }
        if (receiptBatchSize < MIN_RECEIPT_BATCH_SIZE || receiptBatchSize > MAX_RECEIPT_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.notice.receipt-batch-size 必须介于 1 与 1000 之间: " + receiptBatchSize
            );
        }
        if (inboxRecentLimit < MIN_INBOX_RECENT_LIMIT || inboxRecentLimit > MAX_INBOX_RECENT_LIMIT) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.notice.inbox-recent-limit 必须介于 1 与 50 之间: " + inboxRecentLimit
            );
        }
        if (batchDeleteMaxSize < MIN_BATCH_DELETE_SIZE || batchDeleteMaxSize > MAX_BATCH_DELETE_SIZE) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.notice.batch-delete-max-size 必须介于 1 与 100 之间: " + batchDeleteMaxSize
            );
        }
        if (!enabled && realtimeEnabled) {
            log.warn("检测到 ateng.solid.ext.notice.enabled=false 且 realtime-enabled=true 异常组合，实时推送与 SSE 通道将保持 Fail-Closed 关闭态");
        }
    }
}
