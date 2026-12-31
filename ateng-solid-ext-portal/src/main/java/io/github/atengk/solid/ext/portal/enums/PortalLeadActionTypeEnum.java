package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 门户商机留资只追加跟进时间线审计动作枚举。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalLeadActionTypeEnum {

    /**
     * 外部访客提交线索
     */
    CREATE("CREATE", "提交线索"),

    /**
     * 跟进状态变更
     */
    STATUS_CHANGE("STATUS_CHANGE", "状态变更"),

    /**
     * 指派或改派销售跟进人
     */
    ASSIGN("ASSIGN", "指派跟进人"),

    /**
     * 追加跟进备注
     */
    FOLLOW_NOTE("FOLLOW_NOTE", "跟进备注");

    private final String code;
    private final String label;
}
