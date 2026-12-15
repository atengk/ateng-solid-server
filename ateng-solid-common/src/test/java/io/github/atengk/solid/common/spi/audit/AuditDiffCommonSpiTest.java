package io.github.atengk.solid.common.spi.audit;

import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.enums.IBaseEnum;
import io.github.atengk.boot.core.enums.SensitiveType;
import io.github.atengk.solid.common.autoconfigure.AuditDiffCommonAutoConfiguration;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-common} 字段级变更审计 SPI 契约、枚举隔离、序列化往返与 {@code Noop} 自动装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class AuditDiffCommonSpiTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AuditDiffCommonAutoConfiguration.class));

    @Test
    @DisplayName("标准 bizType 常量集合应当完整覆盖 10 项治理域且包内无 IBaseEnum 实现")
    void shouldExposeTenDistinctBizTypesWithoutIBaseEnum() {
        List<String> bizTypes = List.of(
                AuditDiffBizTypes.SYS_USER,
                AuditDiffBizTypes.SYS_ROLE,
                AuditDiffBizTypes.SYS_MENU,
                AuditDiffBizTypes.SYS_DEPT,
                AuditDiffBizTypes.SYS_POST,
                AuditDiffBizTypes.SYS_TENANT,
                AuditDiffBizTypes.SYS_TENANT_PACKAGE,
                AuditDiffBizTypes.SYS_CONFIG,
                AuditDiffBizTypes.SYS_DICT_TYPE,
                AuditDiffBizTypes.SYS_DICT_DATA
        );

        assertThat(bizTypes).containsExactly(
                "sys_user",
                "sys_role",
                "sys_menu",
                "sys_dept",
                "sys_post",
                "sys_tenant",
                "sys_tenant_package",
                "sys_config",
                "sys_dict_type",
                "sys_dict_data"
        );
        assertThat(bizTypes).doesNotHaveDuplicates().hasSize(10);

        for (Class<?> spiType : List.of(
                AuditDiffBizTypes.class,
                AuditDiffBizTypeProvider.class,
                AuditDiffLabeledValue.class,
                AuditDiffFieldSpec.class,
                AuditDiffCollectionSpec.class,
                AuditDiffCommand.class,
                AuditDiffService.class,
                NoopAuditDiffService.class
        )) {
            assertThat(IBaseEnum.class.isAssignableFrom(spiType)).isFalse();
        }
    }

    @Test
    @DisplayName("字段与集合描述、上报指令及 Builder 应当支持不可变归一化、日志防明文泄漏与二进制序列化往返")
    void shouldNormalizeSpecsPreventToStringLeakAndRoundTripSerialize() throws Exception {
        AuditDiffFieldSpec scalarSpec = AuditDiffFieldSpec.of("nickname", "昵称", "旧昵称", "新昵称", 1);
        AuditDiffFieldSpec displaySpec = AuditDiffFieldSpec.withDisplay(
                "deptId", "归属部门", 100L, 200L, "研发中心", "平台架构部", 2
        );
        AuditDiffFieldSpec sensitiveSpec = AuditDiffFieldSpec.sensitive(
                "phone", "手机号", "13800138000", "13900139000", SensitiveType.MOBILE_PHONE, 3
        );
        AuditDiffFieldSpec defaultSensitiveSpec = AuditDiffFieldSpec.sensitive(
                "remark", "备注", "old", "new", null, 4
        );
        AuditDiffFieldSpec encryptedSpec = AuditDiffFieldSpec.encrypted(
                "password", "登录密码", "mock-old-pwd", "mock-new-pwd", 5
        );
        AuditDiffFieldSpec enumSpec = AuditDiffFieldSpec.withEnum(
                "status", "状态", CommonStatusEnum.NORMAL.getCode(), CommonStatusEnum.DISABLED.getCode(),
                CommonStatusEnum.class, 6
        );
        AuditDiffFieldSpec dictSpec = AuditDiffFieldSpec.withDict(
                "gender", "性别", "1", "2", "sys_user_gender", 7
        );

        assertThat(defaultSensitiveSpec.sensitiveType()).isEqualTo(SensitiveType.NONE);
        assertThat(encryptedSpec.encrypted()).isTrue();
        assertThat(enumSpec.enumClass()).isEqualTo(CommonStatusEnum.class);
        assertThat(dictSpec.dictType()).isEqualTo("sys_user_gender");
        assertThat(displaySpec.oldDisplayValue()).isEqualTo("研发中心");
        assertThat(displaySpec.newDisplayValue()).isEqualTo("平台架构部");

        assertThat(sensitiveSpec.toString())
                .doesNotContain("13800138000", "13900139000")
                .contains("fieldName=phone", "hasOldValue=true", "hasNewValue=true", "sensitiveType=MOBILE_PHONE");
        assertThat(encryptedSpec.toString())
                .doesNotContain("mock-old-pwd", "mock-new-pwd")
                .contains("fieldName=password", "encrypted=true");
        assertThat(displaySpec.toString())
                .doesNotContain("研发中心", "平台架构部")
                .contains("hasOldDisplayValue=true", "hasNewDisplayValue=true");

        List<AuditDiffLabeledValue> mutableOldItems = new ArrayList<>();
        mutableOldItems.add(AuditDiffLabeledValue.of("1", "系统管理员"));
        mutableOldItems.add(null);
        List<AuditDiffLabeledValue> mutableNewItems = new ArrayList<>();
        mutableNewItems.add(AuditDiffLabeledValue.of("2", "审计专员"));

        AuditDiffCollectionSpec collectionSpec = AuditDiffCollectionSpec.of(
                "roleIds", "分配角色", mutableOldItems, mutableNewItems, 10
        );
        mutableOldItems.clear();
        mutableNewItems.clear();

        assertThat(collectionSpec.oldItems()).containsExactly(AuditDiffLabeledValue.of("1", "系统管理员"));
        assertThat(collectionSpec.newItems()).containsExactly(AuditDiffLabeledValue.of("2", "审计专员"));
        assertThatThrownBy(() -> collectionSpec.oldItems().add(null))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> collectionSpec.newItems().add(null))
                .isInstanceOf(UnsupportedOperationException.class);

        AuditDiffCollectionSpec emptyCollection = AuditDiffCollectionSpec.of("postIds", "岗位", null, null, 11);
        assertThat(emptyCollection.oldItems()).isEmpty();
        assertThat(emptyCollection.newItems()).isEmpty();

        List<AuditDiffFieldSpec> mutableFields = new ArrayList<>();
        mutableFields.add(scalarSpec);
        mutableFields.add(sensitiveSpec);
        mutableFields.add(null);
        List<AuditDiffCollectionSpec> mutableCollections = new ArrayList<>();
        mutableCollections.add(collectionSpec);
        mutableCollections.add(null);
        Map<String, Object> mutableExtra = new HashMap<>();
        mutableExtra.put("source", "mock-sensitive-extra-val");
        mutableExtra.put(null, "ignored");

        AuditDiffCommand command = new AuditDiffCommand(
                AuditDiffBizTypes.SYS_USER, "系统用户", "1001", "alice",
                OperateTypeEnum.UPDATE, 2001L, mutableFields, mutableCollections, mutableExtra
        );
        mutableFields.clear();
        mutableCollections.clear();
        mutableExtra.put("tamper", "leak");

        assertThat(command.fields()).containsExactly(scalarSpec, sensitiveSpec);
        assertThat(command.collections()).containsExactly(collectionSpec);
        assertThat(command.extra()).containsExactlyEntriesOf(Map.of("source", "mock-sensitive-extra-val"));
        assertThatThrownBy(() -> command.fields().add(null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> command.collections().add(null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> command.extra().put("k", "v")).isInstanceOf(UnsupportedOperationException.class);

        assertThat(command.toString())
                .doesNotContain("mock-sensitive-extra-val", "13800138000", "旧昵称")
                .contains("bizType=sys_user", "fieldCount=2", "collectionCount=1", "extraKeys=[source]");

        AuditDiffCommand nullNormalizedCommand = new AuditDiffCommand(
                AuditDiffBizTypes.SYS_ROLE, "系统角色", "20", "运营角色",
                OperateTypeEnum.INSERT, null, null, null, null
        );
        assertThat(nullNormalizedCommand.fields()).isEmpty();
        assertThat(nullNormalizedCommand.collections()).isEmpty();
        assertThat(nullNormalizedCommand.extra()).isEmpty();

        AuditDiffCommand builtCommand = AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_USER)
                .bizName("系统用户")
                .bizId("1001")
                .bizLabel("alice")
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(2001L)
                .addField(scalarSpec)
                .addField(encryptedSpec)
                .addField(enumSpec)
                .addField(dictSpec)
                .addField(null)
                .addCollection(collectionSpec)
                .addCollection(null)
                .putExtra("origin", "admin")
                .putExtra(null, "ignored")
                .build();
        assertThat(builtCommand.fields()).containsExactly(scalarSpec, encryptedSpec, enumSpec, dictSpec);
        assertThat(builtCommand.collections()).containsExactly(collectionSpec);
        assertThat(builtCommand.extra()).containsExactlyEntriesOf(Map.of("origin", "admin"));

        for (Serializable payload : List.of(
                AuditDiffLabeledValue.of("1", "系统管理员"),
                scalarSpec,
                displaySpec,
                sensitiveSpec,
                encryptedSpec,
                enumSpec,
                dictSpec,
                collectionSpec,
                command,
                builtCommand
        )) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
                oos.writeObject(payload);
            }
            try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(out.toByteArray()))) {
                assertThat(ois.readObject()).isEqualTo(payload);
            }
        }
    }

    @Test
    @DisplayName("未装配扩展实现时默认注册 NoopAuditDiffService 且零副作用，自定义实现自动接管")
    void shouldRegisterNoopServiceByDefaultAndYieldToCustomImplementation() {
        AuditDiffCommand sampleCommand = AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_CONFIG)
                .bizName("系统参数")
                .bizId("3001")
                .bizLabel("sys.demo.flag")
                .operateType(OperateTypeEnum.UPDATE)
                .addField(AuditDiffFieldSpec.of("configValue", "参数键值", "false", "true", 1))
                .build();

        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AuditDiffService.class);
            AuditDiffService service = context.getBean(AuditDiffService.class);
            assertThat(service).isInstanceOf(NoopAuditDiffService.class);
            assertThat(service.isEnabled()).isFalse();
            assertThatCode(() -> {
                service.record(sampleCommand);
                service.record(null);
                service.recordObjectDiff(
                        AuditDiffBizTypes.SYS_CONFIG, "系统参数", "3001", "sys.demo.flag",
                        OperateTypeEnum.UPDATE, Map.of("v", "false"), Map.of("v", "true"), null
                );
            }).doesNotThrowAnyException();
        });

        AtomicReference<AuditDiffCommand> captured = new AtomicReference<>();
        contextRunner
                .withBean("customAuditDiffService", AuditDiffService.class, () -> new AuditDiffService() {
                    @Override
                    public boolean isEnabled() {
                        return true;
                    }

                    @Override
                    public void record(AuditDiffCommand cmd) {
                        captured.set(cmd);
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditDiffService.class);
                    AuditDiffService service = context.getBean(AuditDiffService.class);
                    assertThat(service).isNotInstanceOf(NoopAuditDiffService.class);
                    assertThat(service.isEnabled()).isTrue();
                    service.record(sampleCommand);
                    assertThat(captured.get()).isEqualTo(sampleCommand);
                });
    }

    @Test
    @DisplayName("AuditDiffBizTypeProvider 函数式扩展点应当正常提供自定义业务类型映射")
    void shouldSupportFunctionalBizTypeProvider() {
        AuditDiffBizTypeProvider provider = () -> {
            Map<String, String> customTypes = new LinkedHashMap<>();
            customTypes.put("biz_order", "销售订单");
            customTypes.put("biz_contract", "框架合同");
            return customTypes;
        };

        assertThat(provider.getBizTypes())
                .containsExactly(
                        Map.entry("biz_order", "销售订单"),
                        Map.entry("biz_contract", "框架合同")
                );
    }
}
