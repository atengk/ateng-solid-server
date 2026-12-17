package io.github.atengk.solid.ext.i18n.loader;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.support.I18nCacheSyncSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 权威写端启动就绪后的动态多语言 L2 异步预热与竞态清除触发器。
 *
 * <p>当 {@code warmupOnStartup=true} 且存在可写 L2 时，异步将所有启用语种的平台基线与活跃租户桶写入 L2，
 * 随后广播一次全量失效以清除 {@code cloud-auth} 启动竞态期可能驻留的空 L1；无 Redis 时静默跳过。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtI18nWarmupRunner implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(ExtI18nWarmupRunner.class);

    private final SolidExtI18nProperties properties;
    private final ExtI18nLanguageMapper languageMapper;
    private final ExtI18nMessageMapper messageMapper;
    private final I18nCacheSyncSupport cacheSyncSupport;
    private final AtomicBoolean triggered = new AtomicBoolean(false);

    /**
     * 构建启动预热器。
     *
     * @param properties       多语言扩展配置属性
     * @param languageMapper   语种 Mapper
     * @param messageMapper    词条 Mapper
     * @param cacheSyncSupport 缓存同步支撑
     */
    public ExtI18nWarmupRunner(
            SolidExtI18nProperties properties,
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        this.properties = properties;
        this.languageMapper = languageMapper;
        this.messageMapper = messageMapper;
        this.cacheSyncSupport = cacheSyncSupport;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (properties == null || !properties.isWarmupOnStartup() || !cacheSyncSupport.isWritableL2Available()) {
            return;
        }
        if (!triggered.compareAndSet(false, true)) {
            return;
        }
        Thread warmupThread = new Thread(this::runWarmupSafely, "ext-i18n-warmup");
        warmupThread.setDaemon(true);
        warmupThread.start();
    }

    /**
     * 执行一次全量预热并广播失效（供异步线程或单元测试直接调用）。
     */
    public void runWarmupSafely() {
        try {
            List<String> enabledLocales = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectList(
                    Wrappers.<ExtI18nLanguage>lambdaQuery()
                            .select(ExtI18nLanguage::getLocaleCode)
                            .eq(ExtI18nLanguage::getStatus, CommonStatusEnum.NORMAL.getCode())
                            .orderByAsc(ExtI18nLanguage::getSort)
                            .orderByAsc(ExtI18nLanguage::getId)
            )).stream()
                    .map(ExtI18nLanguage::getLocaleCode)
                    .filter(StringUtils::hasText)
                    .toList();
            if (CollectionUtils.isEmpty(enabledLocales)) {
                return;
            }
            List<Long> activeTenantIds = TenantContextHolder.runWithoutTenant(messageMapper::selectDistinctActiveTenantIds);
            int buckets = cacheSyncSupport.warmupAndBroadcast(enabledLocales, activeTenantIds, null);
            log.info("ext-i18n 启动预热完成：{} 个启用语种，{} 个桶已填充 L2 并广播失效", enabledLocales.size(), buckets);
        } catch (Exception ex) {
            log.warn("ext-i18n 启动预热失败（不影响主服务启动，后续请求仍按需回源）: {}", ex.getMessage());
        }
    }
}
