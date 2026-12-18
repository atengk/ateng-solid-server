package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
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
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.rag.AiRagRetrievalService;
import io.github.atengk.solid.ext.ai.rag.DbBoundedVectorIndexCache;
import io.github.atengk.solid.ext.ai.scheduler.AiKbLeaseOrphanScheduler;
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
import org.apache.fesod.sheet.FesodSheet;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-ai} 双模 RAG 知识库、三模文档安全摄取、单切片微调重算、5m 租约自愈与索引版本原子重建双库 H2 集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtAiKnowledgeBaseIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final List<Long> ALL_AI_MENUS = List.of(
            62000L, 62100L, 62101L,
            62200L, 62201L, 62202L,
            62300L, 62301L, 62302L, 62303L, 62304L,
            62400L, 62401L, 62402L,
            62500L, 62501L, 62502L, 62503L
    );

    @AfterEach
    void clearThreadContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @ParameterizedTest(name = "双库知识库全链路：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("双库贯通知识库隔离/锁定、三模多格式上传、缓存重建懒加载、单切片重算、异步重建 v2 及异构融合重排")
    void shouldExecuteFullKnowledgeBaseLifecycleAcrossDualDialects(String mode) throws Exception {
        MockAiControl aiControl = new MockAiControl();
        HttpServer mockAiServer = startMockRagAiServer(aiControl);
        String dbUrl = "jdbc:h2:mem:ext_ai_kb_" + mode + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        try (ConfigurableApplicationContext ctx = startContext(dbUrl)) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            InMemoryKbStorageState storageState = ctx.getBean(InMemoryKbStorageState.class);

            // 1. 初始化租户 200（用户 A/B）与租户 201，登录取令牌
            seedTenantsAndUsers(ctx);
            String tenantAToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "kbcorp", "kbadmin", "Ateng@Kb2026");
            String tenantAColleagueToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "kbcorp", "kbuser", "Ateng@Kb2026");
            String tenantBToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "othercorp", "otheruser", "Ateng@Kb2026");
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String aiBaseUrl = "http://127.0.0.1:" + mockAiServer.getAddress().getPort();

            // 2. 创建 4d 嵌入模型、8d 嵌入模型与 DashScope RERANK 模型
            long emb4dId = createModel(mockMvc, mapper, tenantAToken, Map.of(
                    "modelCode", "emb-4d",
                    "modelName", "四维语义模型",
                    "modelType", "EMBEDDING",
                    "baseUrl", aiBaseUrl + "/v1",
                    "modelIdentifier", "bge-mock-4d",
                    "apiKey", "sk-emb-4d-1111",
                    "embeddingDimension", 4
            ));
            long emb8dId = createModel(mockMvc, mapper, tenantAToken, Map.of(
                    "modelCode", "emb-8d",
                    "modelName", "八维语义模型",
                    "modelType", "EMBEDDING",
                    "baseUrl", aiBaseUrl + "/v1",
                    "modelIdentifier", "bge-mock-8d",
                    "apiKey", "sk-emb-8d-2222",
                    "embeddingDimension", 8
            ));
            long rerankId = createModel(mockMvc, mapper, tenantAToken, Map.of(
                    "modelCode", "ds-rerank",
                    "modelName", "百炼精排模型",
                    "modelType", "RERANK",
                    "providerCode", "DASHSCOPE",
                    "baseUrl", aiBaseUrl + "/api/v1/services/rerank/text-rerank/text-rerank",
                    "modelIdentifier", "gte-rerank",
                    "apiKey", "sk-rerank-3333",
                    "rerankProtocol", "DASHSCOPE"
            ));

            // 3. 创建 HYBRID (4d) 库、PRIVATE 私有库、8d 异构库与 BM25_ONLY 库
            long kb4dId = createKb(mockMvc, mapper, tenantAToken, Map.of(
                    "kbCode", "finance-kb",
                    "kbName", "财务报销制度库",
                    "retrievalMode", "HYBRID",
                    "embeddingModelId", emb4dId,
                    "splitterType", "MARKDOWN_HEADER",
                    "chunkSize", 300,
                    "chunkOverlap", 40,
                    "visibilityScope", "ALL_TENANT"
            ));
            long privateKbId = createKb(mockMvc, mapper, tenantAToken, Map.of(
                    "kbCode", "private-kb",
                    "kbName", "私有草稿库",
                    "retrievalMode", "BM25_ONLY",
                    "visibilityScope", "PRIVATE"
            ));
            long kb8dId = createKb(mockMvc, mapper, tenantAToken, Map.of(
                    "kbCode", "hr-8d-kb",
                    "kbName", "人事制度八维库",
                    "retrievalMode", "HYBRID",
                    "embeddingModelId", emb8dId,
                    "visibilityScope", "ALL_TENANT"
            ));

            // 验证禁止就地修改模型/维度 (400)、租户 B 严禁越权访问 (123011)、PRIVATE 严禁同租户他人含超管访问
            mockMvc.perform(put("/admin/ext/ai/kbs/{id}", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("embeddingModelId", emb8dId))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(CommonResultCode.BAD_REQUEST.getCode()));
            mockMvc.perform(get("/admin/ext/ai/kbs/{id}", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantBToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING.getCode()));
            mockMvc.perform(get("/admin/ext/ai/kbs/{id}", privateKbId)
                            .header(ADMIN_TOKEN_HEADER, tenantAColleagueToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING.getCode()));
            mockMvc.perform(get("/admin/ext/ai/kbs/{id}", privateKbId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header("X-Tenant-Id", "200"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING.getCode()));

            // 4. 三模 SERVER_PROXY 分片上传（Markdown 多分片 + PDF + DOCX + XLSX），校验魔数伪装拦截、SHA-256 排重与双前缀隔离
            byte[] mdBytes = ("# 差旅报销规范\n\n出差员工每日差旅餐饮报销补贴上限为 150 元，高铁二等座按实报销。\n\n"
                    + "# 发票提交说明\n\n所有电子发票须在每月 25 日前提交财务审核系统完成报销核销。").getBytes(StandardCharsets.UTF_8);
            long mdDocId = uploadViaServerProxy(mockMvc, mapper, tenantAToken, kb4dId, "travel-policy.md", mdBytes);
            assertThat(storageState.keysWithPrefix("ext-ai/tmp/")).isEmpty();
            assertThat(storageState.keysWithPrefix("ext-ai/kb/200/" + kb4dId + "/")).isNotEmpty();

            // 同库相同 SHA-256 重复上传拦截 123013，且暂存文件被立即清理
            MvcResult initDupRes = mockMvc.perform(post("/admin/ext/ai/kbs/{kbId}/docs/upload-init", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("filename", "travel-copy.md", "fileSize", mdBytes.length))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode dupInit = mapper.readTree(initDupRes.getResponse().getContentAsString()).path("data");
            uploadProxyParts(mockMvc, tenantAToken, dupInit, mdBytes);
            mockMvc.perform(post("/admin/ext/ai/kbs/{kbId}/docs/upload-commit", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("uploadToken", dupInit.path("uploadToken").asText()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_KB_DOC_DUPLICATE.getCode()));
            assertThat(storageState.keysWithPrefix("ext-ai/tmp/")).isEmpty();

            // 伪装 SVG 脚本充当 .pdf 魔数拦截 123014
            byte[] evilSvg = "<svg onload=\"alert(1)\"></svg>".getBytes(StandardCharsets.UTF_8);
            MvcResult initEvilRes = mockMvc.perform(post("/admin/ext/ai/kbs/{kbId}/docs/upload-init", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("filename", "evil.pdf", "fileSize", evilSvg.length))))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode evilInit = mapper.readTree(initEvilRes.getResponse().getContentAsString()).path("data");
            uploadProxyParts(mockMvc, tenantAToken, evilInit, evilSvg);
            mockMvc.perform(post("/admin/ext/ai/kbs/{kbId}/docs/upload-commit", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("uploadToken", evilInit.path("uploadToken").asText()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID.getCode()));

            // 其余 3 种白名单格式（PDF / DOCX / XLSX）与手工 FAQ 文档也全部完成摄取
            long pdfDocId = uploadViaServerProxy(mockMvc, mapper, tenantAToken, kb4dId, "guide.pdf",
                    createMinimalTextPdf("Travel Reimbursement Guide"));
            long docxDocId = uploadViaServerProxy(mockMvc, mapper, tenantAToken, kb8dId, "leave.docx",
                    createDocx("员工年假制度：工作满一年享 5 天带薪年假。"));
            long xlsxDocId = uploadViaServerProxy(mockMvc, mapper, tenantAToken, kb4dId, "allowance.xlsx",
                    createXlsx());
            long manualFaqId = createManualDoc(mockMvc, mapper, tenantAToken, kb4dId, "财务报销补充FAQ", "MD",
                    "加班打车凭电子发票实报实销，无需纸质票根。");

            awaitDocStatus(mockMvc, mapper, tenantAToken, kb4dId, mdDocId, "READY");
            awaitDocStatus(mockMvc, mapper, tenantAToken, kb4dId, pdfDocId, "READY");
            awaitDocStatus(mockMvc, mapper, tenantAToken, kb8dId, docxDocId, "READY");
            awaitDocStatus(mockMvc, mapper, tenantAToken, kb4dId, xlsxDocId, "READY");
            awaitDocStatus(mockMvc, mapper, tenantAToken, kb4dId, manualFaqId, "READY");

            // 5. db 模式清空内存缓存（模拟重启）-> 懒加载恢复后仍正常检索命中 + 单库容量 20,000 硬限拦截 123012
            DbBoundedVectorIndexCache cache = ctx.getBean(DbBoundedVectorIndexCache.class);
            assertThatThrownBy(() -> cache.assertDbKbCapacity(20_001))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_CAPACITY_EXCEEDED.getCode());

            cache.evictAll();
            assertThat(cache.getGlobalCachedChunkCount()).isZero();
            mockMvc.perform(post("/admin/ext/ai/kbs/{id}/search-test", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "query", "差旅报销餐饮补贴是多少",
                                    "topK", 5,
                                    "minScore", 0.30,
                                    "rerankModelId", rerankId
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.reranked").value(true))
                    .andExpect(jsonPath("$.data.hits[0].docId").exists());
            assertThat(cache.getCachedChunkCount(200L, kb4dId)).isPositive();

            // 6. 单切片在线正文编辑重算向量 & 停用拦截：改写手工 FAQ 切片内容为“安全密码合规规范”后可按新语义命中，停用后不再被召回
            MvcResult chunkPageRes = mockMvc.perform(get("/admin/ext/ai/kbs/docs/{docId}/chunks/page", manualFaqId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken))
                    .andExpect(status().isOk())
                    .andReturn();
            long targetChunkId = mapper.readTree(chunkPageRes.getResponse().getContentAsString())
                    .path("data").path("records").get(0).path("id").asLong();

            mockMvc.perform(put("/admin/ext/ai/kbs/chunks/{chunkId}", targetChunkId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "content", "核心系统安全密码规范：定期轮换口令严禁明文。",
                                    "enabled", true
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            MvcResult pwdSearchRes = mockMvc.perform(post("/admin/ext/ai/kbs/{id}/search-test", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "query", "安全密码轮换要求",
                                    "topK", 3,
                                    "minScore", 0.50
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String hitTexts = pwdSearchRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(hitTexts).contains("核心系统安全密码规范");

            // 停用该切片后立即从检索结果排除
            mockMvc.perform(put("/admin/ext/ai/kbs/chunks/{chunkId}", targetChunkId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enabled\":false}"))
                    .andExpect(status().isOk());
            MvcResult disabledSearchRes = mockMvc.perform(post("/admin/ext/ai/kbs/{id}/search-test", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("query", "安全密码轮换要求", "topK", 5, "minScore", 0.50))))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(disabledSearchRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).doesNotContain("核心系统安全密码规范");

            // 7. 异构双库（4d + 8d）混合融合 + DashScope 重排
            AiRagRetrievalService ragService = ctx.getBean(AiRagRetrievalService.class);
            AiRagRetrievalService.AiRagRetrieveResult multiRes = ragService.retrieve(
                    AiRagRetrievalService.AiRagRetrieveCommand.builder()
                            .tenantId(200L)
                            .userId(2001L)
                            .superAdmin(false)
                            .kbIds(List.of(kb4dId, kb8dId))
                            .query("差旅报销与员工年假制度")
                            .topK(5)
                            .minScore(0.30)
                            .rerankModelId(rerankId)
                            .rerankTopN(4)
                            .build()
            );
            assertThat(multiRes.reranked()).isTrue();
            assertThat(multiRes.effectiveKbIds()).containsExactlyInAnyOrder(kb4dId, kb8dId);
            assertThat(multiRes.hits()).extracting(AiRagRetrievalService.AiRagHit::kbId)
                    .contains(kb4dId, kb8dId);

            // 8. 异步索引重建（4d -> 8d 换模写 index_version = 2）：验证重建期间旧版可检索且写入锁 123011，完成后原子切换并清理 v1
            aiControl.armRebuildBlocker();
            mockMvc.perform(post("/admin/ext/ai/kbs/{id}/rebuild", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "targetRetrievalMode", "HYBRID",
                                    "targetEmbeddingModelId", emb8dId
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.rebuildStatus").value("REBUILDING"))
                    .andExpect(jsonPath("$.data.rebuildingIndexVersion").value(2));

            // 重建锁持有期间：并发录入被 123011 拒绝，而线上 v1 查询照常命中
            mockMvc.perform(post("/admin/ext/ai/kbs/{kbId}/docs/manual", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("docName", "锁定拒写", "content", "测试正文"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING.getCode()));
            mockMvc.perform(post("/admin/ext/ai/kbs/{id}/search-test", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"query\":\"差旅报销标准\",\"topK\":3,\"minScore\":0.30}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.activeIndexVersion").value(1))
                    .andExpect(jsonPath("$.data.hits[0].indexVersion").value(1));

            // 放行并等待重建完成后校验 v2 生效且旧 v1 切片全量回收
            aiControl.releaseRebuildBlocker();
            awaitKbRebuildIdle(mockMvc, mapper, tenantAToken, kb4dId);

            mockMvc.perform(get("/admin/ext/ai/kbs/{id}", kb4dId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.activeIndexVersion").value(2))
                    .andExpect(jsonPath("$.data.embeddingModelId").value(emb8dId))
                    .andExpect(jsonPath("$.data.embeddingDimension").value(8))
                    .andExpect(jsonPath("$.data.rebuildStatus").value("IDLE"));

            Integer remainingV1Chunks = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_ai_kb_chunk WHERE tenant_id = 200 AND kb_id = ? AND index_version = 1",
                    Integer.class, kb4dId
            );
            Integer activeV2Chunks = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_ai_kb_chunk WHERE tenant_id = 200 AND kb_id = ? AND index_version = 2",
                    Integer.class, kb4dId
            );
            assertThat(remainingV1Chunks).isZero();
            assertThat(activeV2Chunks).isPositive();

            // 9. 模拟 5 分钟租约过期孤儿文档巡检翻 FAILED -> 手动点击 retry 恢复 READY
            Timestamp sixMinAgo = Timestamp.from(Instant.now().minusSeconds(360));
            jdbc.update(
                    "UPDATE ext_ai_kb_doc SET parse_status = 'INDEXING', lease_owner = 'crashed-node', lease_expire_at = ? WHERE id = ?",
                    sixMinAgo, mdDocId
            );
            int cleaned = ctx.getBean(AiKbLeaseOrphanScheduler.class).scanExpiredLeases();
            assertThat(cleaned).isEqualTo(1);
            String afterScanStatus = jdbc.queryForObject(
                    "SELECT parse_status FROM ext_ai_kb_doc WHERE id = ?", String.class, mdDocId
            );
            assertThat(afterScanStatus).isEqualTo("FAILED");

            mockMvc.perform(post("/admin/ext/ai/kbs/docs/{docId}/retry", mdDocId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.parseStatus").value("PENDING"));
            awaitDocStatus(mockMvc, mapper, tenantAToken, kb4dId, mdDocId, "READY");

            // 验证删除手工文档清理切片与文档成功
            mockMvc.perform(delete("/admin/ext/ai/kbs/docs/{docId}", manualFaqId)
                            .header(ADMIN_TOKEN_HEADER, tenantAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            Integer remainingManualChunks = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_ai_kb_chunk WHERE doc_id = ?", Integer.class, manualFaqId
            );
            assertThat(remainingManualChunks).isZero();
        } finally {
            mockAiServer.stop(0);
        }
    }

    private static long uploadViaServerProxy(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            long kbId,
            String filename,
            byte[] fileBytes
    ) throws Exception {
        MvcResult initRes = mockMvc.perform(post("/admin/ext/ai/kbs/{kbId}/docs/upload-init", kbId)
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("filename", filename, "fileSize", fileBytes.length))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode initData = mapper.readTree(initRes.getResponse().getContentAsString()).path("data");
        uploadProxyParts(mockMvc, token, initData, fileBytes);

        MvcResult commitRes = mockMvc.perform(post("/admin/ext/ai/kbs/{kbId}/docs/upload-commit", kbId)
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("uploadToken", initData.path("uploadToken").asText()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(commitRes.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private static void uploadProxyParts(
            MockMvc mockMvc,
            String token,
            JsonNode initData,
            byte[] allBytes
    ) throws Exception {
        String uploadToken = initData.path("uploadToken").asText();
        int partSize = initData.path("partSize").asInt();
        int totalParts = initData.path("totalParts").asInt();
        for (int p = 1; p <= totalParts; p++) {
            int from = (p - 1) * partSize;
            int to = Math.min(allBytes.length, from + partSize);
            byte[] slice = Arrays.copyOfRange(allBytes, from, to);
            mockMvc.perform(put("/admin/ext/ai/kbs/upload-parts/{token}/{partNo}", uploadToken, p)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_OCTET_STREAM)
                            .content(slice))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }
    }

    private static long createManualDoc(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            long kbId,
            String docName,
            String format,
            String content
    ) throws Exception {
        MvcResult res = mockMvc.perform(post("/admin/ext/ai/kbs/{kbId}/docs/manual", kbId)
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "docName", docName,
                                "fileFormat", format,
                                "content", content
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private static void awaitDocStatus(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            long kbId,
            long docId,
            String expectedStatus
    ) throws Exception {
        for (int attempt = 0; attempt < 60; attempt++) {
            MvcResult res = mockMvc.perform(get("/admin/ext/ai/kbs/{kbId}/docs/page?size=50", kbId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode records = mapper.readTree(res.getResponse().getContentAsString())
                    .path("data").path("records");
            for (JsonNode item : records) {
                if (item.path("id").asLong() == docId) {
                    String st = item.path("parseStatus").asText();
                    if (expectedStatus.equals(st)) {
                        return;
                    }
                    if ("FAILED".equals(st) && !"FAILED".equals(expectedStatus)) {
                        throw new AssertionError("文档摄取意外失败: " + item.path("errorMessage").asText());
                    }
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待文档状态超时: docId=" + docId + ", expected=" + expectedStatus);
    }

    private static void awaitKbRebuildIdle(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            long kbId
    ) throws Exception {
        for (int attempt = 0; attempt < 60; attempt++) {
            MvcResult res = mockMvc.perform(get("/admin/ext/ai/kbs/{id}", kbId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andReturn();
            String st = mapper.readTree(res.getResponse().getContentAsString())
                    .path("data").path("rebuildStatus").asText();
            if ("IDLE".equals(st)) {
                return;
            }
            if ("FAILED".equals(st)) {
                throw new AssertionError("知识库异步重建状态变为 FAILED");
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待知识库异步重建完成超时: kbId=" + kbId);
    }

    private static long createModel(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            Map<String, Object> body
    ) throws Exception {
        MvcResult res = mockMvc.perform(post("/admin/ext/ai/models")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private static long createKb(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            Map<String, Object> body
    ) throws Exception {
        MvcResult res = mockMvc.perform(post("/admin/ext/ai/kbs")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private static void seedTenantsAndUsers(ConfigurableApplicationContext ctx) {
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
                200L, "KB企业版A", 200L, "kbcorp", "知识库租户A",
                2001L, "知识库管理员", "kb_admin",
                2001L, "kbadmin", "知识管理员", "Ateng@Kb2026", ALL_AI_MENUS
        ));
        TenantContextHolder.runWithTenant(200L, () -> {
            SysRole userRole = new SysRole();
            userRole.setId(2002L);
            userRole.setTenantId(200L);
            userRole.setRoleName("普通员工");
            userRole.setRoleKey("kb_user");
            userRole.setStatus(CommonStatusEnum.NORMAL.getCode());
            mappers.roleMapper().insert(userRole);
            for (Long menuId : ALL_AI_MENUS) {
                SysRoleMenu rm = new SysRoleMenu();
                rm.setTenantId(200L);
                rm.setRoleId(2002L);
                rm.setMenuId(menuId);
                mappers.roleMenuMapper().insert(rm);
            }
            SysUser userB = new SysUser();
            userB.setId(2002L);
            userB.setTenantId(200L);
            userB.setUsername("kbuser");
            userB.setNickname("同租户同事");
            userB.setPassword(io.github.atengk.boot.core.util.PasswordUtil.hash("Ateng@Kb2026"));
            userB.setStatus(CommonStatusEnum.NORMAL.getCode());
            mappers.userMapper().insert(userB);
            SysUserRole ur = new SysUserRole();
            ur.setTenantId(200L);
            ur.setUserId(2002L);
            ur.setRoleId(2002L);
            mappers.userRoleMapper().insert(ur);
        });

        Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                201L, "KB企业版B", 201L, "othercorp", "隔离租户B",
                2011L, "B租户管理员", "kb_b_admin",
                2011L, "otheruser", "租户B用户", "Ateng@Kb2026", ALL_AI_MENUS
        ));
    }

    private static HttpServer startMockRagAiServer(MockAiControl control) throws IOException {
        ObjectMapper om = new ObjectMapper();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            JsonNode req = om.readTree(reqBytes);
            String modelName = req.path("model").asText("");
            boolean is8d = modelName.contains("8d");
            if (is8d && control.rebuildArmed.get()) {
                control.awaitRelease();
            }

            List<String> inputs = new ArrayList<>();
            JsonNode inputNode = req.path("input");
            if (inputNode.isArray()) {
                for (JsonNode elem : inputNode) {
                    inputs.add(elem.asText(""));
                }
            } else {
                inputs.add(inputNode.asText(""));
            }

            List<Map<String, Object>> dataList = new ArrayList<>(inputs.size());
            for (int i = 0; i < inputs.size(); i++) {
                dataList.add(Map.of(
                        "object", "embedding",
                        "index", i,
                        "embedding", computeSemanticVector(inputs.get(i), is8d ? 8 : 4)
                ));
            }
            byte[] resp = om.writeValueAsBytes(Map.of(
                    "object", "list",
                    "model", modelName,
                    "data", dataList,
                    "usage", Map.of("prompt_tokens", inputs.size() * 4, "total_tokens", inputs.size() * 4)
            ));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });

        server.createContext("/api/v1/services/rerank/text-rerank/text-rerank", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            JsonNode docs = om.readTree(reqBytes).path("input").path("documents");
            List<Map<String, Object>> results = new ArrayList<>();
            for (int i = 0; i < docs.size(); i++) {
                String txt = docs.get(i).asText("");
                double score = txt.contains("报销") ? 0.95 : (txt.contains("年假") ? 0.88 : 0.45);
                results.add(Map.of("index", i, "relevance_score", score));
            }
            byte[] resp = om.writeValueAsBytes(Map.of(
                    "request_id", "req-it-rr",
                    "output", Map.of("results", results)
            ));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        return server;
    }

    private static List<Double> computeSemanticVector(String text, int dim) {
        List<Double> vec = new ArrayList<>(dim);
        for (int i = 0; i < dim; i++) {
            vec.add(0.02d);
        }
        if (text.contains("差旅") || text.contains("报销") || text.contains("Travel")) {
            vec.set(0, 0.96d);
        } else if (text.contains("年假") || text.contains("请假")) {
            vec.set(1, 0.96d);
        } else if (text.contains("安全密码") || text.contains("口令")) {
            vec.set(2, 0.96d);
        } else {
            vec.set(3, 0.90d);
        }
        return vec;
    }

    private static byte[] createMinimalTextPdf(String asciiText) {
        String content = "BT /F1 12 Tf 72 720 Td (" + asciiText + ") Tj ET";
        List<String> objects = List.of(
                "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
                "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
                "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n",
                "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n",
                "5 0 obj\n<< /Length " + content.length() + " >>\nstream\n" + content + "\nendstream\nendobj\n"
        );
        StringBuilder sb = new StringBuilder("%PDF-1.4\n");
        List<Integer> offsets = new ArrayList<>();
        for (String obj : objects) {
            offsets.add(sb.length());
            sb.append(obj);
        }
        int xrefOffset = sb.length();
        sb.append("xref\n0 6\n0000000000 65535 f \n");
        for (Integer off : offsets) {
            sb.append(String.format("%010d 00000 n \n", off));
        }
        sb.append("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n").append(xrefOffset).append("\n%%EOF");
        return sb.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] createDocx(String text) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText(text);
            doc.write(baos);
            return baos.toByteArray();
        }
    }

    private static byte[] createXlsx() {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        FesodSheet.write(baos)
                .sheet("补贴标准")
                .doWrite(List.of(
                        List.of("报销项目", "最高限额"),
                        List.of("出差住宿费用", "一线城市每天600元")
                ));
        return baos.toByteArray();
    }

    private static ConfigurableApplicationContext startContext(String dbUrl) {
        return new SpringApplicationBuilder(
                SolidApplication.class,
                ExtAiKbInMemoryStorageTestConfig.class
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
                        "--ateng.solid.ext.document.enabled=false",
                        "--ateng.solid.ext.ai.enabled=true",
                        "--ateng.solid.ext.ai.allowed-internal-hosts[0]=127.0.0.1",
                        "--ateng.solid.ext.ai.upload.part-size=128",
                        "--ateng.boot.mybatis-plus.crypto.secret-key=AtengSolidTestAesSecretKey202632",
                        "--ateng.boot.storage.type=local"
                );
    }

    static class MockAiControl {
        final AtomicBoolean rebuildArmed = new AtomicBoolean(false);
        volatile CountDownLatch latch = new CountDownLatch(0);

        void armRebuildBlocker() {
            latch = new CountDownLatch(1);
            rebuildArmed.set(true);
        }

        void releaseRebuildBlocker() {
            rebuildArmed.set(false);
            latch.countDown();
        }

        void awaitRelease() {
            try {
                latch.await(15, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }

    static class InMemoryKbStorageState {
        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
        private final Map<String, Map<Integer, byte[]>> chunks = new ConcurrentHashMap<>();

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

    @TestConfiguration(proxyBeanMethods = false)
    static class ExtAiKbInMemoryStorageTestConfig {

        @Bean
        InMemoryKbStorageState inMemoryKbStorageState() {
            return new InMemoryKbStorageState();
        }

        @Bean
        StorageDriver mockKbStorageDriver(InMemoryKbStorageState state) {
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
                String uploadId = "kb-up-" + chunkSeq.incrementAndGet() + "-" + UUID.randomUUID();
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
                    .thenReturn(new PrefixCleanupResult());
            return driver;
        }

        @Bean
        StorageOperations mockKbStorageOperations(StorageDriver driver) {
            return new StorageTemplate(driver);
        }

        @Bean
        StorageProperties mockKbStorageProperties() {
            StorageProperties props = new StorageProperties();
            props.setType("local");
            return props;
        }
    }
}
