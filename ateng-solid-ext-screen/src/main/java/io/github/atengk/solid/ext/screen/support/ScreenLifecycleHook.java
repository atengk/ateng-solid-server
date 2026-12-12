package io.github.atengk.solid.ext.screen.support;

import io.github.atengk.solid.ext.screen.entity.ExtScreen;

import java.util.List;

/**
 * 大屏生命周期与实时通道协同钩子接口，用于在草稿保存、发布、下线与级联删除时驱动在线会话清理与事件通知。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface ScreenLifecycleHook {

    /**
     * 草稿画布保存成功后触发（供刷新设计态实时预览）。
     *
     * @param screen 最新持久化的大屏实体
     */
    default void onDraftSaved(ExtScreen screen) {
    }

    /**
     * 大屏发布或重新发布成功后触发（供通知在线订阅者平滑重载画布并更新采样计划）。
     *
     * @param screen 最新发布的大屏实体
     */
    default void onPublished(ExtScreen screen) {
    }

    /**
     * 大屏下线后触发（供驱逐分享访问令牌、踢断在线投屏会话并广播下线事件）。
     *
     * @param screen 下线后的大屏实体
     */
    default void onOffline(ExtScreen screen) {
    }

    /**
     * 大屏逻辑删除（含关联分享级联软删）成功后触发。
     *
     * @param screen           被删除的大屏实体
     * @param affectedShareIds 级联软删的分享主键集合
     */
    default void onDeleted(ExtScreen screen, List<Long> affectedShareIds) {
    }

    /**
     * 查询指定大屏运行模式的集群实时在线观众数（未接入实时通道时返回 {@code 0}）。
     *
     * @param tenantId 租户主键
     * @param screenId 大屏主键
     * @param mode     运行模式（{@code published} 或 {@code draft}）
     * @return 在线连接数量
     */
    default long countOnlineViewers(Long tenantId, Long screenId, String mode) {
        return 0L;
    }
}
