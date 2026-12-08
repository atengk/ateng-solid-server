package io.github.atengk.solid.cloud.system;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.cloud.system.facade.RemoteSocialBindingDubboFacade;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.auth.social.api.command.BindSocialAccountCommand;
import io.github.atengk.solid.ext.auth.social.api.command.TouchSocialLoginCommand;
import io.github.atengk.solid.ext.auth.social.api.dto.SocialBindingDTO;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.entity.SysTenantPackage;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 {@code ateng-solid-cloud-system} 在开启 {@code ateng.solid.ext.auth-social.enabled=true} 且开启多租户时，
 * 自动迁移 {@code ext_user_social}、零 {@code sys_menu} 种子、{@link RemoteSocialBindingDubboFacade} 全链路透传、
 * {@link UserDeletedEvent} 同库软删重绑，以及个人中心绑定接口在跨租户观察态下锁定归属租户并受 {@code Same-Token} 保护。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@SpringBootTest(
        classes = SolidCloudSystemApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.mybatis-plus.tenant.enabled=true",
                "ateng.solid.ext.auth-social.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_ext_social_on;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemExtAuthSocialEnabledIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final long PACKAGE_ID = 75001L;
    private static final long OBSERVED_TENANT_ID = 75002L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private DomainEventPublisher domainEventPublisher;

    @Autowired
    private SysTenantPackageMapper sysTenantPackageMapper;

    @Autowired
    private SysTenantMapper sysTenantMapper;

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("开启 ext-auth-social 时应当无 OAuth 密钥迁移建表、打通 Dubbo 门面/UserDeletedEvent 与个人绑定接口")
    void shouldMigrateBindCascadeDeleteAndProtectBindingsEndpointInCloudSystem() throws Exception {
        // facade 包下 @DubboService 门面被隔离出按类型自动装配候选集，测试通过容器显式获取验证真实暴露的门面 Bean
        RemoteSocialBindingDubboFacade remoteSocialBindingDubboFacade =
                applicationContext.getBean(RemoteSocialBindingDubboFacade.class);
        Integer tableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                        + "('ext_user_social', 'flyway_schema_history_ext_auth_social')",
                Integer.class
        );
        assertThat(tableCount).isEqualTo(2);

        Long superAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );
        prepareObservedTenantFixture();

        // 1. 门面绑定、查询与快照刷新
        SocialBindingDTO bound = remoteSocialBindingDubboFacade.bind(BindSocialAccountCommand.builder()
                .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                .userId(superAdminId)
                .providerKey("github")
                .providerType("GITHUB")
                .externalScope("")
                .externalUserId("gh-super-1")
                .externalUsername("ateng")
                .externalNickname("Ateng")
                .externalAvatar("https://avatars.githubusercontent.com/u/1001")
                .loginTime(LocalDateTime.of(2026, 12, 8, 17, 15))
                .build());
        assertThat(bound).isNotNull();
        assertThat(remoteSocialBindingDubboFacade.findByIdentity(
                SolidConstants.PLATFORM_TENANT_ID, "github", "", "gh-super-1")).isNotNull();

        remoteSocialBindingDubboFacade.touchLoginSnapshot(TouchSocialLoginCommand.builder()
                .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                .bindingId(bound.getId())
                .externalUsername("ateng-updated")
                .externalNickname("Ateng Updated")
                .externalAvatar("https://avatars.githubusercontent.com/u/1002")
                .lastLoginTime(LocalDateTime.of(2026, 12, 8, 17, 16))
                .build());

        // 2. 校验个人中心接口防线（缺 Same-Token 403、缺登录 401）与跨租户观察态锁定归属租户 0
        mockMvc.perform(get("/admin/ext/auth-social/bindings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(get("/admin/ext/auth-social/bindings").header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        String adminToken = mintSuperAdminToken(superAdminId);
        try {
            mockMvc.perform(get("/admin/ext/auth-social/bindings")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .header("X-Tenant-Id", String.valueOf(OBSERVED_TENANT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(1))
                    .andExpect(jsonPath("$.data[0].providerKey").value("github"))
                    .andExpect(jsonPath("$.data[0].externalNickname").value("Ateng Updated"));

            mockMvc.perform(delete("/admin/ext/auth-social/bindings/github")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .header("X-Tenant-Id", String.valueOf(OBSERVED_TENANT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            assertThat(remoteSocialBindingDubboFacade.findByIdentity(
                    SolidConstants.PLATFORM_TENANT_ID, "github", "", "gh-super-1")).isNull();
        } finally {
            LoginHelper.logoutByTokenValue(SolidConstants.ADMIN_LOGIN_TYPE, adminToken);
        }

        // 3. 验证重绑后删除用户事件同步软删并释放唯一键允许二次绑定
        long disposableUserId = 990001L;
        remoteSocialBindingDubboFacade.bind(BindSocialAccountCommand.builder()
                .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                .userId(disposableUserId)
                .providerKey("github")
                .providerType("GITHUB")
                .externalScope("")
                .externalUserId("gh-super-1")
                .build());
        domainEventPublisher.publish(UserDeletedEvent.builder()
                .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                .userIds(Collections.singletonList(disposableUserId))
                .build());
        assertThat(remoteSocialBindingDubboFacade.findByIdentity(
                SolidConstants.PLATFORM_TENANT_ID, "github", "", "gh-super-1")).isNull();

        SocialBindingDTO rebound = remoteSocialBindingDubboFacade.bind(BindSocialAccountCommand.builder()
                .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                .userId(superAdminId)
                .providerKey("github")
                .providerType("GITHUB")
                .externalScope("")
                .externalUserId("gh-super-1")
                .build());
        assertThat(rebound.getUserId()).isEqualTo(superAdminId);
    }

    private void prepareObservedTenantFixture() {
        SysTenantPackage pkg = new SysTenantPackage();
        pkg.setId(PACKAGE_ID);
        pkg.setPackageName("社交测试套餐");
        pkg.setMenuCheckStrictly(1);
        pkg.setStatus(CommonStatusEnum.NORMAL.getCode());
        sysTenantPackageMapper.insert(pkg);

        SysTenant tenant = new SysTenant();
        tenant.setId(OBSERVED_TENANT_ID);
        tenant.setTenantCode("CS75002");
        tenant.setTenantName("观察态测试租户");
        tenant.setPackageId(PACKAGE_ID);
        tenant.setAccountCount(-1);
        tenant.setStatus(CommonStatusEnum.NORMAL.getCode());
        sysTenantMapper.insert(tenant);
    }

    private static String mintSuperAdminToken(Long userId) {
        StpLogic stpLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        String compositeId = LoginHelper.buildCompositeLoginId(
                String.valueOf(SolidConstants.PLATFORM_TENANT_ID),
                String.valueOf(userId)
        );
        String token = stpLogic.createLoginSession(compositeId);
        LoginUser loginUser = LoginUser.builder()
                .userId(String.valueOf(userId))
                .userAccount("superadmin")
                .userName("superadmin")
                .userType(SolidConstants.ADMIN_LOGIN_TYPE)
                .tenantId(String.valueOf(SolidConstants.PLATFORM_TENANT_ID))
                .roles(Set.of(SolidConstants.SUPER_ADMIN_ROLE))
                .permissions(Collections.emptySet())
                .build();
        stpLogic.getSessionByLoginId(compositeId).set("login_user", JsonUtil.toJsonString(loginUser));
        return token;
    }
}
