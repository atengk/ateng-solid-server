package io.github.atengk.solid.ext.job.local.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.github.atengk.boot.core.jackson.NumericLongSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 当前节点调度集群同步与异步日志健康状态视图对象。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobClusterStatusVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 当前集群节点标识
     */
    private String nodeId;

    /**
     * 当前应用级双层隔离命名空间
     */
    private String namespace;

    /**
     * 当前调度引擎全局默认生效时区标识
     */
    private String zone;

    /**
     * 是否开启集群互斥锁
     */
    private boolean clusterLockEnabled;

    /**
     * 当前生效的集群互斥锁驱动类型（LOCAL / REDIS / JDBC / CUSTOM / NONE）
     */
    private String clusterLockType;

    /**
     * 集群锁看门狗自动续期全局默认开关
     */
    private boolean clusterLockAutoRenew;

    /**
     * 是否开启集群同步广播
     */
    private boolean clusterSyncEnabled;

    /**
     * 当前集群同步驱动提供者名称（REDIS / NOOP）
     */
    private String clusterSyncProvider;

    /**
     * 集群同步频道或主题名称
     */
    private String clusterSyncTopic;

    /**
     * Worker 执行线程模式（AUTO / PLATFORM / VIRTUAL）
     */
    private String workerMode;

    /**
     * 当前正在 Worker 线程池中活跃执行中的任务数
     */
    private int activeExecutionCount;

    /**
     * 当前调度引擎已注册纳管的任务总数
     */
    private int registeredJobCount;

    /**
     * 异步日志队列当前待刷盘记录数
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private long asyncLogQueueSize;

    /**
     * 异步日志有界队列总容量
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private long asyncLogQueueCapacity;

    /**
     * 异步日志队列溢出累计丢弃条数
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private long asyncLogDroppedCount;
}
