package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.document.pdf.PdfTemplate;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.storage.driver.StorageDriver;
import io.github.atengk.boot.storage.model.PrefixCleanupResult;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.storage.template.StorageTemplate;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.common.spi.task.AsyncTaskSubmitCommand;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskSubmitter;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.mapper.ExtDocRecordMapper;
import io.github.atengk.solid.ext.document.mapper.ExtDocTemplateMapper;
import io.github.atengk.solid.ext.document.scheduler.DocumentCleanupScheduler;
import io.github.atengk.solid.ext.document.support.DocumentObjectKeySupport;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysRoleMenu;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.entity.SysUserRole;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-document} 端到端全链路集成测试（H2 MySQL / PostgreSQL 双库方言）：
 * 覆盖 {@code LOOP_ROW}/{@code FLOATING_SEAL} 渲染、SSRF {@code 124005}、嵌入式 Mock Gotenberg（含 302 与超体积 {@code 124017}）、
 * 大 PDF 三模上传一步原子消费、6 步安全治理管道、独立去密与二次治理、同步/异步批量（含口令拦截 {@code 124019}）、
 * 跨人隔离（{@code 124020}/{@code 124022}）与 {@code 03:55} 三阶段正交清理（{@code 124021} 与 {@code PERMANENT} 免疫）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtDocumentRenderGovernAndCleanupIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final int TEST_MAX_PDF_BYTES = 1_048_576;
    private static final List<Long> ALL_DOC_MENUS = List.of(
            63000L, 63001L, 63002L, 63003L, 63004L, 63005L, 63006L,
            63007L, 63008L, 63009L, 63010L, 63011L, 63012L
    );
    private static final List<Long> LIMITED_DOC_MENUS = List.of(
            63000L, 63001L, 63003L, 63004L, 63007L, 63008L, 63009L
    );
    private static final List<Long> LIST_ALL_NO_DOWNLOAD_DOC_MENUS = List.of(
            63000L, 63009L, 63010L
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @ParameterizedTest(name = "全链路集成双库方言：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("贯通模板套打、Mock Gotenberg 异常防御、大 PDF 上传治理去密、批量路由、隔离与 03:55 正交清理")
    void shouldExecuteFullDocumentRenderGovernAndCleanupLifecycle(String mode) throws Exception {
        byte[] validPdf = createMinimalPdf(2);
        AtomicReference<String> gotenbergMode = new AtomicReference<>("VALID");
        HttpServer mockGotenberg = startMockGotenberg(validPdf, gotenbergMode);
        try {
            String dbUrl = "jdbc:h2:mem:ext_doc_e2e_" + mode + "_" + System.nanoTime()
                    + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
            String gotenbergUrl = "http://127.0.0.1:" + mockGotenberg.getAddress().getPort();

            try (ConfigurableApplicationContext ctx = startContext(dbUrl, gotenbergUrl)) {
                MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
                ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
                InMemoryStorageState storage = ctx.getBean(InMemoryStorageState.class);
                CapturingAsyncSubmitter asyncSubmitter = ctx.getBean(CapturingAsyncSubmitter.class);
                ExtDocRecordMapper recordMapper = ctx.getBean(ExtDocRecordMapper.class);
                DocumentCleanupScheduler cleanupScheduler = ctx.getBean(DocumentCleanupScheduler.class);

                seedTenantAndUsers(ctx);
                String userAToken = Spec4TestFixtures.loginAndGetToken(
                        mockMvc, mapper, "docflow", "usera", "Ateng@Doc2026"
                );
                String userBToken = Spec4TestFixtures.loginAndGetToken(
                        mockMvc, mapper, "docflow", "userb", "Ateng@Doc2026"
                );
                String auditorToken = Spec4TestFixtures.loginAndGetToken(
                        mockMvc, mapper, "docflow", "auditor", "Ateng@Doc2026"
                );

                // 1. 探测 Gotenberg 可用状态
                mockMvc.perform(get("/admin/ext/document/capabilities")
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.pdfConvertAvailable").value(true));

                // 2. 上传印章与 Word 模板（配置 LOOP_ROW + FLOATING_SEAL），验证渲染、SSRF 124005 与 Gotenberg 124017
                long sealId = uploadPublicSeal(mockMvc, mapper, userAToken);
                long tplId = uploadWordTemplateAndConfigureSchema(mockMvc, mapper, userAToken);

                String ssrfPayload = mapper.writeValueAsString(Map.of(
                        "variables", Map.of("title", "合同", "seal", "https://evil.example/seal.png"),
                        "outputFormat", "ORIGINAL"
                ));
                mockMvc.perform(post("/admin/ext/document/templates/{id}/render", tplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(ssrfPayload)
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID.getCode()));

                String validDocxRenderPayload = mapper.writeValueAsString(Map.of(
                        "variables", Map.of(
                                "title", "2026年度技术服务合同",
                                "items", List.of(Map.of("name", "模块A"), Map.of("name", "模块B")),
                                "userPassword", "should-strip-from-snapshot"
                        ),
                        "sealBindings", Map.of("seal", sealId),
                        "outputFormat", "ORIGINAL",
                        "trial", true
                ));
                MvcResult renderDocxRes = mockMvc.perform(post("/admin/ext/document/templates/{id}/render", tplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validDocxRenderPayload)
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.retentionPolicy").value("TRIAL_TEMP"))
                        .andReturn();
                long trialRecordId = mapper.readTree(renderDocxRes.getResponse().getContentAsString())
                        .path("data").path("recordId").asLong();
                ExtDocRecord trialRecord = TenantContextHolder.runWithoutTenant(
                        () -> recordMapper.selectById(trialRecordId)
                );
                assertThat(trialRecord.getParamsSnapshotJson()).doesNotContain("should-strip-from-snapshot");

                String pdfRenderPayload = mapper.writeValueAsString(Map.of(
                        "variables", Map.of("title", "PDF转化合同"),
                        "sealBindings", Map.of("seal", sealId),
                        "outputFormat", "PDF",
                        "governance", Map.of(
                                "watermark", Map.of("text", "内部机密 {{userName}}"),
                                "security", Map.of("ownerPassword", "Own@2026", "userPassword", "Usr@2026")
                        ),
                        "retentionPolicy", "STANDARD"
                ));
                MvcResult renderPdfRes = mockMvc.perform(post("/admin/ext/document/templates/{id}/render", tplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(pdfRenderPayload)
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.contentType").value("application/pdf"))
                        .andReturn();
                long governedFromTplId = mapper.readTree(renderPdfRes.getResponse().getContentAsString())
                        .path("data").path("recordId").asLong();
                ExtDocRecord pdfTplRecord = TenantContextHolder.runWithoutTenant(
                        () -> recordMapper.selectById(governedFromTplId)
                );
                byte[] encryptedTplPdf = storage.get(pdfTplRecord.getArtifactObjectKey());
                assertThat(PdfTemplate.of().isEncrypted(encryptedTplPdf)).isTrue();
                assertThat(pdfTplRecord.getParamsSnapshotJson()).doesNotContain("Own@2026", "Usr@2026");

                // Gotenberg 302 重定向与超体积响应必须统一熔断为 124017
                gotenbergMode.set("REDIRECT");
                mockMvc.perform(post("/admin/ext/document/templates/{id}/render", tplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "variables", Map.of("title", "Redirect"),
                                        "outputFormat", "PDF"
                                )))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_PDF_CONVERT_UNAVAILABLE.getCode()));

                gotenbergMode.set("OVERSIZED");
                mockMvc.perform(post("/admin/ext/document/templates/{id}/render", tplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "variables", Map.of("title", "Oversized"),
                                        "outputFormat", "PDF"
                                )))
                        .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_PDF_CONVERT_UNAVAILABLE.getCode()));
                gotenbergMode.set("VALID");

                // 3. 大 PDF 上传 -> 页图定位底图 -> 6 步治理一步原子消费（重放拦截 124012）-> 独立去密与二次治理
                String uploadToken = initAndUploadProxyPdf(mockMvc, mapper, userAToken, "big-doc.pdf", validPdf);
                MvcResult pageImgRes = mockMvc.perform(get(
                                "/admin/ext/document/govern/upload-sessions/{token}/pages/1/image", uploadToken)
                                .param("dpi", "200")
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Cache-Control", "no-store"))
                        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                        .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"))
                        .andReturn();
                byte[] pngBytes = pageImgRes.getResponse().getContentAsByteArray();
                assertThat(pngBytes.length).isGreaterThan(8);
                assertThat(pngBytes[0]).isEqualTo((byte) 0x89);
                assertThat(pngBytes[1]).isEqualTo((byte) 'P');

                MvcResult execRes = mockMvc.perform(post("/admin/ext/document/govern/execute")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "uploadToken", uploadToken,
                                        "retentionPolicy", "PERMANENT",
                                        "governance", Map.of(
                                                "flattenForms", true,
                                                "watermark", Map.of("text", "归档水印 {{tenantId}}"),
                                                "security", Map.of("ownerPassword", "GovOwn@1", "userPassword", "GovUsr@1")
                                        )
                                )))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.retentionPolicy").value("PERMANENT"))
                        .andReturn();
                long permanentRecordId = mapper.readTree(execRes.getResponse().getContentAsString())
                        .path("data").path("recordId").asLong();
                assertThat(storage.keysWithPrefix(DocumentObjectKeySupport.PREFIX_TMP_INPUT)).isEmpty();

                // 消费令牌重放拦截 124012
                mockMvc.perform(post("/admin/ext/document/govern/execute")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("uploadToken", uploadToken)))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID.getCode()));

                // 错误口令去密拦截 124015，正确口令成功导出明文 PDF 并剥离台账口令
                mockMvc.perform(post("/admin/ext/document/govern/decrypt")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "sourceRecordId", permanentRecordId,
                                        "sourcePassword", "WRONG-PASSWORD"
                                )))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_PDF_PASSWORD_INCORRECT.getCode()));

                MvcResult decryptRes = mockMvc.perform(post("/admin/ext/document/govern/decrypt")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "sourceRecordId", permanentRecordId,
                                        "sourcePassword", "GovOwn@1",
                                        "retentionPolicy", "STANDARD"
                                )))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andReturn();
                long decryptedRecordId = mapper.readTree(decryptRes.getResponse().getContentAsString())
                        .path("data").path("recordId").asLong();
                ExtDocRecord decryptedRecord = TenantContextHolder.runWithoutTenant(
                        () -> recordMapper.selectById(decryptedRecordId)
                );
                assertThat(PdfTemplate.of().isEncrypted(storage.get(decryptedRecord.getArtifactObjectKey()))).isFalse();
                assertThat(decryptedRecord.getParamsSnapshotJson()).doesNotContain("GovOwn@1", "GovUsr@1");

                // 4. 同步批量（JSON + CSV）与异步路由（含口令拒绝 124019）
                mockMvc.perform(post("/admin/ext/document/templates/{id}/batch-render", tplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "rows", List.of(Map.of("title", "份1"), Map.of("title", "份2")),
                                        "outputFormat", "ORIGINAL"
                                )))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.asyncSubmitted").value(false))
                        .andExpect(jsonPath("$.data.record.contentType").value("application/zip"));

                MockMultipartFile csvFile = new MockMultipartFile(
                        "file", "rows.csv", "text/csv",
                        "title\nCSV合同1\nCSV合同2\n".getBytes(StandardCharsets.UTF_8)
                );
                mockMvc.perform(multipart("/admin/ext/document/templates/{id}/batch-render-file", tplId)
                                .file(csvFile)
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.totalCount").value(2));

                List<Map<String, Object>> twentyOneRows = new ArrayList<>();
                for (int i = 1; i <= 21; i++) {
                    twentyOneRows.add(Map.of("title", "异步合同-" + i));
                }
                mockMvc.perform(post("/admin/ext/document/templates/{id}/batch-render", tplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "rows", twentyOneRows,
                                        "outputFormat", "ORIGINAL"
                                )))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.asyncSubmitted").value(true))
                        .andExpect(jsonPath("$.data.asyncTaskId").value(99001));
                assertThat(asyncSubmitter.commands).hasSize(1);

                mockMvc.perform(post("/admin/ext/document/templates/{id}/batch-render", tplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "rows", twentyOneRows,
                                        "governance", Map.of("security", Map.of("userPassword", "Forbidden@1"))
                                )))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_ASYNC_BATCH_PASSWORD_FORBIDDEN.getCode()));

                // 5. 跨用户台账隔离（124020）与普通用户永久归档拒绝（124022）
                mockMvc.perform(get("/admin/ext/document/records/{id}", trialRecordId)
                                .header(ADMIN_TOKEN_HEADER, userBToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_RECORD_NOT_FOUND.getCode()));

                mockMvc.perform(get("/admin/ext/document/records/{id}/preview", trialRecordId)
                                .header(ADMIN_TOKEN_HEADER, userBToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_RECORD_NOT_FOUND.getCode()));

                mockMvc.perform(post("/admin/ext/document/templates/{id}/render", tplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "variables", Map.of("title", "越权永久"),
                                        "retentionPolicy", "PERMANENT"
                                )))
                                .header(ADMIN_TOKEN_HEADER, userBToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_PERMANENT_ARCHIVE_FORBIDDEN.getCode()));

                // 6. 03:55 正交清理：过期 TRIAL_TEMP 置 cleaned=1 且 status 不变、预览返 124021、PERMANENT 免疫且白名单前缀严格
                TenantContextHolder.runWithoutTenant(() -> {
                    ExtDocRecord updateExpired = new ExtDocRecord();
                    updateExpired.setId(trialRecordId);
                    updateExpired.setArtifactExpireTime(LocalDateTime.now().minusHours(2));
                    recordMapper.updateById(updateExpired);
                });
                storage.sweptPrefixes.clear();
                DocumentCleanupScheduler.CleanupSummary cleanup = cleanupScheduler.runCleanup();
                assertThat(cleanup.lockAcquired()).isTrue();
                assertThat(cleanup.cleanedArtifacts()).isEqualTo(1L);

                ExtDocRecord afterCleanTrial = TenantContextHolder.runWithoutTenant(
                        () -> recordMapper.selectById(trialRecordId)
                );
                assertThat(afterCleanTrial.getArtifactCleaned()).isEqualTo(1);
                assertThat(afterCleanTrial.getStatus()).isEqualTo("SUCCESS");
                assertThat(storage.exists(afterCleanTrial.getArtifactObjectKey())).isFalse();

                ExtDocRecord afterCleanPerm = TenantContextHolder.runWithoutTenant(
                        () -> recordMapper.selectById(permanentRecordId)
                );
                assertThat(afterCleanPerm.getArtifactCleaned()).isZero();
                assertThat(storage.exists(afterCleanPerm.getArtifactObjectKey())).isTrue();

                assertThat(storage.sweptPrefixes).containsExactly(
                        DocumentObjectKeySupport.PREFIX_TMP_INPUT,
                        DocumentObjectKeySupport.PREFIX_ARTIFACT_TRIAL,
                        DocumentObjectKeySupport.PREFIX_ARTIFACT_STANDARD
                );

                mockMvc.perform(get("/admin/ext/document/records/{id}/preview", trialRecordId)
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_RECORD_ARTIFACT_CLEANED.getCode()));

                // 7. 打印防重审计回执：参数边界（124025）、已清理拒收（124021）、仅持 list-all 无 download-any 拒收（124020）、
                //    模板硬上限原子拦截（124024）、纯 PDF 治理无模板无上限累加、删除模板后历史单据无上限放行及台账 VO / 全局检索透出
                mockMvc.perform(post("/admin/ext/document/records/{id}/print-audit", governedFromTplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("copies", 0)))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_PRINT_AUDIT_INVALID.getCode()));

                mockMvc.perform(post("/admin/ext/document/records/{id}/print-audit", trialRecordId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("copies", 1, "printerName", "HP-LaserJet")))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_RECORD_ARTIFACT_CLEANED.getCode()));

                // auditor 仅持 record:query + record:list-all（无 download-any）：可读详情，但严禁越权上报他人单据打印回执
                mockMvc.perform(get("/admin/ext/document/records/{id}", governedFromTplId)
                                .header(ADMIN_TOKEN_HEADER, auditorToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.printCount").value(0))
                        .andExpect(jsonPath("$.data.printPreset.maxPrintCount").value(3));

                mockMvc.perform(post("/admin/ext/document/records/{id}/print-audit", governedFromTplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("copies", 1)))
                                .header(ADMIN_TOKEN_HEADER, auditorToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_RECORD_NOT_FOUND.getCode()));

                // 模板 maxPrintCount=3：首次打 2 份（alreadyPrintedBefore=false），再打 2 份触发 124024，再打 1 份成功达到上限 3
                mockMvc.perform(post("/admin/ext/document/records/{id}/print-audit", governedFromTplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("copies", 2, "printerName", "Brother-HL")))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.alreadyPrintedBefore").value(false))
                        .andExpect(jsonPath("$.data.printCount").value(2))
                        .andExpect(jsonPath("$.data.maxPrintCount").value(3))
                        .andExpect(jsonPath("$.data.lastPrintedBy").value("usera"))
                        .andExpect(jsonPath("$.data.lastPrintedAt").isNotEmpty());

                mockMvc.perform(post("/admin/ext/document/records/{id}/print-audit", governedFromTplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("copies", 2)))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_PRINT_LIMIT_EXCEEDED.getCode()));

                mockMvc.perform(post("/admin/ext/document/records/{id}/print-audit", governedFromTplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("copies", 1)))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.alreadyPrintedBefore").value(true))
                        .andExpect(jsonPath("$.data.printCount").value(3))
                        .andExpect(jsonPath("$.data.maxPrintCount").value(3));

                // 纯 PDF 治理无模板记录：无上限自由累加
                mockMvc.perform(post("/admin/ext/document/records/{id}/print-audit", permanentRecordId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("copies", 5)))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.alreadyPrintedBefore").value(false))
                        .andExpect(jsonPath("$.data.printCount").value(5))
                        .andExpect(jsonPath("$.data.maxPrintCount").doesNotExist());

                // 软删关联模板后，历史单据打印上限自动解除，允许继续无上限原子累加
                ExtDocTemplateMapper templateMapper = ctx.getBean(ExtDocTemplateMapper.class);
                TenantContextHolder.runWithTenant(300L, () -> templateMapper.deleteById(tplId));
                mockMvc.perform(post("/admin/ext/document/records/{id}/print-audit", governedFromTplId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("copies", 1)))
                                .header(ADMIN_TOKEN_HEADER, userAToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.alreadyPrintedBefore").value(true))
                        .andExpect(jsonPath("$.data.printCount").value(4))
                        .andExpect(jsonPath("$.data.maxPrintCount").doesNotExist());

                // 校验全局检索提供者严格按用户权限隔离（userb 仅持 record:query 看不到 usera 产物，usera 可命中自身记录）
                SolidGlobalSearchProvider docSearchProvider = ctx.getBeansOfType(SolidGlobalSearchProvider.class).values()
                        .stream()
                        .filter(p -> SolidGlobalSearchCategories.DOCUMENT.equals(p.getCategory()))
                        .findFirst()
                        .orElse(null);
                assertThat(docSearchProvider).isNotNull();
                List<SolidGlobalSearchHit> userAHits = docSearchProvider.search(new SolidGlobalSearchQuery(
                        300L, 300L, 3001L, Set.of("ext:document:record:query"), "service-contract", 5
                ));
                assertThat(userAHits).isNotEmpty();
                List<SolidGlobalSearchHit> userBHits = docSearchProvider.search(new SolidGlobalSearchQuery(
                        300L, 300L, 3002L, Set.of("ext:document:record:query"), "service-contract", 5
                ));
                assertThat(userBHits).isEmpty();
            }
        } finally {
            mockGotenberg.stop(0);
        }
    }

    private static long uploadPublicSeal(MockMvc mockMvc, ObjectMapper mapper, String token) throws Exception {
        MockMultipartFile sealFile = new MockMultipartFile("file", "seal.png", "image/png", createPngBytes());
        MvcResult res = mockMvc.perform(multipart("/admin/ext/document/seals")
                        .file(sealFile)
                        .param("sealCode", "contract-seal")
                        .param("sealName", "合同专用章")
                        .param("sealScope", "TENANT_PUBLIC")
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private static long uploadWordTemplateAndConfigureSchema(
            MockMvc mockMvc, ObjectMapper mapper, String token
    ) throws Exception {
        byte[] docxBytes = createDocxTemplate();
        MockMultipartFile tplFile = new MockMultipartFile(
                "file", "contract.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                docxBytes
        );
        MvcResult createRes = mockMvc.perform(multipart("/admin/ext/document/templates")
                        .file(tplFile)
                        .param("templateCode", "service-contract")
                        .param("templateName", "服务合同模板")
                        .param("templateType", "WORD_DOCX")
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long tplId = mapper.readTree(createRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        String updateBody = mapper.writeValueAsString(Map.of(
                "templateName", "服务合同模板",
                "defaultRetentionPolicy", "STANDARD",
                "printPreset", Map.of(
                        "paperSize", "A4",
                        "orientation", "PORTRAIT",
                        "marginTopMm", 10,
                        "marginRightMm", 10,
                        "marginBottomMm", 10,
                        "marginLeftMm", 10,
                        "defaultCopies", 1,
                        "maxPrintCount", 3
                ),
                "fieldSchema", List.of(
                        Map.of("name", "title", "label", "合同标题", "renderKind", "TEXT"),
                        Map.of("name", "items", "label", "明细列表", "renderKind", "LOOP_ROW"),
                        Map.of("name", "seal", "label", "公章", "renderKind", "FLOATING_SEAL")
                )
        ));
        mockMvc.perform(put("/admin/ext/document/templates/{id}", tplId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody)
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return tplId;
    }

    private static String initAndUploadProxyPdf(
            MockMvc mockMvc, ObjectMapper mapper, String token, String filename, byte[] pdfBytes
    ) throws Exception {
        MvcResult initRes = mockMvc.perform(post("/admin/ext/document/govern/upload-init")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "filename", filename,
                                "fileSize", pdfBytes.length,
                                "contentType", "application/pdf"
                        )))
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.uploadMode").value("SERVER_PROXY"))
                .andReturn();
        JsonNode data = mapper.readTree(initRes.getResponse().getContentAsString()).path("data");
        String uploadToken = data.path("uploadToken").asText();

        mockMvc.perform(put("/admin/ext/document/govern/upload-parts/{token}/1", uploadToken)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(pdfBytes)
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return uploadToken;
    }

    private static void seedTenantAndUsers(ConfigurableApplicationContext ctx) {
        Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                ctx.getBean(SysTenantPackageMapper.class),
                ctx.getBean(SysTenantPackageMenuMapper.class),
                ctx.getBean(SysTenantMapper.class),
                ctx.getBean(SysRoleMapper.class),
                ctx.getBean(SysRoleMenuMapper.class),
                ctx.getBean(SysUserMapper.class),
                ctx.getBean(SysUserRoleMapper.class)
        );
        Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                300L, "文档全链路套餐", 300L, "docflow", "文档全链路租户",
                3001L, "文档全权角色", "doc_full",
                3001L, "usera", "甲方经办人", "Ateng@Doc2026", ALL_DOC_MENUS
        ));
        TenantContextHolder.runWithTenant(300L, () -> {
            SysRole limitedRole = new SysRole();
            limitedRole.setId(3002L);
            limitedRole.setTenantId(300L);
            limitedRole.setRoleName("普通文档用户");
            limitedRole.setRoleKey("doc_basic");
            limitedRole.setStatus(CommonStatusEnum.NORMAL.getCode());
            mappers.roleMapper().insert(limitedRole);

            for (Long menuId : LIMITED_DOC_MENUS) {
                SysRoleMenu rm = new SysRoleMenu();
                rm.setTenantId(300L);
                rm.setRoleId(3002L);
                rm.setMenuId(menuId);
                mappers.roleMenuMapper().insert(rm);
            }

            SysUser userB = new SysUser();
            userB.setId(3002L);
            userB.setTenantId(300L);
            userB.setUsername("userb");
            userB.setNickname("乙方同事");
            userB.setPassword(io.github.atengk.boot.core.util.PasswordUtil.hash("Ateng@Doc2026"));
            userB.setStatus(CommonStatusEnum.NORMAL.getCode());
            mappers.userMapper().insert(userB);

            SysUserRole ur = new SysUserRole();
            ur.setTenantId(300L);
            ur.setUserId(3002L);
            ur.setRoleId(3002L);
            mappers.userRoleMapper().insert(ur);

            // 仅持 record:query + record:list-all（无 download-any）的审计员角色与用户，用于验证 print-audit 严格复用 download-any
            SysRole auditorRole = new SysRole();
            auditorRole.setId(3003L);
            auditorRole.setTenantId(300L);
            auditorRole.setRoleName("只读台账审计员");
            auditorRole.setRoleKey("doc_auditor");
            auditorRole.setStatus(CommonStatusEnum.NORMAL.getCode());
            mappers.roleMapper().insert(auditorRole);

            for (Long menuId : LIST_ALL_NO_DOWNLOAD_DOC_MENUS) {
                SysRoleMenu rm = new SysRoleMenu();
                rm.setTenantId(300L);
                rm.setRoleId(3003L);
                rm.setMenuId(menuId);
                mappers.roleMenuMapper().insert(rm);
            }

            SysUser auditor = new SysUser();
            auditor.setId(3003L);
            auditor.setTenantId(300L);
            auditor.setUsername("auditor");
            auditor.setNickname("只读审计员");
            auditor.setPassword(io.github.atengk.boot.core.util.PasswordUtil.hash("Ateng@Doc2026"));
            auditor.setStatus(CommonStatusEnum.NORMAL.getCode());
            mappers.userMapper().insert(auditor);

            SysUserRole auditorUr = new SysUserRole();
            auditorUr.setTenantId(300L);
            auditorUr.setUserId(3003L);
            auditorUr.setRoleId(3003L);
            mappers.userRoleMapper().insert(auditorUr);
        });
    }

    private static HttpServer startMockGotenberg(byte[] validPdf, AtomicReference<String> mode) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String currentMode = mode.get();
            if ("REDIRECT".equals(currentMode)) {
                exchange.getResponseHeaders().add("Location", "http://127.0.0.1:1/forbidden");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
                return;
            }
            byte[] payload = "OVERSIZED".equals(currentMode)
                    ? new byte[TEST_MAX_PDF_BYTES + 1024]
                    : validPdf;
            exchange.getResponseHeaders().add("Content-Type", "application/pdf");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static byte[] createMinimalPdf(int pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                doc.addPage(new PDPage());
            }
            doc.save(baos);
            return baos.toByteArray();
        }
    }

    private static byte[] createDocxTemplate() throws IOException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("标题：{{title}}");
            doc.createParagraph().createRun().setText("签章：{{seal}}");
            doc.write(baos);
            return baos.toByteArray();
        }
    }

    private static byte[] createPngBytes() throws IOException {
        BufferedImage image = new BufferedImage(100, 100, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        return baos.toByteArray();
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, String gotenbergUrl) {
        return new SpringApplicationBuilder(
                SolidApplication.class,
                InMemoryStorageAndAsyncTestConfig.class
        )
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + dbUrl,
                        "--spring.datasource.driver-class-name=org.h2.Driver",
                        "--spring.datasource.username=sa",
                        "--spring.datasource.password=",
                        "--spring.flyway.enabled=true",
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=true",
                        "--ateng.boot.mybatis-plus.tenant.enabled=true",
                        "--ateng.solid.ext.document.enabled=true",
                        "--ateng.solid.ext.document.max-pdf-input-bytes=" + TEST_MAX_PDF_BYTES,
                        "--ateng.solid.ext.document.gotenberg.enabled=true",
                        "--ateng.solid.ext.document.gotenberg.base-url=" + gotenbergUrl,
                        "--ateng.boot.storage.type=local"
                );
    }

    static class InMemoryStorageState {
        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
        private final Map<String, Map<Integer, byte[]>> chunks = new ConcurrentHashMap<>();
        private final Map<String, String> uploadPaths = new ConcurrentHashMap<>();
        private final List<String> sweptPrefixes = Collections.synchronizedList(new ArrayList<>());

        void put(String key, byte[] bytes) {
            objects.put(key, bytes);
        }

        byte[] get(String key) {
            return objects.get(key);
        }

        boolean exists(String key) {
            return objects.containsKey(key);
        }

        boolean delete(String key) {
            return objects.remove(key) != null;
        }

        List<String> keysWithPrefix(String prefix) {
            return objects.keySet().stream().filter(k -> k.startsWith(prefix)).toList();
        }
    }

    static class CapturingAsyncSubmitter implements SolidAsyncTaskSubmitter {
        private final AtomicLong seq = new AtomicLong(99000L);
        private final List<AsyncTaskSubmitCommand> commands = Collections.synchronizedList(new ArrayList<>());

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public Long submit(AsyncTaskSubmitCommand command) {
            commands.add(command);
            return seq.incrementAndGet();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class InMemoryStorageAndAsyncTestConfig {

        @Bean
        InMemoryStorageState inMemoryStorageState() {
            return new InMemoryStorageState();
        }

        @Bean
        CapturingAsyncSubmitter capturingAsyncSubmitter() {
            return new CapturingAsyncSubmitter();
        }

        @Bean
        StorageDriver mockDocStorageDriver(InMemoryStorageState state) {
            StorageDriver driver = Mockito.mock(StorageDriver.class);
            AtomicInteger chunkSeq = new AtomicInteger(0);
            when(driver.upload(anyString(), any(InputStream.class), any(), anyLong())).thenAnswer(inv -> {
                String path = inv.getArgument(0);
                byte[] bytes = ((InputStream) inv.getArgument(1)).readAllBytes();
                state.put(path, bytes);
                return StorageObject.builder().path(path).size((long) bytes.length).build();
            });
            when(driver.upload(anyString(), any(InputStream.class), any(), anyLong(), any())).thenAnswer(inv -> {
                String path = inv.getArgument(0);
                byte[] bytes = ((InputStream) inv.getArgument(1)).readAllBytes();
                state.put(path, bytes);
                return StorageObject.builder().path(path).size((long) bytes.length).build();
            });
            when(driver.upload(anyString(), any(InputStream.class), any(), anyLong(), any(), anyBoolean()))
                    .thenAnswer(inv -> {
                        String path = inv.getArgument(0);
                        byte[] bytes = ((InputStream) inv.getArgument(1)).readAllBytes();
                        state.put(path, bytes);
                        return StorageObject.builder().path(path).size((long) bytes.length).build();
                    });
            when(driver.download(anyString())).thenAnswer(inv -> {
                byte[] bytes = state.get(inv.getArgument(0));
                return new ByteArrayInputStream(bytes != null ? bytes : new byte[0]);
            });
            when(driver.exists(anyString())).thenAnswer(inv -> state.exists(inv.getArgument(0)));
            when(driver.delete(anyString())).thenAnswer(inv -> state.delete(inv.getArgument(0)));
            when(driver.initiateChunkedUpload(anyString())).thenAnswer(inv -> {
                String uploadId = "up-" + chunkSeq.incrementAndGet() + "-" + UUID.randomUUID();
                state.uploadPaths.put(uploadId, inv.getArgument(0));
                state.chunks.put(uploadId, new ConcurrentHashMap<>());
                return uploadId;
            });
            Mockito.doAnswer(inv -> {
                String uploadId = inv.getArgument(0);
                int partNumber = inv.getArgument(1);
                byte[] data = ((InputStream) inv.getArgument(2)).readAllBytes();
                state.chunks.computeIfAbsent(uploadId, k -> new ConcurrentHashMap<>()).put(partNumber, data);
                return null;
            }).when(driver).uploadChunk(anyString(), anyInt(), any(InputStream.class), anyLong());
            when(driver.completeChunkedUpload(anyString(), anyString(), anyInt())).thenAnswer(inv -> {
                String uploadId = inv.getArgument(0);
                String path = inv.getArgument(1);
                int total = inv.getArgument(2);
                Map<Integer, byte[]> parts = state.chunks.remove(uploadId);
                ByteArrayOutputStream merged = new ByteArrayOutputStream();
                for (int i = 1; i <= total; i++) {
                    if (parts != null && parts.containsKey(i)) {
                        merged.write(parts.get(i));
                    }
                }
                byte[] all = merged.toByteArray();
                state.put(path, all);
                return StorageObject.builder().path(path).size((long) all.length).build();
            });
            when(driver.getPresignedUrl(any(PresignedDownloadRequest.class))).thenAnswer(inv -> {
                PresignedDownloadRequest req = inv.getArgument(0);
                return PresignedUrl.builder()
                        .url("https://storage.local/signed/" + req.getPath())
                        .expiration(Instant.now().plus(req.getDuration()))
                        .build();
            });
            when(driver.cleanExpiredObjects(anyString(), any(Duration.class), anyInt(), anyInt(), anyBoolean()))
                    .thenAnswer(inv -> {
                        state.sweptPrefixes.add(inv.getArgument(0));
                        return new PrefixCleanupResult();
                    });
            return driver;
        }

        @Bean
        StorageOperations mockDocStorageOperations(StorageDriver driver) {
            return new StorageTemplate(driver);
        }

        @Bean
        StorageProperties mockDocStorageProperties() {
            StorageProperties props = new StorageProperties();
            props.setType("local");
            return props;
        }
    }
}
