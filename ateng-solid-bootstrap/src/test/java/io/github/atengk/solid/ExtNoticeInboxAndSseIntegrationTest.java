package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.realtime.properties.RealtimeProperties;
import io.github.atengk.boot.realtime.sse.AtengSseController;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.boot.realtime.websocket.AtengWebSocketHandler;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.notice.entity.ExtNotice;
import io.github.atengk.solid.ext.notice.entity.ExtNoticeReceipt;
import io.github.atengk.solid.ext.notice.entity.ExtNoticeUserPref;
import io.github.atengk.solid.ext.notice.enums.NoticeLevelEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeStatusEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTargetTypeEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTypeEnum;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeReceiptMapper;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeUserPrefMapper;
import io.github.atengk.solid.ext.notice.spi.SseNoticeChannelSender;
import io.github.atengk.solid.system.entity.SysUser;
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
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 通知个人收件箱、双视角归属租户门禁、全员零扇出历史隔离、隐藏不伪造已读、
 * 零方言两步全部已读与可选 SSE 实时通道全链路双库（MySQL / PostgreSQL）集成测试。
 *
 * @author Ateng
 * @since 2026-12-05
 */
class ExtNoticeInboxAndSseIntegrationTest {

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("realtime-enabled=false 时应当完全禁止装配 /sse/realtime、/ws/realtime 与 /admin/ext/notice/stream")
    void shouldNotAssembleRealtimeEndpointsWhenRealtimeDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_notice_rt_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, false, true)) {
            assertThat(ctx.getBeansOfType(AtengSseController.class)).isEmpty();
            assertThat(ctx.getBeansOfType(RealtimeTemplate.class)).isEmpty();
            assertThat(ctx.getBeansOfType(SseNoticeChannelSender.class)).isEmpty();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            mockMvc.perform(get("/sse/realtime").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
            mockMvc.perform(get("/ws/realtime").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
            mockMvc.perform(get("/admin/ext/notice/stream").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @Test
    @DisplayName("仅开启 screen 实时而关闭 notice 实时时应当激活共享实时底座与 WS 且不装配 AtengSseController")
    void shouldSupportFourSharedRealtimeStatesWithoutManualMasterToggle() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_notice_rt_ws_only_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(
                dbUrl, true, false, true,
                "--ateng.solid.ext.screen.enabled=true",
                "--ateng.solid.ext.screen.realtime-enabled=true"
        )) {
            RealtimeProperties rtProps = ctx.getBean(RealtimeProperties.class);
            assertThat(rtProps.isEnabled()).isTrue();
            assertThat(rtProps.getSse().isEnabled()).isFalse();
            assertThat(rtProps.getWebsocket().isEnabled()).isTrue();
            assertThat(rtProps.getCoalesce().getWindow()).isEqualTo(Duration.ofMillis(300));

            assertThat(ctx.getBeansOfType(RealtimeTemplate.class)).isNotEmpty();
            assertThat(ctx.getBeansOfType(AtengWebSocketHandler.class)).isNotEmpty();
            assertThat(ctx.getBeansOfType(AtengSseController.class)).isEmpty();
            assertThat(ctx.getBeansOfType(SseNoticeChannelSender.class)).isEmpty();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/notice/stream").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @Test
    @DisplayName("关闭主开关而仅开启 realtime 时前置拦截器应当精准拦截 /admin/ext/notice/stream")
    void shouldRejectSseWhenOnlyRealtimeEnabledWithoutNoticeMainSwitch() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_notice_rt_mis_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(
                dbUrl, false, true, false,
                "--ateng.boot.realtime.enabled=true",
                "--ateng.boot.realtime.sse.enabled=true"
        )) {
            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            mockMvc.perform(get("/admin/ext/notice/stream").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111009));
        }
    }

    @ParameterizedTest(name = "个人收件箱与 SSE 双库全链路：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("归属租户套餐门禁、超管观察态锁定0、ALL新员工时间边界、隐藏不伪造已读、两步全已读与SSE安全断连")
    void shouldEnforcePersonalInboxZeroFanoutHideAndSseLifecycle(String h2Mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_notice_inbox_" + h2Mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + h2Mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true, true)) {
            // 1. 核对实时配置安全基线锁定与 EnvironmentPostProcessor 自动推导结果
            RealtimeProperties rtProps = ctx.getBean(RealtimeProperties.class);
            assertThat(rtProps.isEnabled()).isTrue();
            assertThat(rtProps.getSse().isEnabled()).isTrue();
            assertThat(rtProps.getWebsocket().isEnabled()).isFalse();
            assertThat(rtProps.getSse().getPath()).isEqualTo("/admin/ext/notice/stream");
            assertThat(rtProps.getCoalesce().getWindow()).isEqualTo(Duration.ofMillis(300));
            assertThat(rtProps.getCors().getAllowedOrigins()).isEmpty();
            assertThat(rtProps.getCors().isAllowCredentials()).isFalse();
            assertThat(rtProps.getAuth().getLoginType()).isEqualTo("admin");
            assertThat(rtProps.getAuth().getTokenName()).isEqualTo("satoken-admin");
            assertThat(rtProps.getHeartbeat().getInterval()).isEqualTo(Duration.ofSeconds(25));
            assertThat(rtProps.getHeartbeat().getIdleTimeout()).isEqualTo(Duration.ofSeconds(60));

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            long tenantAId = 9701L;
            long tenantBId = 9702L;
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    9700L, "含通知套餐", tenantAId, "T9701", "已购通知租户",
                    9720L, "普通员", "user_a",
                    9730L, "usera9701", "用户A", "Ateng@9701",
                    List.of(52000L, 52001L, 52002L)
            ));
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    9710L, "无通知基础套餐", tenantBId, "T9702", "未购通知租户",
                    9725L, "普通员", "user_b",
                    9740L, "userb9702", "用户B", "Ateng@9702",
                    List.of(2000L)
            ));

            // 调整用户A createTime 为 1 小时前，便于精确验证 ALL 历史公告时间下界
            LocalDateTime userCreateBoundary = LocalDateTime.now().minusHours(1).truncatedTo(ChronoUnit.SECONDS);
            SysUserMapper sysUserMapper = ctx.getBean(SysUserMapper.class);
            TenantContextHolder.runWithTenant(tenantAId, () -> {
                SysUser updateUser = new SysUser();
                updateUser.setId(9730L);
                updateUser.setCreateTime(userCreateBoundary);
                sysUserMapper.updateById(updateUser);
            });

            String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String tokenA = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9701", "usera9701", "Ateng@9701");
            String tokenB = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9702", "userb9702", "Ateng@9702");

            // 2. 在租户 A 插入入职前旧 ALL 公告（2天前）与入职后新 ALL 公告（5分钟前），均为零扇出
            ExtNoticeMapper noticeMapper = ctx.getBean(ExtNoticeMapper.class);
            ExtNoticeReceiptMapper receiptMapper = ctx.getBean(ExtNoticeReceiptMapper.class);
            Long oldAllId = insertAllNotice(noticeMapper, tenantAId, "入职前历史公告", NoticeStatusEnum.PUBLISHED, userCreateBoundary.minusDays(2));
            Long newAllId = insertAllNotice(noticeMapper, tenantAId, "入职后全员公告", NoticeStatusEnum.PUBLISHED, LocalDateTime.now().minusMinutes(5).truncatedTo(ChronoUnit.SECONDS));
            Long revokedAllId = insertAllNotice(noticeMapper, tenantAId, "已撤回全员公告", NoticeStatusEnum.REVOKED, LocalDateTime.now().minusMinutes(2).truncatedTo(ChronoUnit.SECONDS));

            // 通过管理端在租户 A 发布一条定向给用户 A 的站内信
            MvcResult msgRes = mockMvc.perform(post("/admin/ext/notice")
                            .header("satoken-admin", tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "title", "定向入职欢迎信",
                                    "content", "欢迎加入团队",
                                    "noticeType", "MESSAGE",
                                    "level", "IMPORTANT",
                                    "targetType", "USER",
                                    "targetIds", List.of(9730L),
                                    "publishAction", "PUBLISH"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long msgId = Long.parseLong(
                    mapper.readTree(msgRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").asText()
            );
            waitUntilReceiptExists(receiptMapper, tenantAId, msgId, 9730L);

            // 验证 ALL 公告未预写用户 A 的回执
            Long allReceiptCountBefore = TenantContextHolder.runWithTenant(tenantAId, () ->
                    receiptMapper.selectCount(null)
            );
            assertThat(allReceiptCountBefore).isEqualTo(1L);

            // 3. 超管切租户 A 观察态下，个人接口始终锁定归属租户 0（看不到租户 A 的任何公告），且不受套餐拦截
            mockMvc.perform(get("/admin/ext/notice/unread-count")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", String.valueOf(tenantAId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").value(0));

            mockMvc.perform(get("/admin/ext/notice/inbox/page")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", String.valueOf(tenantAId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(0));

            // 未购套餐租户 B 个人收件箱与 SSE 均被拦截
            mockMvc.perform(get("/admin/ext/notice/unread-count").header("satoken-admin", tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));
            mockMvc.perform(get("/admin/ext/notice/stream").header("satoken-admin", tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111009));

            // 4. 用户 A 核验未读数（newAll + msgId = 2；旧历史公告与已撤回不可见）
            mockMvc.perform(get("/admin/ext/notice/unread-count").header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").value(2));

            mockMvc.perform(get("/admin/ext/notice/inbox/" + oldAllId).header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111001));
            mockMvc.perform(get("/admin/ext/notice/inbox/" + revokedAllId).header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111001));

            // 5. 隐藏未读定向站内信：未读数减至 1，但管理端真实 readCount 仍为 0（严防伪造已读）
            mockMvc.perform(put("/admin/ext/notice/inbox/" + msgId + "/hide").header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/notice/unread-count").header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").value(1));

            mockMvc.perform(get("/admin/ext/notice/" + msgId).header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.readCount").value(0));

            // 6. 两步法全部已读：为 newAllId 惰性补建已读回执，未读数归零，且隐藏的 msgId 仍保持未读
            mockMvc.perform(put("/admin/ext/notice/inbox/read-all").header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(put("/admin/ext/notice/inbox/read-all").header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/notice/unread-count").header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").value(0));

            mockMvc.perform(get("/admin/ext/notice/" + msgId).header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.readCount").value(0));
            mockMvc.perform(get("/admin/ext/notice/" + newAllId).header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.readCount").value(1));

            // 6.1 增量游标同步 GET /inbox/sync：非法游标 111010、元组升序续拉、包含真实 isRead/isHidden 态与观察态隔离
            mockMvc.perform(get("/admin/ext/notice/inbox/sync")
                            .param("afterNoticeId", String.valueOf(newAllId))
                            .header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111010));
            mockMvc.perform(get("/admin/ext/notice/inbox/sync")
                            .param("limit", "0")
                            .header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111010));
            mockMvc.perform(get("/admin/ext/notice/inbox/sync")
                            .header("satoken-admin", tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));
            mockMvc.perform(get("/admin/ext/notice/inbox/sync")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", String.valueOf(tenantAId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.items.length()").value(0))
                    .andExpect(jsonPath("$.data.hasMore").value(false));

            // 按 limit=1 首次同步：应先返回最早的 newAllId（已读、未隐藏），hasMore=true
            MvcResult syncPage1 = mockMvc.perform(get("/admin/ext/notice/inbox/sync")
                            .param("limit", "1")
                            .header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].id").value(String.valueOf(newAllId)))
                    .andExpect(jsonPath("$.data.items[0].isRead").value(1))
                    .andExpect(jsonPath("$.data.items[0].isHidden").value(0))
                    .andExpect(jsonPath("$.data.hasMore").value(true))
                    .andReturn();
            JsonNode sync1Data = mapper.readTree(syncPage1.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data");
            String nextSince = sync1Data.path("nextSincePublishTime").asText();
            String nextAfterId = sync1Data.path("nextAfterNoticeId").asText();

            // 携带上一批游标续拉：返回已隐藏但未读的 msgId（真实 isHidden=1, isRead=0），hasMore=false
            mockMvc.perform(get("/admin/ext/notice/inbox/sync")
                            .param("sincePublishTime", nextSince)
                            .param("afterNoticeId", nextAfterId)
                            .param("limit", "10")
                            .header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].id").value(String.valueOf(msgId)))
                    .andExpect(jsonPath("$.data.items[0].isRead").value(0))
                    .andExpect(jsonPath("$.data.items[0].isHidden").value(1))
                    .andExpect(jsonPath("$.data.hasMore").value(false));

            // inbox/page 增量 sincePublishTime 过滤兼容校验
            String futureCursor = LocalDateTime.now().plusMinutes(10)
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            mockMvc.perform(get("/admin/ext/notice/inbox/page")
                            .param("sincePublishTime", futureCursor)
                            .header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(0));

            // 6.2 跨端免打扰偏好 GET/PUT /preferences：默认值、111011 校验、归属租户锁定与 UserDeletedEvent 自动清理
            mockMvc.perform(get("/admin/ext/notice/preferences").header("satoken-admin", tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            mockMvc.perform(get("/admin/ext/notice/preferences").header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.dndEnabled").value(false))
                    .andExpect(jsonPath("$.data.allowUrgentBreakthrough").value(true))
                    .andExpect(jsonPath("$.data.mutedTypes.length()").value(0));

            mockMvc.perform(put("/admin/ext/notice/preferences")
                            .header("satoken-admin", tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "dndEnabled", true,
                                    "dndStartTime", "25:99",
                                    "dndEndTime", "08:00"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111011));

            mockMvc.perform(put("/admin/ext/notice/preferences")
                            .header("satoken-admin", tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "dndEnabled", true,
                                    "dndStartTime", "22:00",
                                    "dndEndTime", "08:00",
                                    "mutedTypes", List.of("ANNOUNCEMENT"),
                                    "allowUrgentBreakthrough", true
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.dndEnabled").value(true))
                    .andExpect(jsonPath("$.data.dndStartTime").value("22:00"))
                    .andExpect(jsonPath("$.data.dndEndTime").value("08:00"))
                    .andExpect(jsonPath("$.data.mutedTypes[0]").value("ANNOUNCEMENT"))
                    .andExpect(jsonPath("$.data.allowUrgentBreakthrough").value(true));

            // 超管跨租户观察态保存偏好仍写入归属租户 0，不影响租户 A 的用户偏好
            mockMvc.perform(put("/admin/ext/notice/preferences")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", String.valueOf(tenantAId))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "dndEnabled", true,
                                    "allowUrgentBreakthrough", false
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.allowUrgentBreakthrough").value(false));

            ExtNoticeUserPrefMapper prefMapper = ctx.getBean(ExtNoticeUserPrefMapper.class);
            Long superPrefInTenantA = TenantContextHolder.runWithTenant(tenantAId, () ->
                    prefMapper.selectCount(com.baomidou.mybatisplus.core.toolkit.Wrappers.<ExtNoticeUserPref>lambdaQuery()
                            .eq(ExtNoticeUserPref::getTenantId, tenantAId)
                            .eq(ExtNoticeUserPref::getUserId, 9730L))
            );
            assertThat(superPrefInTenantA).isEqualTo(1L);

            // 触发用户删除事件后自动物理清理租户 A 用户 9730 的免打扰偏好
            ctx.getBean(DomainEventPublisher.class).publish(UserDeletedEvent.builder()
                    .tenantId(tenantAId)
                    .userIds(List.of(9730L))
                    .build());
            Long prefAfterDelete = TenantContextHolder.runWithTenant(tenantAId, () ->
                    prefMapper.selectCount(com.baomidou.mybatisplus.core.toolkit.Wrappers.<ExtNoticeUserPref>lambdaQuery()
                            .eq(ExtNoticeUserPref::getTenantId, tenantAId)
                            .eq(ExtNoticeUserPref::getUserId, 9730L))
            );
            assertThat(prefAfterDelete).isZero();

            // 7. SSE 防参数伪造 + 正常建连 + 接收新通知投递 + 注销精确断连
            mockMvc.perform(get("/admin/ext/notice/stream")
                            .param("userId", "1")
                            .header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111009));

            mockMvc.perform(get("/admin/ext/notice/stream")
                            .param("tenantId", "0")
                            .header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111009));

            RealtimeTemplate realtimeTemplate = ctx.getBean(RealtimeTemplate.class);
            mockMvc.perform(get("/admin/ext/notice/stream")
                            .header("satoken-admin", tokenA)
                            .header("X-Tenant-Id", String.valueOf(tenantAId)))
                    .andExpect(status().isOk())
                    .andExpect(request().asyncStarted());

            assertThat(realtimeTemplate.getOnlineCountByTenant(tenantAId)).isEqualTo(1);
            assertThat(realtimeTemplate.isUserOnline("9730")).isTrue();

            // 超管携带 X-Tenant-Id 切租户观察态连入 SSE 仍锁定归属平台租户 0
            mockMvc.perform(get("/admin/ext/notice/stream")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", String.valueOf(tenantAId)))
                    .andExpect(status().isOk())
                    .andExpect(request().asyncStarted());
            assertThat(realtimeTemplate.getOnlineCountByTenant(0L)).isEqualTo(1);
            assertThat(realtimeTemplate.getOnlineCountByTenant(tenantAId)).isEqualTo(1);

            // 新发布全员公告后触发 SseNoticeChannelSender 广播不抛异常
            mockMvc.perform(post("/admin/ext/notice")
                            .header("satoken-admin", tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "title", "实时推送检验公告",
                                    "content", "正文内容",
                                    "noticeType", "ANNOUNCEMENT",
                                    "level", "NORMAL",
                                    "targetType", "ALL",
                                    "publishAction", "PUBLISH"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 用户 A 主动注销触发 RealtimeSaTokenListener 断开该租户用户 SSE 会话
            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(realtimeTemplate.getOnlineCountByTenant(tenantAId)).isZero();
        }
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean noticeEnabled,
            boolean noticeRealtimeEnabled,
            boolean multiTenant,
            String... extraArgs
    ) {
        List<String> args = new ArrayList<>(List.of(
                "--spring.profiles.active=test",
                "--server.port=0",
                "--spring.main.banner-mode=off",
                "--spring.flyway.enabled=true",
                "--spring.datasource.url=" + dbUrl,
                "--ateng.solid.init.enabled=true",
                "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                "--ateng.solid.auth.captcha-enabled=false",
                "--ateng.solid.tenant.enabled=" + multiTenant,
                "--ateng.boot.mybatis-plus.tenant.enabled=" + multiTenant,
                "--ateng.solid.ext.notice.enabled=" + noticeEnabled,
                "--ateng.solid.ext.notice.realtime-enabled=" + noticeRealtimeEnabled,
                "--ateng.solid.ext.notice.schedule-poll-interval=1h"
        ));
        if (extraArgs != null && extraArgs.length > 0) {
            Collections.addAll(args, extraArgs);
        }
        return new SpringApplicationBuilder(SolidApplication.class)
                .run(args.toArray(String[]::new));
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    private static void waitUntilReceiptExists(
            ExtNoticeReceiptMapper receiptMapper,
            long tenantId,
            long noticeId,
            long userId
    ) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            Long count = TenantContextHolder.runWithTenant(tenantId, () -> receiptMapper.selectCount(
                    com.baomidou.mybatisplus.core.toolkit.Wrappers.<ExtNoticeReceipt>lambdaQuery()
                            .eq(ExtNoticeReceipt::getTenantId, tenantId)
                            .eq(ExtNoticeReceipt::getNoticeId, noticeId)
                            .eq(ExtNoticeReceipt::getUserId, userId)
            ));
            if (count != null && count > 0L) {
                return;
            }
            Thread.sleep(50L);
        }
    }

    private static Long insertAllNotice(
            ExtNoticeMapper noticeMapper,
            long tenantId,
            String title,
            NoticeStatusEnum status,
            LocalDateTime publishTime
    ) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtNotice notice = new ExtNotice();
            notice.setTenantId(tenantId);
            notice.setTitle(title);
            notice.setContent("全员公告正文：" + title);
            notice.setNoticeType(NoticeTypeEnum.ANNOUNCEMENT.getCode());
            notice.setLevel(NoticeLevelEnum.NORMAL.getCode());
            notice.setStatus(status.getCode());
            notice.setTargetType(NoticeTargetTypeEnum.ALL.getCode());
            notice.setSnapshotRecipientCount(0);
            notice.setPublishTime(publishTime);
            if (status == NoticeStatusEnum.REVOKED) {
                notice.setRevokeTime(publishTime.plusMinutes(1));
            }
            noticeMapper.insert(notice);
            return notice.getId();
        });
    }
}
