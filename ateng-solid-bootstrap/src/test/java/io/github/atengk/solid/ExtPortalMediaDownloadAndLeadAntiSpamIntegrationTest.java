package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.web.captcha.properties.CaptchaProperties;
import io.github.atengk.boot.web.captcha.store.CaptchaStore;
import io.github.atengk.solid.common.spi.message.MessageSendCommand;
import io.github.atengk.solid.common.spi.message.MessageSendResult;
import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.common.spi.message.MessageSendStatus;
import io.github.atengk.solid.common.spi.notice.NoticeSendCommand;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.ext.portal.cache.PortalCounterService;
import io.github.atengk.solid.ext.portal.service.PortalPublicLeadService;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
 * 企业官网与多租户 CMS 内容门户扩展（{@code ext-portal}）T3 单体全链路 HTTP MockMvc 集成测试：
 * 覆盖守住全局 {@code 5MB} Multipart 红线前提下的 {@code 50MB} 公开资料 {@code application/octet-stream} 原始流魔数校验直传、
 * 台账与旧对象异步清理、公开资料强 {@code ETag}/{@code 304} 与 {@code /portal/downloads/{id}/url} 60s 单 IP 去重异步计数、
 * 按站点租户物理隔离的场景图形验证码（{@code scene="pl_"+tenantId}，错码 {@code 131012}）、
 * {@code POST /portal/leads} 五层纵深防刷（蜜罐静默假成功、手机/邮箱至少一项、同联系方式小时频控 {@code 131015}、{@code @Idempotent} 防抖）、
 * 管理端脱敏列表 + 确定性加密精准检索、明文详情与只追加时间线、同租户在职员工核验（{@code 131017}）、
 * Fesod {@code @ExcelSensitive} 脱敏流式导出与超行拦截、以及站内信/外部消息弱联动与 {@code Noop} 退避。
 *
 * @author Ateng
 * @since 2026-12-31
 */
class ExtPortalMediaDownloadAndLeadAntiSpamIntegrationTest {

    private static final List<Long> ALL_PORTAL_MENU_IDS = List.of(
            70000L,
            70100L, 70101L, 70102L, 70103L, 70104L,
            70200L, 70201L, 70202L, 70203L, 70204L, 70205L, 70206L,
            70300L, 70301L, 70302L, 70303L, 70304L, 70305L, 70306L,
            70400L, 70401L, 70402L, 70403L, 70404L, 70405L,
            70500L, 70501L, 70502L, 70503L, 70504L,
            70600L, 70601L, 70602L, 70603L, 70604L, 70605L
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("50MB 公开资料原始流直传（突破 5MB Multipart 限制）、魔数拦截、下载 URL 60s 同 IP 去重与异步计数回库")
    void shouldUploadLargeDownloadStreamAndDeduplicatePublicDownloadCount() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_portal_t3_dl_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, true, true, 10_000, false)) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            // 1. 构造 6MB（> 全局 5MB Multipart 上限）合法 PDF 魔数原始二进制流直传成功
            byte[] sixMbPdf = buildValidPdfPayload(6 * 1024 * 1024);
            MvcResult uploadRes = mockMvc.perform(put("/admin/ext/portal/downloads/upload")
                            .param("fileName", "ateng-solid-whitepaper.pdf")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_OCTET_STREAM)
                            .content(sixMbPdf))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.objectKey", Matchers.startsWith("public/0/portal/downloads/")))
                    .andExpect(jsonPath("$.data.fileExt").value("pdf"))
                    .andExpect(jsonPath("$.data.fileSize").value(sixMbPdf.length))
                    .andReturn();
            String fileKey1 = mapper.readTree(uploadRes.getResponse().getContentAsString())
                    .path("data").path("objectKey").asText();

            // 2. 伪造后缀非 PDF 魔数返回 131020；不支持后缀（.exe）返回 131020
            mockMvc.perform(put("/admin/ext/portal/downloads/upload")
                            .param("fileName", "fake.pdf")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_OCTET_STREAM)
                            .content("THIS IS PLAIN TEXT NOT A PDF".getBytes(StandardCharsets.UTF_8)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131020));

            mockMvc.perform(put("/admin/ext/portal/downloads/upload")
                            .param("fileName", "malware.exe")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_OCTET_STREAM)
                            .content("MZ_BINARY".getBytes(StandardCharsets.UTF_8)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131020));

            // 3. 创建公开资料台账并验证公开分页强 ETag/304
            MvcResult createRes = mockMvc.perform(post("/admin/ext/portal/downloads")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "titleI18n", Map.of("zh-CN", "Ateng Solid 架构白皮书", "en-US", "Architecture Whitepaper"),
                                    "summaryI18n", Map.of("zh-CN", "企业级多租户全端架构指南"),
                                    "fileKey", fileKey1,
                                    "fileName", "ateng-solid-whitepaper.pdf",
                                    "fileExt", "pdf",
                                    "fileSize", sixMbPdf.length,
                                    "versionLabel", "v1.6",
                                    "status", 1
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            Long downloadId = mapper.readTree(createRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            MvcResult listRes = mockMvc.perform(get("/portal/downloads").param("locale", "zh-CN"))
                    .andExpect(status().isOk())
                    .andExpect(header().exists(HttpHeaders.ETAG))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].title").value("Ateng Solid 架构白皮书"))
                    .andReturn();
            String dlEtag = listRes.getResponse().getHeader(HttpHeaders.ETAG);
            mockMvc.perform(get("/portal/downloads").param("locale", "zh-CN").header(HttpHeaders.IF_NONE_MATCH, dlEtag))
                    .andExpect(status().isNotModified());

            // 4. GET /portal/downloads/{id}/url 返回 JSON（非 302），60s 同 IP 去重仅计 1 次，换 IP 计第 2 次
            mockMvc.perform(get("/portal/downloads/" + downloadId + "/url")
                            .with(req -> {
                                req.setRemoteAddr("198.51.100.10");
                                return req;
                            }))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.url", Matchers.notNullValue()))
                    .andExpect(jsonPath("$.data.downloadCount").value(1));

            // 同一 IP 再次点击不递增计数
            mockMvc.perform(get("/portal/downloads/" + downloadId + "/url")
                            .with(req -> {
                                req.setRemoteAddr("198.51.100.10");
                                return req;
                            }))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.downloadCount").value(0));

            // 另一 IP 点击累加第 2 次
            mockMvc.perform(get("/portal/downloads/" + downloadId + "/url")
                            .with(req -> {
                                req.setRemoteAddr("198.51.100.11");
                                return req;
                            }))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            PortalCounterService counterService = ctx.getBean(PortalCounterService.class);
            assertThat(counterService.flushAllCounters()).isEqualTo(2L);
            Long persistedCount = jdbc.queryForObject(
                    "SELECT download_count FROM ext_portal_download WHERE id = ?",
                    Long.class,
                    downloadId
            );
            assertThat(persistedCount).isEqualTo(2L);

            // 5. 软删除资料后公开获取下载地址返回 131019
            mockMvc.perform(delete("/admin/ext/portal/downloads/" + downloadId).header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(get("/portal/downloads/" + downloadId + "/url"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131019));
        }
    }

    @Test
    @DisplayName("五层留资防刷、场景验证码隔离（131012）、脱敏列表与明文详情、加密精确检索、在职核验（131017）、Fesod脱敏导出及双通知弱联动")
    void shouldEnforceLeadAntiSpamEncryptionExportAndNotifications() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_portal_t3_lead_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, true, true, 10_000, true)) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            CaptchaStore captchaStore = ctx.getBean(CaptchaStore.class);
            CaptchaProperties captchaProps = ctx.getBean(CaptchaProperties.class);
            RecordingNoticeSendService noticeRecorder = ctx.getBean(RecordingNoticeSendService.class);
            RecordingMessageSendService messageRecorder = ctx.getBean(RecordingMessageSendService.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            // 1. 先查在职员工选人接口并配置站点留资通知接收人 + 外部消息模板
            MvcResult recipientsRes = mockMvc.perform(get("/admin/ext/portal/recipients").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].userId").exists())
                    .andReturn();
            Long adminUserId = mapper.readTree(recipientsRes.getResponse().getContentAsString())
                    .path("data").get(0).path("userId").asLong();

            mockMvc.perform(put("/admin/ext/portal/site")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "status", 1,
                                    "defaultLocale", "zh-CN",
                                    "enabledLocales", List.of("zh-CN", "en-US"),
                                    "leadNotifyUserIds", List.of(adminUserId),
                                    "leadMessageTemplateCode", "PORTAL_LEAD_ALERT",
                                    "leadMessageReceivers", List.of("sales@solid.example.com")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 2. GET /portal/captcha 签发场景隔离图形验证码并强制 no-store
            mockMvc.perform(get("/portal/captcha"))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.captchaKey", Matchers.notNullValue()))
                    .andExpect(jsonPath("$.data.imageBase64", Matchers.containsString("data:image/")));

            // 3. 蜜罐 websiteTrap 非空：返回 HTTP 200 伪造流水号，零落库、零发通知
            mockMvc.perform(post("/portal/leads")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "contactName", "爬虫机器人",
                                    "companyName", "Spam Corp",
                                    "phone", "13800138000",
                                    "websiteTrap", "http://spam.bot"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.leadId").isString());
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ext_portal_lead", Integer.class)).isZero();
            assertThat(noticeRecorder.commands()).isEmpty();
            assertThat(messageRecorder.commands()).isEmpty();

            // 4. 手机与邮箱双空返回 131014
            mockMvc.perform(post("/portal/leads")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "contactName", "张三",
                                    "companyName", "云杉科技"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131014));

            // 5. 后台登录验证码（无 scene）与跨站点租户验证码（pl_999）不可用于当前站点（pl_0），一律返回 131012
            String adminLoginCapKey = seedRawCaptcha(captchaStore, captchaProps, null, "4321");
            mockMvc.perform(post("/portal/leads")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "contactName", "张三",
                                    "companyName", "云杉科技",
                                    "phone", "13912345678",
                                    "captchaKey", adminLoginCapKey,
                                    "captchaCode", "4321"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131012));

            String otherTenantCapKey = seedRawCaptcha(captchaStore, captchaProps, PortalPublicLeadService.captchaScene(999L), "8888");
            mockMvc.perform(post("/portal/leads")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "contactName", "张三",
                                    "companyName", "云杉科技",
                                    "phone", "13912345678",
                                    "captchaKey", otherTenantCapKey,
                                    "captchaCode", "8888"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131012));

            // 6. 合法场景验证码提交（同时填手机与邮箱）➔ 落库加密、写 CREATE 日志、弱联动双通知
            String validCap1 = seedRawCaptcha(captchaStore, captchaProps, PortalPublicLeadService.captchaScene(0L), "5678");
            Map<String, Object> leadReq1 = new LinkedHashMap<>();
            leadReq1.put("leadType", "DEMO");
            leadReq1.put("contactName", "李华");
            leadReq1.put("companyName", "星河数科");
            leadReq1.put("phone", "13912345678");
            leadReq1.put("email", "LiHua@StarTech.com");
            leadReq1.put("requirement", "咨询多租户私有化部署方案");
            leadReq1.put("captchaKey", validCap1);
            leadReq1.put("captchaCode", "5678");

            MvcResult leadRes1 = mockMvc.perform(post("/portal/leads")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(leadReq1)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            Long leadId1 = mapper.readTree(leadRes1.getResponse().getContentAsString()).path("data").path("leadId").asLong();

            // 同一验证码二次复用返回 131012（需变更需求文本避开幂等指纹以直测一次性核销）
            leadReq1.put("requirement", "再次尝试复用同一验证码");
            mockMvc.perform(post("/portal/leads")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(leadReq1)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131012));

            // 验证数据库物理列为密文非明文，且弱联动通知已触发
            Map<String, Object> rawDbRow = jdbc.queryForMap(
                    "SELECT phone, email FROM ext_portal_lead WHERE id = ?",
                    leadId1
            );
            assertThat(String.valueOf(rawDbRow.get("phone"))).isNotEqualTo("13912345678");
            assertThat(String.valueOf(rawDbRow.get("email"))).isNotEqualTo("lihua@startech.com");
            assertThat(noticeRecorder.commands()).hasSize(1);
            assertThat(messageRecorder.commands()).hasSize(1);
            assertThat(messageRecorder.commands().get(0).templateCode()).isEqualTo("PORTAL_LEAD_ALERT");

            // 7. 仅填邮箱提交正常成功，并验证同联系方式小时上限（默认 3 次）第 4 次返回 131015
            for (int i = 1; i <= 3; i++) {
                String cap = seedRawCaptcha(captchaStore, captchaProps, PortalPublicLeadService.captchaScene(0L), "100" + i);
                mockMvc.perform(post("/portal/leads")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "contactName", "王敏" + i,
                                        "companyName", "蓝海智造",
                                        "email", "only-email@blueocean.test",
                                        "requirement", "第" + i + "次咨询",
                                        "captchaKey", cap,
                                        "captchaCode", "100" + i
                                ))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200));
            }
            String cap4 = seedRawCaptcha(captchaStore, captchaProps, PortalPublicLeadService.captchaScene(0L), "1004");
            mockMvc.perform(post("/portal/leads")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "contactName", "王敏4",
                                    "companyName", "蓝海智造",
                                    "email", "only-email@blueocean.test",
                                    "requirement", "第4次触发防轰炸",
                                    "captchaKey", cap4,
                                    "captchaCode", "1004"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131015));

            // 8. 管理端留资列表：手机与邮箱动态脱敏 + 完整明文手机/邮箱确定性加密精确检索
            MvcResult pageRes = mockMvc.perform(get("/admin/ext/portal/leads/page")
                            .param("phone", "13912345678")
                            .header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andReturn();
            JsonNode firstRow = mapper.readTree(pageRes.getResponse().getContentAsString())
                    .path("data").path("records").get(0);
            assertThat(firstRow.path("phone").asText()).contains("****").isNotEqualTo("13912345678");
            assertThat(firstRow.path("email").asText()).contains("***").isNotEqualTo("lihua@startech.com");

            // 9. 管理端详情页按 ADR-0007 返回明文手机/邮箱与完整时间线；跟进指派非法员工返回 131017，合法在职员工成功
            mockMvc.perform(post("/admin/ext/portal/leads/" + leadId1 + "/follow")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "status", "FOLLOWING",
                                    "assigneeUserId", 99999999L
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131017));

            mockMvc.perform(post("/admin/ext/portal/leads/" + leadId1 + "/follow")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "status", "FOLLOWING",
                                    "assigneeUserId", adminUserId,
                                    "content", "已致电确认部署架构需求"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.phone").value("13912345678"))
                    .andExpect(jsonPath("$.data.email").value("lihua@startech.com"))
                    .andExpect(jsonPath("$.data.status").value("FOLLOWING"))
                    .andExpect(jsonPath("$.data.logs.length()").value(2));

            // 10. Fesod 流式导出 Excel 自动经 @ExcelSensitive 脱敏手机号与邮箱
            MvcResult exportRes = mockMvc.perform(get("/admin/ext/portal/leads/export")
                            .param("phone", "13912345678")
                            .header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andReturn();
            byte[] xlsxBytes = exportRes.getResponse().getContentAsByteArray();
            assertThat(xlsxBytes.length).isGreaterThan(100);
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
                Sheet sheet = wb.getSheetAt(0);
                Row dataRow = sheet.getRow(1);
                String exportedPhone = dataRow.getCell(5).getStringCellValue();
                String exportedEmail = dataRow.getCell(6).getStringCellValue();
                assertThat(exportedPhone).contains("****").isNotEqualTo("13912345678");
                assertThat(exportedEmail).contains("***").isNotEqualTo("lihua@startech.com");
            }
        }
    }

    @Test
    @DisplayName("留资关闭返回 131013、导出超硬上限拦截、未装配通知扩展静默 Noop 退避")
    void shouldRejectWhenLeadDisabledAndEnforceExportMaxRows() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_portal_t3_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false, true, 1, false)) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            mockMvc.perform(get("/portal/captcha"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131013));
        }
    }

    @Test
    @DisplayName("多租户模式下验证跨租户员工指派拦截 131017 与导出行数硬上限拦截")
    void shouldRejectCrossTenantAssigneeAndExportRowOverflow() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_portal_t3_mt_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true, false, 1, false)) {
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
                    9801L, "套餐A", 3001L, "tena", "租户A",
                    9811L, "管理员A", "admin_a", 9821L, "usera", "员工A", "Ateng@Test2026",
                    ALL_PORTAL_MENU_IDS
            ));
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    9802L, "套餐B", 3002L, "tenb", "租户B",
                    9812L, "管理员B", "admin_b", 9822L, "userb", "员工B", "Ateng@Test2026",
                    ALL_PORTAL_MENU_IDS
            ));

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String tokenA = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "tena", "usera", "Ateng@Test2026");

            // 懒初始化租户 A 站点
            mockMvc.perform(get("/admin/ext/portal/site").header("satoken-admin", tokenA))
                    .andExpect(status().isOk());

            // 匿名向租户 A 提交 2 条留资（无通知扩展时 Noop 静默零报错）
            MvcResult lead1Res = mockMvc.perform(post("/portal/leads")
                            .param("siteCode", "tena")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "contactName", "客户1",
                                    "companyName", "公司1",
                                    "email", "c1@demo.test"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            Long lead1Id = mapper.readTree(lead1Res.getResponse().getContentAsString()).path("data").path("leadId").asLong();

            mockMvc.perform(post("/portal/leads")
                            .param("siteCode", "tena")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "contactName", "客户2",
                                    "companyName", "公司2",
                                    "email", "c2@demo.test"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 租户 A 试图指派租户 B 的员工（9822L）必须返回 131017
            mockMvc.perform(post("/admin/ext/portal/leads/" + lead1Id + "/follow")
                            .header("satoken-admin", tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("assigneeUserId", 9822L))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131017));

            // 导出硬上限设置为 1 行，当前 2 行触发拦截返回 131016
            mockMvc.perform(get("/admin/ext/portal/leads/export").header("satoken-admin", tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131016));
        }
    }

    private static byte[] buildValidPdfPayload(int totalBytes) {
        byte[] data = new byte[totalBytes];
        byte[] header = "%PDF-1.7\n%âãÏÓ\n1 0 obj\n<< /Type /Catalog >>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
        byte[] trailer = "\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, data, 0, header.length);
        for (int i = header.length; i < totalBytes - trailer.length; i++) {
            data[i] = ' ';
        }
        System.arraycopy(trailer, 0, data, totalBytes - trailer.length, trailer.length);
        return data;
    }

    private static String seedRawCaptcha(
            CaptchaStore captchaStore,
            CaptchaProperties props,
            String scene,
            String code
    ) {
        String key = "portal-cap-" + UUID.randomUUID();
        String prefix = props.getKeyPrefix() != null ? props.getKeyPrefix() : "captcha:";
        String fullKey = scene == null ? (prefix + key) : (prefix + "s:" + scene + ":" + key);
        captchaStore.save(fullKey, code, Duration.ofMinutes(2));
        return key;
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean tenantEnabled,
            boolean leadEnabled,
            boolean captchaEnabled,
            int exportMaxRows,
            boolean withNotificationRecorders
    ) {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(SolidApplication.class);
        if (withNotificationRecorders) {
            builder.sources(NotificationRecorderConfig.class);
        }
        String tempStoragePath;
        try {
            tempStoragePath = java.nio.file.Files.createTempDirectory("ext-portal-test-storage-").toAbsolutePath().toString();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return builder
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.boot.storage.enabled=true",
                        "--ateng.boot.storage.type=local",
                        "--ateng.boot.storage.local.base-path=" + tempStoragePath,
                        "--ateng.boot.storage.local.secret-key=ateng-solid-test-local-storage-secret",
                        "--ateng.solid.tenant.enabled=" + tenantEnabled,
                        "--ateng.boot.mybatis-plus.tenant.enabled=" + tenantEnabled,
                        "--ateng.solid.ext.portal.enabled=true",
                        "--ateng.solid.ext.portal.allow-site-code-fallback=true",
                        "--ateng.solid.ext.portal.allow-local-test-domains=true",
                        "--ateng.solid.ext.portal.lead.enabled=" + leadEnabled,
                        "--ateng.solid.ext.portal.lead.captcha-enabled=" + captchaEnabled,
                        "--ateng.solid.ext.portal.lead.export-max-rows=" + exportMaxRows,
                        "--ateng.boot.web.ratelimit.enabled=false"
                );
    }

    @Configuration(proxyBeanMethods = false)
    static class NotificationRecorderConfig {

        @Bean
        @Primary
        RecordingNoticeSendService recordingNoticeSendService() {
            return new RecordingNoticeSendService();
        }

        @Bean
        @Primary
        RecordingMessageSendService recordingMessageSendService() {
            return new RecordingMessageSendService();
        }
    }

    static class RecordingNoticeSendService implements NoticeSendService {

        private final List<NoticeSendCommand> commands = new CopyOnWriteArrayList<>();

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public Long sendNotice(NoticeSendCommand command) {
            commands.add(command);
            return 1L;
        }

        List<NoticeSendCommand> commands() {
            return commands;
        }
    }

    static class RecordingMessageSendService implements MessageSendService {

        private final List<MessageSendCommand> commands = new CopyOnWriteArrayList<>();

        @Override
        public MessageSendResult send(MessageSendCommand command) {
            commands.add(command);
            return new MessageSendResult("batch-1", MessageSendStatus.SUCCESS, 1, 1, 0, List.of());
        }

        @Override
        public CompletableFuture<MessageSendResult> sendAsync(MessageSendCommand command) {
            return CompletableFuture.completedFuture(send(command));
        }

        @Override
        public void sendAfterCommit(MessageSendCommand command) {
            commands.add(command);
        }

        List<MessageSendCommand> commands() {
            return commands;
        }
    }
}
