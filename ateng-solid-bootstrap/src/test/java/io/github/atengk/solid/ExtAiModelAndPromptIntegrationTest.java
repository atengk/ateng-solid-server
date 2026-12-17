package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.ai.prompt.PromptDefinition;
import io.github.atengk.boot.ai.prompt.PromptRegistry;
import io.github.atengk.boot.ai.registry.AiModelRegistry;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.ai.SolidAiService;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-ai} 默认关闭零装配、H2 MySQL/PostgreSQL 双库 Flyway {@code 220} 十表迁移、
 * {@code 62000 ~ 62503} 菜单权限种子、对称底座 OR 推导、平台只读共享模型加密托管与版本化提示词双库集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtAiModelAndPromptIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final List<Long> ALL_AI_MENUS = List.of(
            62000L, 62100L, 62101L,
            62200L, 62201L, 62202L,
            62300L, 62301L, 62302L, 62303L, 62304L,
            62400L, 62401L, 62402L,
            62500L, 62501L, 62502L, 62503L
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态下零装配、零建十表、零菜单种子且控制器未挂载")
    void shouldStayAbsentWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:ext_ai_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("ai");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extAiFlywayRegistration");
            assertThat(ctx.containsBean("aiModelController")).isFalse();
            assertThat(ctx.containsBean("aiPromptController")).isFalse();
            assertThat(ctx.getBean(SolidAiService.class).isEnabled()).isFalse();

            Environment env = ctx.getEnvironment();
            assertThat(env.getProperty("ateng.boot.document.word.spring-el-enabled")).isEqualTo("false");
            assertThat(env.getProperty("ateng.boot.milvus.langchain4j.enabled")).isEqualTo("false");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN ("
                            + "'ext_ai_model','ext_ai_prompt','ext_ai_kb','ext_ai_kb_doc',"
                            + "'ext_ai_assistant','ext_ai_session','ext_ai_quota_policy',"
                            + "'ext_ai_kb_chunk','ext_ai_message','ext_ai_audit_log',"
                            + "'flyway_schema_history_ext_ai')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 62000 AND 62503",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("启用态双库迁移 220 十表与 62000~62503 种子并贯通模型加密托管与版本化提示词全闭环")
    void shouldMigrateAndRunModelAndPromptEngineAcrossDualDialects(String mode) throws Exception {
        HttpServer mockServer = startMockAiServer();
        String dbUrl = "jdbc:h2:mem:ext_ai_" + mode + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            Environment env = ctx.getEnvironment();
            // 1. 验证对称共享文档底座 OR 推导（ext-document=false 时由 ext-ai 激活）与安全基线锁死
            assertThat(env.getProperty("ateng.boot.document.enabled")).isEqualTo("true");
            assertThat(env.getProperty("ateng.boot.document.word.spring-el-enabled")).isEqualTo("false");
            assertThat(env.getProperty("ateng.boot.milvus.langchain4j.enabled")).isEqualTo("false");

            SolidExtensionDescriptor aiDescriptor = ctx.getBeansOfType(SolidExtensionDescriptor.class).values().stream()
                    .filter(d -> "ai".equals(d.getExtensionId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(aiDescriptor.exposeBeforeLogin()).isFalse();
            assertThat(aiDescriptor.isTenantPackageGated()).isTrue();
            assertThat(aiDescriptor.isMonolithOnlyForFrontend()).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN ("
                            + "'ext_ai_model','ext_ai_prompt','ext_ai_kb','ext_ai_kb_doc',"
                            + "'ext_ai_assistant','ext_ai_session','ext_ai_quota_policy',"
                            + "'ext_ai_kb_chunk','ext_ai_message','ext_ai_audit_log',"
                            + "'flyway_schema_history_ext_ai')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 62000 AND 62503",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(11);
            assertThat(menuCount).isEqualTo(18);

            MockMvc mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) ctx).build();
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String baseUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort();

            // 2. 平台非观察态新建平台共享 CHAT 模型（校验加密入库、响应零明文、审计排密）
            String secretApiKey = "sk-platform-real-secret-8899";
            String createPlatformChat = mapper.writeValueAsString(Map.ofEntries(
                    Map.entry("modelCode", "plat-gpt"),
                    Map.entry("modelName", "平台共享对话模型"),
                    Map.entry("modelType", "CHAT"),
                    Map.entry("providerCode", "OPENAI_COMPATIBLE"),
                    Map.entry("baseUrl", baseUrl + "/v1"),
                    Map.entry("modelIdentifier", "gpt-4o-mini"),
                    Map.entry("apiKey", secretApiKey),
                    Map.entry("customHeaders", Map.of("X-Org", "secret-org")),
                    Map.entry("supportsReasoning", true),
                    Map.entry("platformShared", true)
            ));
            MvcResult createChatRes = mockMvc.perform(post("/admin/ext/ai/models")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(createPlatformChat))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.hasApiKey").value(true))
                    .andExpect(jsonPath("$.data.apiKeyMasked").value("sk-****8899"))
                    .andExpect(jsonPath("$.data.platformShared").value(true))
                    .andReturn();
            assertThat(createChatRes.getResponse().getContentAsString())
                    .doesNotContain(secretApiKey)
                    .doesNotContain("secret-org");
            long platformChatId = mapper.readTree(createChatRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            String rawDbCipher = jdbc.queryForObject(
                    "SELECT api_key_encrypted FROM ext_ai_model WHERE id = ?",
                    String.class,
                    platformChatId
            );
            assertThat(rawDbCipher).isNotBlank().isNotEqualTo(secretApiKey);

            // 验证保留原密文（留空与传掩码哨兵）及注册表加载+变更驱逐
            AiModelRegistry aiModelRegistry = ctx.getBean(AiModelRegistry.class);
            assertThat(aiModelRegistry.getChatModel("m:" + platformChatId)).isNotNull();

            mockMvc.perform(put("/admin/ext/ai/models/{id}", platformChatId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "modelName", "平台共享对话模型V2",
                                    "apiKey", "sk-****8899"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.modelName").value("平台共享对话模型V2"));
            assertThat(aiModelRegistry.hasChatModel("m:" + platformChatId)).isFalse();

            ExtAiModel reloaded = ctx.getBean(ExtAiModelMapper.class).selectActiveByIdWithoutTenant(platformChatId);
            assertThat(reloaded.getApiKeyEncrypted()).isEqualTo(secretApiKey);

            // 3. 新建 EMBEDDING 与 DASHSCOPE RERANK 模型并对已落库模型发起探活
            long embModelId = createModelAndExtractId(mockMvc, mapper, superAdminToken, Map.of(
                    "modelCode", "plat-emb",
                    "modelName", "平台嵌入模型",
                    "modelType", "EMBEDDING",
                    "providerCode", "OPENAI_COMPATIBLE",
                    "baseUrl", baseUrl + "/v1",
                    "modelIdentifier", "bge-m3",
                    "apiKey", "sk-emb-key-1122",
                    "embeddingDimension", 4,
                    "platformShared", true
            ));
            long rerankModelId = createModelAndExtractId(mockMvc, mapper, superAdminToken, Map.of(
                    "modelCode", "plat-rerank",
                    "modelName", "百炼精排模型",
                    "modelType", "RERANK",
                    "providerCode", "DASHSCOPE",
                    "baseUrl", baseUrl,
                    "modelIdentifier", "gte-rerank",
                    "apiKey", "sk-rerank-key-3344",
                    "rerankProtocol", "DASHSCOPE",
                    "platformShared", false
            ));

            mockMvc.perform(post("/admin/ext/ai/models/{id}/test", platformChatId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.reachable").value(true));
            mockMvc.perform(post("/admin/ext/ai/models/{id}/test", embModelId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.detectedDimension").value(4));
            mockMvc.perform(post("/admin/ext/ai/models/{id}/test", rerankModelId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.reachable").value(true));

            // 4. SSRF 拦截云元数据与未白名单私网地址 (123004)
            mockMvc.perform(post("/admin/ext/ai/models")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "modelCode", "ssrf-bad",
                                    "modelName", "非法内网模型",
                                    "modelType", "CHAT",
                                    "baseUrl", "http://169.254.169.254/latest/v1",
                                    "modelIdentifier", "bad",
                                    "apiKey", "sk-bad-1234"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_MODEL_SSRF_BLOCKED.getCode()));

            // 5. 初始化业务租户 200（套餐含 62000~62503），验证平台共享只读与观察态禁设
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
                    200L, "AI企业版", 200L, "aicorp", "AI企业租户",
                    2001L, "AI管理员", "ai_admin",
                    2001L, "aiuser", "AI用户A", "Ateng@Ai2026", ALL_AI_MENUS
            ));
            String tenantToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "aicorp", "aiuser", "Ateng@Ai2026"
            );

            // 业务租户只读可见平台共享模型但禁止修改/删停/探活
            mockMvc.perform(get("/admin/ext/ai/models/{id}", platformChatId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.isShared").value(true))
                    .andExpect(jsonPath("$.data.canManage").value(false));

            mockMvc.perform(put("/admin/ext/ai/models/{id}", platformChatId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"modelName\":\"篡改共享模型\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_PLATFORM_MODEL_READONLY.getCode()));

            // 超管跨租户观察态禁止设置 platformShared=true 或编辑平台共享模型
            mockMvc.perform(post("/admin/ext/ai/models")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(SolidConstants.TENANT_HEADER_NAME, "200")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "modelCode", "obs-share-bad",
                                    "modelName", "观察态越权共享",
                                    "modelType", "CHAT",
                                    "baseUrl", baseUrl + "/v1",
                                    "modelIdentifier", "gpt-4o-mini",
                                    "apiKey", "sk-obs-1234",
                                    "platformShared", true
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_PLATFORM_MODEL_READONLY.getCode()));

            // 6. 业务租户创建自有模型并验证引用中模型禁删 (123006)
            long tenantEmbId = createModelAndExtractId(mockMvc, mapper, tenantToken, Map.of(
                    "modelCode", "corp-emb",
                    "modelName", "租户专属嵌入",
                    "modelType", "EMBEDDING",
                    "baseUrl", baseUrl + "/v1",
                    "modelIdentifier", "bge-m3",
                    "apiKey", "sk-corp-emb-9999",
                    "embeddingDimension", 4
            ));
            Timestamp now = Timestamp.from(Instant.now());
            jdbc.update(
                    "INSERT INTO ext_ai_kb (id, tenant_id, kb_code, kb_name, embedding_model_id, create_time, update_time) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                    90001L, 200L, "kb-ref", "引用测试库", tenantEmbId, now, now
            );
            mockMvc.perform(delete("/admin/ext/ai/models/{ids}", tenantEmbId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_MODEL_IN_USE.getCode()));

            jdbc.update("UPDATE ext_ai_kb SET deleted = id WHERE id = ?", 90001L);
            mockMvc.perform(delete("/admin/ext/ai/models/{ids}", tenantEmbId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 7. 单表多行版本化提示词：多版本、唯一 PROD 切流/回滚、草稿物理删、克隆与删空引用拦截
            long promptV1Id = createPromptAndExtractId(mockMvc, mapper, superAdminToken, Map.of(
                    "promptCode", "rag_qa",
                    "promptName", "知识库问答模板",
                    "label", "DRAFT",
                    "content", "V1回答：{{question}}",
                    "platformShared", true
            ));
            long promptV2Id = createPromptAndExtractId(mockMvc, mapper, superAdminToken, Map.of(
                    "promptCode", "rag_qa",
                    "promptName", "知识库问答模板",
                    "label", "PROD",
                    "content", "V2回答：{{question}}",
                    "platformShared", true
            ));

            PromptRegistry promptRegistry = ctx.getBean(PromptRegistry.class);
            promptRegistry.refresh("0", "rag_qa");
            PromptDefinition activeV2 = promptRegistry.getScoped("0", "rag_qa", "PROD");
            assertThat(activeV2.getVersion()).isEqualTo("v2");

            // 回滚 v1 为 PROD（v2 自动退为 DRAFT）
            mockMvc.perform(post("/admin/ext/ai/prompts/{id}/promote", promptV1Id)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"targetLabel\":\"PROD\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.label").value("PROD"));
            assertThat(promptRegistry.getScoped("0", "rag_qa", "PROD").getVersion()).isEqualTo("v1");

            // 草稿物理删除防碰撞测试
            long draftV3Id = createPromptAndExtractId(mockMvc, mapper, superAdminToken, Map.of(
                    "promptCode", "rag_qa",
                    "promptName", "知识库问答模板",
                    "label", "DRAFT",
                    "content", "V3草稿",
                    "platformShared", true
            ));
            mockMvc.perform(delete("/admin/ext/ai/prompts/{id}", draftV3Id)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            Integer remainingDraftV3 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_ai_prompt WHERE id = ?", Integer.class, draftV3Id
            );
            assertThat(remainingDraftV3).isZero();

            // 业务租户禁止修改平台提示词 (123009)，允许一键克隆至本租户并在被启用助手绑定时禁删空最后版本 (123010)
            mockMvc.perform(put("/admin/ext/ai/prompts/{id}", promptV1Id)
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"content\":\"越权修改\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_PLATFORM_PROMPT_READONLY.getCode()));

            MvcResult cloneRes = mockMvc.perform(post("/admin/ext/ai/prompts/{id}/clone", promptV1Id)
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"targetPromptCode\":\"corp_rag_qa\",\"targetLabel\":\"PROD\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.isShared").value(false))
                    .andExpect(jsonPath("$.data.versionNo").value(1))
                    .andReturn();
            long clonedPromptId = mapper.readTree(cloneRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            jdbc.update(
                    "INSERT INTO ext_ai_assistant (id, tenant_id, assistant_code, assistant_name, prompt_code, status, create_time, update_time) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    91001L, 200L, "corp-helper", "企业专属助手", "corp_rag_qa", 0, now, now
            );
            mockMvc.perform(delete("/admin/ext/ai/prompts/{id}", clonedPromptId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_PROMPT_IN_USE.getCode()));

            assertThat(promptV2Id).isPositive();

            // 8. 核验操作审计表绝无模型明文密钥残留
            Integer leakedLogCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_oper_log WHERE request_params LIKE ? OR request_params LIKE ?",
                    Integer.class,
                    "%" + secretApiKey + "%",
                    "%secret-org%"
            );
            assertThat(leakedLogCount).isZero();
        } finally {
            mockServer.stop(0);
        }
    }

    private static long createModelAndExtractId(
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

    private static long createPromptAndExtractId(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            Map<String, Object> body
    ) throws Exception {
        MvcResult res = mockMvc.perform(post("/admin/ext/ai/prompts")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private static HttpServer startMockAiServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> writeJson(exchange, """
                {
                  "id": "chatcmpl-int-1",
                  "object": "chat.completion",
                  "created": 1700000000,
                  "model": "gpt-4o-mini",
                  "choices": [{
                    "index": 0,
                    "message": {"role": "assistant", "content": "ok"},
                    "finish_reason": "stop"
                  }],
                  "usage": {"prompt_tokens": 2, "completion_tokens": 1, "total_tokens": 3}
                }
                """));
        server.createContext("/v1/embeddings", exchange -> writeJson(exchange, """
                {
                  "object": "list",
                  "data": [{"object": "embedding", "index": 0, "embedding": [0.1, 0.2, 0.3, 0.4]}],
                  "model": "bge-m3",
                  "usage": {"prompt_tokens": 1, "total_tokens": 1}
                }
                """));
        server.createContext("/api/v1/services/rerank/text-rerank/text-rerank", exchange -> writeJson(exchange, """
                {
                  "request_id": "req-ds-int-1",
                  "output": {
                    "results": [{"index": 0, "relevance_score": 0.95}]
                  }
                }
                """));
        server.start();
        return server;
    }

    private static void writeJson(com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean aiEnabled,
            boolean tenantEnabled
    ) {
        return new SpringApplicationBuilder(SolidApplication.class)
                .profiles("test")
                .properties(
                        "server.port=0",
                        "spring.datasource.url=" + dbUrl,
                        "spring.datasource.driver-class-name=org.h2.Driver",
                        "spring.datasource.username=sa",
                        "spring.datasource.password=",
                        "spring.flyway.enabled=true",
                        "ateng.solid.init.enabled=true",
                        "ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "ateng.solid.auth.captcha-enabled=false",
                        "ateng.solid.tenant.enabled=" + tenantEnabled,
                        "ateng.boot.mybatis-plus.tenant.enabled=" + tenantEnabled,
                        "ateng.solid.ext.document.enabled=false",
                        "ateng.solid.ext.ai.enabled=" + aiEnabled,
                        "ateng.solid.ext.ai.allowed-internal-hosts[0]=127.0.0.1",
                        "ateng.boot.mybatis-plus.crypto.secret-key=AtengSolidTestAesSecretKey202632",
                        "ateng.boot.storage.type=local"
                )
                .run();
    }
}
