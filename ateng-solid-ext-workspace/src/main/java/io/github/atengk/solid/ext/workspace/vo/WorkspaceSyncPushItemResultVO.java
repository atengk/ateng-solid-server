package io.github.atengk.solid.ext.workspace.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 批量推送（{@code POST /admin/ext/workspace/sync/push}）中单条变更的独立仲裁结果视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspaceSyncPushItemResultVO {

    /**
     * 客户端离线幂等键
     */
    private String clientUid;

    /**
     * 实体类型（{@code NOTE} / {@code TODO} / {@code SNIPPET}，未知输入时原样回传）
     */
    private String entityType;

    /**
     * 单条仲裁状态（{@code APPLIED} / {@code CONFLICT} / {@code STALE_IGNORED} / {@code REJECTED}）
     */
    private String status;

    /**
     * 拒收时的业务错误码（仅 {@code REJECTED} 时非空）
     */
    private Integer errorCode;

    /**
     * 拒收或冲突说明信息（正常提交时为空）
     */
    private String errorMessage;

    /**
     * 服务端 64 位雪花主键（成功落库、冲突或过期忽略时非空）
     */
    private Long id;

    /**
     * 服务端最新版本号
     */
    private Integer version;

    /**
     * 服务端分配或既有的同步游标序号
     */
    private Long syncSeq;

    /**
     * 服务端当前记录是否处于已删除墓碑态
     */
    private Boolean serverDeleted;

    /**
     * 远端最新快照（{@code CONFLICT} 与 {@code STALE_IGNORED} 时必返，供客户端生成冲突副本或刷新本地视图）
     */
    private WorkspaceSyncChangeVO serverRecord;
}
