package io.github.atengk.solid.ext.auditdiff.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.auditdiff.enums.DiffChangeType;
import io.github.atengk.boot.auditdiff.enums.DiffProtectionMode;
import io.github.atengk.boot.auditdiff.model.AuditDiffItem;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auditdiff.enums.ExtAuditDiffResultCode;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffItemVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AuditDiffItemAssembler} 集合增删芯片归并与 {@code ENCRYPTED}/{@code REDACTED} 纵深置空单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class AuditDiffItemAssemblerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AuditDiffItemAssembler assembler = new AuditDiffItemAssembler(objectMapper);

    @Test
    @DisplayName("详情出参应当按路径归并多条集合增删芯片，并强制置空 ENCRYPTED 与 REDACTED 原始值")
    void shouldGroupCollectionChipsAndClearProtectedRawValues() throws Exception {
        List<AuditDiffItem> persistedItems = List.of(
                AuditDiffItem.builder()
                        .fieldPath("nickname").fieldName("nickname").fieldLabel("用户昵称")
                        .changeType(DiffChangeType.MODIFIED)
                        .oldRawValue("张三").newRawValue("李四")
                        .oldDisplayValue("张三").newDisplayValue("李四")
                        .protectionMode(DiffProtectionMode.NONE).order(1).build(),
                AuditDiffItem.builder()
                        .fieldPath("phone").fieldName("phone").fieldLabel("手机号码")
                        .changeType(DiffChangeType.MODIFIED)
                        .oldRawValue("138****0000").newRawValue("139****0000")
                        .oldDisplayValue("138****0000").newDisplayValue("139****0000")
                        .protectionMode(DiffProtectionMode.MASKED).order(2).build(),
                AuditDiffItem.builder()
                        .fieldPath("password").fieldName("password").fieldLabel("登录密码")
                        .changeType(DiffChangeType.MODIFIED)
                        .oldRawValue("***[ENCRYPTED_CHANGED]").newRawValue("***[ENCRYPTED_CHANGED]")
                        .oldDisplayValue("***[ENCRYPTED_CHANGED]").newDisplayValue("***[ENCRYPTED_CHANGED]")
                        .protectionMode(DiffProtectionMode.ENCRYPTED).order(3).build(),
                AuditDiffItem.builder()
                        .fieldPath("configValue").fieldName("configValue").fieldLabel("参数键值")
                        .changeType(DiffChangeType.MODIFIED)
                        .oldRawValue("***[PROTECTED]").newRawValue("***[PROTECTED]")
                        .oldDisplayValue("***[PROTECTED]").newDisplayValue("***[PROTECTED]")
                        .protectionMode(DiffProtectionMode.REDACTED).order(4).build(),
                AuditDiffItem.builder()
                        .fieldPath("roleIds").fieldName("roleIds").fieldLabel("分配角色")
                        .changeType(DiffChangeType.ADDED)
                        .newRawValue("2").newDisplayValue("审计专员")
                        .protectionMode(DiffProtectionMode.NONE).order(5).build(),
                AuditDiffItem.builder()
                        .fieldPath("roleIds").fieldName("roleIds").fieldLabel("分配角色")
                        .changeType(DiffChangeType.REMOVED)
                        .oldRawValue("1").oldDisplayValue("系统管理员")
                        .protectionMode(DiffProtectionMode.NONE).order(5).build()
        );

        String json = objectMapper.writeValueAsString(persistedItems);
        List<AuditDiffItemVO> result = assembler.parseAndAssemble(json);

        assertThat(result).hasSize(5);

        AuditDiffItemVO nicknameVo = result.get(0);
        assertThat(nicknameVo.isMasked()).isFalse();
        assertThat(nicknameVo.getOldRawValue()).isEqualTo("张三");
        assertThat(nicknameVo.getNewRawValue()).isEqualTo("李四");

        AuditDiffItemVO phoneVo = result.get(1);
        assertThat(phoneVo.isMasked()).isTrue();
        assertThat(phoneVo.getProtectionMode()).isEqualTo("MASKED");
        assertThat(phoneVo.getOldRawValue()).isEqualTo("138****0000");

        AuditDiffItemVO pwdVo = result.get(2);
        assertThat(pwdVo.isMasked()).isTrue();
        assertThat(pwdVo.getProtectionMode()).isEqualTo("ENCRYPTED");
        assertThat(pwdVo.getOldRawValue()).isNull();
        assertThat(pwdVo.getNewRawValue()).isNull();
        assertThat(pwdVo.getNewDisplayValue()).isEqualTo("***[ENCRYPTED_CHANGED]");

        AuditDiffItemVO redactedVo = result.get(3);
        assertThat(redactedVo.isMasked()).isTrue();
        assertThat(redactedVo.getProtectionMode()).isEqualTo("REDACTED");
        assertThat(redactedVo.getOldRawValue()).isNull();
        assertThat(redactedVo.getNewRawValue()).isNull();
        assertThat(redactedVo.getNewDisplayValue()).isEqualTo("***[PROTECTED]");

        AuditDiffItemVO rolesVo = result.get(4);
        assertThat(rolesVo.getFieldPath()).isEqualTo("roleIds");
        assertThat(rolesVo.getChangeType()).isEqualTo("MODIFIED");
        assertThat(rolesVo.getAddedItems()).containsExactly("审计专员");
        assertThat(rolesVo.getRemovedItems()).containsExactly("系统管理员");
        assertThat(rolesVo.getOldRawValue()).isNull();
        assertThat(rolesVo.getNewDisplayValue()).isNull();
    }

    @Test
    @DisplayName("明细 JSON 损坏时应当抛出 121006 业务异常")
    void shouldThrow121006WhenJsonCorrupted() {
        assertThatThrownBy(() -> assembler.parseAndAssemble("{corrupted-json"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuditDiffResultCode.AUDIT_DIFF_DESERIALIZE_FAILED.getCode()));
    }
}
