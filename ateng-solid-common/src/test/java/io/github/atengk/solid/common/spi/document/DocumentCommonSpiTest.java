package io.github.atengk.solid.common.spi.document;

import io.github.atengk.boot.core.enums.IBaseEnum;
import io.github.atengk.solid.common.autoconfigure.DocumentCommonAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ateng-solid-common} 文档服务口 SPI 契约、脱敏 {@code toString()} 与默认 {@code Noop} 降级装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class DocumentCommonSpiTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DocumentCommonAutoConfiguration.class));

    @Test
    @DisplayName("7 项正交文档领域枚举严禁实现 IBaseEnum 以避免污染内核系统枚举接口")
    void shouldNotImplementIBaseEnumForOrthogonalDocumentEnums() {
        List<Class<? extends Enum<?>>> docEnums = List.of(
                DocumentTemplateType.class,
                DocumentOperationType.class,
                DocumentRetentionPolicy.class,
                DocumentOutputFormat.class,
                DocumentWatermarkLayer.class,
                DocumentSealPositionMode.class,
                DocumentSealMatchMode.class
        );
        for (Class<? extends Enum<?>> enumClass : docEnums) {
            assertThat(IBaseEnum.class.isAssignableFrom(enumClass))
                    .as("文档枚举 %s 严禁实现 IBaseEnum", enumClass.getSimpleName())
                    .isFalse();
        }
    }

    @Test
    @DisplayName("全部枚举、配置、指令与结果契约均应支持 Java 序列化，且含口令/变量模型 toString 严禁泄漏明文")
    void shouldSerializeAllContractsAndRedactSensitiveToString() throws Exception {
        String ownerPwd = "owner-secret-123";
        String userPwd = "user-secret-456";
        String sourcePwd = "source-secret-789";
        String varSecret = "sensitive-var-secret";

        DocumentWatermarkSpec watermark = new DocumentWatermarkSpec(
                "内部机密 #{user.username}",
                1001L,
                DocumentWatermarkLayer.OVERLAY,
                0.25f,
                30f,
                16f,
                "#64748B",
                List.of(1, 2),
                List.of(3)
        );
        DocumentSealSpec seal = new DocumentSealSpec(
                2001L,
                DocumentSealPositionMode.KEYWORD,
                1,
                120f,
                240f,
                119f,
                119f,
                "甲方盖章",
                true,
                DocumentSealMatchMode.FIRST,
                10f,
                0f,
                List.of(1)
        );
        DocumentRedactAreaSpec redactArea = new DocumentRedactAreaSpec(1, 50f, 100f, 180f, 24f);
        DocumentRedactSpec redact = new DocumentRedactSpec(
                List.of("身份证号"),
                false,
                List.of(redactArea),
                true
        );
        DocumentSecuritySpec security = new DocumentSecuritySpec(
                ownerPwd,
                userPwd,
                true,
                false,
                false
        );
        DocumentGovernanceSpec governance = new DocumentGovernanceSpec(
                sourcePwd,
                true,
                redact,
                List.of(seal),
                watermark,
                security
        );
        byte[] sampleBytes = "%PDF-1.7 sample".getBytes(StandardCharsets.UTF_8);
        DocumentRenderCommand renderCmd = new DocumentRenderCommand(
                10L,
                100L,
                "zhangsan",
                "contract_std",
                Map.of("secretField", varSecret),
                Map.of("seal", 2001L),
                DocumentOutputFormat.PDF,
                governance,
                DocumentRetentionPolicy.STANDARD,
                true,
                false,
                "CONTRACT",
                "CT-001"
        );
        DocumentGovernCommand governCmd = new DocumentGovernCommand(
                10L,
                100L,
                "zhangsan",
                sampleBytes,
                "demo.pdf",
                governance,
                DocumentRetentionPolicy.PERMANENT,
                true,
                true,
                "GOVERN",
                "GV-001"
        );
        DocumentConvertCommand convertCmd = new DocumentConvertCommand(
                10L,
                100L,
                "zhangsan",
                sampleBytes,
                "demo.docx",
                governance,
                DocumentRetentionPolicy.TRIAL_TEMP,
                true,
                false,
                "CONVERT",
                "CV-001"
        );
        DocumentOperationResult result = new DocumentOperationResult(
                true,
                9001L,
                "DOC202612170001",
                "doc/artifact/standard/10/20261217/demo.pdf",
                "demo.pdf",
                "application/pdf",
                sampleBytes.length,
                "abc123sha256",
                2,
                DocumentRetentionPolicy.STANDARD,
                sampleBytes
        );

        for (Object sensitive : List.of(security, governance, renderCmd, governCmd, convertCmd, result)) {
            String text = sensitive.toString();
            assertThat(text)
                    .doesNotContain(ownerPwd)
                    .doesNotContain(userPwd)
                    .doesNotContain(sourcePwd)
                    .doesNotContain(varSecret);
        }

        List<Serializable> payloads = List.of(
                DocumentTemplateType.WORD_DOCX,
                DocumentOperationType.PDF_GOVERN,
                DocumentRetentionPolicy.PERMANENT,
                DocumentOutputFormat.PDF,
                DocumentWatermarkLayer.OVERLAY,
                DocumentSealPositionMode.CROSS_PAGE,
                DocumentSealMatchMode.ALL,
                watermark,
                seal,
                redactArea,
                redact,
                security,
                governance,
                renderCmd,
                governCmd,
                convertCmd,
                result
        );
        for (Serializable payload : payloads) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
                oos.writeObject(payload);
            }
            assertThat(out.toByteArray()).isNotEmpty();
        }
    }

    @Test
    @DisplayName("未注册自定义实现时默认装配 NoopSolidDocumentService，存在实现时自动让位")
    void shouldProvideNoopDocumentServiceByDefaultAndYieldToCustomImplementation() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(SolidDocumentService.class);
            SolidDocumentService service = context.getBean(SolidDocumentService.class);
            assertThat(service).isInstanceOf(NoopSolidDocumentService.class);
            assertThat(service.isEnabled()).isFalse();
            assertThat(service.isPdfConvertAvailable()).isFalse();
            assertThat(service.renderTemplate(null).available()).isFalse();
            assertThat(service.governPdf(null).available()).isFalse();
            assertThat(service.convertDocxToPdf(null).available()).isFalse();
        });

        contextRunner
                .withBean("customSolidDocumentService", SolidDocumentService.class, () -> new SolidDocumentService() {
                    @Override
                    public boolean isEnabled() {
                        return true;
                    }

                    @Override
                    public boolean isPdfConvertAvailable() {
                        return true;
                    }

                    @Override
                    public DocumentOperationResult renderTemplate(DocumentRenderCommand command) {
                        return DocumentOperationResult.unavailable();
                    }

                    @Override
                    public DocumentOperationResult governPdf(DocumentGovernCommand command) {
                        return DocumentOperationResult.unavailable();
                    }

                    @Override
                    public DocumentOperationResult convertDocxToPdf(DocumentConvertCommand command) {
                        return DocumentOperationResult.unavailable();
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(SolidDocumentService.class);
                    SolidDocumentService service = context.getBean(SolidDocumentService.class);
                    assertThat(service).isNotInstanceOf(NoopSolidDocumentService.class);
                    assertThat(service.isEnabled()).isTrue();
                    assertThat(service.isPdfConvertAvailable()).isTrue();
                });
    }
}
