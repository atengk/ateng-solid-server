package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.storage.driver.StorageDriver;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.storage.template.StorageTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.document.SolidDocumentService;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.document.entity.ExtDocSeal;
import io.github.atengk.solid.ext.document.entity.ExtDocTemplate;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.mapper.ExtDocSealMapper;
import io.github.atengk.solid.ext.document.mapper.ExtDocTemplateMapper;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.entity.SysUserRole;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-document} 默认关闭零装配、H2 MySQL/PostgreSQL 双库 Flyway {@code 230} 三表迁移、
 * {@code 63000 ~ 63012} 菜单权限种子、安全模板版本覆写/共享克隆与双域印章绝对隐私集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtDocumentTemplateAndSealIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final List<Long> ALL_DOC_MENUS = List.of(
            63000L, 63001L, 63002L, 63003L, 63004L, 63005L, 63006L,
            63007L, 63008L, 63009L, 63010L, 63011L, 63012L
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态下零装配、零建表、零菜单种子且模板与印章接口未挂载")
    void shouldStayAbsentWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:ext_doc_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("document");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extDocumentFlywayRegistration");
            assertThat(ctx.containsBean("docTemplateController")).isFalse();
            assertThat(ctx.containsBean("docSealController")).isFalse();
            assertThat(ctx.getBean(SolidDocumentService.class).isEnabled()).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_doc_template','ext_doc_seal','ext_doc_record','flyway_schema_history_ext_document')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 63000 AND 63012",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("启用态双库迁移 230 三表与 63000~63012 种子并贯通模板共享克隆与印章绝对隐私隔离")
    void shouldMigrateAndRunTemplateAndSealEngineAcrossDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_doc_" + mode + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true)) {
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_doc_template','ext_doc_seal','ext_doc_record','flyway_schema_history_ext_document')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 63000 AND 63012",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(4);
            assertThat(menuCount).isEqualTo(13);

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            InMemoryStorageState storageState = ctx.getBean(InMemoryStorageState.class);
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            // 1. 探测文档中心运行时能力与印章合规声明
            mockMvc.perform(get("/admin/ext/document/capabilities")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.pdfConvertAvailable").value(false))
                    .andExpect(jsonPath("$.data.maxTemplateBytes").value(5242880))
                    .andExpect(jsonPath("$.data.maxSealBytes").value(2097152))
                    .andExpect(jsonPath("$.data.visualSealDisclaimer").isNotEmpty());

            // 2. 平台零租户上传共享 .docx 模板（先拦截非法 printPresetJson 124023，再携带合法预设新建）并覆写递增版本号与清除旧对象
            byte[] initialDocx = createDocxWithPlaceholders("合同编号：{{contractNo}}，危险表达式：{{T(java.lang.System).exit(0)}}");
            MockMultipartFile badPresetTplFile = new MockMultipartFile(
                    "file", "contract-bad.docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    initialDocx
            );
            mockMvc.perform(multipart("/admin/ext/document/templates")
                            .file(badPresetTplFile)
                            .param("templateCode", "sales-contract-bad")
                            .param("templateName", "非法预设合同")
                            .param("templateType", "WORD_DOCX")
                            .param("printPresetJson", "{\"paperSize\":\"B5\",\"marginTopMm\":150}")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_PRINT_PRESET_INVALID.getCode()));

            MockMultipartFile tplFile = new MockMultipartFile(
                    "file", "contract-v1.docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    initialDocx
            );
            String initialPresetJson = "{\"paperSize\":\"A4\",\"orientation\":\"LANDSCAPE\","
                    + "\"marginTopMm\":12,\"marginRightMm\":10,\"marginBottomMm\":12,\"marginLeftMm\":10,"
                    + "\"defaultCopies\":2,\"maxPrintCount\":5}";
            MvcResult createTplRes = mockMvc.perform(multipart("/admin/ext/document/templates")
                            .file(tplFile)
                            .param("templateCode", "sales-contract")
                            .param("templateName", "标准销售合同")
                            .param("templateType", "WORD_DOCX")
                            .param("platformShared", "true")
                            .param("printPresetJson", initialPresetJson)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.templateRevision").value(1))
                    .andExpect(jsonPath("$.data.platformShared").value(true))
                    .andExpect(jsonPath("$.data.printPreset.paperSize").value("A4"))
                    .andExpect(jsonPath("$.data.printPreset.orientation").value("LANDSCAPE"))
                    .andExpect(jsonPath("$.data.printPreset.defaultCopies").value(2))
                    .andExpect(jsonPath("$.data.printPreset.maxPrintCount").value(5))
                    .andReturn();
            long platformTplId = mapper.readTree(createTplRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            // 编辑更新模板打印预设（同时校验非法上限拦截 124023 与列表/详情透出）
            mockMvc.perform(put("/admin/ext/document/templates/{id}", platformTplId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "templateName", "标准销售合同",
                                    "platformShared", true,
                                    "printPreset", Map.of("paperSize", "A5", "maxPrintCount", 0)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_PRINT_PRESET_INVALID.getCode()));

            mockMvc.perform(put("/admin/ext/document/templates/{id}", platformTplId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "templateName", "标准销售合同",
                                    "platformShared", true,
                                    "printPreset", Map.of(
                                            "paperSize", "A5",
                                            "orientation", "PORTRAIT",
                                            "marginTopMm", 8,
                                            "marginRightMm", 8,
                                            "marginBottomMm", 8,
                                            "marginLeftMm", 8,
                                            "defaultCopies", 1,
                                            "maxPrintCount", 3
                                    )
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.printPreset.paperSize").value("A5"))
                    .andExpect(jsonPath("$.data.printPreset.maxPrintCount").value(3));

            mockMvc.perform(get("/admin/ext/document/templates/page")
                            .param("templateCode", "sales-contract")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.records[0].printPreset.paperSize").value("A5"))
                    .andExpect(jsonPath("$.data.records[0].printPreset.maxPrintCount").value(3));

            ExtDocTemplateMapper templateMapper = ctx.getBean(ExtDocTemplateMapper.class);
            ExtDocTemplate beforeOverwrite = TenantContextHolder.runWithoutTenant(
                    () -> templateMapper.selectById(platformTplId)
            );
            String oldObjectKey = beforeOverwrite.getObjectKey();
            assertThat(storageState.exists(oldObjectKey)).isTrue();

            byte[] updatedDocx = createDocxWithPlaceholders("合同编号：{{contractNo}}，客户名称：{{customerName}}");
            MockMultipartFile tplFileV2 = new MockMultipartFile(
                    "file", "contract-v2.docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    updatedDocx
            );
            mockMvc.perform(multipart("/admin/ext/document/templates/{id}/file", platformTplId)
                            .file(tplFileV2)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.templateRevision").value(2));

            ExtDocTemplate afterOverwrite = TenantContextHolder.runWithoutTenant(
                    () -> templateMapper.selectById(platformTplId)
            );
            assertThat(afterOverwrite.getObjectKey()).isNotEqualTo(oldObjectKey);
            assertThat(storageState.exists(afterOverwrite.getObjectKey())).isTrue();
            assertThat(storageState.exists(oldObjectKey)).isFalse();

            // 3. 初始化业务租户 200 及同租户双用户（userA=2001, userB=2002），验证平台模板只读保护与一键克隆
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
                    200L, "文档套餐", 200L, "doccorp", "文档企业",
                    2001L, "文档管理员", "doc_admin",
                    2001L, "usera", "用户A", "Ateng@Doc2026", ALL_DOC_MENUS
            ));
            TenantContextHolder.runWithTenant(200L, () -> {
                SysUser userB = new SysUser();
                userB.setId(2002L);
                userB.setTenantId(200L);
                userB.setUsername("userb");
                userB.setNickname("用户B");
                userB.setPassword(io.github.atengk.boot.core.util.PasswordUtil.hash("Ateng@Doc2026"));
                userB.setStatus(CommonStatusEnum.NORMAL.getCode());
                mappers.userMapper().insert(userB);

                SysUserRole ur = new SysUserRole();
                ur.setTenantId(200L);
                ur.setUserId(2002L);
                ur.setRoleId(2001L);
                mappers.userRoleMapper().insert(ur);
            });

            String userAToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "doccorp", "usera", "Ateng@Doc2026"
            );
            String userBToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "doccorp", "userb", "Ateng@Doc2026"
            );

            mockMvc.perform(delete("/admin/ext/document/templates/{ids}", platformTplId)
                            .header(ADMIN_TOKEN_HEADER, userAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_PLATFORM_TEMPLATE_READONLY.getCode()));

            mockMvc.perform(post("/admin/ext/document/templates/{id}/clone", platformTplId)
                            .header(ADMIN_TOKEN_HEADER, userAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.isShared").value(false))
                    .andExpect(jsonPath("$.data.canManage").value(true))
                    .andExpect(jsonPath("$.data.printPreset.paperSize").value("A5"))
                    .andExpect(jsonPath("$.data.printPreset.maxPrintCount").value(3));

            // 校验 ext-document 全局检索提供者已挂载且按 ownerTenantId 与模板权限返回命中项
            SolidGlobalSearchProvider docSearchProvider = ctx.getBeansOfType(SolidGlobalSearchProvider.class).values()
                    .stream()
                    .filter(p -> SolidGlobalSearchCategories.DOCUMENT.equals(p.getCategory()))
                    .findFirst()
                    .orElse(null);
            assertThat(docSearchProvider).isNotNull();
            List<SolidGlobalSearchHit> docHits = docSearchProvider.search(new SolidGlobalSearchQuery(
                    200L, 0L, 2001L, Set.of("ext:document:template:query"), "销售合同", 5
            ));
            assertThat(docHits).isNotEmpty();
            assertThat(docHits).allMatch(hit -> SolidGlobalSearchCategories.DOCUMENT.equals(hit.category()));

            // 4. 视觉印章拦截 SVG 伪装、个人编码不冲突与绝对隐私防超管窥视 + UserDeletedEvent 自动回收
            MockMultipartFile svgFake = new MockMultipartFile(
                    "file", "fake.png", "image/png",
                    "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"10\" height=\"10\"/></svg>"
                            .getBytes(StandardCharsets.UTF_8)
            );
            mockMvc.perform(multipart("/admin/ext/document/seals")
                            .file(svgFake)
                            .param("sealCode", "svg-bad")
                            .param("sealName", "伪装印章")
                            .param("sealScope", "PERSONAL")
                            .header(ADMIN_TOKEN_HEADER, userAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID.getCode()));

            byte[] validPng = createValidPngBytes();
            MvcResult userASealRes = mockMvc.perform(multipart("/admin/ext/document/seals")
                            .file(new MockMultipartFile("file", "a-sign.png", "image/png", validPng))
                            .param("sealCode", "my-sign")
                            .param("sealName", "A个人签章")
                            .param("sealScope", "PERSONAL")
                            .header(ADMIN_TOKEN_HEADER, userAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.imageWidth").value(120))
                    .andReturn();
            long userASealId = mapper.readTree(userASealRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            mockMvc.perform(multipart("/admin/ext/document/seals")
                            .file(new MockMultipartFile("file", "b-sign.png", "image/png", validPng))
                            .param("sealCode", "my-sign")
                            .param("sealName", "B个人签章")
                            .param("sealScope", "PERSONAL")
                            .header(ADMIN_TOKEN_HEADER, userBToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/document/seals/{id}/image", userASealId)
                            .header(ADMIN_TOKEN_HEADER, userBToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_SEAL_FORBIDDEN.getCode()));

            mockMvc.perform(get("/admin/ext/document/seals/{id}/image", userASealId)
                            .header(SolidConstants.TENANT_HEADER_NAME, "200")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtDocumentResultCode.DOC_SEAL_FORBIDDEN.getCode()));

            mockMvc.perform(get("/admin/ext/document/seals/{id}/image", userASealId)
                            .header(ADMIN_TOKEN_HEADER, userAToken))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "image/png"))
                    .andExpect(header().string("Cache-Control", "no-store"));

            ExtDocSealMapper sealMapper = ctx.getBean(ExtDocSealMapper.class);
            ExtDocSeal userASeal = TenantContextHolder.runWithTenant(200L, () -> sealMapper.selectById(userASealId));
            String userASealKey = userASeal.getObjectKey();
            assertThat(storageState.exists(userASealKey)).isTrue();

            ctx.publishEvent(UserDeletedEvent.builder()
                    .tenantId(200L)
                    .userIds(List.of(2001L))
                    .build());

            ExtDocSeal deletedSeal = TenantContextHolder.runWithTenant(200L, () -> sealMapper.selectById(userASealId));
            assertThat(deletedSeal).isNull();
            assertThat(storageState.exists(userASealKey)).isFalse();
        }
    }

    private static byte[] createDocxWithPlaceholders(String content) throws IOException {
        try (XWPFDocument doc = new XWPFDocument();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText(content);
            doc.write(baos);
            return baos.toByteArray();
        }
    }

    private static byte[] createValidPngBytes() throws IOException {
        BufferedImage image = new BufferedImage(120, 120, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        return baos.toByteArray();
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean documentEnabled) {
        return new SpringApplicationBuilder(SolidApplication.class, InMemoryStorageTestConfig.class)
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
                        "--ateng.solid.ext.document.enabled=" + documentEnabled,
                        "--ateng.boot.storage.type=local"
                );
    }

    static class InMemoryStorageState {
        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

        void put(String key, byte[] bytes) {
            objects.put(key, bytes);
        }

        byte[] get(String key) {
            return objects.get(key);
        }

        boolean exists(String key) {
            return objects.containsKey(key);
        }

        boolean copy(String src, String dst) {
            byte[] bytes = objects.get(src);
            if (bytes == null) {
                return false;
            }
            objects.put(dst, bytes.clone());
            return true;
        }

        boolean delete(String key) {
            return objects.remove(key) != null;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class InMemoryStorageTestConfig {

        @Bean
        InMemoryStorageState inMemoryStorageState() {
            return new InMemoryStorageState();
        }

        @Bean
        StorageDriver mockDocStorageDriver(InMemoryStorageState state) {
            StorageDriver driver = Mockito.mock(StorageDriver.class);
            when(driver.upload(anyString(), any(InputStream.class), any(), anyLong())).thenAnswer(inv -> {
                String path = inv.getArgument(0);
                InputStream in = inv.getArgument(1);
                byte[] bytes = in.readAllBytes();
                state.put(path, bytes);
                return StorageObject.builder().path(path).size((long) bytes.length).build();
            });
            when(driver.upload(anyString(), any(InputStream.class), any(), anyLong(), any())).thenAnswer(inv -> {
                String path = inv.getArgument(0);
                InputStream in = inv.getArgument(1);
                byte[] bytes = in.readAllBytes();
                state.put(path, bytes);
                return StorageObject.builder().path(path).size((long) bytes.length).build();
            });
            when(driver.upload(anyString(), any(InputStream.class), any(), anyLong(), any(), anyBoolean()))
                    .thenAnswer(inv -> {
                        String path = inv.getArgument(0);
                        InputStream in = inv.getArgument(1);
                        byte[] bytes = in.readAllBytes();
                        state.put(path, bytes);
                        return StorageObject.builder().path(path).size((long) bytes.length).build();
                    });
            when(driver.download(anyString())).thenAnswer(inv -> {
                byte[] bytes = state.get(inv.getArgument(0));
                return new ByteArrayInputStream(bytes != null ? bytes : new byte[0]);
            });
            when(driver.exists(anyString())).thenAnswer(inv -> state.exists(inv.getArgument(0)));
            when(driver.copy(anyString(), anyString()))
                    .thenAnswer(inv -> state.copy(inv.getArgument(0), inv.getArgument(1)));
            when(driver.delete(anyString())).thenAnswer(inv -> state.delete(inv.getArgument(0)));
            when(driver.deleteBatch(any())).thenAnswer(inv -> {
                List<String> keys = inv.getArgument(0);
                if (keys != null) {
                    keys.forEach(state::delete);
                }
                return true;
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
