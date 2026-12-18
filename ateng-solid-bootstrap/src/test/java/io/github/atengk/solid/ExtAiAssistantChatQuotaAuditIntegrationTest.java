package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.ai.AiChatCommand;
import io.github.atengk.solid.common.spi.ai.AiChatResult;
import io.github.atengk.solid.common.spi.ai.AiKnowledgeHit;
import io.github.atengk.solid.common.spi.ai.AiKnowledgeSearchCommand;
import io.github.atengk.solid.common.spi.ai.AiPromptRenderCommand;
import io.github.atengk.solid.common.spi.ai.SolidAiService;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-ai} 企业助手、强隐私会话、命名 SSE 流式生成与取消、双层硬配额、永久脱敏审计、
 * {@link SolidAiService} SPI 与 {@link UserDeletedEvent} 离职联动清理双库 H2 全链路集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtAiAssistantChatQuotaAuditIntegrationTest {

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

    @ParameterizedTest(name = "双库企业助手对话配额审计全链路：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("双库验证助手保护、命名SSE与取消重生成、强隐私隔离、双层硬配额与脱敏审计及SPI全闭环")
    void shouldVerifyFullAssistantChatQuotaAuditAndSpiAcrossDualDialects(String mode) throws Exception {
        MockChatControl chatControl = new MockChatControl();
        HttpServer mockAiServer = startMockChatAiServer(chatControl);
        String dbUrl = "jdbc:h2:mem:ext_ai_chat_" + mode + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        try (ConfigurableApplicationContext ctx = startContext(dbUrl)) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            SolidAiService solidAiService = ctx.getBean(SolidAiService.class);
            SolidExtAiProperties aiProperties = ctx.getBean(SolidExtAiProperties.class);

            assertThat(solidAiService.isEnabled()).isTrue();

            // 1. 初始化租户 300（管理员 3001 + 同租户同事 3002）与隔离租户 301（3011），以及平台模型
            seedTenantsAndUsers(ctx);
            String adminToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "aichatcorp", "chatadmin", "Ateng@Chat2026");
            String colleagueToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "aichatcorp", "chatuser", "Ateng@Chat2026");
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String aiBaseUrl = "http://127.0.0.1:" + mockAiServer.getAddress().getPort();

            // 创建租户对话模型、平台共享对话模型与租户内提示词
            long chatModelId = createModel(mockMvc, mapper, adminToken, Map.of(
                    "modelCode", "tenant-qwen",
                    "modelName", "租户千问推理模型",
                    "modelType", "CHAT",
                    "baseUrl", aiBaseUrl + "/v1",
                    "modelIdentifier", "qwen-mock-reasoning",
                    "apiKey", "sk-tenant-chat-key-1111",
                    "supportsReasoning", true,
                    "inputPricePerMillion", 2.0,
                    "outputPricePerMillion", 8.0
            ));
            createModel(mockMvc, mapper, superAdminToken, Map.of(
                    "modelCode", "platform-shared-chat",
                    "modelName", "平台只读共享大模型",
                    "modelType", "CHAT",
                    "baseUrl", aiBaseUrl + "/v1",
                    "modelIdentifier", "gpt-platform-shared",
                    "apiKey", "sk-platform-chat-key-2222",
                    "platformShared", true
            ));
            createAndPublishPrompt(mockMvc, mapper, adminToken, "qa-sys-prompt", "智能问答系统模板",
                    "你是{{orgName}}的企业助手，请简洁回答。");

            // 2. 创建全员知识库（BM25_ONLY）并上传文档，再创建一个 PRIVATE 私有知识库（禁止被公开助手绑定）
            long publicKbId = createKbAndUploadManual(mockMvc, mapper, adminToken,
                    "corp-handbook", "员工手册库", "ALL_TENANT",
                    "差旅报销标准：出差员工每日餐饮补贴 150 元，必须在月底前发起报销申请。");
            long privateKbId = createKbAndUploadManual(mockMvc, mapper, adminToken,
                    "boss-private-kb", "高管私有笔记库", "PRIVATE",
                    "绝密并购备忘录内容，禁止非创建者检索。");

            // 3. 验证内置 default 助手懒初始化、123018 删/改编码保护及 123017 私有库防外泄
            MvcResult asstPageRes = mockMvc.perform(get("/admin/ext/ai/assistants/page")
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode asstRecords = mapper.readTree(asstPageRes.getResponse().getContentAsString()).path("data").path("records");
            assertThat(asstRecords.isArray()).isTrue();
            assertThat(asstRecords).hasSize(1);
            long defaultAsstId = asstRecords.get(0).path("id").asLong();
            assertThat(asstRecords.get(0).path("assistantCode").asText()).isEqualTo("default");
            assertThat(asstRecords.get(0).path("builtIn").asBoolean()).isTrue();

            mockMvc.perform(delete("/admin/ext/ai/assistants/{ids}", defaultAsstId)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_ASSISTANT_BUILTIN_PROTECTED.getCode()));
            mockMvc.perform(put("/admin/ext/ai/assistants/{id}", defaultAsstId)
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("assistantCode", "hacked"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_ASSISTANT_BUILTIN_PROTECTED.getCode()));

            // 非 PRIVATE 助手尝试绑定 PRIVATE 知识库必须触发 123017
            mockMvc.perform(post("/admin/ext/ai/assistants")
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "assistantCode", "leak-helper",
                                    "assistantName", "越权助手",
                                    "chatModelId", chatModelId,
                                    "visibilityScope", "ALL_TENANT",
                                    "kbIds", List.of(privateKbId)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_ASSISTANT_PRIVATE_KB_FORBIDDEN.getCode()));

            // 合法创建绑定公开知识库的全员助手 + 仅创建者可见的私有助手（绑私有知识库，供后续离职清理验证）
            long ragAsstId = createAssistant(mockMvc, mapper, adminToken, Map.of(
                    "assistantCode", "finance-rag-asst",
                    "assistantName", "制度问答助手",
                    "chatModelId", chatModelId,
                    "promptCode", "qa-sys-prompt",
                    "kbIds", List.of(publicKbId),
                    "topK", 3,
                    "minScore", 0.0,
                    "visibilityScope", "ALL_TENANT",
                    "openingMessage", "欢迎咨询公司报销制度"
            ));
            long privateAsstId = createAssistant(mockMvc, mapper, colleagueToken, Map.of(
                    "assistantCode", "colleague-private-asst",
                    "assistantName", "同事私人助手",
                    "chatModelId", chatModelId,
                    "visibilityScope", "PRIVATE"
            ));
            // 仅绑定私有库的非本人可用性校验：可用清单中不应泄露 colleague 的 PRIVATE 助手
            MvcResult availRes = mockMvc.perform(get("/admin/ext/ai/assistants/available")
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(availRes.getResponse().getContentAsString()).doesNotContain("colleague-private-asst");

            // 4. 命名 SSE 流式对话（首次自动建会话 -> meta -> rag_retrieved -> reasoning -> text -> citation -> done）
            MvcResult streamMvc = mockMvc.perform(post("/admin/ext/ai/chat/stream")
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "assistantId", ragAsstId,
                                    "message", "请告知差旅餐饮报销标准，联系方式 13812345678，密钥 sk-usersecret99887766"
                            ))))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            String firstStreamId = streamMvc.getResponse().getHeader("X-Ai-Stream-Id");
            String firstSessionIdHeader = streamMvc.getResponse().getHeader("X-Ai-Session-Id");
            assertThat(firstStreamId).isNotBlank();
            assertThat(firstSessionIdHeader).isNotBlank();
            long sessionId = Long.parseLong(firstSessionIdHeader);

            MvcResult completedSse = mockMvc.perform(asyncDispatch(streamMvc))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-Accel-Buffering", "no"))
                    .andExpect(header().string("X-Ai-Stream-Id", firstStreamId))
                    .andReturn();
            String sseBody = completedSse.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(sseBody).contains("event:meta");
            assertThat(sseBody).contains("event:rag_retrieved");
            assertThat(sseBody).contains("event:reasoning");
            assertThat(sseBody).contains("event:text");
            assertThat(sseBody).contains("event:citation");
            assertThat(sseBody).contains("event:done");
            assertThat(sseBody).contains("[DONE]");

            // 强隐私验证：他人（chatuser）与跨租户观察态均被 123019 拦截
            mockMvc.perform(get("/admin/ext/ai/sessions/{id}/messages", sessionId)
                            .header(ADMIN_TOKEN_HEADER, colleagueToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_SESSION_FORBIDDEN.getCode()));
            mockMvc.perform(post("/admin/ext/ai/chat/stream")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header("X-Tenant-Id", "300")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("message", "观察态偷发"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_SESSION_FORBIDDEN.getCode()));

            // 验证本人会话消息落库与末尾 regenerateMessageId 替换旧消息 (replaced=1)
            MvcResult msgsRes = mockMvc.perform(get("/admin/ext/ai/sessions/{id}/messages", sessionId)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode msgArray = mapper.readTree(msgsRes.getResponse().getContentAsString()).path("data");
            assertThat(msgArray).hasSize(2);
            long firstAssistantMsgId = msgArray.get(1).path("id").asLong();
            assertThat(msgArray.get(1).path("reasoningContent").asText()).isNotBlank();
            assertThat(msgArray.get(1).path("citations").isArray()).isTrue();

            MvcResult regenMvc = mockMvc.perform(post("/admin/ext/ai/chat/stream")
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "sessionId", sessionId,
                                    "regenerateMessageId", firstAssistantMsgId
                            ))))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            mockMvc.perform(asyncDispatch(regenMvc)).andExpect(status().isOk());

            MvcResult afterRegenMsgs = mockMvc.perform(get("/admin/ext/ai/sessions/{id}/messages", sessionId)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode regenArray = mapper.readTree(afterRegenMsgs.getResponse().getContentAsString()).path("data");
            assertThat(regenArray).hasSize(2);
            assertThat(regenArray.get(1).path("id").asLong()).isNotEqualTo(firstAssistantMsgId);
            Integer replacedFlag = jdbc.queryForObject(
                    "SELECT replaced FROM ext_ai_message WHERE id = ?", Integer.class, firstAssistantMsgId
            );
            assertThat(replacedFlag).isEqualTo(1);

            // 5. 流式生成中主动取消（123020 防越权 + 本人取消成功并落库 CANCELLED & 估算记账 estimated=1）
            chatControl.armSlowStream();
            MvcResult slowStreamMvc = mockMvc.perform(post("/admin/ext/ai/chat/stream")
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "sessionId", sessionId,
                                    "message", "请生成一份很长的制度说明"
                            ))))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            String slowStreamId = slowStreamMvc.getResponse().getHeader("X-Ai-Stream-Id");
            assertThat(chatControl.awaitStreamStarted()).isTrue();

            // 同租户其他用户尝试中止他人的 streamId 必须被 123020 拦截
            mockMvc.perform(post("/admin/ext/ai/chat/cancel/{streamId}", slowStreamId)
                            .header(ADMIN_TOKEN_HEADER, colleagueToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_STREAM_CANCEL_FORBIDDEN.getCode()));

            // 本人取消流式生成，随后放行服务端释放连接并完成异步调度
            mockMvc.perform(post("/admin/ext/ai/chat/cancel/{streamId}", slowStreamId)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            chatControl.releaseSlowStream();
            mockMvc.perform(asyncDispatch(slowStreamMvc)).andExpect(status().isOk());

            MvcResult afterCancelMsgs = mockMvc.perform(get("/admin/ext/ai/sessions/{id}/messages", sessionId)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode cancelMsgArray = mapper.readTree(afterCancelMsgs.getResponse().getContentAsString()).path("data");
            assertThat(cancelMsgArray.get(cancelMsgArray.size() - 1).path("status").asText()).isEqualTo("CANCELLED");

            // 6. 双层硬配额管控（单人禁止 123023、物理删恢复租户默认、统计与脱敏只读审计查询）
            MvcResult upsertUserZeroRes = mockMvc.perform(put("/admin/ext/ai/quotas/policies")
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "scopeType", "USER_OVERRIDE",
                                    "targetUserId", 3001L,
                                    "modelId", 0L,
                                    "dailyRequestLimit", 0L
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long zeroPolicyId = mapper.readTree(upsertUserZeroRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            mockMvc.perform(post("/admin/ext/ai/chat/stream")
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("sessionId", sessionId, "message", "配额零拦截测试"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAiResultCode.AI_QUOTA_USER_REQUEST_EXCEEDED.getCode()));

            // 物理删除该特例并核验可立即恢复默认 & 查询本人配额概览
            mockMvc.perform(delete("/admin/ext/ai/quotas/policies/{id}", zeroPolicyId)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            Integer remainingPolicy = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM ext_ai_quota_policy WHERE id = ?", Integer.class, zeroPolicyId
            );
            assertThat(remainingPolicy).isZero();

            MvcResult mySummaryRes = mockMvc.perform(get("/admin/ext/ai/quotas/my-summary")
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long dailyUsed = Long.parseLong(mapper.readTree(mySummaryRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("userDailyRequestsUsed").asText());
            assertThat(dailyUsed).isPositive();

            // 7. 验证永久脱敏只读审计表：手机号/sk密钥已脱敏且绝不为空，包含 CANCELLED & estimated=1 记录
            MvcResult auditPage = mockMvc.perform(get("/admin/ext/ai/audit/logs/page")
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String auditJson = auditPage.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(auditJson).doesNotContain("13812345678");
            assertThat(auditJson).doesNotContain("sk-usersecret99887766");
            assertThat(auditJson).contains("CANCELLED");

            MvcResult auditSummaryRes = mockMvc.perform(get("/admin/ext/ai/audit/summary")
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long totalRequests = Long.parseLong(mapper.readTree(auditSummaryRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("totalRequests").asText());
            assertThat(totalRequests).isPositive();

            // 8. 验证 SolidAiService SPI：按 modelCode 默认关闭平台回落 (123002)，开启后正常调用，及检索/渲染提示词
            assertThatThrownBy(() -> solidAiService.chat(new AiChatCommand(
                    300L, 3001L, "chatadmin", null, "platform-shared-chat",
                    null, null, null, "跨租户平台模型开关默认拦截验证", null, null, null
            )))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getResultCode())
                    .isEqualTo(ExtAiResultCode.AI_MODEL_UNAVAILABLE);

            aiProperties.setAllowPlatformModelFallback(true);
            AiChatResult spiChatResult = solidAiService.chat(new AiChatCommand(
                    300L, 3001L, "chatadmin", "finance-rag-asst", null,
                    null, Map.of("orgName", "阿腾科技"), null, "差旅餐饮补贴多少",
                    List.of("corp-handbook", "boss-private-kb"), null, null
            ));
            assertThat(spiChatResult.available()).isTrue();
            assertThat(spiChatResult.content()).isNotBlank();

            List<AiKnowledgeHit> spiHits = solidAiService.searchKnowledge(new AiKnowledgeSearchCommand(
                    300L, 3002L, List.of("corp-handbook", "boss-private-kb"), "差旅餐饮", 3, 0.0, null
            ));
            // 仅命中全员可见的 corp-handbook，绝不能跨权限召回高管 PRIVATE 私有知识库
            assertThat(spiHits).isNotEmpty();
            assertThat(spiHits).noneMatch(h -> "boss-private-kb".equals(h.kbCode()));

            String renderedPrompt = solidAiService.renderPrompt(new AiPromptRenderCommand(
                    300L, "qa-sys-prompt", "PROD", Map.of("orgName", "阿腾科技")
            ));
            assertThat(renderedPrompt).contains("阿腾科技");

            // 9. 验证 UserDeletedEvent 联动软删离职用户的个人会话、PRIVATE 助手与 PRIVATE 知识库，同时永久保留审计流水
            long auditCountBeforeDelete = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM ext_ai_audit_log WHERE tenant_id = 300", Long.class
            );
            ctx.publishEvent(UserDeletedEvent.builder()
                    .tenantId(300L)
                    .userIds(List.of(3001L, 3002L))
                    .build());

            Integer remainingSessions = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM ext_ai_session WHERE tenant_id = 300 AND deleted = 0", Integer.class
            );
            Integer remainingPrivateAsst = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM ext_ai_assistant WHERE id = ? AND deleted = 0", Integer.class, privateAsstId
            );
            Integer remainingPrivateKb = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM ext_ai_kb WHERE id = ? AND deleted = 0", Integer.class, privateKbId
            );
            long auditCountAfterDelete = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM ext_ai_audit_log WHERE tenant_id = 300", Long.class
            );
            assertThat(remainingSessions).isZero();
            assertThat(remainingPrivateAsst).isZero();
            assertThat(remainingPrivateKb).isZero();
            assertThat(auditCountAfterDelete).isEqualTo(auditCountBeforeDelete);
        } finally {
            mockAiServer.stop(0);
        }
    }

    private long createModel(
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

    private void createAndPublishPrompt(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String code,
            String name,
            String content
    ) throws Exception {
        MvcResult res = mockMvc.perform(post("/admin/ext/ai/prompts")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promptCode", code,
                                "promptName", name,
                                "content", content,
                                "label", "PROD"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        assertThat(res.getResponse().getContentAsString()).contains(code);
    }

    private long createKbAndUploadManual(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String kbCode,
            String kbName,
            String visibilityScope,
            String manualContent
    ) throws Exception {
        MvcResult kbRes = mockMvc.perform(post("/admin/ext/ai/kbs")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "kbCode", kbCode,
                                "kbName", kbName,
                                "retrievalMode", "BM25_ONLY",
                                "visibilityScope", visibilityScope
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long kbId = mapper.readTree(kbRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        mockMvc.perform(post("/admin/ext/ai/kbs/{kbId}/docs/manual", kbId)
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "docName", kbCode + ".md",
                                "content", manualContent
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 等待异步 BM25 切片摄取达到 READY
        for (int i = 0; i < 40; i++) {
            MvcResult docPage = mockMvc.perform(get("/admin/ext/ai/kbs/{kbId}/docs/page", kbId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode recs = mapper.readTree(docPage.getResponse().getContentAsString()).path("data").path("records");
            if (recs.size() > 0 && "READY".equals(recs.get(0).path("parseStatus").asText())) {
                break;
            }
            Thread.sleep(100);
        }
        return kbId;
    }

    private long createAssistant(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            Map<String, Object> body
    ) throws Exception {
        MvcResult res = mockMvc.perform(post("/admin/ext/ai/assistants")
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
                300L, "AI全栈企业版", 300L, "aichatcorp", "智能对话测试公司",
                3001L, "AI管理员", "ai_admin",
                3001L, "chatadmin", "AI管理员", "Ateng@Chat2026", ALL_AI_MENUS
        ));
        TenantContextHolder.runWithTenant(300L, () -> {
            io.github.atengk.solid.system.entity.SysUser user2 = new io.github.atengk.solid.system.entity.SysUser();
            user2.setId(3002L);
            user2.setTenantId(300L);
            user2.setUsername("chatuser");
            user2.setNickname("普通员工");
            user2.setPassword(io.github.atengk.boot.core.util.PasswordUtil.hash("Ateng@Chat2026"));
            user2.setStatus(io.github.atengk.solid.common.enums.CommonStatusEnum.NORMAL.getCode());
            mappers.userMapper().insert(user2);

            io.github.atengk.solid.system.entity.SysUserRole ur = new io.github.atengk.solid.system.entity.SysUserRole();
            ur.setTenantId(300L);
            ur.setUserId(3002L);
            ur.setRoleId(3001L);
            mappers.userRoleMapper().insert(ur);
        });
    }

    private static HttpServer startMockChatAiServer(MockChatControl control) throws IOException {
        ObjectMapper om = new ObjectMapper();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            JsonNode req = om.readTree(reqBytes);
            boolean stream = req.path("stream").asBoolean(false);
            if (!stream) {
                Map<String, Object> body = Map.of(
                        "id", "chatcmpl-sync-1",
                        "object", "chat.completion",
                        "model", req.path("model").asText("mock-chat"),
                        "choices", List.of(Map.of(
                                "index", 0,
                                "message", Map.of(
                                        "role", "assistant",
                                        "content", "<think>分析规范条文</think>根据企业规定，出差餐饮每日补贴 150 元 [1]。"
                                ),
                                "finish_reason", "stop"
                        )),
                        "usage", Map.of("prompt_tokens", 20, "completion_tokens", 18, "total_tokens", 38)
                );
                byte[] resp = om.writeValueAsBytes(body);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
                return;
            }

            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                List<String> frames = new ArrayList<>();
                frames.add("data: " + om.writeValueAsString(Map.of(
                        "id", "chatcmpl-s1",
                        "choices", List.of(Map.of("index", 0, "delta", Map.of("reasoning_content", "检索规章制度中...")))
                )) + "\n\n");
                frames.add("data: " + om.writeValueAsString(Map.of(
                        "id", "chatcmpl-s1",
                        "choices", List.of(Map.of("index", 0, "delta", Map.of("content", "出差每日餐饮报销上限 150 元 [1]。")))
                )) + "\n\n");
                os.write(frames.get(0).getBytes(StandardCharsets.UTF_8));
                os.flush();
                os.write(frames.get(1).getBytes(StandardCharsets.UTF_8));
                os.flush();

                if (control.slowArmed.get()) {
                    control.markStarted();
                    control.awaitRelease();
                } else {
                    String finalFrame = "data: " + om.writeValueAsString(Map.of(
                            "id", "chatcmpl-s1",
                            "choices", List.of(Map.of("index", 0, "delta", Collections.emptyMap(), "finish_reason", "stop")),
                            "usage", Map.of("prompt_tokens", 25, "completion_tokens", 22, "total_tokens", 47)
                    )) + "\n\ndata: [DONE]\n\n";
                    os.write(finalFrame.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
            } catch (Exception ignored) {
                // 客户端主动断流中止
            }
        });
        server.start();
        return server;
    }

    private static ConfigurableApplicationContext startContext(String dbUrl) {
        return new SpringApplicationBuilder(SolidApplication.class)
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
                        "--ateng.boot.mybatis-plus.crypto.secret-key=AtengSolidTestAesSecretKey202632",
                        "--ateng.boot.storage.type=local"
                );
    }

    static class MockChatControl {
        final AtomicBoolean slowArmed = new AtomicBoolean(false);
        volatile CountDownLatch startedLatch = new CountDownLatch(0);
        volatile CountDownLatch releaseLatch = new CountDownLatch(0);

        void armSlowStream() {
            startedLatch = new CountDownLatch(1);
            releaseLatch = new CountDownLatch(1);
            slowArmed.set(true);
        }

        void markStarted() {
            startedLatch.countDown();
        }

        boolean awaitStreamStarted() throws InterruptedException {
            return startedLatch.await(10, TimeUnit.SECONDS);
        }

        void releaseSlowStream() {
            slowArmed.set(false);
            releaseLatch.countDown();
        }

        void awaitRelease() {
            try {
                releaseLatch.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
