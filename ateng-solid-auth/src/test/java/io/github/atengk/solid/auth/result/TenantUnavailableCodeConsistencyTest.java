package io.github.atengk.solid.auth.result;

import io.github.atengk.solid.common.constant.SolidConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SolidConstants} 与 {@link AuthResultCode#TENANT_UNAVAILABLE} 共享租户不可用错误码（{@code 101005}）双向一致性校验测试。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class TenantUnavailableCodeConsistencyTest {

    private static final int EXPECTED_CODE = 101005;
    private static final String EXPECTED_MSG = "所属租户不存在、已停用或已过期，请联系平台管理员";

    @Test
    @DisplayName("common 共享常量与 AuthResultCode.TENANT_UNAVAILABLE 必须在编码 101005 与文案上保持 100% 一致")
    void shouldMatch101005CodeAndMessageAcrossCommonAndAuth() {
        assertThat(SolidConstants.TENANT_UNAVAILABLE_CODE).isEqualTo(EXPECTED_CODE);
        assertThat(SolidConstants.TENANT_UNAVAILABLE_MSG).isEqualTo(EXPECTED_MSG);
        assertThat(AuthResultCode.TENANT_UNAVAILABLE.getCode())
                .isEqualTo(EXPECTED_CODE)
                .isEqualTo(SolidConstants.TENANT_UNAVAILABLE_CODE);
        assertThat(AuthResultCode.TENANT_UNAVAILABLE.getMsg())
                .isEqualTo(EXPECTED_MSG)
                .isEqualTo(SolidConstants.TENANT_UNAVAILABLE_MSG);
    }
}
