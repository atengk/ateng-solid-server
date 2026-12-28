package io.github.atengk.solid.ext.mall;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.member.MemberAccountDeletionGuard;
import io.github.atengk.solid.ext.mall.autoconfigure.ExtMallAutoConfiguration;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.guard.MallMemberAccountDeletionGuard;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.support.InMemoryMallDistributedLock;
import io.github.atengk.solid.ext.mall.support.InMemoryMallOrderTokenStore;
import io.github.atengk.solid.ext.mall.support.MallDistributedLock;
import io.github.atengk.solid.ext.mall.support.MallOrderTokenStore;
import io.github.atengk.solid.ext.mall.support.RedisMallDistributedLock;
import io.github.atengk.solid.ext.mall.support.RedisMallOrderTokenStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtMallAutoConfiguration} 条件装配、{@link ExtMallResultCode} 号段与 {@link SolidExtMallProperties} 默认值测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
class ExtMallAutoConfigurationAndContractTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ExtMallAutoConfiguration.class));

    @Test
    @DisplayName("默认关闭态下 ext-mall 不应装配描述符、Flyway 注册或启动守卫")
    void shouldStayInactiveWhenDisabled() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(SolidExtensionDescriptor.class);
            assertThat(context).doesNotHaveBean(FlywayModuleRegistration.class);
            assertThat(context).doesNotHaveBean(ExtMallAutoConfiguration.class);
            assertThat(context).doesNotHaveBean(MemberAccountDeletionGuard.class);
        });
    }

    @Test
    @DisplayName("自动装配元数据应注册顺位 270 双库 Flyway 与受套餐门控的 mall 唯一描述符")
    void shouldExposeExpectedFlywayAndDescriptorMetadata() {
        ExtMallAutoConfiguration config = new ExtMallAutoConfiguration();
        FlywayModuleRegistration flyway = config.extMallFlywayRegistration();
        assertThat(flyway.getName()).isEqualTo("ext_mall");
        assertThat(flyway.getTable()).isEqualTo("flyway_schema_history_ext_mall");
        assertThat(flyway.getOrder()).isEqualTo(270);
        assertThat(flyway.getLocations()).containsExactly("classpath:db/migration/ext_mall/{vendor}");

        SolidExtensionDescriptor descriptor = config.extMallDescriptor();
        assertThat(descriptor.getExtensionId()).isEqualTo("mall");
        assertThat(descriptor.exposeBeforeLogin()).isFalse();
        assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
        assertThat(descriptor.isTenantPackageGated()).isTrue();
    }

    @Test
    @DisplayName("ExtMallResultCode 须精确覆盖 128001~128034 共 34 项且唯一无碰撞")
    void shouldValidateResultCodeSegmentAndUniqueness() {
        ExtMallResultCode[] codes = ExtMallResultCode.values();
        assertThat(codes).hasSize(34);
        Set<Integer> numericCodes = Arrays.stream(codes)
                .map(ExtMallResultCode::getCode)
                .collect(Collectors.toSet());
        assertThat(numericCodes).hasSize(34);
        for (ExtMallResultCode item : codes) {
            assertThat(item.getCode()).isBetween(128_001, 128_034);
            assertThat(item.getMsg()).isNotBlank();
        }
    }

    @Test
    @DisplayName("SolidExtMallProperties 默认值应全关并正确夹紧范围与校验公开域名")
    void shouldEnforcePropertyDefaultsAndBounds() {
        SolidExtMallProperties props = new SolidExtMallProperties();
        assertThat(props.isEnabled()).isFalse();
        assertThat(props.isMockPayEnabled()).isFalse();
        assertThat(props.isAllowMockInProd()).isFalse();
        assertThat(props.getOrderExpireMinutes()).isEqualTo(30);
        assertThat(props.getOrderExpireSecondsOverride()).isZero();
        LocalDateTime base = LocalDateTime.of(2026, 12, 25, 10, 0, 0);
        assertThat(props.resolveOrderExpireTime(base)).isEqualTo(base.plusMinutes(30));
        assertThat(props.getAutoReceiveDays()).isEqualTo(7);
        assertThat(props.getAfterSaleWindowDays()).isEqualTo(7);
        assertThat(props.getScheduler().getFixedDelayMs()).isEqualTo(60_000L);
        assertThat(props.getScheduler().getBatchSize()).isEqualTo(200);
        assertThat(props.getLimits().getMaxCartItems()).isEqualTo(50);
        assertThat(props.getLimits().getMaxItemQty()).isEqualTo(99);
        assertThat(props.getLimits().getMaxAddresses()).isEqualTo(20);
        assertThat(props.getLimits().getMaxAfterSaleEvidence()).isEqualTo(6);
        assertThat(props.getMedia().getMaxSizeBytes()).isEqualTo(5L * 1024 * 1024);

        props.setOrderExpireMinutes(1);
        assertThat(props.getOrderExpireMinutes()).isEqualTo(5);
        props.setOrderExpireMinutes(9999);
        assertThat(props.getOrderExpireMinutes()).isEqualTo(1440);
        props.setOrderExpireSecondsOverride(-10);
        assertThat(props.getOrderExpireSecondsOverride()).isZero();
        props.setOrderExpireSecondsOverride(0);
        assertThat(props.getOrderExpireSecondsOverride()).isZero();
        props.setOrderExpireSecondsOverride(1);
        assertThat(props.getOrderExpireSecondsOverride()).isEqualTo(5);
        assertThat(props.resolveOrderExpireTime(base)).isEqualTo(base.plusSeconds(5));
        props.setOrderExpireSecondsOverride(25);
        assertThat(props.getOrderExpireSecondsOverride()).isEqualTo(25);
        assertThat(props.resolveOrderExpireTime(base)).isEqualTo(base.plusSeconds(25));
        props.setOrderExpireSecondsOverride(9999);
        assertThat(props.getOrderExpireSecondsOverride()).isEqualTo(3600);
        assertThat(props.resolveOrderExpireTime(base)).isEqualTo(base.plusSeconds(3600));
        props.setOrderExpireSecondsOverride(0);
        assertThat(props.resolveOrderExpireTime(base)).isEqualTo(base.plusMinutes(1440));
        props.setAutoReceiveDays(-3);
        assertThat(props.getAutoReceiveDays()).isZero();
        props.setAfterSaleWindowDays(120);
        assertThat(props.getAfterSaleWindowDays()).isEqualTo(90);

        props.setPublicBaseUrl("https://cdn.example.com/assets/");
        assertThat(props.getPublicBaseUrl()).isEqualTo("https://cdn.example.com/assets");
        assertThatThrownBy(() -> props.setPublicBaseUrl("https://cdn.example.com?token=1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> props.setPublicBaseUrl("ftp://cdn.example.com"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("延迟探测 StringRedisTemplate 应在有 Redis 时装配分布式实现，无 Redis 时降级内存且不含嵌套 @Configuration")
    void shouldSelectRedisOrInMemoryMallInfraLazilyWithoutNestedConfiguration() {
        boolean hasNestedConfig = Arrays.stream(ExtMallAutoConfiguration.class.getDeclaredClasses())
                .anyMatch(cls -> cls.isAnnotationPresent(Configuration.class));
        assertThat(hasNestedConfig).isFalse();

        ExtMallAutoConfiguration config = new ExtMallAutoConfiguration();

        DefaultListableBeanFactory factoryWithRedis = new DefaultListableBeanFactory();
        factoryWithRedis.registerSingleton("stringRedisTemplate", mock(StringRedisTemplate.class));
        MallDistributedLock redisLock = config.mallDistributedLock(factoryWithRedis);
        MallOrderTokenStore redisTokenStore = config.mallOrderTokenStore(factoryWithRedis);
        assertThat(redisLock).isInstanceOf(RedisMallDistributedLock.class);
        assertThat(redisTokenStore).isInstanceOf(RedisMallOrderTokenStore.class);

        DefaultListableBeanFactory factoryWithoutRedis = new DefaultListableBeanFactory();
        MallDistributedLock memLock = config.mallDistributedLock(factoryWithoutRedis);
        MallOrderTokenStore memTokenStore = config.mallOrderTokenStore(factoryWithoutRedis);
        assertThat(memLock).isInstanceOf(InMemoryMallDistributedLock.class);
        assertThat(memTokenStore).isInstanceOf(InMemoryMallOrderTokenStore.class);
    }

    @Test
    @DisplayName("ExtMallAutoConfiguration 应注册实现 MemberAccountDeletionGuard 的 MallMemberAccountDeletionGuard")
    void shouldProvideMallMemberAccountDeletionGuard() {
        ExtMallAutoConfiguration config = new ExtMallAutoConfiguration();
        MallMemberAccountDeletionGuard guard = config.mallMemberAccountDeletionGuard(
                mock(ExtMallOrderMapper.class),
                mock(ExtMallAfterSaleMapper.class)
        );
        assertThat(guard).isInstanceOf(MemberAccountDeletionGuard.class);
    }
}
