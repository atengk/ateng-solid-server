package io.github.atengk.solid.ext.member.storage.autoconfigure;

import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.storage.support.RedisReadOnlyMemberSmsOtpStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Cloud 微服务态（无 {@code ext-member-auth}）只读共享 Redis 短信验证码核销存储独立自动装配类。
 * <p>
 * 拆分为顶级 {@link AutoConfiguration} 并登记至 {@code AutoConfiguration.imports}，
 * 避免被宿主全包 {@code @ComponentScan} 提前作为普通 {@code @Configuration} 扫入而导致
 * {@code @ConditionalOnBean(StringRedisTemplate.class)} 在 Redis 自动装配前误判为 {@code false}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-26
 */
@Slf4j
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "io.github.atengk.boot.redis.autoconfigure.AtengRedisAutoConfiguration",
        "io.github.atengk.solid.ext.member.auth.autoconfigure.ExtMemberAuthAutoConfiguration"
})
@ConditionalOnProperty(prefix = "ateng.solid.ext.member", name = "enabled", havingValue = "true")
@ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
@ConditionalOnMissingClass("io.github.atengk.solid.ext.member.auth.autoconfigure.ExtMemberAuthAutoConfiguration")
public class ExtMemberStorageReadOnlyOtpAutoConfiguration {

    /**
     * 在容器存在 {@link StringRedisTemplate} 且未注册 {@link MemberSmsOtpStore} 时装配只读核销实现。
     *
     * @param stringRedisTemplate 共享 Redis 字符串模板
     * @return 只读短信验证码核销存储
     */
    @Bean
    @ConditionalOnBean(StringRedisTemplate.class)
    @ConditionalOnMissingBean(MemberSmsOtpStore.class)
    public MemberSmsOtpStore redisReadOnlyMemberSmsOtpStore(StringRedisTemplate stringRedisTemplate) {
        log.info("ext-member-storage 检测到 StringRedisTemplate 且未挂载 ext-member-auth，已激活只读共享 Redis 验证码核销存储 (RedisReadOnlyMemberSmsOtpStore)");
        return new RedisReadOnlyMemberSmsOtpStore(stringRedisTemplate);
    }
}
