package io.github.atengk.solid.ext.i18n.loader;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.i18n.core.DynamicMessageSource;
import io.github.atengk.boot.i18n.spi.I18nMessageLoader;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 基于数据库 {@code ext_i18n_language} 与 {@code ext_i18n_message} 的权威 {@link I18nMessageLoader} 实现。
 *
 * <p>仅加载启用语种与启用状态词条；无匹配或语种停用时统一返回空 Map，严禁返回 {@code null}。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class DbI18nMessageLoader implements I18nMessageLoader {

    private final ExtI18nLanguageMapper languageMapper;
    private final ExtI18nMessageMapper messageMapper;

    /**
     * 构建权威数据库词条加载器。
     *
     * @param languageMapper 语种 Mapper
     * @param messageMapper  词条 Mapper
     */
    public DbI18nMessageLoader(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper
    ) {
        this.languageMapper = languageMapper;
        this.messageMapper = messageMapper;
    }

    @Override
    public Map<String, String> loadMessages(String scope, Locale locale) {
        Long tenantId = parseTenantScope(scope);
        if (tenantId == null || locale == null) {
            return Collections.emptyMap();
        }
        String localeCode = DynamicMessageSource.toLocaleTag(locale);
        if (!StringUtils.hasText(localeCode)) {
            return Collections.emptyMap();
        }

        return TenantContextHolder.runWithoutTenant(() -> {
            ExtI18nLanguage language = languageMapper.selectOne(
                    Wrappers.<ExtI18nLanguage>lambdaQuery()
                            .select(ExtI18nLanguage::getId, ExtI18nLanguage::getStatus)
                            .eq(ExtI18nLanguage::getLocaleCode, localeCode)
            );
            if (language == null || !CommonStatusEnum.NORMAL.getCode().equals(language.getStatus())) {
                return Collections.emptyMap();
            }

            List<ExtI18nMessage> rows = messageMapper.selectList(
                    Wrappers.<ExtI18nMessage>lambdaQuery()
                            .select(ExtI18nMessage::getMessageKey, ExtI18nMessage::getMessageValue)
                            .eq(ExtI18nMessage::getTenantId, tenantId)
                            .eq(ExtI18nMessage::getLocaleCode, localeCode)
                            .eq(ExtI18nMessage::getStatus, CommonStatusEnum.NORMAL.getCode())
            );
            if (CollectionUtils.isEmpty(rows)) {
                return Collections.emptyMap();
            }
            Map<String, String> messages = new LinkedHashMap<>(rows.size());
            for (ExtI18nMessage row : rows) {
                if (row != null && StringUtils.hasText(row.getMessageKey()) && row.getMessageValue() != null) {
                    messages.put(row.getMessageKey(), row.getMessageValue());
                }
            }
            return messages.isEmpty() ? Collections.emptyMap() : messages;
        });
    }

    private static Long parseTenantScope(String scope) {
        if (!StringUtils.hasText(scope)) {
            return null;
        }
        try {
            long parsed = Long.parseLong(scope.trim());
            return parsed >= 0L ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
