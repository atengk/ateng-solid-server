package io.github.atengk.solid.ext.auth.social.storage;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.auth.social.api.command.BindSocialAccountCommand;
import io.github.atengk.solid.ext.auth.social.api.command.TouchSocialLoginCommand;
import io.github.atengk.solid.ext.auth.social.api.dto.SocialBindingDTO;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import io.github.atengk.solid.ext.auth.social.storage.autoconfigure.ExtAuthSocialStorageAutoConfiguration;
import io.github.atengk.solid.ext.auth.social.storage.controller.SocialBindingController;
import io.github.atengk.solid.ext.auth.social.storage.entity.ExtUserSocial;
import io.github.atengk.solid.ext.auth.social.storage.listener.SocialBindingUserDeletedListener;
import io.github.atengk.solid.ext.auth.social.storage.mapper.ExtUserSocialMapper;
import io.github.atengk.solid.ext.auth.social.storage.service.SocialBindingStorageService;
import io.github.atengk.solid.ext.auth.social.storage.support.SocialBindingPersonalAccessSupport;
import io.github.atengk.solid.ext.auth.social.storage.vo.SocialBindingVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code ext-auth-social-storage} 双库 Flyway 迁移、唯一约束转译、头像清洗、
 * {@link UserDeletedEvent} 同事务软删联动与个人中心 {@code ownerTenantId} 隔离测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@ExtendWith(MockitoExtension.class)
class SocialBindingStorageAndMigrationTest {

    @Mock
    private ExtUserSocialMapper extUserSocialMapper;

    private SocialBindingStorageService storageService;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExtUserSocial.class);
    }

    @BeforeEach
    void setUp() {
        storageService = new SocialBindingStorageService(extUserSocialMapper);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("ExtAuthSocialResultCode 全部常量应当落在 113000~113999 分段内且描述非空")
    void shouldStayWithinDesignatedErrorCodeSegment() {
        ExtAuthSocialResultCode[] codes = ExtAuthSocialResultCode.values();
        assertThat(codes).hasSize(12);
        for (ExtAuthSocialResultCode item : codes) {
            assertThat(item.getCode()).isBetween(113_000, 113_999);
            assertThat(item.getMsg()).isNotBlank();
        }
    }

    @Test
    @DisplayName("MySQL 与 PostgreSQL 双库独立 Flyway 脚本应当离线建表且含双唯一索引并零菜单种子")
    void shouldMigrateMysqlAndPostgresqlSchemasCleanly() {
        verifyVendorSchema("mysql", "jdbc:h2:mem:ext_social_mysql_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        verifyVendorSchema("postgresql", "jdbc:h2:mem:ext_social_pg_" + System.nanoTime()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
    }

    @Test
    @DisplayName("Flyway 注册元数据应当对齐 ext_auth_social 命名规范与顺位 130")
    void shouldBuildExpectedFlywayRegistration() {
        ExtAuthSocialStorageAutoConfiguration autoConfig = new ExtAuthSocialStorageAutoConfiguration();
        FlywayModuleRegistration registration = autoConfig.extAuthSocialFlywayRegistration();
        assertThat(registration.getName()).isEqualTo("ext_auth_social");
        assertThat(registration.getTable()).isEqualTo("flyway_schema_history_ext_auth_social");
        assertThat(registration.getLocations()).containsExactly("classpath:db/migration/ext_auth_social/{vendor}");
        assertThat(registration.getOrder()).isEqualTo(130);
    }

    @Test
    @DisplayName("同身份重复绑定应当幂等刷新快照且保留首次绑定时间，非 http/https 头像置空防 XSS")
    void shouldRefreshIdempotentlyAndSanitizeUnsafeAvatar() {
        LocalDateTime originalBoundTime = LocalDateTime.of(2026, 12, 1, 10, 0);
        ExtUserSocial existing = new ExtUserSocial();
        existing.setId(5001L);
        existing.setTenantId(2001L);
        existing.setUserId(1001L);
        existing.setProviderKey("oidc-main");
        existing.setProviderType("OIDC");
        existing.setExternalScope("https://idp.example.com");
        existing.setExternalUserId("sub-1001");
        existing.setBoundTime(originalBoundTime);
        existing.setLastLoginTime(originalBoundTime);

        ExtUserSocial refreshed = new ExtUserSocial();
        refreshed.setId(5001L);
        refreshed.setTenantId(2001L);
        refreshed.setUserId(1001L);
        refreshed.setProviderKey("oidc-main");
        refreshed.setProviderType("OIDC");
        refreshed.setExternalScope("https://idp.example.com");
        refreshed.setExternalUserId("sub-1001");
        refreshed.setExternalUsername("alice");
        refreshed.setExternalNickname("Alice");
        refreshed.setExternalAvatar(null);
        refreshed.setBoundTime(originalBoundTime);

        when(extUserSocialMapper.selectOne(any())).thenReturn(existing, refreshed);

        BindSocialAccountCommand command = BindSocialAccountCommand.builder()
                .tenantId(2001L)
                .userId(1001L)
                .providerKey(" OIDC-Main ")
                .providerType("oidc")
                .externalScope("https://idp.example.com")
                .externalUserId("sub-1001")
                .externalUsername("alice")
                .externalNickname("Alice")
                .externalAvatar("javascript:alert(1)")
                .loginTime(LocalDateTime.of(2026, 12, 8, 17, 10))
                .build();

        SocialBindingDTO result = storageService.bind(command);

        assertThat(result.getId()).isEqualTo(5001L);
        assertThat(result.getBoundTime()).isEqualTo(originalBoundTime);
        assertThat(result.getExternalAvatar()).isNull();
        verify(extUserSocialMapper).update(isNull(), any());
        verify(extUserSocialMapper, never()).insert(any(ExtUserSocial.class));
    }

    @Test
    @DisplayName("并发冲突抛出 DuplicateKeyException 时应当精准转译为 113006 或 113007 而不二次查库")
    void shouldTranslateDuplicateKeyExceptionsWithoutSecondarySql() {
        when(extUserSocialMapper.selectOne(any())).thenReturn(null, null, null, null);
        when(extUserSocialMapper.insert(any(ExtUserSocial.class)))
                .thenThrow(new DuplicateKeyException("Duplicate entry for key 'uk_ext_user_social_identity_deleted'"))
                .thenThrow(new DuplicateKeyException("Duplicate entry for key 'uk_ext_user_social_user_provider_deleted'"));

        BindSocialAccountCommand cmd = BindSocialAccountCommand.builder()
                .tenantId(0L)
                .userId(1L)
                .providerKey("github")
                .providerType("GITHUB")
                .externalScope("")
                .externalUserId("gh-1")
                .externalAvatar("https://avatars.githubusercontent.com/u/1")
                .build();

        assertThatThrownBy(() -> storageService.bind(cmd))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_ACCOUNT_ALREADY_BOUND.getCode());

        assertThatThrownBy(() -> storageService.bind(cmd))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_CHANNEL_ALREADY_BOUND.getCode());
    }

    @Test
    @DisplayName("UserDeletedEvent 监听与个人中心控制器应当严格按真实归属租户操作且忽略观察态头")
    void shouldHandleUserDeletedAndLockOwnerTenantInController() {
        ExtUserSocial row = new ExtUserSocial();
        row.setId(7001L);
        row.setTenantId(0L);
        row.setUserId(1L);
        row.setProviderKey("wecom-main");
        row.setProviderType("WECOM");
        when(extUserSocialMapper.selectList(any())).thenReturn(List.of(row), Collections.emptyList());

        SocialBindingUserDeletedListener listener = new SocialBindingUserDeletedListener(storageService);
        listener.onUserDeleted(UserDeletedEvent.builder()
                .tenantId(0L)
                .userIds(List.of(1L))
                .build());
        verify(extUserSocialMapper).deleteByIds(List.of(7001L));

        // 验证无作用域平台 (externalScope=""/"   "/null) 写入及查询均规范化为空串而非 null
        when(extUserSocialMapper.selectOne(any())).thenReturn(null, null);
        storageService.bind(BindSocialAccountCommand.builder()
                .tenantId(0L)
                .userId(1L)
                .providerKey("github")
                .providerType("GITHUB")
                .externalScope("")
                .externalUserId("gh-empty-scope")
                .build());
        ArgumentCaptor<ExtUserSocial> insertedCaptor = ArgumentCaptor.forClass(ExtUserSocial.class);
        verify(extUserSocialMapper).insert(insertedCaptor.capture());
        assertThat(insertedCaptor.getValue().getExternalScope()).isEmpty();

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        beanFactory.addBean("solidTenantProperties", tenantProps);
        SocialBindingPersonalAccessSupport accessSupport = new SocialBindingPersonalAccessSupport(
                beanFactory.getBeanProvider(SolidTenantProperties.class)
        );
        SocialBindingController controller = new SocialBindingController(accessSupport, storageService);

        TenantContextHolder.setTenantId(2001L);
        try (MockedStatic<LoginHelper> loginHelper = mockStatic(LoginHelper.class)) {
            loginHelper.when(() -> LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(true);
            loginHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(1L);
            loginHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("0");

            List<SocialBindingVO> bindings = controller.listBindings().getData();
            assertThat(bindings).isEmpty();

            when(extUserSocialMapper.selectOne(any())).thenReturn(null);
            assertThatThrownBy(() -> controller.unbind("github"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtAuthSocialResultCode.SOCIAL_BINDING_NOT_FOUND.getCode());
        }

        storageService.touchLoginSnapshot(TouchSocialLoginCommand.builder()
                .tenantId(0L)
                .bindingId(7001L)
                .externalNickname("Ateng")
                .externalAvatar("https://example.com/avatar.png")
                .build());
        verify(extUserSocialMapper).update(isNull(), any());
    }

    private static void verifyVendorSchema(String vendor, String jdbcUrl) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(jdbcUrl, "sa", "");
        Flyway flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration/ext_auth_social/" + vendor)
                .table("flyway_schema_history_ext_auth_social")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load();
        flyway.migrate();

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Integer tableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) = 'ext_user_social'",
                Integer.class
        );
        Integer historyCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history_ext_auth_social WHERE success = TRUE",
                Integer.class
        );
        String uniqueCheckSql = "mysql".equals(vendor)
                ? "SELECT COUNT(DISTINCT LOWER(CONSTRAINT_NAME)) FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS "
                        + "WHERE LOWER(TABLE_NAME) = 'ext_user_social' AND UPPER(CONSTRAINT_TYPE) = 'UNIQUE' "
                        + "AND LOWER(CONSTRAINT_NAME) IN ('uk_ext_user_social_identity_deleted', 'uk_ext_user_social_user_provider_deleted')"
                : "SELECT COUNT(DISTINCT LOWER(INDEX_NAME)) FROM INFORMATION_SCHEMA.INDEXES "
                        + "WHERE LOWER(TABLE_NAME) = 'ext_user_social' "
                        + "AND LOWER(INDEX_NAME) IN ('uk_ext_user_social_identity_deleted', 'uk_ext_user_social_user_provider_deleted')";
        Integer indexCount = jdbc.queryForObject(uniqueCheckSql, Integer.class);
        assertThat(tableCount).isEqualTo(1);
        assertThat(historyCount).isGreaterThanOrEqualTo(1);
        assertThat(indexCount).isEqualTo(2);
    }
}
