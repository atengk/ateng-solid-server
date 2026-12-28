package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.cloud.system.facade.RemoteMemberAuthDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteMemberDubboFacade;
import io.github.atengk.solid.ext.member.api.command.AppleLoginCommand;
import io.github.atengk.solid.ext.member.api.command.CheckAppVersionCommand;
import io.github.atengk.solid.ext.member.api.command.MockMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.ResolveMemberBootConfigCommand;
import io.github.atengk.solid.ext.member.api.command.SmsMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatAppLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatMpLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberIdentityDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberSummaryDTO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import org.apache.dubbo.config.annotation.DubboService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RemoteMemberDubboFacade} 与 {@link RemoteMemberAuthDubboFacade} 薄门面 1:1 透传、
 * 扩展关闭态零建表启动与 Fail-Closed {@code 503} 保护及配置围栏测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class RemoteMemberDubboFacadesTest {

    @Test
    @DisplayName("双 Dubbo 门面应标注 @DubboService 并 1:1 透传全部 4+9 个方法")
    void shouldDelegateAllMethodsOneToOne() {
        assertThat(RemoteMemberDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();
        assertThat(RemoteMemberAuthDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();

        RemoteMemberService memberDelegate = mock(RemoteMemberService.class);
        StaticListableBeanFactory memberFactory = new StaticListableBeanFactory();
        memberFactory.addBean("delegate", memberDelegate);
        RemoteMemberDubboFacade memberFacade = new RemoteMemberDubboFacade(
                memberFactory.getBeanProvider(RemoteMemberService.class)
        );
        memberFactory.addBean("facade", memberFacade);

        MemberSummaryDTO summary = MemberSummaryDTO.builder().memberId(10L).memberNo("M10").build();
        MemberIdentityDTO identity = MemberIdentityDTO.builder().appId("wx-1").openId("o-1").build();
        when(memberDelegate.getMemberById(1L, 10L)).thenReturn(summary);
        when(memberDelegate.listMembersByIds(1L, List.of(10L))).thenReturn(List.of(summary));
        when(memberDelegate.findMemberOpenId(1L, 10L, "WECHAT_MP", "wx-1")).thenReturn("o-1");
        when(memberDelegate.listMemberIdentities(1L, 10L)).thenReturn(List.of(identity));

        assertThat(memberFacade.getMemberById(1L, 10L)).isSameAs(summary);
        assertThat(memberFacade.listMembersByIds(1L, List.of(10L))).containsExactly(summary);
        assertThat(memberFacade.findMemberOpenId(1L, 10L, "WECHAT_MP", "wx-1")).isEqualTo("o-1");
        assertThat(memberFacade.listMemberIdentities(1L, 10L)).containsExactly(identity);
        verify(memberDelegate).getMemberById(1L, 10L);
        verify(memberDelegate).listMembersByIds(1L, List.of(10L));
        verify(memberDelegate).findMemberOpenId(1L, 10L, "WECHAT_MP", "wx-1");
        verify(memberDelegate).listMemberIdentities(1L, 10L);
        verifyNoMoreInteractions(memberDelegate);

        RemoteMemberAuthService authDelegate = mock(RemoteMemberAuthService.class);
        StaticListableBeanFactory authFactory = new StaticListableBeanFactory();
        authFactory.addBean("delegate", authDelegate);
        RemoteMemberAuthDubboFacade authFacade = new RemoteMemberAuthDubboFacade(
                authFactory.getBeanProvider(RemoteMemberAuthService.class)
        );
        authFactory.addBean("facade", authFacade);

        ResolveMemberBootConfigCommand bootCmd = ResolveMemberBootConfigCommand.builder().requestedTenantId("1").build();
        WechatMpLoginCommand wxCmd = WechatMpLoginCommand.builder().mpAppId("wx-1").jsCode("jc").build();
        WechatAppLoginCommand wxAppCmd = WechatAppLoginCommand.builder().appId("wx-app-1").code("c1").build();
        AppleLoginCommand appleCmd = AppleLoginCommand.builder().appId("com.solid.app").identityToken("it-1").build();
        SmsMemberLoginCommand smsCmd = SmsMemberLoginCommand.builder().requestedTenantId("1").phone("13800138000").build();
        MockMemberLoginCommand mockCmd = MockMemberLoginCommand.builder().requestedTenantId("1").build();
        CheckAppVersionCommand verCmd = CheckAppVersionCommand.builder().platform("ANDROID").versionCode(100).build();
        MemberBootConfigDTO bootCfg = MemberBootConfigDTO.builder().effectiveTenantId(1L).build();
        MemberLoginResultDTO loginRes = MemberLoginResultDTO.builder().tenantId(1L).memberId(10L).build();
        MemberAppVersionCheckDTO verRes = MemberAppVersionCheckDTO.builder().updateType("UP_TO_DATE").build();

        when(authDelegate.resolveBootConfig(bootCmd)).thenReturn(bootCfg);
        when(authDelegate.loginByWechatMp(wxCmd)).thenReturn(loginRes);
        when(authDelegate.loginByWechatApp(wxAppCmd)).thenReturn(loginRes);
        when(authDelegate.loginByApple(appleCmd)).thenReturn(loginRes);
        when(authDelegate.loginOrRegisterBySms(smsCmd)).thenReturn(loginRes);
        when(authDelegate.isPhoneDisabled(1L, "13800138000")).thenReturn(true);
        when(authDelegate.getMemberBoundPhone(1L, 10L)).thenReturn("13800138000");
        when(authDelegate.loginByMock(mockCmd)).thenReturn(loginRes);
        when(authDelegate.checkAppVersion(verCmd)).thenReturn(verRes);

        assertThat(authFacade.resolveBootConfig(bootCmd)).isSameAs(bootCfg);
        assertThat(authFacade.loginByWechatMp(wxCmd)).isSameAs(loginRes);
        assertThat(authFacade.loginByWechatApp(wxAppCmd)).isSameAs(loginRes);
        assertThat(authFacade.loginByApple(appleCmd)).isSameAs(loginRes);
        assertThat(authFacade.loginOrRegisterBySms(smsCmd)).isSameAs(loginRes);
        assertThat(authFacade.isPhoneDisabled(1L, "13800138000")).isTrue();
        assertThat(authFacade.getMemberBoundPhone(1L, 10L)).isEqualTo("13800138000");
        assertThat(authFacade.loginByMock(mockCmd)).isSameAs(loginRes);
        assertThat(authFacade.checkAppVersion(verCmd)).isSameAs(verRes);
        verify(authDelegate).resolveBootConfig(bootCmd);
        verify(authDelegate).loginByWechatMp(wxCmd);
        verify(authDelegate).loginByWechatApp(wxAppCmd);
        verify(authDelegate).loginByApple(appleCmd);
        verify(authDelegate).loginOrRegisterBySms(smsCmd);
        verify(authDelegate).isPhoneDisabled(1L, "13800138000");
        verify(authDelegate).getMemberBoundPhone(1L, 10L);
        verify(authDelegate).loginByMock(mockCmd);
        verify(authDelegate).checkAppVersion(verCmd);
        verifyNoMoreInteractions(authDelegate);
    }

    @Test
    @DisplayName("扩展关闭态下 cloud-system 应零建表零控制器正常启动，双门面误调抛 503")
    void shouldStartCleanlyAndFailClosedWith503WhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_sys_member_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(SolidCloudSystemApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.ext.member.enabled=false"
                )) {
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extMemberFlywayRegistration");
            assertThat(ctx.containsBean("memberAdminController")).isFalse();
            assertThat(ctx.containsBean("memberClientAdminController")).isFalse();
            assertThat(ctx.containsBean("memberAppVersionAdminController")).isFalse();
            assertThat(ctx.containsBean("memberProfileController")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_member_user', 'ext_member_identity', 'ext_member_client', 'ext_member_app_version', 'flyway_schema_history_ext_member')",
                    Integer.class
            );
            assertThat(tableCount).isZero();

            RemoteMemberDubboFacade memberFacade = ctx.getBean(RemoteMemberDubboFacade.class);
            assertThatThrownBy(() -> memberFacade.getMemberById(0L, 1L))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(CommonResultCode.SERVICE_UNAVAILABLE.getCode());

            RemoteMemberAuthDubboFacade authFacade = ctx.getBean(RemoteMemberAuthDubboFacade.class);
            assertThatThrownBy(() -> authFacade.resolveBootConfig(new ResolveMemberBootConfigCommand()))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(CommonResultCode.SERVICE_UNAVAILABLE.getCode());
            assertThatThrownBy(() -> authFacade.loginByWechatApp(new WechatAppLoginCommand()))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(CommonResultCode.SERVICE_UNAVAILABLE.getCode());
            assertThatThrownBy(() -> authFacade.loginByApple(new AppleLoginCommand()))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(CommonResultCode.SERVICE_UNAVAILABLE.getCode());
            assertThatThrownBy(() -> authFacade.checkAppVersion(new CheckAppVersionCommand()))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(CommonResultCode.SERVICE_UNAVAILABLE.getCode());
            assertThatThrownBy(() -> authFacade.getMemberBoundPhone(0L, 1L))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(CommonResultCode.SERVICE_UNAVAILABLE.getCode());
        }
    }

    @Test
    @DisplayName("cloud-system 本地与 Nacos 模板均应声明 EXT:MEMBER_CFG 围栏且默认关闭")
    void shouldDeclareMemberConfigFencesInCloudSystemTemplates() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        Path serverRoot = locateServerRoot();
        Path basePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application.yml");
        Path localPath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application-local.example.yml");
        Path nacosPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml");

        for (Path path : List.of(basePath, localPath, nacosPath)) {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            assertThat(raw).contains("# === EXT:MEMBER_CFG:START ===", "# === EXT:MEMBER_CFG:END ===");
            PropertySource<?> ps = loadYaml(loader, path.getFileName().toString(), path);
            assertThat(ps.getProperty("ateng.solid.ext.member.enabled"))
                    .isEqualTo("${SOLID_EXT_MEMBER_ENABLED:false}");
        }
        for (Path path : List.of(basePath, nacosPath)) {
            PropertySource<?> ps = loadYaml(loader, path.getFileName().toString(), path);
            assertThat(ps.getProperty("ateng.boot.satoken.tenant.allow-anonymous-header")).isEqualTo(false);
            assertThat(ps.getProperty("ateng.boot.satoken.tenant.allow-anonymous-header-paths[0]")).isEqualTo("/app/**");
            assertThat(ps.getProperty("ateng.boot.satoken.interceptor.login-type-routes.app[0]")).isEqualTo("/app/**");
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            assertThat(raw).contains("identityToken", "authorizationCode", "applePrivateKeyPem", "revokeToken");
        }
    }

    private static PropertySource<?> loadYaml(YamlPropertySourceLoader loader, String name, Path path) throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new FileSystemResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static Path locateServerRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && current != null; i++) {
            if (Files.isRegularFile(current.resolve("pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-cloud/pom.xml"))) {
                return current;
            }
            if (Files.isRegularFile(current.resolve("ateng-solid-server/pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-server/ateng-solid-cloud/pom.xml"))) {
                return current.resolve("ateng-solid-server");
            }
            current = current.getParent();
        }
        throw new IllegalStateException("无法定位 ateng-solid-server 仓库根目录");
    }
}
