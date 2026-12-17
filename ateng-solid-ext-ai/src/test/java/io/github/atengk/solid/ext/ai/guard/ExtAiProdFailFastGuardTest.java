package io.github.atengk.solid.ext.ai.guard;

import io.github.atengk.boot.milvus.properties.AtengMilvusProperties;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.ai.enums.AiVectorStoreMode;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtAiProdFailFastGuard} 生产环境四项启动硬守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtAiProdFailFastGuardTest {

    private static final String VALID_AES_32_KEY =
            Base64.getEncoder().encodeToString("AtengSolidAiAesKey2026ForProd#32".getBytes(StandardCharsets.UTF_8));

    @Test
    @DisplayName("prod 全部合规放行；非 prod 或扩展关闭直接跳过强校验")
    void shouldPassWhenCompliantOrNonProdOrDisabled() {
        SolidExtAiProperties prodProps = compliantProdProps();
        MockEnvironment prodEnv = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_AES_32_KEY);
        prodEnv.setActiveProfiles("prod");

        ExtAiProdFailFastGuard guard = new ExtAiProdFailFastGuard(
                prodProps, prodEnv, redisBeanFactory(), emptyProvider(), emptyProvider()
        );
        assertThatCode(guard::afterSingletonsInstantiated).doesNotThrowAnyException();

        // 非生产环境与关闭态跳过校验
        SolidExtAiProperties offProps = new SolidExtAiProperties();
        offProps.setEnabled(false);
        offProps.setAllowedInternalHosts(List.of("*"));
        assertThatCode(() -> new ExtAiProdFailFastGuard(
                offProps, prodEnv, new StaticListableBeanFactory(), emptyProvider(), emptyProvider()
        ).validate()).doesNotThrowAnyException();

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThatCode(() -> new ExtAiProdFailFastGuard(
                prodProps, devEnv, new StaticListableBeanFactory(), emptyProvider(), emptyProvider()
        ).validate()).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "   ", "${SOLID_CRYPTO_SECRET_KEY}", "YOUR_CRYPTO_SECRET_KEY",
            "change-me", "123456", "1234567890123456", "ateng-solid-dev-key", "short"
    })
    @DisplayName("prod 加密主密钥缺失、弱默认、含占位符或长度非法时阻断启动")
    void shouldFailOnWeakOrMissingCryptoKeyInProd(String invalidKey) {
        SolidExtAiProperties props = compliantProdProps();
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", invalidKey);
        env.setActiveProfiles("production");

        ExtAiProdFailFastGuard guard = new ExtAiProdFailFastGuard(
                props, env, redisBeanFactory(), emptyProvider(), emptyProvider()
        );
        assertThatThrownBy(guard::validate).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("prod 缺失 StringRedisTemplate 时阻断启动")
    void shouldFailWhenRedisMissingInProd() {
        SolidExtAiProperties props = compliantProdProps();
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_AES_32_KEY);
        env.setActiveProfiles("prod");

        ExtAiProdFailFastGuard guard = new ExtAiProdFailFastGuard(
                props, env, new StaticListableBeanFactory(), emptyProvider(), emptyProvider()
        );
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "${MILVUS_URI}", "http://127.0.0.1:19530", "http://localhost:19530"})
    @DisplayName("prod 启用 milvus 模式且服务地址空、占位或回环地址时阻断启动")
    void shouldFailWhenMilvusEndpointMissingOrLoopbackInProd(String badUri) {
        SolidExtAiProperties props = compliantProdProps();
        props.getVectorStore().setMode(AiVectorStoreMode.MILVUS);
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_AES_32_KEY)
                .withProperty("ateng.boot.milvus.uri", badUri);
        env.setActiveProfiles("prod");

        ExtAiProdFailFastGuard guard = new ExtAiProdFailFastGuard(
                props, env, redisBeanFactory(), emptyProvider(), emptyProvider()
        );
        assertThatThrownBy(guard::validate).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "*", "*.internal", "0.0.0.0/0", "::/0",
            "169.254.169.254", "169.254.0.0/16", "fd00:ec2::254", "metadata.google.internal"
    })
    @DisplayName("prod 内网白名单含通配符、全网段或云元数据黑名单时阻断启动")
    void shouldFailOnWildcardOrMetadataAllowlistInProd(String forbiddenEntry) {
        SolidExtAiProperties props = compliantProdProps();
        props.setAllowedInternalHosts(List.of(forbiddenEntry));
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_AES_32_KEY);
        env.setActiveProfiles("prod");

        ExtAiProdFailFastGuard guard = new ExtAiProdFailFastGuard(
                props, env, redisBeanFactory(), emptyProvider(), emptyProvider()
        );
        assertThatThrownBy(guard::validate).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("prod 启用 milvus 且提供合法远程地址时校验通过")
    void shouldPassWhenMilvusEndpointValidInProd() {
        SolidExtAiProperties props = compliantProdProps();
        props.getVectorStore().setMode(AiVectorStoreMode.MILVUS);
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_AES_32_KEY)
                .withProperty("ateng.boot.milvus.uri", "http://milvus-cluster.example.internal:19530");
        env.setActiveProfiles("prod");

        ExtAiProdFailFastGuard guard = new ExtAiProdFailFastGuard(
                props, env, redisBeanFactory(), emptyProvider(), emptyProvider()
        );
        assertThatCode(guard::validate).doesNotThrowAnyException();
    }

    private static SolidExtAiProperties compliantProdProps() {
        SolidExtAiProperties props = new SolidExtAiProperties();
        props.setEnabled(true);
        props.setAllowedInternalHosts(List.of("vllm-gateway.corp.internal"));
        return props;
    }

    private static StaticListableBeanFactory redisBeanFactory() {
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        return bf;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        return mock(ObjectProvider.class);
    }
}
