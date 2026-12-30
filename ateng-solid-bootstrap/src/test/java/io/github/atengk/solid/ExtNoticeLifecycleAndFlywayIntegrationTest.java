package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.notice.NoopNoticeSendService;
import io.github.atengk.solid.common.spi.notice.NoticeSendCommand;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.notice.entity.ExtNotice;
import io.github.atengk.solid.ext.notice.enums.NoticeLevelEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeStatusEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTargetTypeEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTypeEnum;
import io.github.atengk.solid.ext.notice.job.ExtNoticeScheduleJob;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.spi.NoticeChannelSender;
import io.github.atengk.solid.ext.notice.spi.NoticeDispatchContext;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 通知公告扩展（{@code ext-notice}）开关隔离、H2 MySQL/PostgreSQL 双库独立 Flyway、
 * 管理全生命周期状态机、只读目标选择器 RBAC 解耦与跨租户定时 CAS 集成测试。
 *
 * @author Ateng
 * @since 2026-12-05
 */
class ExtNoticeLifecycleAndFlywayIntegrationTest {

    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态（enabled=false）下零装配、零建表、零菜单种子且接口返回 404")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_notice_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("notice");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extNoticeFlywayRegistration");
            assertThat(ctx.containsBean("extNoticeController")).isFalse();
            assertThat(ctx.containsBean("extNoticeScheduleJob")).isFalse();

            NoticeSendService disabledNoticeSendService = ctx.getBean(NoticeSendService.class);
            assertThat(disabledNoticeSendService).isInstanceOf(NoopNoticeSendService.class);
            assertThat(disabledNoticeSendService.isAvailable()).isFalse();
            assertThat(disabledNoticeSendService.sendNotice(NoticeSendCommand.builder()
                    .tenantId(0L)
                    .title("关闭态静默测试")
                    .content("应当直接跳过并返回 null")
                    .targetType(NoticeTargetTypeEnum.USER.getCode())
                    .targetIds(List.of(1L))
                    .build())).isNull();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN ('ext_notice', 'ext_notice_receipt', 'ext_notice_user_pref', 'flyway_schema_history_ext_notice')",
                    Integer.class
            );
            Integer menuSeedCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 52000 AND 52006",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuSeedCount).isZero();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/notice/page").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("启用态下双库独立 Flyway 建表、状态机全闭环、只读目标选择器解耦与定时 CAS 退回草稿验证")
    void shouldExecuteDualModeFlywayLifecycleAndScheduledCas(String h2Mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_notice_" + h2Mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + h2Mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            // 1. 验证描述符与独立 Flyway 迁移历史及确定性菜单种子 52000~52006
            SolidExtensionDescriptor noticeDescriptor = ctx.getBeansOfType(SolidExtensionDescriptor.class).values()
                    .stream()
                    .filter(d -> "notice".equals(d.getExtensionId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(noticeDescriptor.exposeBeforeLogin()).isFalse();
            assertThat(noticeDescriptor.isMonolithOnlyForFrontend()).isFalse();
            assertThat(noticeDescriptor.isTenantPackageGated()).isTrue();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer extTableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN ('ext_notice', 'ext_notice_receipt', 'ext_notice_user_pref', 'flyway_schema_history_ext_notice')",
                    Integer.class
            );
            Integer seedCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 52000 AND 52006 AND platform_only = 0",
                    Integer.class
            );
            assertThat(extTableCount).isEqualTo(4);
            assertThat(seedCount).isEqualTo(7);

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            // 2. 验证 bizUrl 防外链拦截与空白归一化
            mockMvc.perform(post("/admin/ext/notice")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "title", "非法链接测试",
                                    "content", "正文",
                                    "noticeType", "ANNOUNCEMENT",
                                    "level", "NORMAL",
                                    "targetType", "ALL",
                                    "bizUrl", "https://evil.example.com/phish",
                                    "publishAction", "DRAFT"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111005));

            mockMvc.perform(post("/admin/ext/notice")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "title", "双斜杠拦截测试",
                                    "content", "正文",
                                    "noticeType", "ANNOUNCEMENT",
                                    "level", "NORMAL",
                                    "targetType", "ALL",
                                    "bizUrl", "//evil.example.com",
                                    "publishAction", "DRAFT"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111005));

            mockMvc.perform(post("/admin/ext/notice")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "title", "非法查询串拦截测试",
                                    "content", "正文",
                                    "noticeType", "ANNOUNCEMENT",
                                    "level", "NORMAL",
                                    "targetType", "ALL",
                                    "bizUrl", "/ext/task-center?payload=<script>",
                                    "publishAction", "DRAFT"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111005));

            // 3. 草稿保存 -> 提交定时 -> 定时中禁止删除 -> 取消定时回草稿 -> 定向发布 -> 已发布禁编辑禁删 -> 回执明细 -> 不可逆撤回
            MvcResult draftRes = mockMvc.perform(post("/admin/ext/notice")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "title", "草稿公告标题",
                                    "content", "纯文本正文内容\n支持换行",
                                    "noticeType", "ANNOUNCEMENT",
                                    "level", "IMPORTANT",
                                    "targetType", "ALL",
                                    "bizUrl", "   ",
                                    "publishAction", "DRAFT"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long noticeId = Long.parseLong(
                    mapper.readTree(draftRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").asText()
            );

            mockMvc.perform(get("/admin/ext/notice/" + noticeId).header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("DRAFT"))
                    .andExpect(jsonPath("$.data.bizUrl").doesNotExist());

            String futureTime = LocalDateTime.now().plusHours(2).format(DATETIME_FMT);
            mockMvc.perform(put("/admin/ext/notice/" + noticeId + "/publish")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("publishTime", futureTime))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(delete("/admin/ext/notice/" + noticeId).header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111003));

            mockMvc.perform(put("/admin/ext/notice/" + noticeId + "/cancel-schedule")
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            SysUser superAdmin = TenantContextHolder.runWithTenant(0L, () ->
                    ctx.getBean(SysUserMapper.class).selectOne(
                            com.baomidou.mybatisplus.core.toolkit.Wrappers.<SysUser>lambdaQuery()
                                    .eq(SysUser::getTenantId, 0L)
                                    .eq(SysUser::getUsername, "superadmin")
                    )
            );
            assertThat(superAdmin).isNotNull();

            mockMvc.perform(put("/admin/ext/notice/" + noticeId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "title", "定向站内信标题",
                                    "content", "通知正文内容",
                                    "noticeType", "MESSAGE",
                                    "level", "URGENT",
                                    "targetType", "USER",
                                    "targetIds", List.of(superAdmin.getId()),
                                    "bizUrl", "/system/user",
                                    "publishAction", "PUBLISH"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 等待事务提交后异步回执预写落库并验证回执分页与目标回显
            long receiptTotal = waitUntilReceiptsWritten(mockMvc, mapper, superToken, noticeId);
            assertThat(receiptTotal).isEqualTo(1L);

            mockMvc.perform(get("/admin/ext/notice/" + noticeId).header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("PUBLISHED"))
                    .andExpect(jsonPath("$.data.snapshotRecipientCount").value(1))
                    .andExpect(jsonPath("$.data.targetNames[0]").isNotEmpty());

            mockMvc.perform(put("/admin/ext/notice/" + noticeId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "title", "已发布篡改拦截",
                                    "content", "内容",
                                    "noticeType", "MESSAGE",
                                    "level", "NORMAL",
                                    "targetType", "ALL",
                                    "publishAction", "DRAFT"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111002));

            mockMvc.perform(delete("/admin/ext/notice/" + noticeId).header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111003));

            mockMvc.perform(put("/admin/ext/notice/" + noticeId + "/revoke")
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(delete("/admin/ext/notice/" + noticeId).header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 4. 租户内无系统管理权限账号调用只读目标选择器 & 超 5000(测试上限2) 拦截 & 定时调度 CAS 跨租户触发与超限退回草稿
            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            long tenantId = 9601L;
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    9600L, "通知扩展套餐", tenantId, "T9601", "通知测试租户",
                    9620L, "通知发布专员", "notice_creator",
                    9630L, "noticecreator", "通知专员", "Ateng@9601",
                    List.of(52000L, 52002L)
            ));
            insertExtraTenantUser(ctx.getBean(SysUserMapper.class), tenantId, 9631L, "member1", "成员一");
            insertExtraTenantUser(ctx.getBean(SysUserMapper.class), tenantId, 9632L, "member2", "成员二");

            String creatorToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9601", "noticecreator", "Ateng@9601"
            );
            mockMvc.perform(get("/admin/system/user/page").header("satoken-admin", creatorToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));
            mockMvc.perform(get("/admin/ext/notice/targets/depts").header("satoken-admin", creatorToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(get("/admin/ext/notice/targets/roles").header("satoken-admin", creatorToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(get("/admin/ext/notice/targets/users")
                            .param("keyword", "member")
                            .header("satoken-admin", creatorToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(2));

            mockMvc.perform(post("/admin/ext/notice")
                            .header("satoken-admin", creatorToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "title", "超上限拦截测试",
                                    "content", "正文",
                                    "noticeType", "MESSAGE",
                                    "level", "NORMAL",
                                    "targetType", "USER",
                                    "targetIds", List.of(9630L, 9631L, 9632L),
                                    "publishAction", "PUBLISH"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(111007));

            // 5. 定时扫描跨租户触发验证：正常2人 -> PUBLISHED；0人空范围 -> PUBLISHED(0)；超限3人 -> 退回 DRAFT + fail_reason
            ExtNoticeMapper noticeMapper = ctx.getBean(ExtNoticeMapper.class);
            LocalDateTime dueTime = LocalDateTime.now().minusMinutes(2);
            Long dueOkId = insertScheduledNotice(noticeMapper, tenantId, "到期正常发布", NoticeTargetTypeEnum.USER, "[9630,9631]", dueTime);
            Long dueEmptyId = insertScheduledNotice(noticeMapper, tenantId, "到期零人发布", NoticeTargetTypeEnum.ROLE, "[999999]", dueTime);
            Long dueOverflowId = insertScheduledNotice(noticeMapper, tenantId, "到期超限退回", NoticeTargetTypeEnum.USER, "[9630,9631,9632]", dueTime);

            ExtNoticeScheduleJob scheduleJob = ctx.getBean(ExtNoticeScheduleJob.class);
            scheduleJob.scanAndTriggerDueNotices();

            TenantContextHolder.runWithTenant(tenantId, () -> {
                ExtNotice okNotice = noticeMapper.selectById(dueOkId);
                ExtNotice emptyNotice = noticeMapper.selectById(dueEmptyId);
                ExtNotice overflowNotice = noticeMapper.selectById(dueOverflowId);

                assertThat(okNotice.getStatus()).isEqualTo(NoticeStatusEnum.PUBLISHED.getCode());
                assertThat(okNotice.getSnapshotRecipientCount()).isEqualTo(2);

                assertThat(emptyNotice.getStatus()).isEqualTo(NoticeStatusEnum.PUBLISHED.getCode());
                assertThat(emptyNotice.getSnapshotRecipientCount()).isEqualTo(0);

                assertThat(overflowNotice.getStatus()).isEqualTo(NoticeStatusEnum.DRAFT.getCode());
                assertThat(overflowNotice.getPublishTime()).isNull();
                assertThat(overflowNotice.getFailReason()).contains("上限");
            });

            // 6. 内部 NoticeSendService（带安全深链查询串）与 NoticeChannelSender SPI 事务后派发验证
            RecordingChannelSender spySender = ctx.getBean(RecordingChannelSender.class);
            NoticeSendService sendService = ctx.getBean(NoticeSendService.class);
            assertThat(sendService.isAvailable()).isTrue();
            Long internalNoticeId = sendService.sendNotice(NoticeSendCommand.builder()
                    .tenantId(tenantId)
                    .title("内部审批提醒")
                    .content("请处理您的待办工单")
                    .targetType(NoticeTargetTypeEnum.USER.getCode())
                    .targetIds(List.of(9630L))
                    .bizUrl("/ext/workflow/workbench?tab=todo&instanceId=1&taskId=2")
                    .build());
            assertThat(internalNoticeId).isNotNull();
            waitUntilSpiDispatched(spySender, internalNoticeId);
            assertThat(spySender.getDispatched()).anySatisfy(ctxItem -> {
                assertThat(ctxItem.getNoticeId()).isEqualTo(internalNoticeId);
                assertThat(ctxItem.getNoticeType()).isEqualTo(NoticeTypeEnum.MESSAGE.getCode());
                assertThat(ctxItem.getBizUrl()).isEqualTo("/ext/workflow/workbench?tab=todo&instanceId=1&taskId=2");
                assertThat(ctxItem.getRecipientUserIds()).containsExactly(9630L);
            });

            // 7. 通知全局检索提供者（NOTICE）：锁定 ownerTenantId 返回本人可见通知，超管观察态隔离外部租户
            SolidGlobalSearchProvider noticeSearchProvider = ctx.getBeansOfType(SolidGlobalSearchProvider.class)
                    .values().stream()
                    .filter(p -> SolidGlobalSearchCategories.NOTICE.equals(p.getCategory()))
                    .findFirst()
                    .orElseThrow();
            assertThat(noticeSearchProvider.isEnabledFor(new SolidGlobalSearchContext(
                    tenantId, tenantId, 9630L, Set.of(), Set.of("notice")
            ))).isTrue();
            List<SolidGlobalSearchHit> memberHits = noticeSearchProvider.search(new SolidGlobalSearchQuery(
                    tenantId, tenantId, 9630L, Set.of(), "审批提醒", 5
            ));
            assertThat(memberHits).anySatisfy(hit -> {
                assertThat(hit.id()).isEqualTo(String.valueOf(internalNoticeId));
                assertThat(hit.bizUrl()).isEqualTo("/ext/workflow/workbench?tab=todo&instanceId=1&taskId=2");
            });
            // 超管归属租户 0 观察租户 tenantId，不得跨租户检出 tenantId 内部通知
            List<SolidGlobalSearchHit> superObserverHits = noticeSearchProvider.search(new SolidGlobalSearchQuery(
                    0L, tenantId, superAdmin.getId(), Set.of("*:*:*"), "审批提醒", 5
            ));
            assertThat(superObserverHits).isEmpty();
        }
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean enabled, boolean multiTenant) {
        return new SpringApplicationBuilder(SolidApplication.class, NoticeSpiTestConfig.class)
                .run(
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
                        "--ateng.solid.ext.notice.enabled=" + enabled,
                        "--ateng.solid.ext.notice.max-target-users=2",
                        "--ateng.solid.ext.notice.schedule-poll-interval=1h"
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    private static long waitUntilReceiptsWritten(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            long noticeId
    ) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            MvcResult res = mockMvc.perform(get("/admin/ext/notice/" + noticeId + "/receipts/page")
                            .header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andReturn();
            long total = mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("total").asLong(0L);
            if (total > 0L) {
                return total;
            }
            Thread.sleep(50L);
        }
        return 0L;
    }

    private static void waitUntilSpiDispatched(RecordingChannelSender sender, Long noticeId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            boolean found = sender.getDispatched().stream().anyMatch(item -> noticeId.equals(item.getNoticeId()));
            if (found) {
                return;
            }
            Thread.sleep(50L);
        }
    }

    private static void insertExtraTenantUser(
            SysUserMapper userMapper,
            long tenantId,
            long userId,
            String username,
            String nickname
    ) {
        TenantContextHolder.runWithTenant(tenantId, () -> {
            SysUser user = new SysUser();
            user.setId(userId);
            user.setTenantId(tenantId);
            user.setUsername(username);
            user.setNickname(nickname);
            user.setPassword(PasswordUtil.hash("Ateng@9601"));
            user.setStatus(CommonStatusEnum.NORMAL.getCode());
            userMapper.insert(user);
        });
    }

    private static Long insertScheduledNotice(
            ExtNoticeMapper noticeMapper,
            long tenantId,
            String title,
            NoticeTargetTypeEnum targetType,
            String targetIdsJson,
            LocalDateTime publishTime
    ) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtNotice notice = new ExtNotice();
            notice.setTenantId(tenantId);
            notice.setTitle(title);
            notice.setContent("定时发布正文内容");
            notice.setNoticeType(NoticeTypeEnum.ANNOUNCEMENT.getCode());
            notice.setLevel(NoticeLevelEnum.NORMAL.getCode());
            notice.setStatus(NoticeStatusEnum.SCHEDULED.getCode());
            notice.setTargetType(targetType.getCode());
            notice.setTargetIds(targetIdsJson);
            notice.setSnapshotRecipientCount(0);
            notice.setPublishTime(publishTime);
            noticeMapper.insert(notice);
            return notice.getId();
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class NoticeSpiTestConfig {

        @Bean
        RecordingChannelSender recordingChannelSender() {
            return new RecordingChannelSender();
        }
    }

    static class RecordingChannelSender implements NoticeChannelSender {

        private final List<NoticeDispatchContext> dispatched = new CopyOnWriteArrayList<>();

        @Override
        public void sendAfterCommit(NoticeDispatchContext context) {
            dispatched.add(context);
        }

        List<NoticeDispatchContext> getDispatched() {
            return dispatched;
        }
    }
}
