package io.github.atengk.solid.ext.auth.mfa.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 管理台页头只读展示的全局 MFA 安全策略摘要视图对象。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MfaAdminPolicyVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 当前全局生效的强制绑定策略编码
     */
    private String enforcePolicy;

    /**
     * 豁免二阶段 MFA 挑战的一阶段主授权模式列表（无豁免时为空集合）
     */
    @Builder.Default
    private List<String> exemptGrantTypes = Collections.emptyList();
}
