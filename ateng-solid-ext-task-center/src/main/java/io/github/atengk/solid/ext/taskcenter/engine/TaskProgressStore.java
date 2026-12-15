package io.github.atengk.solid.ext.taskcenter.engine;

import java.util.Collection;
import java.util.Map;

/**
 * 异步任务执行进度热缓存契约（隔离数据库低频刷库，支撑个人轮询与分页列表实时叠加展示）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface TaskProgressStore {

    /**
     * 写入或刷新任务热进度快照（TTL 15 分钟）。
     *
     * @param taskId   任务主键
     * @param snapshot 最新进度快照
     */
    void save(Long taskId, TaskProgressSnapshot snapshot);

    /**
     * 读取单任务最新热进度快照。
     *
     * @param taskId 任务主键
     * @return 快照或 {@code null}
     */
    TaskProgressSnapshot get(Long taskId);

    /**
     * 批量读取多任务最新热进度快照（防 N+1 列表查询）。
     *
     * @param taskIds 任务主键集合
     * @return 按任务主键索引的不可变快照映射
     */
    Map<Long, TaskProgressSnapshot> getBatch(Collection<Long> taskIds);

    /**
     * 清理终态任务的热进度缓存键。
     *
     * @param taskId 任务主键
     */
    void evict(Long taskId);
}
