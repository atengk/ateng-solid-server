package io.github.atengk.solid.ext.auditdiff.engine;

import cn.dev33.satoken.SaManager;
import io.github.atengk.boot.auditdiff.spi.AuditDiffOperatorProvider;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import org.springframework.util.StringUtils;

/**
 * 字段变更审计操作人解析器，桥接 {@link UserContextHolder} 与管理端 Sa-Token 会话快照解析账号、原始操作人与代理状态。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class SolidAuditDiffOperatorProvider implements AuditDiffOperatorProvider {

    @Override
    public String getOperatorUserId() {
        return UserContextHolder.getUserId();
    }

    @Override
    public String getOriginalUserId() {
        return UserContextHolder.getOriginalUserId();
    }

    @Override
    public boolean isRunAs() {
        return UserContextHolder.isRunAs();
    }

    @Override
    public String getOperatorUserName() {
        if (SaManager.getSaTokenContext().isValid()) {
            try {
                LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
                if (loginUser != null) {
                    if (StringUtils.hasText(loginUser.getUserAccount())) {
                        return loginUser.getUserAccount();
                    }
                    if (StringUtils.hasText(loginUser.getUserName())) {
                        return loginUser.getUserName();
                    }
                }
            } catch (RuntimeException ignored) {
                // 非管理端登录上下文时回退线程上下文用户标识
            }
        }
        return UserContextHolder.getUserId();
    }
}
