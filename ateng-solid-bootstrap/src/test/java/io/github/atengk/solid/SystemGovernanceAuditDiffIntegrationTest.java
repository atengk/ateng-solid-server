package io.github.atengk.solid;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypes;
import io.github.atengk.solid.ext.auditdiff.entity.ExtAuditDiff;
import io.github.atengk.solid.ext.auditdiff.mapper.ExtAuditDiffMapper;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.entity.SysOperLog;
import io.github.atengk.solid.system.entity.SysRoleMenu;
import io.github.atengk.solid.system.entity.SysTenantPackageMenu;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.mapper.SysOperLogMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 系统管理 8 大治理域（10 项 {@code bizType}）真实写链路与个人中心跨服变更审计集成测试；
 * 覆盖全量增改停删 Diff、三道不可逆防线、个人中心跨租户观察态隔离与静默升级豁免、休眠扩展菜单零误报零泄漏、
 * 批量删除拆条同号联动 {@code sys_oper_log}、事务回滚零幻读、无变更零落库及 4 项隐式级联排除边界。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@SpringBootTest(
        classes = SolidApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.init.super-admin-password=Ateng@Test2026",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.mybatis-plus.tenant.enabled=true",
                "ateng.solid.auth.captcha-enabled=false",
                "ateng.solid.ext.audit-diff.enabled=true",
                // 保持 afterCommit 异步虚拟线程透传，仅将嵌入式 H2 2.2.224 的异步写入并发收敛为 1，规避 MVSecondaryIndex 并发写索引丢行竞态
                "ateng.boot.async.concurrency-limit=1",
                "spring.datasource.url=jdbc:h2:mem:sys_gov_audit_diff_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
class SystemGovernanceAuditDiffIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String TRACE_HEADER = "X-Trace-Id";
    private static final String TEST_CRYPTO_KEY = "ateng-solid-test-deterministic-key-32b";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private ExtAuditDiffMapper extAuditDiffMapper;
    @Autowired
    private SysOperLogMapper sysOperLogMapper;
    @Autowired
    private SysMenuMapper sysMenuMapper;
    @Autowired
    private SysDeptMapper sysDeptMapper;
    @Autowired
    private SysRoleMenuMapper sysRoleMenuMapper;
    @Autowired
    private SysTenantPackageMenuMapper sysTenantPackageMenuMapper;
    @Autowired
    private RemoteUserService remoteUserService;

    @AfterEach
    void cleanContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
        EncryptTypeHandler.setGlobalSecretKey(TEST_CRYPTO_KEY);
    }

    @Test
    @DisplayName("应当覆盖 8 大治理域（10 项 bizType）、个人中心跨服隔离、三道防线、休眠菜单防护、拆条与级联排除")
    void shouldAuditAllTenSystemDomainsAndProfileSafely() throws Exception {
        String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, objectMapper);

        // 1. 租户套餐 + 租户 + 套餐缩容：验证 platform_only=0 强锁、adminPassword 排除、4 步建租户零派生子记录
        long pkgIdA = postAndExtractLong(superToken, null, "/admin/system/tenant-package", Map.of(
                "packageName", "标准套餐Alpha",
                "menuCheckStrictly", true,
                "status", 0,
                "remark", "初始套餐",
                "menuIds", List.of(1000L, 1100L, 1101L, 1500L, 1501L)
        ));
        long pkgIdB = postAndExtractLong(superToken, null, "/admin/system/tenant-package", Map.of(
                "packageName", "精简套餐Beta",
                "menuCheckStrictly", true,
                "status", 0,
                "menuIds", List.of(1000L, 1100L, 1101L, 1102L)
        ));

        // 插入停用扩展休眠菜单节点（归属未启用扩展 dormant-demo）并挂载到套餐 Alpha，验证修改套餐时零误报零泄漏
        long dormantMenuId = 59901L;
        seedDormantExtensionMenu(dormantMenuId);
        bindDormantMenuToPackage(pkgIdA, dormantMenuId);

        putJsonAndExpectOk(superToken, null, "/admin/system/tenant-package", Map.of(
                "id", pkgIdA,
                "packageName", "标准套餐Alpha升级",
                "menuCheckStrictly", false,
                "status", 0,
                "remark", "含休眠保留菜单",
                "menuIds", List.of(1000L, 1100L, 1101L, 1500L, 1501L, 2000L, 2200L, 2201L)
        ));
        assertThat(isMenuBoundToPackage(pkgIdA, dormantMenuId)).isTrue();

        putJsonAndExpectOk(superToken, null, "/admin/system/tenant-package/" + pkgIdA + "/status", Map.of("status", 1));
        putJsonAndExpectOk(superToken, null, "/admin/system/tenant-package/" + pkgIdA + "/status", Map.of("status", 0));

        // 建租户：应仅记录 1 条 sys_tenant INSERT（零密码、零根部门/角色/用户 Diff）
        String tenantAdminPwd = "TenantAdm@2026";
        MvcResult createTenantRes = mockMvc.perform(post("/admin/system/tenant")
                        .header(ADMIN_TOKEN_HEADER, superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "tenantCode", "T9B01",
                                "tenantName", "审计试点租户",
                                "packageId", pkgIdA,
                                "accountCount", 20,
                                "adminUsername", "t9b_admin",
                                "adminPassword", tenantAdminPwd,
                                "remark", "首期试点"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long tenantId = objectMapper.readTree(createTenantRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("tenantId").asLong();

        awaitAuditDiffCount(AuditDiffBizTypes.SYS_TENANT, String.valueOf(tenantId), 1);
        List<ExtAuditDiff> tenantInitRecords = queryDiffsByBiz(SolidConstants.PLATFORM_TENANT_ID,
                AuditDiffBizTypes.SYS_TENANT, String.valueOf(tenantId));
        assertThat(tenantInitRecords).hasSize(1);
        assertThat(tenantInitRecords.getFirst().getDiffItemsJson()).doesNotContain(tenantAdminPwd);
        assertThat(queryDiffCountByTenant(tenantId)).isZero();

        // 租户换用精简套餐 Beta 触发缩容：只记录 sys_tenant 1 条，不拆写 tenant_admin 角色菜单裁剪 Diff
        int preShrinkRoleDiffCount = countAllDiffsByBizType(AuditDiffBizTypes.SYS_ROLE);
        putJsonAndExpectOk(superToken, null, "/admin/system/tenant", Map.of(
                "id", tenantId,
                "tenantCode", "T9B01",
                "tenantName", "审计试点租户V2",
                "packageId", pkgIdB,
                "accountCount", 50,
                "status", 0,
                "remark", "缩容切换"
        ));
        putJsonAndExpectOk(superToken, null, "/admin/system/tenant/" + tenantId + "/status", Map.of("status", 1));
        putJsonAndExpectOk(superToken, null, "/admin/system/tenant/" + tenantId + "/status", Map.of("status", 0));
        awaitAuditDiffCount(AuditDiffBizTypes.SYS_TENANT, String.valueOf(tenantId), 4);
        assertThat(countAllDiffsByBizType(AuditDiffBizTypes.SYS_ROLE)).isEqualTo(preShrinkRoleDiffCount);

        // 删除未绑定精简或待删套餐：新建独立空套餐用于批量删除与休眠菜单删前过滤验证
        long pkgDelId = postAndExtractLong(superToken, null, "/admin/system/tenant-package", Map.of(
                "packageName", "待删休眠验证套餐",
                "menuCheckStrictly", true,
                "status", 0,
                "menuIds", List.of(1000L, 1100L)
        ));
        bindDormantMenuToPackage(pkgDelId, dormantMenuId);
        mockMvc.perform(delete("/admin/system/tenant-package/" + pkgDelId).header(ADMIN_TOKEN_HEADER, superToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 校验套餐新建、升级与删除详单均零泄漏休眠扩展菜单名称，且含上下级目录上下文译文
        ExtAuditDiff pkgCreateRow = findNthDiff(SolidConstants.PLATFORM_TENANT_ID,
                AuditDiffBizTypes.SYS_TENANT_PACKAGE, String.valueOf(pkgIdA), 0);
        ExtAuditDiff pkgUpdateRow = findNthDiff(SolidConstants.PLATFORM_TENANT_ID,
                AuditDiffBizTypes.SYS_TENANT_PACKAGE, String.valueOf(pkgIdA), 1);
        assertThat(pkgUpdateRow.getDiffItemsJson()).doesNotContain("休眠演示扩展", String.valueOf(dormantMenuId));
        JsonNode pkgCreateDetail = fetchDetailById(superToken, null, pkgCreateRow.getId());
        JsonNode pkgUpdateDetail = fetchDetailById(superToken, null, pkgUpdateRow.getId());
        assertThat(pkgCreateDetail.toString()).contains("组织权限 / 用户管理");
        assertThat(pkgUpdateDetail.toString()).contains("基础配置 / 系统参数");
        ExtAuditDiff pkgDeleteRow = findLatestDiff(SolidConstants.PLATFORM_TENANT_ID,
                AuditDiffBizTypes.SYS_TENANT_PACKAGE, String.valueOf(pkgDelId), 3);
        assertThat(pkgDeleteRow.getDiffItemsJson()).doesNotContain("休眠演示扩展", String.valueOf(dormantMenuId));

        // 2. 平台菜单管理 (sys_menu)：强锁 tenant_id=0、收紧 platformOnly 级联不拆写、删增改状态切换
        long dirMenuId = postAndExtractLong(superToken, null, "/admin/system/menu", Map.of(
                "parentId", 0L,
                "menuType", "M",
                "title", "审计测试目录",
                "name", "AuditTestDir",
                "path", "/audit-test-dir",
                "sort", 90,
                "status", 0,
                "platformOnly", false
        ));
        long leafMenuId = postAndExtractLong(superToken, null, "/admin/system/menu", Map.of(
                "parentId", dirMenuId,
                "menuType", "C",
                "title", "审计子页面",
                "name", "AuditTestLeaf",
                "path", "/audit-test-dir/leaf",
                "component", "system/post/index",
                "perms", "system:post:list",
                "sort", 1,
                "status", 0,
                "platformOnly", false
        ));
        putJsonAndExpectOk(superToken, null, "/admin/system/menu", Map.of(
                "id", dirMenuId,
                "parentId", 0L,
                "menuType", "M",
                "title", "审计测试目录收紧",
                "name", "AuditTestDir",
                "path", "/audit-test-dir",
                "sort", 91,
                "status", 0,
                "platformOnly", true
        ));
        awaitAuditDiffCount(AuditDiffBizTypes.SYS_MENU, String.valueOf(dirMenuId), 2);
        // 级联将 leafMenuId.platformOnly 改为 true 不额外生成 leafMenuId 的 UPDATE Diff（仍仅有 CREATE 的 1 条）
        assertThat(queryDiffsByBiz(SolidConstants.PLATFORM_TENANT_ID,
                AuditDiffBizTypes.SYS_MENU, String.valueOf(leafMenuId))).hasSize(1);

        putJsonAndExpectOk(superToken, null, "/admin/system/menu/" + leafMenuId + "/status", Map.of("status", 1));
        mockMvc.perform(delete("/admin/system/menu/" + leafMenuId).header(ADMIN_TOKEN_HEADER, superToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(delete("/admin/system/menu/" + dirMenuId).header(ADMIN_TOKEN_HEADER, superToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        awaitAuditDiffCount(AuditDiffBizTypes.SYS_MENU, String.valueOf(leafMenuId), 3);

        // 3. 平台字典类型与字典数据 (sys_dict_type / sys_dict_data)：排斥 clearOtherDefaultsInTx 子扩散
        long dictTypeId = postAndExtractLong(superToken, null, "/admin/system/dict/type", Map.of(
                "dictName", "工单紧急度",
                "dictType", "sys_ticket_urgency",
                "status", 0,
                "remark", "初始字典类型"
        ));
        putJsonAndExpectOk(superToken, null, "/admin/system/dict/type", Map.of(
                "id", dictTypeId,
                "dictName", "工单紧急程度",
                "dictType", "sys_ticket_urgency",
                "status", 0,
                "remark", "更新字典类型"
        ));
        putJsonAndExpectOk(superToken, null, "/admin/system/dict/type/" + dictTypeId + "/status", Map.of("status", 1));

        long dictDataId1 = postAndExtractLong(superToken, null, "/admin/system/dict/data", Map.of(
                "dictType", "sys_ticket_urgency",
                "dictLabel", "普通",
                "dictValue", "normal",
                "tagType", "info",
                "sort", 1,
                "isDefault", 1,
                "status", 0
        ));
        long dictDataId2 = postAndExtractLong(superToken, null, "/admin/system/dict/data", Map.of(
                "dictType", "sys_ticket_urgency",
                "dictLabel", "加急",
                "dictValue", "urgent",
                "tagType", "danger",
                "sort", 2,
                "isDefault", 1,
                "status", 0
        ));
        // 新建 dictDataId2 设置 isDefault=1 清除 dictDataId1 的默认位时，dictDataId1 仅存 CREATE 1 条，零额外 UPDATE Diff
        awaitAuditDiffCount(AuditDiffBizTypes.SYS_DICT_DATA, String.valueOf(dictDataId2), 1);
        assertThat(queryDiffsByBiz(SolidConstants.PLATFORM_TENANT_ID,
                AuditDiffBizTypes.SYS_DICT_DATA, String.valueOf(dictDataId1))).hasSize(1);

        putJsonAndExpectOk(superToken, null, "/admin/system/dict/data", Map.of(
                "id", dictDataId2,
                "dictType", "sys_ticket_urgency",
                "dictLabel", "特急",
                "dictValue", "urgent",
                "tagType", "warning",
                "sort", 3,
                "isDefault", 0,
                "status", 0,
                "remark", "改签标签"
        ));
        putJsonAndExpectOk(superToken, null, "/admin/system/dict/data/" + dictDataId2 + "/status", Map.of("status", 1));
        mockMvc.perform(delete("/admin/system/dict/data/" + dictDataId1 + "," + dictDataId2)
                        .header(ADMIN_TOKEN_HEADER, superToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(delete("/admin/system/dict/type/" + dictTypeId).header(ADMIN_TOKEN_HEADER, superToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        awaitAuditDiffCount(AuditDiffBizTypes.SYS_DICT_TYPE, String.valueOf(dictTypeId), 4);
        awaitAuditDiffCount(AuditDiffBizTypes.SYS_DICT_DATA, String.valueOf(dictDataId2), 4);

        // 4. 平台系统参数 (sys_config)：防线 3 动态条件遮蔽（敏词尾与 sys.user.initPassword 遮蔽 vs 非敏词尾 count 放行明文）
        long secretConfigId = postAndExtractLong(superToken, null, "/admin/system/config", Map.of(
                "configName", "集成秘钥",
                "configKey", "ext.demo.apiSecret",
                "configValue", "SecretVal-One-999",
                "configType", "N"
        ));
        putJsonAndExpectOk(superToken, null, "/admin/system/config", Map.of(
                "id", secretConfigId,
                "configName", "集成秘钥",
                "configKey", "ext.demo.apiSecret",
                "configValue", "SecretVal-Two-888",
                "configType", "N"
        ));
        long countConfigId = postAndExtractLong(superToken, null, "/admin/system/config", Map.of(
                "configName", "最大重试次数",
                "configKey", "sys.login.maxRetryCount",
                "configValue", "5",
                "configType", "N"
        ));
        putJsonAndExpectOk(superToken, null, "/admin/system/config", Map.of(
                "id", countConfigId,
                "configName", "最大重试次数",
                "configKey", "sys.login.maxRetryCount",
                "configValue", "8",
                "configType", "N"
        ));
        // 修改内置 sys.user.initPassword（主键 20001L）
        putJsonAndExpectOk(superToken, null, "/admin/system/config", Map.of(
                "id", 20001L,
                "configName", "用户管理-初始默认密码",
                "configKey", SolidConstants.INIT_PASSWORD_CONFIG_KEY,
                "configValue", "InitPass@2026B",
                "configType", "Y"
        ));
        awaitAuditDiffCount(AuditDiffBizTypes.SYS_CONFIG, String.valueOf(secretConfigId), 2);
        awaitAuditDiffCount(AuditDiffBizTypes.SYS_CONFIG, String.valueOf(countConfigId), 2);
        awaitAuditDiffCount(AuditDiffBizTypes.SYS_CONFIG, "20001", 1);

        ExtAuditDiff secretDiff = findLatestDiff(SolidConstants.PLATFORM_TENANT_ID,
                AuditDiffBizTypes.SYS_CONFIG, String.valueOf(secretConfigId), 2);
        assertThat(secretDiff.getDiffItemsJson()).doesNotContain("SecretVal-One-999", "SecretVal-Two-888");
        JsonNode secretDetail = fetchDetailById(superToken, null, secretDiff.getId());
        assertThat(findItemByField(secretDetail, "configValue").path("protectionMode").asText()).isEqualTo("REDACTED");
        assertThat(findItemByField(secretDetail, "configValue").path("newRawValue").isNull()).isTrue();

        ExtAuditDiff initPwdDiff = findLatestDiff(SolidConstants.PLATFORM_TENANT_ID,
                AuditDiffBizTypes.SYS_CONFIG, "20001", 2);
        assertThat(initPwdDiff.getDiffItemsJson()).doesNotContain("InitPass@2026B", "Ateng@2026");

        ExtAuditDiff countDiff = findLatestDiff(SolidConstants.PLATFORM_TENANT_ID,
                AuditDiffBizTypes.SYS_CONFIG, String.valueOf(countConfigId), 2);
        JsonNode countDetail = fetchDetailById(superToken, null, countDiff.getId());
        JsonNode countValueItem = findItemByField(countDetail, "configValue");
        assertThat(countValueItem.path("protectionMode").asText()).isEqualTo("NONE");
        assertThat(countValueItem.path("oldDisplayValue").asText()).isEqualTo("5");
        assertThat(countValueItem.path("newDisplayValue").asText()).isEqualTo("8");

        mockMvc.perform(delete("/admin/system/config/" + secretConfigId + "," + countConfigId)
                        .header(ADMIN_TOKEN_HEADER, superToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 5. 部门树 (sys_dept)：排除 ancestors 与子部门级联，联系字段明文内存对比 + PII 掩码，含同组回滚/重复空改检验
        long rootDeptId = findTenantRootDeptId(tenantId);
        long deptParentId = postAndExtractLong(superToken, tenantId, "/admin/system/dept", Map.of(
                "parentId", rootDeptId,
                "deptName", "研发中心",
                "sort", 1,
                "phone", "13811112222",
                "email", "rd@example.com",
                "status", 0
        ));
        long deptPeerId = postAndExtractLong(superToken, tenantId, "/admin/system/dept", Map.of(
                "parentId", rootDeptId,
                "deptName", "运营中心",
                "sort", 2,
                "status", 0
        ));
        long deptChildId = postAndExtractLong(superToken, tenantId, "/admin/system/dept", Map.of(
                "parentId", deptParentId,
                "deptName", "架构一组",
                "sort", 1,
                "status", 0
        ));
        // 移动研发中心至运营中心名下触发 cascadeUpdateChildrenAncestors：架构一组零派生 UPDATE 记录，研发中心零 ancestors Diff
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/dept", Map.of(
                "id", deptParentId,
                "parentId", deptPeerId,
                "deptName", "技术研发中心",
                "sort", 3,
                "phone", "13922223333",
                "email", "tech@example.com",
                "status", 0
        ));
        awaitAuditDiffCountInTenant(tenantId, AuditDiffBizTypes.SYS_DEPT, String.valueOf(deptParentId), 2);
        ExtAuditDiff deptMoveDiff = findLatestDiff(tenantId, AuditDiffBizTypes.SYS_DEPT, String.valueOf(deptParentId), 2);
        assertThat(deptMoveDiff.getDiffItemsJson()).doesNotContain("ancestors", "13922223333", "tech@example.com");
        assertThat(queryDiffsByBiz(tenantId, AuditDiffBizTypes.SYS_DEPT, String.valueOf(deptChildId))).hasSize(1);
        JsonNode deptMoveDetail = fetchDetailById(superToken, tenantId, deptMoveDiff.getId());
        assertThat(findItemByField(deptMoveDetail, "parentId").path("newDisplayValue").asText()).isEqualTo("运营中心");
        assertThat(findItemByField(deptMoveDetail, "phone").path("protectionMode").asText()).isEqualTo("MASKED");

        putJsonAndExpectOk(superToken, tenantId, "/admin/system/dept/" + deptChildId + "/status", Map.of("status", 1));
        mockMvc.perform(delete("/admin/system/dept/" + deptChildId)
                        .header(ADMIN_TOKEN_HEADER, superToken)
                        .header(TENANT_HEADER, String.valueOf(tenantId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 6. 岗位管理 (sys_post) + 无变更空提交 + 事务异常回滚 + 批量删除拆条 & sys_oper_log traceId 联查
        long postIdA = postAndExtractLong(superToken, tenantId, "/admin/system/post", Map.of(
                "postCode", "DEV_LEAD",
                "postName", "开发组长",
                "sort", 1,
                "status", 0,
                "remark", "核心岗"
        ));
        long postIdB = postAndExtractLong(superToken, tenantId, "/admin/system/post", Map.of(
                "postCode", "QA_LEAD",
                "postName", "测试组长",
                "sort", 2,
                "status", 0
        ));
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/post", Map.of(
                "id", postIdA,
                "postCode", "DEV_LEAD",
                "postName", "资深开发组长",
                "sort", 5,
                "status", 0,
                "remark", "核心岗升级"
        ));
        awaitAuditDiffCountInTenant(tenantId, AuditDiffBizTypes.SYS_POST, String.valueOf(postIdA), 2);
        // 相同字段重复提交 PUT -> 无变更零落库
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/post", Map.of(
                "id", postIdA,
                "postCode", "DEV_LEAD",
                "postName", "资深开发组长",
                "sort", 5,
                "status", 0,
                "remark", "核心岗升级"
        ));
        // 非法重复编码触发异常回滚 -> 零幻读落库
        mockMvc.perform(put("/admin/system/post")
                        .header(ADMIN_TOKEN_HEADER, superToken)
                        .header(TENANT_HEADER, String.valueOf(tenantId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "id", postIdA,
                                "postCode", "QA_LEAD",
                                "postName", "碰撞名称",
                                "sort", 9,
                                "status", 0
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(102002));
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/post/" + postIdB + "/status", Map.of("status", 1));
        assertThat(queryDiffsByBiz(tenantId, AuditDiffBizTypes.SYS_POST, String.valueOf(postIdA))).hasSize(2);

        String batchPostTrace = "trace-9b-post-batch";
        mockMvc.perform(delete("/admin/system/post/" + postIdA + "," + postIdB)
                        .header(ADMIN_TOKEN_HEADER, superToken)
                        .header(TENANT_HEADER, String.valueOf(tenantId))
                        .header(TRACE_HEADER, batchPostTrace))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        awaitTraceDiffCount(tenantId, batchPostTrace, 2);
        awaitOperateLogCount(tenantId, batchPostTrace, 1);

        // 7. 角色权限与数据范围 (sys_role)：上下文菜单标签、dataScope + deptIds、休眠扩展菜单零误报零泄漏
        long roleIdA = postAndExtractLong(superToken, tenantId, "/admin/system/role", Map.of(
                "roleName", "研发审计员",
                "roleKey", "dev_auditor",
                "sort", 1,
                "status", 0,
                "menuCheckStrictly", true,
                "menuIds", List.of(1000L, 1100L, 1101L)
        ));
        bindDormantMenuToRole(tenantId, roleIdA, dormantMenuId);
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/role", Map.of(
                "id", roleIdA,
                "roleName", "高级研发审计员",
                "roleKey", "dev_auditor",
                "sort", 2,
                "status", 0,
                "menuCheckStrictly", false,
                "menuIds", List.of(1000L, 1100L, 1101L, 1102L)
        ));
        assertThat(isMenuBoundToRole(tenantId, roleIdA, dormantMenuId)).isTrue();
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/role/" + roleIdA + "/data-scope", Map.of(
                "dataScope", 2,
                "deptCheckStrictly", true,
                "deptIds", List.of(deptParentId, deptPeerId)
        ));
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/role/" + roleIdA + "/status", Map.of("status", 1));

        awaitAuditDiffCountInTenant(tenantId, AuditDiffBizTypes.SYS_ROLE, String.valueOf(roleIdA), 4);
        ExtAuditDiff roleMenuDiff = findNthDiff(tenantId, AuditDiffBizTypes.SYS_ROLE, String.valueOf(roleIdA), 1);
        assertThat(roleMenuDiff.getDiffItemsJson()).doesNotContain("休眠演示扩展", String.valueOf(dormantMenuId));
        JsonNode roleMenuDetail = fetchDetailById(superToken, tenantId, roleMenuDiff.getId());
        assertThat(findItemByField(roleMenuDetail, "menuIds").path("addedItems").toString())
                .contains("用户管理 / 用户新增 [system:user:create]");

        ExtAuditDiff roleDataScopeDiff = findNthDiff(tenantId, AuditDiffBizTypes.SYS_ROLE, String.valueOf(roleIdA), 2);
        JsonNode roleScopeDetail = fetchDetailById(superToken, tenantId, roleDataScopeDiff.getId());
        assertThat(findItemByField(roleScopeDetail, "dataScope").path("newDisplayValue").asText()).isEqualTo("自定部门数据权限");
        assertThat(findItemByField(roleScopeDetail, "deptIds").path("addedItems").toString())
                .contains("技术研发中心", "运营中心");

        long roleDelId = postAndExtractLong(superToken, tenantId, "/admin/system/role", Map.of(
                "roleName", "待删角色",
                "roleKey", "temp_role_del",
                "sort", 9,
                "status", 0,
                "menuIds", List.of(1000L, 1100L)
        ));
        bindDormantMenuToRole(tenantId, roleDelId, dormantMenuId);
        mockMvc.perform(delete("/admin/system/role/" + roleDelId + "," + roleIdA)
                        .header(ADMIN_TOKEN_HEADER, superToken)
                        .header(TENANT_HEADER, String.valueOf(tenantId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        awaitAuditDiffCountInTenant(tenantId, AuditDiffBizTypes.SYS_ROLE, String.valueOf(roleDelId), 2);
        ExtAuditDiff roleDelRow = findLatestDiff(tenantId, AuditDiffBizTypes.SYS_ROLE, String.valueOf(roleDelId), 3);
        assertThat(roleDelRow.getDiffItemsJson()).doesNotContain("休眠演示扩展", String.valueOf(dormantMenuId));

        // 8. 用户全生命周期 (sys_user)：建号/改密加密占位、手机号邮箱掩码、字典译文、集合、批量删除拆条
        long postUserBindId = postAndExtractLong(superToken, tenantId, "/admin/system/post", Map.of(
                "postCode", "ARCH_POST",
                "postName", "系统架构师",
                "sort", 1,
                "status", 0
        ));
        long roleUserBindId = postAndExtractLong(superToken, tenantId, "/admin/system/role", Map.of(
                "roleName", "业务经办员",
                "roleKey", "biz_operator",
                "sort", 2,
                "status", 0,
                "menuIds", List.of(1000L, 1100L)
        ));

        Map<String, Object> createUserBody1 = new LinkedHashMap<>();
        createUserBody1.put("username", "zhangsan");
        createUserBody1.put("nickname", "张三");
        createUserBody1.put("deptId", deptParentId);
        createUserBody1.put("gender", "0");
        createUserBody1.put("phone", "13800138001");
        createUserBody1.put("email", "zhangsan@example.com");
        createUserBody1.put("password", "UserPwd@2026A");
        createUserBody1.put("status", 0);
        createUserBody1.put("roleIds", List.of(roleUserBindId));
        createUserBody1.put("postIds", List.of(postUserBindId));
        long userId1 = postAndExtractLong(superToken, tenantId, "/admin/system/user", createUserBody1);

        Map<String, Object> createUserBody2 = new LinkedHashMap<>();
        createUserBody2.put("username", "lisi");
        createUserBody2.put("nickname", "李四");
        createUserBody2.put("deptId", deptPeerId);
        createUserBody2.put("gender", "1");
        createUserBody2.put("status", 0);
        long userId2 = postAndExtractLong(superToken, tenantId, "/admin/system/user", createUserBody2);

        Map<String, Object> updateUserBody = new LinkedHashMap<>();
        updateUserBody.put("id", userId1);
        updateUserBody.put("nickname", "张三三");
        updateUserBody.put("deptId", deptPeerId);
        updateUserBody.put("gender", "1");
        updateUserBody.put("phone", "13900139009");
        updateUserBody.put("email", "zhangsansan@example.com");
        updateUserBody.put("status", 0);
        updateUserBody.put("roleIds", List.of());
        updateUserBody.put("postIds", List.of(postUserBindId));
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/user", updateUserBody);
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/user/" + userId1 + "/status", Map.of("status", 1));
        putJsonAndExpectOk(superToken, tenantId, "/admin/system/user/" + userId1 + "/reset-password",
                Map.of("password", "ResetPwd@2026B"));

        awaitAuditDiffCountInTenant(tenantId, AuditDiffBizTypes.SYS_USER, String.valueOf(userId1), 4);
        ExtAuditDiff userCreateRow = findNthDiff(tenantId, AuditDiffBizTypes.SYS_USER, String.valueOf(userId1), 0);
        assertThat(userCreateRow.getDiffItemsJson()).doesNotContain("UserPwd@2026A", "13800138001", "zhangsan@example.com");
        JsonNode userCreateDetail = fetchDetailById(superToken, tenantId, userCreateRow.getId());
        assertThat(findItemByField(userCreateDetail, "password").path("newDisplayValue").asText())
                .isEqualTo("***[ENCRYPTED_CHANGED]");
        assertThat(findItemByField(userCreateDetail, "gender").path("newDisplayValue").asText()).isEqualTo("男");

        ExtAuditDiff userResetRow = findLatestDiff(tenantId, AuditDiffBizTypes.SYS_USER, String.valueOf(userId1), 2);
        assertThat(userResetRow.getDiffItemsJson()).doesNotContain("ResetPwd@2026B");
        JsonNode userResetDetail = fetchDetailById(superToken, tenantId, userResetRow.getId());
        assertThat(findItemByField(userResetDetail, "password").path("protectionMode").asText()).isEqualTo("ENCRYPTED");
        assertThat(findItemByField(userResetDetail, "password").path("newRawValue").isNull()).isTrue();

        String batchUserTrace = "trace-9b-user-batch";
        mockMvc.perform(delete("/admin/system/user/" + userId1 + "," + userId2)
                        .header(ADMIN_TOKEN_HEADER, superToken)
                        .header(TENANT_HEADER, String.valueOf(tenantId))
                        .header(TRACE_HEADER, batchUserTrace))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        awaitTraceDiffCount(tenantId, batchUserTrace, 2);
        awaitOperateLogCount(tenantId, batchUserTrace, 1);

        // 9. 个人中心跨服闭环：超管携 X-Tenant-Id 改资料必须归属租户 0（防泄漏给租户 T）；租户管理员改密 + upgradePasswordHash 零记
        String crossProfileTrace = "trace-9b-cross-profile";
        putJsonAndExpectOkWithTrace(superToken, tenantId, crossProfileTrace, "/admin/auth/profile", Map.of(
                "nickname", "平台总管V2",
                "phone", "13700137000",
                "email", "superadmin@example.com",
                "gender", "0"
        ));
        awaitTraceDiffCount(SolidConstants.PLATFORM_TENANT_ID, crossProfileTrace, 1);
        mockMvc.perform(get("/admin/ext/audit-diff/by-trace")
                        .header(ADMIN_TOKEN_HEADER, superToken)
                        .header(TENANT_HEADER, String.valueOf(tenantId))
                        .param("traceId", crossProfileTrace))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.totalCount").value(0));

        // 租户管理员登录自助改密并验证 ENCRYPTED + 旧密新密零泄漏 + 静默 upgradePasswordHash 零新增审计记录
        String tenantAdminToken = Spec4TestFixtures.loginAndGetToken(
                mockMvc, objectMapper, "T9B01", "t9b_admin", tenantAdminPwd
        );
        String newSelfPwd = "TenantAdm@2026New";
        putJsonAndExpectOk(tenantAdminToken, null, "/admin/auth/password", Map.of(
                "oldPassword", tenantAdminPwd,
                "newPassword", newSelfPwd
        ));
        String t9bAdminUserId = String.valueOf(findTenantAdminUserId(tenantId, "t9b_admin"));
        awaitAuditDiffCountInTenant(tenantId, AuditDiffBizTypes.SYS_USER, t9bAdminUserId, 1);
        ExtAuditDiff selfPwdDiff = findLatestDiff(tenantId, AuditDiffBizTypes.SYS_USER, t9bAdminUserId, 2);
        assertThat(selfPwdDiff.getDiffItemsJson()).doesNotContain(tenantAdminPwd, newSelfPwd);

        int beforeUpgradeCount = queryDiffsByBiz(tenantId, AuditDiffBizTypes.SYS_USER, t9bAdminUserId).size();
        remoteUserService.upgradePasswordHash(tenantId, Long.parseLong(t9bAdminUserId), "upgraded-hash-silent-test");
        Thread.sleep(250L);
        assertThat(queryDiffsByBiz(tenantId, AuditDiffBizTypes.SYS_USER, t9bAdminUserId)).hasSize(beforeUpgradeCount);
    }

    private long postAndExtractLong(String token, Long tenantId, String url, Object body) throws Exception {
        var req = post(url)
                .header(ADMIN_TOKEN_HEADER, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body));
        if (tenantId != null) {
            req.header(TENANT_HEADER, String.valueOf(tenantId));
        }
        MvcResult res = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return Long.parseLong(objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").asText());
    }

    private void putJsonAndExpectOk(String token, Long tenantId, String url, Object body) throws Exception {
        putJsonAndExpectOkWithTrace(token, tenantId, null, url, body);
    }

    private void putJsonAndExpectOkWithTrace(String token, Long tenantId, String traceId, String url, Object body)
            throws Exception {
        var req = put(url)
                .header(ADMIN_TOKEN_HEADER, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body));
        if (tenantId != null) {
            req.header(TENANT_HEADER, String.valueOf(tenantId));
        }
        if (traceId != null) {
            req.header(TRACE_HEADER, traceId);
        }
        mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private JsonNode fetchDetailById(String token, Long tenantId, Long diffId) throws Exception {
        var req = get("/admin/ext/audit-diff/" + diffId).header(ADMIN_TOKEN_HEADER, token);
        if (tenantId != null) {
            req.header(TENANT_HEADER, String.valueOf(tenantId));
        }
        MvcResult res = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static JsonNode findItemByField(JsonNode detailNode, String fieldName) {
        for (JsonNode item : detailNode.path("items")) {
            if (fieldName.equals(item.path("fieldName").asText())) {
                return item;
            }
        }
        throw new AssertionError("未找到审计明细字段: " + fieldName);
    }

    private void seedDormantExtensionMenu(long menuId) {
        TenantContextHolder.runWithoutTenant(() -> {
            if (sysMenuMapper.selectById(menuId) != null) {
                return;
            }
            SysMenu menu = new SysMenu();
            menu.setId(menuId);
            menu.setParentId(4000L);
            menu.setMenuType("C");
            menu.setTitle("休眠演示扩展");
            menu.setName("ExtDormantDemo");
            menu.setPath("/ext/dormant-demo");
            menu.setComponent("ext/dormant-demo/index");
            menu.setPerms("ext:dormant-demo:list");
            menu.setSort(99);
            menu.setVisible(0);
            menu.setStatus(0);
            menu.setKeepAlive(1);
            menu.setIsExternal(0);
            menu.setPlatformOnly(0);
            sysMenuMapper.insert(menu);
        });
    }

    private void bindDormantMenuToPackage(long packageId, long menuId) {
        TenantContextHolder.runWithoutTenant(() -> {
            SysTenantPackageMenu mapping = new SysTenantPackageMenu();
            mapping.setPackageId(packageId);
            mapping.setMenuId(menuId);
            sysTenantPackageMenuMapper.insert(mapping);
        });
    }

    private boolean isMenuBoundToPackage(long packageId, long menuId) {
        Long cnt = TenantContextHolder.runWithoutTenant(() -> sysTenantPackageMenuMapper.selectCount(
                Wrappers.<SysTenantPackageMenu>lambdaQuery()
                        .eq(SysTenantPackageMenu::getPackageId, packageId)
                        .eq(SysTenantPackageMenu::getMenuId, menuId)
        ));
        return cnt != null && cnt > 0L;
    }

    private void bindDormantMenuToRole(long tenantId, long roleId, long menuId) {
        TenantContextHolder.runWithTenant(tenantId, () -> {
            SysRoleMenu mapping = new SysRoleMenu();
            mapping.setTenantId(tenantId);
            mapping.setRoleId(roleId);
            mapping.setMenuId(menuId);
            sysRoleMenuMapper.insert(mapping);
        });
    }

    private boolean isMenuBoundToRole(long tenantId, long roleId, long menuId) {
        Long cnt = TenantContextHolder.runWithTenant(tenantId, () -> sysRoleMenuMapper.selectCount(
                Wrappers.<SysRoleMenu>lambdaQuery()
                        .eq(SysRoleMenu::getTenantId, tenantId)
                        .eq(SysRoleMenu::getRoleId, roleId)
                        .eq(SysRoleMenu::getMenuId, menuId)
        ));
        return cnt != null && cnt > 0L;
    }

    private long findTenantRootDeptId(long tenantId) {
        SysDept root = TenantContextHolder.runWithTenant(tenantId, () -> sysDeptMapper.selectOne(
                Wrappers.<SysDept>lambdaQuery()
                        .eq(SysDept::getTenantId, tenantId)
                        .eq(SysDept::getParentId, 0L)
        ));
        assertThat(root).isNotNull();
        return root.getId();
    }

    private long findTenantAdminUserId(long tenantId, String username) {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = ? AND username = ? AND deleted = 0",
                Long.class, tenantId, username
        );
        assertThat(userId).isNotNull();
        return userId;
    }

    private List<ExtAuditDiff> queryDiffsByBiz(long tenantId, String bizType, String bizId) {
        return TenantContextHolder.runWithTenant(tenantId, () -> extAuditDiffMapper.selectList(
                Wrappers.<ExtAuditDiff>lambdaQuery()
                        .eq(ExtAuditDiff::getTenantId, tenantId)
                        .eq(ExtAuditDiff::getBizType, bizType)
                        .eq(ExtAuditDiff::getBizId, bizId)
                        .orderByAsc(ExtAuditDiff::getOccurredAt)
                        .orderByAsc(ExtAuditDiff::getId)
        ));
    }

    private ExtAuditDiff findNthDiff(long tenantId, String bizType, String bizId, int index) {
        List<ExtAuditDiff> list = queryDiffsByBiz(tenantId, bizType, bizId);
        assertThat(list.size()).isGreaterThan(index);
        return list.get(index);
    }

    private ExtAuditDiff findLatestDiff(long tenantId, String bizType, String bizId, int operateType) {
        List<ExtAuditDiff> list = TenantContextHolder.runWithTenant(tenantId, () -> extAuditDiffMapper.selectList(
                Wrappers.<ExtAuditDiff>lambdaQuery()
                        .eq(ExtAuditDiff::getTenantId, tenantId)
                        .eq(ExtAuditDiff::getBizType, bizType)
                        .eq(ExtAuditDiff::getBizId, bizId)
                        .eq(ExtAuditDiff::getOperateType, operateType)
                        .orderByDesc(ExtAuditDiff::getOccurredAt)
                        .orderByDesc(ExtAuditDiff::getId)
        ));
        assertThat(list).isNotEmpty();
        return list.getFirst();
    }

    private int queryDiffCountByTenant(long tenantId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ext_audit_diff WHERE tenant_id = ?", Integer.class, tenantId
        );
        return count != null ? count : 0;
    }

    private int countAllDiffsByBizType(String bizType) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ext_audit_diff WHERE biz_type = ?", Integer.class, bizType
        );
        return count != null ? count : 0;
    }

    private void awaitAuditDiffCount(String bizType, String bizId, int expectedMin) throws InterruptedException {
        awaitAuditDiffCountInTenant(SolidConstants.PLATFORM_TENANT_ID, bizType, bizId, expectedMin);
    }

    private void awaitAuditDiffCountInTenant(long tenantId, String bizType, String bizId, int expectedMin)
            throws InterruptedException {
        try {
            awaitCondition(() -> {
                Integer count = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ext_audit_diff WHERE tenant_id = ? AND biz_type = ? AND biz_id = ?",
                        Integer.class, tenantId, bizType, bizId
                );
                return count != null && count >= expectedMin;
            });
        } catch (AssertionError err) {
            List<Map<String, Object>> matching = jdbcTemplate.queryForList(
                    "SELECT id, tenant_id, trace_id, biz_type, biz_id, operate_type, change_summary FROM ext_audit_diff WHERE biz_type = ? AND biz_id = ?",
                    bizType, bizId
            );
            Integer countWithTenant = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ext_audit_diff WHERE tenant_id = ? AND biz_type = ? AND biz_id = ?",
                    Integer.class, tenantId, bizType, bizId
            );
            Integer total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_audit_diff", Integer.class);
            throw new AssertionError(
                    "awaitAuditDiffCountInTenant timed out: tenantId=" + tenantId + ", bizType=" + bizType
                            + ", bizId=" + bizId + ", expectedMin=" + expectedMin
                            + ", countWithTenant=" + countWithTenant + ", totalRows=" + total
                            + ", matchingRows=" + matching,
                    err
            );
        }
    }

    private void awaitTraceDiffCount(long tenantId, String traceId, int expectedCount) throws InterruptedException {
        awaitCondition(() -> {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ext_audit_diff WHERE tenant_id = ? AND trace_id = ?",
                    Integer.class, tenantId, traceId
            );
            return count != null && count >= expectedCount;
        });
    }

    private void awaitOperateLogCount(long tenantId, String traceId, int expectedCount) throws InterruptedException {
        awaitCondition(() -> {
            Long count = TenantContextHolder.runWithTenant(tenantId, () -> sysOperLogMapper.selectCount(
                    Wrappers.<SysOperLog>lambdaQuery()
                            .eq(SysOperLog::getTenantId, tenantId)
                            .eq(SysOperLog::getTraceId, traceId)
            ));
            return count != null && count >= expectedCount;
        });
    }

    private static void awaitCondition(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15000L;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50L);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
