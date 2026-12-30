package io.github.atengk.solid.common.spi.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.Map;

/**
 * 登录二阶段认证挑战评估上下文。
 * <p>
 * 仅向 {@link AuthChallengeEvaluator} 暴露已完成主凭据核验的主体摘要、授权模式及经内核白名单筛选后的跨阶段透传参数，
 * 严禁透传明文密码或一次性验证码等一阶段原始凭据。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuthChallengeContext implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 本次认证原始标准化指令
     */
    private AuthGrantCommand command;

    /**
     * 本次命中的管理端授权模式标识（例如 {@code password}、{@code social}）
     */
    private String grantType;

    /**
     * 当前授权处理器是否属于一阶段主登录入口
     */
    private boolean primaryLoginGrant;

    /**
     * 主凭据授权处理器核验通过后的标准化认证主体
     */
    private AuthenticatedPrincipal principal;

    /**
     * 一阶段主登录校验通过并归一后的终端设备类型（{@code WEB} 或 {@code DESKTOP}）
     */
    private String loginDevice;

    /**
     * 一阶段主登录校验通过的客户端持久终端指纹标识（可为空）
     */
    private String deviceId;

    /**
     * 经内核白名单筛选后允许跨阶段安全延续的只读附加参数（如 {@code socialBindTicket}，无参数时为空映射）
     */
    @Builder.Default
    private Map<String, String> preservedExtras = Collections.emptyMap();
}
