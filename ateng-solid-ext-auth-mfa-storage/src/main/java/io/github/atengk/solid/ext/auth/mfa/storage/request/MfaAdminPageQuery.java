package io.github.atengk.solid.ext.auth.mfa.storage.request;

import io.github.atengk.boot.core.model.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.io.Serial;

/**
 * 管理台已启用 MFA 用户台账分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class MfaAdminPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 可选登录账号或用户昵称模糊筛选关键字
     */
    private String keyword;
}
