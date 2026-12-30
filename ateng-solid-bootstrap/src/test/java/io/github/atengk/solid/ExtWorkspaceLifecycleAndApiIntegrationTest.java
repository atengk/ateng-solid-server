package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPullRequest;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPushItemRequest;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPushRequest;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 个人效率工作空间扩展（{@code ext-workspace}）单开关零装配、H2 MySQL/PostgreSQL 双库 Flyway {@code 290} 迁移、
 * 非套餐门控、归属租户锁定免疫超管观察态、Local-First 双向增量同步非对称冲突仲裁、配额护栏与
 * {@link UserDeletedEvent} 离职 4 表物理清理单体集成测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class ExtWorkspaceLifecycleAndApiIntegrationTest {

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态（enabled=false）下零装配、零建表、零菜单且同步接口返回 404")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_workspace_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("workspace");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extWorkspaceFlywayRegistration");
            assertThat(ctx.containsBean("workspaceSyncController")).isFalse();
            assertThat(ctx.containsBean("workspaceDirectoryController")).isFalse();
            assertThat(ctx.containsBean("workspaceGlobalSearchController")).isFalse();
            assertThat(ctx.containsBean("workspaceColleagueGlobalSearchProvider")).isFalse();
            assertThat(ctx.containsBean("workspacePersonalGlobalSearchProvider")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_ws_note', 'ext_ws_todo', 'ext_ws_snippet', 'ext_ws_sync_cursor', "
                            + "'flyway_schema_history_ext_workspace')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 69000 AND 69999",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(post("/admin/ext/workspace/sync/pull")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态应完成双库迁移、非套餐门控、观察态隔离、双向增量同步仲裁与离职 4 表物理清理")
    void shouldExecuteDualDialectLocalFirstSyncAndIsolationLifecycle(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_workspace_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            // 1. 验证扩展描述符（isTenantPackageGated=false）、独立 Flyway 290 与零 sys_menu 种子
            SolidExtensionDescriptor descriptor = ctx.getBeansOfType(SolidExtensionDescriptor.class).values().stream()
                    .filter(item -> "workspace".equals(item.getExtensionId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(descriptor.isTenantPackageGated()).isFalse();
            assertThat(descriptor.exposeBeforeLogin()).isFalse();
            assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .containsKey("extWorkspaceFlywayRegistration");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 69000 AND 69999",
                    Integer.class
            );
            assertThat(menuCount).isZero();

            // 2. 种子零菜单套餐普通业务租户（tenantId=9910），验证 /admin/auth/info 仍直接包含 workspace
            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9901L, "极简无菜单套餐", 9910L, "T9910", "效率空间演示租户",
                            9920L, "普通员工", "employee", 9930L,
                            "tenant_ws_user", "员工甲", "Ateng@9901",
                            List.of()
                    )
            );

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String tenantToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9910", "tenant_ws_user", "Ateng@9901"
            );

            mockMvc.perform(get("/admin/auth/info").header("satoken-admin", tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledExtensions").value(Matchers.hasItem("workspace")));

            LocalDateTime baseTime = LocalDateTime.of(2026, 12, 30, 10, 0, 0);

            // 3. 普通业务租户员工离线新建 3 类实体：验证无间隙单调 syncSeq=1,2,3
            WorkspaceSyncPushRequest initPush = new WorkspaceSyncPushRequest();
            initPush.setItems(List.of(
                    noteUpsert("note-uid-1", null, null, "架构设计笔记", "第一版正文", true, List.of("架构", "桌面"), baseTime),
                    todoUpsert("todo-uid-1", null, "完成同步联调", "TODO", "HIGH", 10, baseTime),
                    snippetUpsert("snip-uid-1", null, "邮件落款", "/sig", "通用", "此致敬礼", 1, baseTime)
            ));
            MvcResult initRes = mockMvc.perform(post("/admin/ext/workspace/sync/push")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(initPush)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.latestCursor").value(3))
                    .andExpect(jsonPath("$.data.results[0].status").value("APPLIED"))
                    .andExpect(jsonPath("$.data.results[0].syncSeq").value(1))
                    .andExpect(jsonPath("$.data.results[0].version").value(0))
                    .andExpect(jsonPath("$.data.results[1].status").value("APPLIED"))
                    .andExpect(jsonPath("$.data.results[1].syncSeq").value(2))
                    .andExpect(jsonPath("$.data.results[2].status").value("APPLIED"))
                    .andExpect(jsonPath("$.data.results[2].syncSeq").value(3))
                    .andReturn();
            JsonNode initData = mapper.readTree(initRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data");
            long noteId = initData.path("results").get(0).path("id").asLong();

            // 4. 离线新建网络重试幂等归并（相同 clientUid、id=null、baseVersion=null）：零重复行且游标不虚增
            WorkspaceSyncPushRequest retryPush = new WorkspaceSyncPushRequest();
            retryPush.setItems(List.of(
                    noteUpsert("note-uid-1", null, null, "架构设计笔记", "第一版正文", true, List.of("架构", "桌面"), baseTime)
            ));
            mockMvc.perform(post("/admin/ext/workspace/sync/push")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(retryPush)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.latestCursor").value(3))
                    .andExpect(jsonPath("$.data.results[0].status").value("APPLIED"))
                    .andExpect(jsonPath("$.data.results[0].id").value(noteId))
                    .andExpect(jsonPath("$.data.results[0].syncSeq").value(1));
            Integer noteRowCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_ws_note WHERE tenant_id = 9910 AND owner_user_id = 9930",
                    Integer.class
            );
            assertThat(noteRowCount).isEqualTo(1);

            // 5. 跨 3 表增量分页拉取：limit=2 时第一页返回 syncSeq 1..2 且 hasMore=true，续拉返回 syncSeq 3 且 hasMore=false
            WorkspaceSyncPullRequest pullPage1 = new WorkspaceSyncPullRequest();
            pullPage1.setCursor(0L);
            pullPage1.setLimit(2);
            mockMvc.perform(post("/admin/ext/workspace/sync/pull")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(pullPage1)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.nextCursor").value(2))
                    .andExpect(jsonPath("$.data.latestCursor").value(3))
                    .andExpect(jsonPath("$.data.hasMore").value(true))
                    .andExpect(jsonPath("$.data.changes.length()").value(2))
                    .andExpect(jsonPath("$.data.changes[0].syncSeq").value(1))
                    .andExpect(jsonPath("$.data.changes[1].syncSeq").value(2));

            WorkspaceSyncPullRequest pullPage2 = new WorkspaceSyncPullRequest();
            pullPage2.setCursor(2L);
            pullPage2.setLimit(2);
            mockMvc.perform(post("/admin/ext/workspace/sync/pull")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(pullPage2)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.nextCursor").value(3))
                    .andExpect(jsonPath("$.data.hasMore").value(false))
                    .andExpect(jsonPath("$.data.changes.length()").value(1))
                    .andExpect(jsonPath("$.data.changes[0].entityType").value("SNIPPET"))
                    .andExpect(jsonPath("$.data.changes[0].syncSeq").value(3));

            // 6. 平台超管在跨租户观察态（X-Tenant-Id: 9910）推送/拉取：仍严格读写归属租户 0，绝不串写或串读 9910
            WorkspaceSyncPushRequest superPush = new WorkspaceSyncPushRequest();
            superPush.setItems(List.of(
                    noteUpsert("super-note-1", null, null, "超管私密便签", "仅平台超管可见", false, List.of(), baseTime)
            ));
            mockMvc.perform(post("/admin/ext/workspace/sync/push")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", "9910")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(superPush)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.results[0].status").value("APPLIED"));

            Integer superInTenant9910 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_ws_note WHERE tenant_id = 9910 AND client_uid = 'super-note-1'",
                    Integer.class
            );
            Integer superInTenant0 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_ws_note WHERE tenant_id = 0 AND client_uid = 'super-note-1'",
                    Integer.class
            );
            assertThat(superInTenant9910).isZero();
            assertThat(superInTenant0).isEqualTo(1);

            mockMvc.perform(post("/admin/ext/workspace/sync/pull")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", "9910")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"cursor\":0,\"limit\":20}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.changes.length()").value(1))
                    .andExpect(jsonPath("$.data.changes[0].clientUid").value("super-note-1"));

            // 7. 正常更新便签至 version=1（syncSeq=4），随后执行混合批次推送验证条目级部分成功与非对称仲裁
            WorkspaceSyncPushRequest noteV1Push = new WorkspaceSyncPushRequest();
            noteV1Push.setItems(List.of(
                    noteUpsert("note-uid-1", noteId, 0, "架构设计笔记", "远端权威正文V1", true, List.of("架构"), baseTime.plusMinutes(5))
            ));
            mockMvc.perform(post("/admin/ext/workspace/sync/push")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(noteV1Push)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.results[0].status").value("APPLIED"))
                    .andExpect(jsonPath("$.data.results[0].version").value(1))
                    .andExpect(jsonPath("$.data.results[0].syncSeq").value(4));

            WorkspaceSyncPushItemRequest badEntityItem = new WorkspaceSyncPushItemRequest();
            badEntityItem.setEntityType("UNKNOWN");
            badEntityItem.setAction("UPSERT");
            badEntityItem.setClientUid("bad-entity-1");
            badEntityItem.setClientUpdatedAt(baseTime.plusMinutes(10));

            WorkspaceSyncPushItemRequest overTagNote = noteUpsert(
                    "over-tag-note", null, null, "标签超限", "ok", false,
                    IntStream.rangeClosed(1, 11).mapToObj(i -> "tag" + i).toList(),
                    baseTime.plusMinutes(10)
            );

            WorkspaceSyncPushRequest mixedBatch = new WorkspaceSyncPushRequest();
            mixedBatch.setItems(List.of(
                    // (0) 便签过期版本更新 -> CONFLICT + 远端权威快照（不覆写）
                    noteUpsert("note-uid-1", noteId, 0, "旧端标题", "旧端未同步修改", false, List.of(), baseTime.plusMinutes(8)),
                    // (1) 待办较新时间戳 -> APPLIED（syncSeq=5）
                    todoUpsert("todo-uid-1", null, "同步联调进行中", "DOING", "HIGH", 10, baseTime.plusMinutes(10)),
                    // (2) 待办陈旧时间戳 -> STALE_IGNORED + 远端新态
                    todoUpsert("todo-uid-1", null, "旧设备陈旧标题", "TODO", "LOW", 1, baseTime.plusMinutes(2)),
                    // (3) 片段删除 -> APPLIED（墓碑，syncSeq=6）
                    deleteItem("SNIPPET", "snip-uid-1", null, baseTime.plusMinutes(12)),
                    // (4) 非法实体类型 -> REJECTED + 130005
                    badEntityItem,
                    // (5) 标签超限 -> REJECTED + 130004
                    overTagNote
            ));
            mockMvc.perform(post("/admin/ext/workspace/sync/push")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(mixedBatch)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.latestCursor").value(6))
                    .andExpect(jsonPath("$.data.results[0].status").value("CONFLICT"))
                    .andExpect(jsonPath("$.data.results[0].serverDeleted").value(false))
                    .andExpect(jsonPath("$.data.results[0].serverRecord.version").value(1))
                    .andExpect(jsonPath("$.data.results[0].serverRecord.note.content").value("远端权威正文V1"))
                    .andExpect(jsonPath("$.data.results[1].status").value("APPLIED"))
                    .andExpect(jsonPath("$.data.results[1].syncSeq").value(5))
                    .andExpect(jsonPath("$.data.results[2].status").value("STALE_IGNORED"))
                    .andExpect(jsonPath("$.data.results[2].serverDeleted").value(false))
                    .andExpect(jsonPath("$.data.results[2].serverRecord.todo.title").value("同步联调进行中"))
                    .andExpect(jsonPath("$.data.results[3].status").value("APPLIED"))
                    .andExpect(jsonPath("$.data.results[3].syncSeq").value(6))
                    .andExpect(jsonPath("$.data.results[3].serverDeleted").value(true))
                    .andExpect(jsonPath("$.data.results[4].status").value("REJECTED"))
                    .andExpect(jsonPath("$.data.results[4].errorCode").value(130005))
                    .andExpect(jsonPath("$.data.results[5].status").value("REJECTED"))
                    .andExpect(jsonPath("$.data.results[5].errorCode").value(130004));

            // 8. 增量拉取 cursor=4：必须显式下发 syncSeq=6 的片段墓碑行（deleted=true + deletedAt 非空）
            WorkspaceSyncPullRequest pullTombstone = new WorkspaceSyncPullRequest();
            pullTombstone.setCursor(4L);
            pullTombstone.setLimit(10);
            mockMvc.perform(post("/admin/ext/workspace/sync/pull")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(pullTombstone)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.changes.length()").value(2))
                    .andExpect(jsonPath("$.data.changes[0].clientUid").value("todo-uid-1"))
                    .andExpect(jsonPath("$.data.changes[0].deleted").value(false))
                    .andExpect(jsonPath("$.data.changes[1].clientUid").value("snip-uid-1"))
                    .andExpect(jsonPath("$.data.changes[1].deleted").value(true))
                    .andExpect(jsonPath("$.data.changes[1].deletedAt").isNotEmpty());

            // 9. 墓碑优先防复活（片段）与便签命中远端墓碑返 CONFLICT
            WorkspaceSyncPushRequest tombstoneGuardPush = new WorkspaceSyncPushRequest();
            tombstoneGuardPush.setItems(List.of(
                    // 对已删片段发更新时间戳 UPSERT -> 必须 STALE_IGNORED 防止僵尸复活
                    snippetUpsert("snip-uid-1", null, "试图复活", "/sig", "通用", "复活正文", 2, baseTime.plusHours(1)),
                    // 先合法删除便签（baseVersion=1 -> APPLIED，syncSeq=7）
                    deleteItem("NOTE", "note-uid-1", 1, baseTime.plusMinutes(20)),
                    // 紧接着对已删便签发 UPSERT -> CONFLICT + serverDeleted=true
                    noteUpsert("note-uid-1", noteId, 1, "已删便签离线稿", "离线编辑内容", false, List.of(), baseTime.plusMinutes(25))
            ));
            mockMvc.perform(post("/admin/ext/workspace/sync/push")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(tombstoneGuardPush)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.latestCursor").value(7))
                    .andExpect(jsonPath("$.data.results[0].status").value("STALE_IGNORED"))
                    .andExpect(jsonPath("$.data.results[0].serverDeleted").value(true))
                    .andExpect(jsonPath("$.data.results[1].status").value("APPLIED"))
                    .andExpect(jsonPath("$.data.results[1].serverDeleted").value(true))
                    .andExpect(jsonPath("$.data.results[2].status").value("CONFLICT"))
                    .andExpect(jsonPath("$.data.results[2].serverDeleted").value(true))
                    .andExpect(jsonPath("$.data.results[2].serverRecord.deleted").value(true));

            // 10. 顶层契约错码：负游标 130006、单批超过 100 条 130002
            mockMvc.perform(post("/admin/ext/workspace/sync/pull")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"cursor\":-1,\"limit\":10}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(130006));

            List<WorkspaceSyncPushItemRequest> overBatchItems = new ArrayList<>(101);
            for (int i = 0; i < 101; i++) {
                overBatchItems.add(todoUpsert("batch-todo-" + i, null, "条目" + i, "TODO", "LOW", i, baseTime));
            }
            WorkspaceSyncPushRequest overBatchReq = new WorkspaceSyncPushRequest();
            overBatchReq.setItems(overBatchItems);
            mockMvc.perform(post("/admin/ext/workspace/sync/push")
                            .header("satoken-admin", tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(overBatchReq)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(130002));

            // 11. 离职事件 UserDeletedEvent 物理清空 4 张表个人数据，且不误伤平台超管数据
            ctx.getBean(DomainEventPublisher.class).publish(
                    UserDeletedEvent.builder()
                            .tenantId(9910L)
                            .userIds(List.of(9930L))
                            .build()
            );
            assertThat(countTableRows(jdbc, "ext_ws_note", 9910L, 9930L)).isZero();
            assertThat(countTableRows(jdbc, "ext_ws_todo", 9910L, 9930L)).isZero();
            assertThat(countTableRows(jdbc, "ext_ws_snippet", 9910L, 9930L)).isZero();
            assertThat(countTableRows(jdbc, "ext_ws_sync_cursor", 9910L, 9930L)).isZero();

            Integer superRemaining = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_ws_note WHERE tenant_id = 0 AND client_uid = 'super-note-1'",
                    Integer.class
            );
            assertThat(superRemaining).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("单用户活跃配额超限时仅单条记 REJECTED（130003）且不回滚同批先落库合法条目")
    void shouldRejectOverQuotaCreationsWithoutRollingBackValidItems() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_workspace_quota_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(
                dbUrl, true, false, "--ateng.solid.ext.workspace.max-notes-per-user=1"
        )) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            LocalDateTime now = LocalDateTime.of(2026, 12, 30, 12, 0, 0);

            WorkspaceSyncPushRequest req = new WorkspaceSyncPushRequest();
            req.setItems(List.of(
                    noteUpsert("quota-note-1", null, null, "配额内便签", "正文1", false, List.of(), now),
                    noteUpsert("quota-note-2", null, null, "超配额便签", "正文2", false, List.of(), now)
            ));
            mockMvc.perform(post("/admin/ext/workspace/sync/push")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.latestCursor").value(1))
                    .andExpect(jsonPath("$.data.results[0].status").value("APPLIED"))
                    .andExpect(jsonPath("$.data.results[0].syncSeq").value(1))
                    .andExpect(jsonPath("$.data.results[1].status").value("REJECTED"))
                    .andExpect(jsonPath("$.data.results[1].errorCode").value(130003));
        }
    }

    @Test
    @DisplayName("应打通脱敏同事通讯录与 6 源虚拟线程并发聚合检索，精准隔离权限与超管观察态并降级慢/故障提供者")
    void shouldServeMaskedColleagueDirectoryAndSixSourceGlobalSearchWithDegradation() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_workspace_search_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        List<String> extraArgs = List.of(
                "--ateng.solid.ext.notice.enabled=true",
                "--ateng.solid.ext.workflow.enabled=true",
                "--ateng.solid.ext.file.enabled=true",
                "--ateng.solid.ext.document.enabled=true",
                "--ateng.solid.ext.workspace.search-provider-timeout=200ms"
        );
        try (ConfigurableApplicationContext ctx = startContextWithExtraConfig(
                dbUrl, true, true, DegradingSearchProviderConfig.class, extraArgs.toArray(String[]::new)
        )) {
            // 1. 验证容器同台装配全部 6 类官方 SolidGlobalSearchProvider 且顺序符合规范
            Map<String, Integer> providerOrders = new LinkedHashMap<>();
            ctx.getBeansOfType(SolidGlobalSearchProvider.class).values()
                    .forEach(p -> providerOrders.put(p.getCategory(), p.getOrder()));
            assertThat(providerOrders)
                    .containsEntry(SolidGlobalSearchCategories.COLLEAGUE, 5)
                    .containsEntry(SolidGlobalSearchCategories.NOTICE, 10)
                    .containsEntry(SolidGlobalSearchCategories.WORKFLOW, 20)
                    .containsEntry(SolidGlobalSearchCategories.FILE, 30)
                    .containsEntry(SolidGlobalSearchCategories.DOCUMENT, 40)
                    .containsEntry(SolidGlobalSearchCategories.WORKSPACE, 50);

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            // 2. 种子双租户（9910 与 9920）、部门及在职/停用同事（含加密手机号与邮箱）
            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9961L, "通讯录演示套餐A", 9910L, "T9910", "通讯录演示租户A",
                            9971L, "普通员工", "employee", 9931L,
                            "alice_a", "爱丽丝", "Ateng@9910",
                            List.of()
                    )
            );
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9962L, "通讯录演示套餐B", 9920L, "T9920", "通讯录演示租户B",
                            9972L, "普通员工", "employee", 9941L,
                            "bob_b", "星辰同事B", "Ateng@9920",
                            List.of()
                    )
            );

            SysDeptMapper deptMapper = ctx.getBean(SysDeptMapper.class);
            SysUserMapper userMapper = ctx.getBean(SysUserMapper.class);
            TenantContextHolder.runWithTenant(9910L, () -> {
                SysDept rdDept = new SysDept();
                rdDept.setId(99101L);
                rdDept.setTenantId(9910L);
                rdDept.setParentId(0L);
                rdDept.setAncestors("0");
                rdDept.setDeptName("星辰研发部");
                rdDept.setSort(1);
                rdDept.setStatus(CommonStatusEnum.NORMAL.getCode());
                deptMapper.insert(rdDept);

                SysUser activeColleague = new SysUser();
                activeColleague.setId(9932L);
                activeColleague.setTenantId(9910L);
                activeColleague.setDeptId(99101L);
                activeColleague.setUsername("star_dev");
                activeColleague.setNickname("星辰工程师");
                activeColleague.setPassword(PasswordUtil.hash("Ateng@9910"));
                activeColleague.setPhone("13812348001");
                activeColleague.setEmail("stardev@example.com");
                activeColleague.setStatus(CommonStatusEnum.NORMAL.getCode());
                userMapper.insert(activeColleague);

                SysUser disabledColleague = new SysUser();
                disabledColleague.setId(9933L);
                disabledColleague.setTenantId(9910L);
                disabledColleague.setDeptId(99101L);
                disabledColleague.setUsername("star_disabled");
                disabledColleague.setNickname("星辰已停用");
                disabledColleague.setPassword(PasswordUtil.hash("Ateng@9910"));
                disabledColleague.setStatus(CommonStatusEnum.DISABLED.getCode());
                userMapper.insert(disabledColleague);
            });

            String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String tenantAToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9910", "alice_a", "Ateng@9910"
            );

            // 3. 验证 SolidGlobalSearchCategories 不污染 /admin/system/enums
            MvcResult enumsRes = mockMvc.perform(get("/admin/system/enums").header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(enumsRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .doesNotContain("SolidGlobalSearchCategories");

            // 4. 全员只读脱敏同事通讯录：零权限门槛、手机号/邮箱强制脱敏、不泄停用与跨租户用户、不存在/跨租户返 130007
            mockMvc.perform(get("/admin/ext/workspace/directory/depts")
                            .header("satoken-admin", tenantAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].deptName").value("星辰研发部"));

            MvcResult dirPageRes = mockMvc.perform(get("/admin/ext/workspace/directory/colleagues/page")
                            .header("satoken-admin", tenantAToken)
                            .param("deptId", "99101")
                            .param("keyword", "星辰"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].userId").value(9932))
                    .andExpect(jsonPath("$.data.records[0].nickname").value("星辰工程师"))
                    .andReturn();
            String dirPageBody = dirPageRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(dirPageBody)
                    .doesNotContain("13812348001")
                    .doesNotContain("stardev@example.com")
                    .doesNotContain("star_disabled")
                    .doesNotContain("bob_b");

            mockMvc.perform(get("/admin/ext/workspace/directory/colleagues/9932")
                            .header("satoken-admin", tenantAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.username").value("star_dev"));

            // 停用用户与跨租户用户均统一返回 130007
            mockMvc.perform(get("/admin/ext/workspace/directory/colleagues/9933")
                            .header("satoken-admin", tenantAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(130007));
            mockMvc.perform(get("/admin/ext/workspace/directory/colleagues/9941")
                            .header("satoken-admin", tenantAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(130007));

            // 平台超管携带跨租户观察态头仍锁定归属租户 0，查租户 9910 同事返回 130007
            mockMvc.perform(get("/admin/ext/workspace/directory/colleagues/9932")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", "9910"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(130007));

            // 5. 为员工写入个人便签与文本片段，测试 6 源并发检索、分类过滤、单类夹逼与慢/异常源降级
            LocalDateTime now = LocalDateTime.of(2026, 12, 30, 13, 0, 0);
            WorkspaceSyncPushRequest seedWs = new WorkspaceSyncPushRequest();
            seedWs.setItems(List.of(
                    noteUpsert("ws-search-n1", null, null, "星辰项目复盘", "正文", true, List.of("复盘"), now),
                    snippetUpsert("ws-search-s1", null, "星辰代码模板", "/star-tpl", "研发", "template", 3, now.plusMinutes(1))
            ));
            mockMvc.perform(post("/admin/ext/workspace/sync/push")
                            .header("satoken-admin", tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(seedWs)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 空关键词与超长关键词返回 130008
            mockMvc.perform(get("/admin/ext/workspace/search")
                            .header("satoken-admin", tenantAToken)
                            .param("keyword", "   "))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(130008));
            mockMvc.perform(get("/admin/ext/workspace/search")
                            .header("satoken-admin", tenantAToken)
                            .param("keyword", "x".repeat(101)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(130008));

            // 全量聚合：命中 COLLEAGUE 与 WORKSPACE，且慢源与异常源在超时后自动记入 degradedCategories
            long startMs = System.currentTimeMillis();
            mockMvc.perform(get("/admin/ext/workspace/search")
                            .header("satoken-admin", tenantAToken)
                            .param("keyword", "星辰")
                            .param("limit", "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.groups.length()").value(2))
                    .andExpect(jsonPath("$.data.groups[0].category").value(SolidGlobalSearchCategories.COLLEAGUE))
                    .andExpect(jsonPath("$.data.groups[0].hits.length()").value(1))
                    .andExpect(jsonPath("$.data.groups[0].hits[0].bizUrl").value("/ext/workspace/directory?userId=9932"))
                    .andExpect(jsonPath("$.data.groups[1].category").value(SolidGlobalSearchCategories.WORKSPACE))
                    .andExpect(jsonPath("$.data.groups[1].hits.length()").value(1))
                    .andExpect(jsonPath("$.data.degradedCategories").value(Matchers.hasItems("SLOW_DEGRADE", "ERROR_DEGRADE")));
            assertThat(System.currentTimeMillis() - startMs).isLessThan(1500L);

            // 按 categories=WORKSPACE 精确过滤时不再触发慢/异常源，degradedCategories 为空
            mockMvc.perform(get("/admin/ext/workspace/search")
                            .header("satoken-admin", tenantAToken)
                            .param("keyword", "星辰")
                            .param("categories", "WORKSPACE")
                            .param("limit", "5"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.groups.length()").value(1))
                    .andExpect(jsonPath("$.data.groups[0].category").value(SolidGlobalSearchCategories.WORKSPACE))
                    .andExpect(jsonPath("$.data.groups[0].hits.length()").value(2))
                    .andExpect(jsonPath("$.data.degradedCategories.length()").value(0));
        }
    }

    private static int countTableRows(JdbcTemplate jdbc, String tableName, long tenantId, long userId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM " + tableName + " WHERE tenant_id = ? AND owner_user_id = ?",
                Integer.class,
                tenantId,
                userId
        );
        return count != null ? count : 0;
    }

    private static WorkspaceSyncPushItemRequest noteUpsert(
            String clientUid,
            Long id,
            Integer baseVersion,
            String title,
            String content,
            boolean pinned,
            List<String> tags,
            LocalDateTime clientUpdatedAt
    ) {
        WorkspaceSyncPushItemRequest item = new WorkspaceSyncPushItemRequest();
        item.setEntityType("NOTE");
        item.setAction("UPSERT");
        item.setId(id);
        item.setClientUid(clientUid);
        item.setBaseVersion(baseVersion);
        item.setTitle(title);
        item.setContent(content);
        item.setPinned(pinned);
        item.setTags(tags);
        item.setClientUpdatedAt(clientUpdatedAt);
        return item;
    }

    private static WorkspaceSyncPushItemRequest todoUpsert(
            String clientUid,
            Long id,
            String title,
            String status,
            String priority,
            int sortOrder,
            LocalDateTime clientUpdatedAt
    ) {
        WorkspaceSyncPushItemRequest item = new WorkspaceSyncPushItemRequest();
        item.setEntityType("TODO");
        item.setAction("UPSERT");
        item.setId(id);
        item.setClientUid(clientUid);
        item.setTitle(title);
        item.setStatus(status);
        item.setPriority(priority);
        item.setSortOrder(sortOrder);
        item.setClientUpdatedAt(clientUpdatedAt);
        return item;
    }

    private static WorkspaceSyncPushItemRequest snippetUpsert(
            String clientUid,
            Long id,
            String title,
            String shortcut,
            String category,
            String content,
            int useCount,
            LocalDateTime clientUpdatedAt
    ) {
        WorkspaceSyncPushItemRequest item = new WorkspaceSyncPushItemRequest();
        item.setEntityType("SNIPPET");
        item.setAction("UPSERT");
        item.setId(id);
        item.setClientUid(clientUid);
        item.setTitle(title);
        item.setShortcut(shortcut);
        item.setCategory(category);
        item.setContent(content);
        item.setUseCount(useCount);
        item.setClientUpdatedAt(clientUpdatedAt);
        return item;
    }

    private static WorkspaceSyncPushItemRequest deleteItem(
            String entityType,
            String clientUid,
            Integer baseVersion,
            LocalDateTime clientUpdatedAt
    ) {
        WorkspaceSyncPushItemRequest item = new WorkspaceSyncPushItemRequest();
        item.setEntityType(entityType);
        item.setAction("DELETE");
        item.setClientUid(clientUid);
        item.setBaseVersion(baseVersion);
        item.setClientUpdatedAt(clientUpdatedAt);
        return item;
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean enabled,
            boolean multiTenant,
            String... extraArgs
    ) {
        return startContextWithExtraConfig(dbUrl, enabled, multiTenant, null, extraArgs);
    }

    private static ConfigurableApplicationContext startContextWithExtraConfig(
            String dbUrl,
            boolean enabled,
            boolean multiTenant,
            Class<?> extraConfigClass,
            String... extraArgs
    ) {
        List<String> args = new ArrayList<>(List.of(
                "--spring.profiles.active=test",
                "--server.port=0",
                "--spring.main.banner-mode=off",
                "--spring.flyway.enabled=true",
                "--spring.datasource.url=" + dbUrl,
                "--ateng.boot.mybatis-plus.crypto.secret-key=AtengSolidTestAesSecretKey202632",
                "--ateng.solid.init.enabled=true",
                "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                "--ateng.solid.auth.captcha-enabled=false",
                "--ateng.solid.tenant.enabled=" + multiTenant,
                "--ateng.boot.mybatis-plus.tenant.enabled=" + multiTenant,
                "--ateng.solid.ext.workspace.enabled=" + enabled
        ));
        args.addAll(List.of(extraArgs));
        SpringApplicationBuilder builder = extraConfigClass != null
                ? new SpringApplicationBuilder(SolidApplication.class, extraConfigClass)
                : new SpringApplicationBuilder(SolidApplication.class);
        return builder.run(args.toArray(String[]::new));
    }

    @Configuration(proxyBeanMethods = false)
    static class DegradingSearchProviderConfig {

        @Bean
        SolidGlobalSearchProvider slowDegradeProvider() {
            return new SolidGlobalSearchProvider() {
                @Override
                public String getCategory() {
                    return "SLOW_DEGRADE";
                }

                @Override
                public int getOrder() {
                    return 90;
                }

                @Override
                public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
                    try {
                        Thread.sleep(3000L);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                    return List.of();
                }
            };
        }

        @Bean
        SolidGlobalSearchProvider errorDegradeProvider() {
            return new SolidGlobalSearchProvider() {
                @Override
                public String getCategory() {
                    return "ERROR_DEGRADE";
                }

                @Override
                public int getOrder() {
                    return 95;
                }

                @Override
                public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
                    throw new IllegalStateException("模拟提供者执行异常");
                }
            };
        }
    }
}
