package io.github.atengk.solid.ext.workspace.result;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 个人效率工作空间扩展（{@code ext-workspace}）独占业务错误码枚举（号段 {@code 130000 ~ 130999}），
 * 覆盖增量同步入参、批大小、个人配额、内容超限、实体动作校验、游标非法及通讯录/全局检索契约错误码。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum ExtWorkspaceResultCode implements IResultCode {

    /**
     * 同步请求参数非法（如缺失请求体、clientUid 非法、时间缺失或状态/优先级越界）
     */
    WORKSPACE_SYNC_REQUEST_INVALID(130001, "同步请求参数非法"),

    /**
     * 单次推送条目数超过最大批大小上限
     */
    WORKSPACE_SYNC_BATCH_LIMIT_EXCEEDED(130002, "单次推送条目数超过上限"),

    /**
     * 单用户个人便签、待办或文本片段数量超过配额上限
     */
    WORKSPACE_QUOTA_EXCEEDED(130003, "个人工作空间条目数已达配额上限"),

    /**
     * 正文、标题、描述、标签或快捷触发词超出长度或数量上限
     */
    WORKSPACE_CONTENT_LIMIT_EXCEEDED(130004, "内容或标签长度超过允许上限"),

    /**
     * 不支持的同步实体类型或动作类型
     */
    WORKSPACE_UNSUPPORTED_ENTITY_OR_ACTION(130005, "不支持的实体类型或同步动作"),

    /**
     * 增量拉取游标或分页上限参数非法（如负游标或非正分页大小）
     */
    WORKSPACE_SYNC_CURSOR_INVALID(130006, "同步游标或拉取数量参数非法"),

    /**
     * 同事不存在、已离职或不属于当前归属租户
     */
    WORKSPACE_COLLEAGUE_NOT_FOUND(130007, "目标同事不存在或已离职"),

    /**
     * 全局聚合检索关键词为空或超出允许长度
     */
    WORKSPACE_SEARCH_KEYWORD_INVALID(130008, "检索关键词不能为空且不可超长");

    private final Integer code;
    private final String msg;
}
