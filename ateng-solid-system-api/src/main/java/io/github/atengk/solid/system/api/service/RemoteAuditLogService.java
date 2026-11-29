package io.github.atengk.solid.system.api.service;

import io.github.atengk.solid.system.api.command.LoginAuditCommand;
import io.github.atengk.solid.system.api.command.OperateAuditCommand;

/**
 * 审计日志跨模块远程落库服务契约。
 *
 * @author Ateng
 * @since 2026-11-25
 */
public interface RemoteAuditLogService {

    /**
     * 幂等写入登录/登出审计日志，并在登录成功且存在用户主键时同步刷新用户最近登录 IP 与时间。
     *
     * @param cmd 登录审计持久化指令，不可为 {@code null}
     */
    void recordLoginAudit(LoginAuditCommand cmd);

    /**
     * 幂等写入操作审计日志（包含脱离上下文真实用户名回查、字段截断与错误脱敏）；空指令静默忽略，写库异常在服务端内部吞并记日志且不阻断主业务。
     *
     * @param cmd 操作审计持久化指令（可为 {@code null}）
     */
    void recordOperateLog(OperateAuditCommand cmd);
}
