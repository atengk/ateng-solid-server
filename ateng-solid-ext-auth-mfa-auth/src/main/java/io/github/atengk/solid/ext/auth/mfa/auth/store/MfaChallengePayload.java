package io.github.atengk.solid.ext.auth.mfa.auth.store;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 登录二阶段 MFA 挑战服务端封存载荷。
 * <p>
 * 完整保存一阶段核验通过的标准化主体上下文及内核白名单筛选后的跨阶段恢复参数（如 {@code socialBindTicket}），
 * 严禁包含明文密码、图形验证码或已落库加密密钥。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "preservedExtras")
public class MfaChallengePayload implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 当前挑战所处阶段（常规核验或强制首绑）
     */
    private MfaChallengeStage stage;

    /**
     * 所属生效租户主键
     */
    private Long tenantId;

    /**
     * 所属租户业务编码
     */
    private String tenantCode;

    /**
     * 所属租户名称
     */
    private String tenantName;

    /**
     * 用户主键
     */
    private Long userId;

    /**
     * 归属部门主键（可为空）
     */
    private Long deptId;

    /**
     * 登录账号
     */
    private String username;

    /**
     * 用户昵称
     */
    private String nickname;

    /**
     * 登录账号体系标识（固定为 {@code admin} 等）
     */
    private String loginType;

    /**
     * 用户已授权角色编码集合（无角色时为空集合）
     */
    @Builder.Default
    private List<String> roles = Collections.emptyList();

    /**
     * 用户直接权限标识集合（无权限时为空集合）
     */
    @Builder.Default
    private List<String> permissions = Collections.emptyList();

    /**
     * 触发本挑战的一阶段主授权模式标识
     */
    private String primaryGrantType;

    /**
     * 一阶段校验通过并封存的登录终端类型（{@code WEB} 或 {@code DESKTOP}）
     */
    private String loginDevice;

    /**
     * 一阶段校验通过并封存的客户端持久终端指纹标识（可为空）
     */
    private String deviceId;

    /**
     * 允许在二阶段验证成功后安全还原供后置钩子消费的附加参数（默认为空映射）
     */
    @Builder.Default
    private Map<String, String> preservedExtras = Collections.emptyMap();
}
