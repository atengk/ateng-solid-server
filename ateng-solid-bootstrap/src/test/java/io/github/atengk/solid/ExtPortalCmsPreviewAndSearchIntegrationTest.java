package io.github.atengk.solid;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.audit.AuditDiffCommand;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.ext.portal.cache.PortalCounterService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalDownload;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntry;
import io.github.atengk.solid.ext.portal.job.ExtPortalSchedulePublishJob;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalDownloadMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import io.github.atengk.solid.system.support.TenantStatusCache;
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
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 企业官网与多租户 CMS 内容门户扩展（{@code ext-portal}）T2 核心内容闭环单体全链路 HTTP MockMvc 集成测试：
 * 覆盖 10 类受控首页区块白名单/体积/URL 强校验、物理删除清从表、多级文档目录树与分类防删（{@code 131008}）、
 * 统一 6 类内容双层扩展 JSON、纯 Markdown 无损存储、帮助文档独立权限隔离、{@code ptk_} 可重复刷新草稿预览与跨目标越权（{@code 131018}）、
 * 7 个公开只读端点（橱窗与详情零瀑布流内嵌、次语种缺译严滤与详情 {@code 131010}、强 {@code ETag}/{@code 304}、Sitemap 零反射主域名）、
 * 定时发布跨租户双门控 CAS 扫表、异步阅读计数刷库与字段变更审计弱联动（{@code PORTAL_BLOCK}/{@code PORTAL_ENTRY}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
class ExtPortalCmsPreviewAndSearchIntegrationTest {

    private static final List<Long> ALL_PORTAL_MENU_IDS = List.of(
            70000L,
            70100L, 70101L, 70102L, 70103L, 70104L,
            70200L, 70201L, 70202L, 70203L, 70204L, 70205L, 70206L,
            70300L, 70301L, 70302L, 70303L, 70304L, 70305L, 70306L,
            70400L, 70401L, 70402L, 70403L, 70404L, 70405L,
            70500L, 70501L, 70502L, 70503L, 70504L,
            70600L, 70601L, 70602L, 70603L, 70604L, 70605L
    );

    private static final List<Long> DOC_ONLY_MENU_IDS = List.of(
            70000L, 70400L, 70401L, 70402L, 70403L, 70404L, 70405L
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @ParameterizedTest(name = "T2 双库全链路 CMS/预览/搜索/Sitemap：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("完整闭环：10类区块强校验、双层扩展与纯Markdown无损、公开7端点内嵌与缺译过滤、预览令牌、异步计数与变更审计")
    void shouldExecuteFullCmsPreviewSearchAndSitemapLifecycle(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_portal_t2_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, true)) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            RecordingAuditDiffService auditRecorder = ctx.getBean(RecordingAuditDiffService.class);

            // ----------------------------------------------------------------
            // 1. 10 类受控区块白名单、超 64KB、超数组上限（131007）与非法协议/预签名 URL（131022）
            // ----------------------------------------------------------------
            mockMvc.perform(post("/admin/ext/portal/blocks")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "blockType", "free_canvas_html",
                                    "blockCode", "bad-type",
                                    "translations", List.of(Map.of("localeCode", "zh-CN", "title", "非法类型", "content", Map.of()))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131007));

            // stats 数组超 6 项返回 131007
            List<Map<String, Object>> sevenStats = new ArrayList<>();
            for (int i = 0; i < 7; i++) {
                sevenStats.add(Map.of("label", "指标" + i, "value", String.valueOf(i * 10)));
            }
            mockMvc.perform(post("/admin/ext/portal/blocks")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "blockType", "stats",
                                    "blockCode", "too-many-stats",
                                    "translations", List.of(Map.of(
                                            "localeCode", "zh-CN",
                                            "title", "超限指标",
                                            "content", Map.of("items", sevenStats)
                                    ))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131007));

            // 单区块 content_json 超 64KB 返回 131007
            String oversized = "A".repeat(70 * 1024);
            mockMvc.perform(post("/admin/ext/portal/blocks")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "blockType", "hero",
                                    "blockCode", "oversize-hero",
                                    "translations", List.of(Map.of(
                                            "localeCode", "zh-CN",
                                            "title", "超体积",
                                            "content", Map.of("description", oversized)
                                    ))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131007));

            // 非法 javascript: 协议与预签名 URL 返回 131022
            mockMvc.perform(post("/admin/ext/portal/blocks")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "blockType", "cta_banner",
                                    "blockCode", "bad-js-url",
                                    "translations", List.of(Map.of(
                                            "localeCode", "zh-CN",
                                            "title", "危险按钮",
                                            "content", Map.of("primaryCta", Map.of("label", "点击", "href", "javascript:alert(1)"))
                                    ))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131022));

            mockMvc.perform(post("/admin/ext/portal/blocks")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "blockType", "hero",
                                    "blockCode", "bad-presigned",
                                    "config", Map.of("bannerKey", "https://cdn.example.com/a.png?X-Amz-Signature=deadbeef"),
                                    "translations", List.of(Map.of("localeCode", "zh-CN", "title", "预签名拦截", "content", Map.of()))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131022));

            // 正常新增产品橱窗区块（初始为 DRAFT）与临时区块并验证物理删除清理从表
            MvcResult tempBlockRes = mockMvc.perform(post("/admin/ext/portal/blocks")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "blockType", "stats",
                                    "blockCode", "temp-stats",
                                    "sort", 30,
                                    "translations", List.of(Map.of(
                                            "localeCode", "zh-CN",
                                            "title", "仅中文标题回退",
                                            "content", Map.of("items", List.of(Map.of("label", "租户数", "value", "500+")))
                                    ))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("DRAFT"))
                    .andReturn();
            String tempBlockId = mapper.readTree(tempBlockRes.getResponse().getContentAsString()).path("data").path("id").asText();

            mockMvc.perform(delete("/admin/ext/portal/blocks/" + tempBlockId).header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            Integer orphanI18n = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_portal_page_block_i18n WHERE block_id = ?",
                    Integer.class,
                    Long.parseLong(tempBlockId)
            );
            assertThat(orphanI18n).isZero();
            assertThat(auditRecorder.recordedBizTypes()).contains("PORTAL_BLOCK");

            // ----------------------------------------------------------------
            // 2. 绑定站点权威主域名，用于后续 Sitemap 零反射校验
            // ----------------------------------------------------------------
            mockMvc.perform(post("/admin/ext/portal/domains")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("domain", "www.solid-t2.test"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // ----------------------------------------------------------------
            // 3. 分类管理（含子节点或关联条目/下载禁删 131008）
            // ----------------------------------------------------------------
            MvcResult prodCatRes = mockMvc.perform(post("/admin/ext/portal/categories")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "entryType", "PRODUCT",
                                    "code", "core-platform",
                                    "nameI18n", Map.of("zh-CN", "核心平台", "en-US", "Core Platform"),
                                    "sort", 1
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            Long prodCatId = mapper.readTree(prodCatRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            MvcResult docRootCatRes = mockMvc.perform(post("/admin/ext/portal/categories")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "entryType", "DOC",
                                    "code", "getting-started",
                                    "nameI18n", Map.of("zh-CN", "快速开始", "en-US", "Getting Started"),
                                    "sort", 1
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            Long docRootCatId = mapper.readTree(docRootCatRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            MvcResult docSubCatRes = mockMvc.perform(post("/admin/ext/portal/categories")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "entryType", "DOC",
                                    "parentId", docRootCatId,
                                    "code", "install-guide",
                                    "nameI18n", Map.of("zh-CN", "安装部署", "en-US", "Installation"),
                                    "sort", 1
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            Long docSubCatId = mapper.readTree(docSubCatRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            // 含子分类的 DOC 根目录禁止删除（131008）
            mockMvc.perform(delete("/admin/ext/portal/categories/" + docRootCatId).header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131008));

            // 预插入一条关联 DOWNLOAD 分类的下载资料，校验分类下存在下载时同样返回 131008
            MvcResult dlCatRes = mockMvc.perform(post("/admin/ext/portal/categories")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "entryType", "DOWNLOAD",
                                    "code", "whitepapers",
                                    "nameI18n", Map.of("zh-CN", "白皮书", "en-US", "Whitepapers")
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            Long dlCatId = mapper.readTree(dlCatRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            ExtPortalDownloadMapper downloadMapper = ctx.getBean(ExtPortalDownloadMapper.class);
            ExtPortalDownload sampleDownload = new ExtPortalDownload();
            sampleDownload.setTenantId(0L);
            sampleDownload.setCategoryId(dlCatId);
            sampleDownload.setTitleI18nJson("{\"zh-CN\":\"架构白皮书\",\"en-US\":\"Architecture Whitepaper\"}");
            sampleDownload.setSummaryI18nJson("{\"zh-CN\":\"完整技术架构说明\",\"en-US\":\"Complete technical architecture\"}");
            sampleDownload.setFileKey("public/0/portal/downloads/arch-v1.pdf");
            sampleDownload.setFileName("arch-v1.pdf");
            sampleDownload.setFileExt("pdf");
            sampleDownload.setFileSize(204800L);
            sampleDownload.setVersionLabel("v1.0");
            sampleDownload.setStatus(1);
            sampleDownload.setSort(1);
            sampleDownload.setDownloadCount(0L);
            TenantContextHolder.runWithTenant("0", () -> downloadMapper.insert(sampleDownload));

            mockMvc.perform(delete("/admin/ext/portal/categories/" + dlCatId).header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131008));

            // ----------------------------------------------------------------
            // 4. 创建客户案例 + 产品方案（含双层 extra/extraI18n + 纯 Markdown 特殊符号无损 + 重复 Slug 131009）
            // ----------------------------------------------------------------
            MvcResult caseRes = mockMvc.perform(post("/admin/ext/portal/entries")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "entryType", "CASE",
                                    "slug", "fin-cloud-case",
                                    "isFeatured", 1,
                                    "translations", List.of(
                                            Map.of(
                                                    "localeCode", "zh-CN",
                                                    "title", "金融云标杆案例 100%_高可用",
                                                    "summary", "双活容灾架构落地实践",
                                                    "contentMd", "# 金融案例\n\n实现 **99.99%** SLA。",
                                                    "extraI18n", Map.of("companyName", "星河金科", "metrics", List.of(Map.of("label", "耗时下降", "value", "62%")))
                                            ),
                                            Map.of(
                                                    "localeCode", "en-US",
                                                    "title", "FinCloud Benchmark Case",
                                                    "summary", "Active-active DR deployment",
                                                    "contentMd", "# FinCloud\n\nAchieved 99.99% SLA.",
                                                    "extraI18n", Map.of("companyName", "Galaxy FinTech")
                                            )
                                    )
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            Long caseId = mapper.readTree(caseRes.getResponse().getContentAsString()).path("data").path("id").asLong();
            mockMvc.perform(put("/admin/ext/portal/entries/" + caseId + "/publish").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("PUBLISHED"));

            String rawMarkdownWithCode = "# 统一内核\n\n```html\n<div class=\"box\">a < b && c > d</div>\n<script>console.log('keep raw')</script>\n```";
            Map<String, Object> productPayload = new LinkedHashMap<>();
            productPayload.put("entryType", "PRODUCT");
            productPayload.put("categoryId", prodCatId);
            productPayload.put("slug", "solid-kernel");
            productPayload.put("isFeatured", 1);
            productPayload.put("extra", Map.of(
                    "relatedCaseIds", List.of(caseId),
                    "relatedDownloadIds", List.of(sampleDownload.getId()),
                    "demoUrl", "https://demo.solid.example.com"
            ));
            productPayload.put("translations", List.of(
                    Map.of(
                            "localeCode", "zh-CN",
                            "title", "Solid 统一内核 100%_版",
                            "summary", "Java 21 同源双装配内核",
                            "contentMd", rawMarkdownWithCode,
                            "extraI18n", Map.of("specs", List.of(Map.of("key", "JDK", "value", "Java 21")))
                    ),
                    Map.of(
                            "localeCode", "en-US",
                            "title", "Solid Unified Kernel",
                            "summary", "Java 21 dual-assembly kernel",
                            "contentMd", "# Unified Kernel\n\n```java\nList<String> list = List.of(\"a\");\n```",
                            "extraI18n", Map.of("specs", List.of(Map.of("key", "JDK", "value", "Java 21")))
                    )
            ));

            MvcResult productRes = mockMvc.perform(post("/admin/ext/portal/entries")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(productPayload)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.translations[0].contentMd").value(rawMarkdownWithCode))
                    .andReturn();
            Long productId = mapper.readTree(productRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            // 同类型重复 Slug 返回 131009
            mockMvc.perform(post("/admin/ext/portal/entries")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(productPayload)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131009));

            // 分类下存在关联未删产品禁止删除（131008）
            mockMvc.perform(delete("/admin/ext/portal/categories/" + prodCatId).header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131008));

            // 第二款仅含中文译文的产品（用于验证 en-US 缺译严滤与详情 131010 + 上下篇导航）
            MvcResult zhOnlyProductRes = mockMvc.perform(post("/admin/ext/portal/entries")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "entryType", "PRODUCT",
                                    "categoryId", prodCatId,
                                    "slug", "zh-only-module",
                                    "sort", 2,
                                    "translations", List.of(Map.of(
                                            "localeCode", "zh-CN",
                                            "title", "仅中文扩展模块",
                                            "summary", "仅提供中文译文",
                                            "contentMd", "# 仅中文扩展"
                                    ))
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            Long zhOnlyProductId = mapper.readTree(zhOnlyProductRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            // 创建仅含中文译文的帮助文档 + 双语帮助文档并发布
            MvcResult docBiRes = mockMvc.perform(post("/admin/ext/portal/docs")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "categoryId", docSubCatId,
                                    "slug", "quick-install",
                                    "sort", 1,
                                    "translations", List.of(
                                            Map.of("localeCode", "zh-CN", "title", "五分钟安装", "contentMd", "# 安装\n`mvn clean`"),
                                            Map.of("localeCode", "en-US", "title", "5-Min Install", "contentMd", "# Install\n`mvn clean`")
                                    )
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            Long docBiId = mapper.readTree(docBiRes.getResponse().getContentAsString()).path("data").path("id").asLong();
            mockMvc.perform(put("/admin/ext/portal/docs/" + docBiId + "/publish").header("satoken-admin", token))
                    .andExpect(status().isOk());

            MvcResult docZhOnlyRes = mockMvc.perform(post("/admin/ext/portal/docs")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "categoryId", docSubCatId,
                                    "slug", "zh-only-faq",
                                    "sort", 2,
                                    "translations", List.of(
                                            Map.of("localeCode", "zh-CN", "title", "中文专属排障", "contentMd", "# 排障指南")
                                    )
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            Long docZhOnlyId = mapper.readTree(docZhOnlyRes.getResponse().getContentAsString()).path("data").path("id").asLong();
            mockMvc.perform(put("/admin/ext/portal/docs/" + docZhOnlyId + "/publish").header("satoken-admin", token))
                    .andExpect(status().isOk());

            // ----------------------------------------------------------------
            // 5. 草稿预览令牌（ptk_）可重复刷新、绕过站点维护态、强制 no-store、不增阅读数、跨目标拦截 131018
            // ----------------------------------------------------------------
            // 此时 productId 仍为 DRAFT，正常公开访问应返回 131010
            mockMvc.perform(get("/portal/entries/PRODUCT/solid-kernel"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131010));

            // 签发 ENTRY 预览令牌，并将站点切为维护态（status=0）验证预览可旁路维护态
            MvcResult entryPreviewRes = mockMvc.perform(post("/admin/ext/portal/preview-token")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("targetType", "ENTRY", "targetId", productId))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.previewToken", Matchers.startsWith("ptk_")))
                    .andReturn();
            String entryPreviewToken = mapper.readTree(entryPreviewRes.getResponse().getContentAsString())
                    .path("data").path("previewToken").asText();

            // 创建草稿态首页产品橱窗区块并签发 HOME 预览令牌
            MvcResult showcaseRes = mockMvc.perform(post("/admin/ext/portal/blocks")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "blockType", "products_showcase",
                                    "blockCode", "home-products",
                                    "sort", 20,
                                    "config", Map.of("limit", 4),
                                    "translations", List.of(Map.of(
                                            "localeCode", "zh-CN",
                                            "title", "核心产品矩阵",
                                            "subtitle", "统一底座驱动",
                                            "content", Map.of("moreCta", Map.of("label", "查看全部", "href", "/products"))
                                    ))
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            Long showcaseBlockId = mapper.readTree(showcaseRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            MvcResult homePreviewRes = mockMvc.perform(post("/admin/ext/portal/preview-token")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("targetType", "HOME"))))
                    .andExpect(status().isOk())
                    .andReturn();
            String homePreviewToken = mapper.readTree(homePreviewRes.getResponse().getContentAsString())
                    .path("data").path("previewToken").asText();

            // 切站点进入维护下线态（status=0）
            mockMvc.perform(put("/admin/ext/portal/site")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "status", 0,
                                    "defaultLocale", "zh-CN",
                                    "enabledLocales", List.of("zh-CN", "en-US")
                            ))))
                    .andExpect(status().isOk());

            // 正常访客被维护态拦截 131002
            mockMvc.perform(get("/portal/home"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131002));

            // 携 HOME 预览令牌连续两次刷新均可见草稿态 home-products 区块且强制 no-store
            for (int i = 0; i < 2; i++) {
                mockMvc.perform(get("/portal/home").param("previewToken", homePreviewToken))
                        .andExpect(status().isOk())
                        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.previewMode").value(true))
                        .andExpect(jsonPath("$.data.blocks[*].blockCode", Matchers.hasItem("home-products")));
            }

            // 携 ENTRY 预览令牌连续两次刷新均可查看草稿产品且不计入阅读数；混用 HOME 令牌或用于另一文章返回 131018
            for (int i = 0; i < 2; i++) {
                mockMvc.perform(get("/portal/entries/PRODUCT/solid-kernel").param("previewToken", entryPreviewToken))
                        .andExpect(status().isOk())
                        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.previewMode").value(true))
                        .andExpect(jsonPath("$.data.contentMd").value(rawMarkdownWithCode));
            }
            mockMvc.perform(get("/portal/entries/PRODUCT/solid-kernel").param("previewToken", homePreviewToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131018));
            mockMvc.perform(get("/portal/entries/PRODUCT/zh-only-module").param("previewToken", entryPreviewToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131018));

            PortalCounterService counterService = ctx.getBean(PortalCounterService.class);
            assertThat(counterService.flushAllCounters()).isZero();

            // 恢复站点在线并发布产品、仅中文产品及首页产品橱窗区块
            mockMvc.perform(put("/admin/ext/portal/site")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "status", 1,
                                    "defaultLocale", "zh-CN",
                                    "enabledLocales", List.of("zh-CN", "en-US")
                            ))))
                    .andExpect(status().isOk());
            mockMvc.perform(put("/admin/ext/portal/blocks/" + showcaseBlockId + "/publish").header("satoken-admin", token))
                    .andExpect(status().isOk());
            mockMvc.perform(put("/admin/ext/portal/entries/" + productId + "/publish").header("satoken-admin", token))
                    .andExpect(status().isOk());
            mockMvc.perform(put("/admin/ext/portal/entries/" + zhOnlyProductId + "/publish").header("satoken-admin", token))
                    .andExpect(status().isOk());
            assertThat(auditRecorder.recordedBizTypes()).contains("PORTAL_ENTRY");

            // ----------------------------------------------------------------
            // 6. 公开首页内嵌橱窗 + 区块缺译回退默认语种 + 详情内嵌关联与上下篇 + 强 ETag/304 与刷新
            // ----------------------------------------------------------------
            // 英文首页：home-products 区块仅有中文译文，应优雅回退显示中文标题，且内嵌仅包含有 en-US 译文的 solid-kernel
            MvcResult enHomeRes = mockMvc.perform(get("/portal/home").param("locale", "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(header().exists(HttpHeaders.ETAG))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.blocks[?(@.blockCode=='home-products')].title", Matchers.hasItem("核心产品矩阵")))
                    .andExpect(jsonPath("$.data.blocks[?(@.blockCode=='home-products')].embeddedItems[0].slug", Matchers.hasItem("solid-kernel")))
                    .andReturn();
            String homeEtag1 = enHomeRes.getResponse().getHeader(HttpHeaders.ETAG);
            mockMvc.perform(get("/portal/home").param("locale", "en-US").header(HttpHeaders.IF_NONE_MATCH, homeEtag1))
                    .andExpect(status().isNotModified());

            // 正常访问产品详情：单次返回关联案例、关联下载、上下篇、双层 extra/extraI18n，且异步阅读数累加后刷库为 1
            MvcResult detailRes = mockMvc.perform(get("/portal/entries/PRODUCT/solid-kernel").param("locale", "zh-CN"))
                    .andExpect(status().isOk())
                    .andExpect(header().exists(HttpHeaders.ETAG))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.relatedCases[0].slug").value("fin-cloud-case"))
                    .andExpect(jsonPath("$.data.relatedDownloads[0].fileName").value("arch-v1.pdf"))
                    .andExpect(jsonPath("$.data.extraI18n.specs[0].value").value("Java 21"))
                    .andReturn();
            String detailEtag1 = detailRes.getResponse().getHeader(HttpHeaders.ETAG);
            mockMvc.perform(get("/portal/entries/PRODUCT/solid-kernel")
                            .param("locale", "zh-CN")
                            .header(HttpHeaders.IF_NONE_MATCH, detailEtag1))
                    .andExpect(status().isNotModified());

            // 异步阅读计数刷回数据库
            assertThat(counterService.flushAllCounters()).isGreaterThanOrEqualTo(1L);
            Long persistedViews = jdbc.queryForObject(
                    "SELECT view_count FROM ext_portal_entry WHERE id = ?",
                    Long.class,
                    productId
            );
            assertThat(persistedViews).isGreaterThanOrEqualTo(1L);

            // 更新已发布产品，站点版本递增且首页与详情强 ETag 立即变化
            productPayload.put("sort", 5);
            mockMvc.perform(put("/admin/ext/portal/entries/" + productId)
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(productPayload)))
                    .andExpect(status().isOk());
            MvcResult detailRes2 = mockMvc.perform(get("/portal/entries/PRODUCT/solid-kernel").param("locale", "zh-CN"))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(detailRes2.getResponse().getHeader(HttpHeaders.ETAG)).isNotEqualTo(detailEtag1);

            // ----------------------------------------------------------------
            // 7. 次语种缺译严滤（列表/文档树/5类聚合检索含特殊符号转义）+ 详情 131010 + Sitemap 零反射 Host
            // ----------------------------------------------------------------
            mockMvc.perform(get("/portal/entries").param("entryType", "PRODUCT").param("locale", "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].slug").value("solid-kernel"));

            // 次语种直访缺译产品详情返回 131010
            mockMvc.perform(get("/portal/entries/PRODUCT/zh-only-module").param("locale", "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131010));

            // 公开文档树 en-US 仅含 quick-install，严格过滤仅中文文档 zh-only-faq
            mockMvc.perform(get("/portal/docs/tree").param("locale", "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].children[0].docs.length()").value(1))
                    .andExpect(jsonPath("$.data[0].children[0].docs[0].slug").value("quick-install"));

            // 5 类聚合搜索：含 %/_ 特殊字面字符安全转义（仅命中字面含 100%_ 的条目，绝不被通配符匹配所有条目），强制 no-store
            mockMvc.perform(get("/portal/search").param("keyword", "100%_").param("locale", "zh-CN"))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
                    .andExpect(jsonPath("$.data.total").value(2));

            // en-US 搜中文专属词严滤返回 0
            mockMvc.perform(get("/portal/search").param("keyword", "仅中文扩展").param("locale", "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(0));

            // Sitemap 零反射入站恶意 Host，仅输出权威 primaryDomain = www.solid-t2.test
            mockMvc.perform(get("/portal/sitemap-data").header("Host", "evil.attacker.com"))
                    .andExpect(status().isOk())
                    .andExpect(header().exists(HttpHeaders.ETAG))
                    .andExpect(jsonPath("$.data.primaryDomain").value("www.solid-t2.test"))
                    .andExpect(jsonPath("$.data.entries[*].slug", Matchers.hasItem("solid-kernel")));
        }
    }

    @Test
    @DisplayName("帮助文档独立 ext:portal:doc:* 权限隔离与跨租户定时发布双门控 CAS 扫表验证")
    void shouldEnforceDocPermissionIsolationAndTenantGatedSchedulePublish() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_portal_t2_mt_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, false)) {
            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            // 租户 A：完整门户权限（用于测试定时发布推进）
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    9501L, "门户标准版", 2001L, "alpha", "阿尔法云",
                    9601L, "运营管理员", "alpha_admin", 9701L, "alphaadmin", "阿尔法运营", "Ateng@Test2026",
                    ALL_PORTAL_MENU_IDS
            ));
            // 租户 B：仅具帮助文档 ext:portal:doc:* 权限的技术文档角色，且随后停用租户验证定时发布跳过
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    9502L, "门户文档版", 2002L, "beta", "贝塔科技",
                    9602L, "技术文档工程师", "doc_writer", 9702L, "docwriter", "文档工程师", "Ateng@Test2026",
                    DOC_ONLY_MENU_IDS
            ));

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String alphaToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "alpha", "alphaadmin", "Ateng@Test2026");
            String docWriterToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "beta", "docwriter", "Ateng@Test2026");

            // 1. 文档工程师可新增并定时发布帮助文档，但访问首页区块与内容管理接口必须被权限拦截（非 200）
            MvcResult docRes = mockMvc.perform(post("/admin/ext/portal/docs")
                            .header("satoken-admin", docWriterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "slug", "api-overview",
                                    "translations", List.of(Map.of(
                                            "localeCode", "zh-CN",
                                            "title", "API 总览",
                                            "contentMd", "# API Overview"
                                    ))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            Long betaDocId = mapper.readTree(docRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            mockMvc.perform(post("/admin/ext/portal/blocks")
                            .header("satoken-admin", docWriterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "blockType", "hero",
                                    "blockCode", "forbid-block",
                                    "translations", List.of(Map.of("localeCode", "zh-CN", "title", "越权", "content", Map.of()))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            mockMvc.perform(post("/admin/ext/portal/entries")
                            .header("satoken-admin", docWriterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "entryType", "PRODUCT",
                                    "slug", "forbid-prod",
                                    "translations", List.of(Map.of("localeCode", "zh-CN", "title", "越权产品", "contentMd", "# x"))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            // 2. 定时发布时间校验（过去时间必须被 131011 拦截）
            mockMvc.perform(put("/admin/ext/portal/docs/" + betaDocId + "/publish")
                            .header("satoken-admin", docWriterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("publishTime", LocalDateTime.now().minusMinutes(5).toString()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131011));

            // 为租户 A 与租户 B 各创建一条未来定时发布记录，并将计划时间回拨为已到期
            MvcResult alphaEntryRes = mockMvc.perform(post("/admin/ext/portal/entries")
                            .header("satoken-admin", alphaToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "entryType", "NEWS",
                                    "slug", "scheduled-release",
                                    "translations", List.of(Map.of("localeCode", "zh-CN", "title", "定时新闻", "contentMd", "# 发布"))
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            Long alphaEntryId = mapper.readTree(alphaEntryRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            LocalDateTime future = LocalDateTime.now().plusMinutes(30);
            mockMvc.perform(put("/admin/ext/portal/entries/" + alphaEntryId + "/publish")
                            .header("satoken-admin", alphaToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("publishTime", future.toString()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("SCHEDULED"));

            mockMvc.perform(put("/admin/ext/portal/docs/" + betaDocId + "/publish")
                            .header("satoken-admin", docWriterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("publishTime", future.toString()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("SCHEDULED"));

            // 将两条记录的 publish_time 拨至 1 分钟前，并停用租户 B
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            LocalDateTime dueTime = LocalDateTime.now().minusMinutes(1);
            jdbc.update("UPDATE ext_portal_entry SET publish_time = ? WHERE id IN (?, ?)", dueTime, alphaEntryId, betaDocId);

            SysTenantMapper tenantMapper = ctx.getBean(SysTenantMapper.class);
            SysTenant betaTenant = tenantMapper.selectById(2002L);
            betaTenant.setStatus(CommonStatusEnum.DISABLED.getCode());
            tenantMapper.updateById(betaTenant);
            ctx.getBean(TenantStatusCache.class).evict(2002L);

            Long alphaVersionBefore = jdbc.queryForObject("SELECT site_version FROM ext_portal_site WHERE tenant_id = 2001", Long.class);

            // 3. 触发跨租户定时发布扫表：仅合规租户 A 的到期记录被 CAS 推进为 PUBLISHED，停用租户 B 严格跳过
            ExtPortalSchedulePublishJob publishJob = ctx.getBean(ExtPortalSchedulePublishJob.class);
            int publishedCount = publishJob.runOnce();
            assertThat(publishedCount).isEqualTo(1);

            ExtPortalEntryMapper entryMapper = ctx.getBean(ExtPortalEntryMapper.class);
            ExtPortalEntry alphaAfter = TenantContextHolder.runWithoutTenant(() -> entryMapper.selectById(alphaEntryId));
            ExtPortalEntry betaAfter = TenantContextHolder.runWithoutTenant(() -> entryMapper.selectById(betaDocId));
            assertThat(alphaAfter.getStatus()).isEqualTo("PUBLISHED");
            assertThat(betaAfter.getStatus()).isEqualTo("SCHEDULED");

            Long alphaVersionAfter = jdbc.queryForObject("SELECT site_version FROM ext_portal_site WHERE tenant_id = 2001", Long.class);
            assertThat(alphaVersionAfter).isEqualTo(alphaVersionBefore + 1L);
        }
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean tenantEnabled,
            boolean withAuditRecorder
    ) {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(SolidApplication.class);
        if (withAuditRecorder) {
            builder.sources(AuditRecorderConfig.class);
        }
        return builder
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=" + tenantEnabled,
                        "--ateng.boot.mybatis-plus.tenant.enabled=" + tenantEnabled,
                        "--ateng.solid.ext.portal.enabled=true",
                        "--ateng.solid.ext.portal.allow-site-code-fallback=true",
                        "--ateng.solid.ext.portal.allow-local-test-domains=true"
                );
    }

    @Configuration(proxyBeanMethods = false)
    static class AuditRecorderConfig {

        @Bean
        @Primary
        RecordingAuditDiffService recordingAuditDiffService() {
            return new RecordingAuditDiffService();
        }
    }

    static class RecordingAuditDiffService implements AuditDiffService {

        private final List<String> bizTypes = new CopyOnWriteArrayList<>();

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public void record(AuditDiffCommand command) {
            if (command != null && command.bizType() != null) {
                bizTypes.add(command.bizType());
            }
        }

        @Override
        public void recordObjectDiff(
                String bizType,
                String bizName,
                String bizId,
                String bizLabel,
                OperateTypeEnum operateType,
                Object before,
                Object after,
                Map<String, Object> extra
        ) {
            if (bizType != null) {
                bizTypes.add(bizType);
            }
        }

        List<String> recordedBizTypes() {
            return bizTypes;
        }
    }
}
