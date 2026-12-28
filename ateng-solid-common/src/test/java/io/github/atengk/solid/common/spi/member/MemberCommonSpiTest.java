package io.github.atengk.solid.common.spi.member;

import io.github.atengk.solid.common.constant.SolidConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ateng-solid-common} 多端客户端请求头常量与会员注销阻断口 SPI 契约单元测试。
 *
 * @author Ateng
 * @since 2026-12-28
 */
class MemberCommonSpiTest {

    @Test
    @DisplayName("SolidConstants 应新增无冲突多端标识头常量并保留历史 X-Mp-App-Id")
    void shouldExposeConflictFreeMultiClientHeadersAndKeepLegacyHeader() {
        assertThat(SolidConstants.MP_APP_ID_HEADER_NAME).isEqualTo("X-Mp-App-Id");
        assertThat(SolidConstants.CLIENT_APP_ID_HEADER_NAME).isEqualTo("X-Client-App-Id");
        assertThat(SolidConstants.CLIENT_CHANNEL_HEADER_NAME).isEqualTo("X-Client-Channel");
        assertThat(SolidConstants.APP_PLATFORM_HEADER_NAME).isEqualTo("X-App-Platform");
        assertThat(SolidConstants.APP_VERSION_HEADER_NAME).isEqualTo("X-App-Version");
    }

    @Test
    @DisplayName("MemberDeletionBlockResult 应正确规范化放行与阻断状态并支持 Java 序列化")
    void shouldNormalizeAndSerializeDeletionBlockResult() throws Exception {
        MemberDeletionBlockResult allowed = MemberDeletionBlockResult.allowed();
        assertThat(allowed).isSameAs(MemberDeletionBlockResult.allowed());
        assertThat(allowed.blocked()).isFalse();
        assertThat(allowed.reason()).isNull();

        MemberDeletionBlockResult normalizedAllowed = new MemberDeletionBlockResult(false, "忽略原因");
        assertThat(normalizedAllowed.blocked()).isFalse();
        assertThat(normalizedAllowed.reason()).isNull();

        MemberDeletionBlockResult defaultBlocked = MemberDeletionBlockResult.blocked("   ");
        assertThat(defaultBlocked.blocked()).isTrue();
        assertThat(defaultBlocked.reason()).isEqualTo(MemberDeletionBlockResult.DEFAULT_BLOCK_REASON);

        MemberDeletionBlockResult customBlocked = MemberDeletionBlockResult.blocked("  存在待付款订单  ");
        assertThat(customBlocked.blocked()).isTrue();
        assertThat(customBlocked.reason()).isEqualTo("存在待付款订单");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
            oos.writeObject(customBlocked);
        }
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            MemberDeletionBlockResult deserialized = (MemberDeletionBlockResult) ois.readObject();
            assertThat(deserialized).isEqualTo(customBlocked);
        }
    }

    @Test
    @DisplayName("MemberAccountDeletionGuard 应支持 lambda 函数式契约实现")
    void shouldSupportFunctionalDeletionGuardContract() {
        MemberAccountDeletionGuard allowGuard = (tenantId, memberId) -> MemberDeletionBlockResult.allowed();
        MemberAccountDeletionGuard blockGuard = (tenantId, memberId) ->
                MemberDeletionBlockResult.blocked("租户 " + tenantId + " 存在在途售后");

        assertThat(allowGuard.checkCanDelete(2001L, 9001L).blocked()).isFalse();
        MemberDeletionBlockResult blocked = blockGuard.checkCanDelete(2001L, 9001L);
        assertThat(blocked.blocked()).isTrue();
        assertThat(blocked.reason()).isEqualTo("租户 2001 存在在途售后");
    }
}
