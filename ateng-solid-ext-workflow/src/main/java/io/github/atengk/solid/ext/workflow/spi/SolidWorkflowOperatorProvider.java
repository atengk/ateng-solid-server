package io.github.atengk.solid.ext.workflow.spi;

import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.workflow.spi.WorkflowOperatorProvider;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowExecutionContextHolder;

/**
 * {@code ext-workflow} 操作人上下文提供者 SPI 实现，
 * 优先读取 {@link WorkflowExecutionContextHolder} 显式注入的操作人主键，
 * 否则在 Web 请求期间安全读取 {@code admin} 会话登录用户主键。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class SolidWorkflowOperatorProvider implements WorkflowOperatorProvider {

    @Override
    public String getOperatorId() {
        Long explicitOperatorId = WorkflowExecutionContextHolder.getOperatorUserId();
        if (explicitOperatorId != null) {
            return String.valueOf(explicitOperatorId);
        }
        try {
            LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
            if (loginUser == null) {
                return null;
            }
            Long userId = WorkflowContextSupport.parsePositiveLong(loginUser.getUserId());
            return userId != null ? String.valueOf(userId) : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
