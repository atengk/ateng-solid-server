package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.core.util.TemplateRenderUtil;
import io.github.atengk.boot.notification.model.CardButtonOrientation;
import io.github.atengk.boot.notification.model.CardButtonType;
import io.github.atengk.boot.notification.model.CardColor;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.entity.ExtMessageTemplate;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.enums.MessageContentType;
import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import io.github.atengk.solid.ext.message.model.MessageTemplateVariableSchema;
import io.github.atengk.solid.ext.message.request.MessageTemplatePreviewRequest;
import io.github.atengk.solid.ext.message.vo.MessageTemplateDetailVO;
import io.github.atengk.solid.ext.message.vo.MessageTemplateOptionVO;
import io.github.atengk.solid.ext.message.vo.MessageTemplatePageItemVO;
import io.github.atengk.solid.ext.message.vo.MessageTemplatePreviewVO;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 消息模板体裁适配、变量 Schema 校验、占位符防注入扫描与分通道权威预览引擎。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public class MessageTemplateRenderEngine {

    /**
     * 模板编码正则（小写字母/数字开头，允许下划线与短横线，最长 64）
     */
    public static final Pattern TEMPLATE_CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,63}$");

    /**
     * 扁平模板变量键名交集正则（兼容 {@link TemplateRenderUtil} 与前端变量编辑器）
     */
    public static final Pattern VARIABLE_KEY_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    private static final Pattern PLACEHOLDER_ANY_PATTERN = Pattern.compile("\\$\\{[^}]*}");
    private static final Pattern ROBOT_PLAIN_MENTION_PATTERN = Pattern.compile("(?<![a-zA-Z0-9._%+-])@(?=\\S)");

    /**
     * 校验并归一化模板唯一编码。
     *
     * @param rawCode 原始模板编码
     * @return 规范化模板编码
     */
    public String validateAndNormalizeTemplateCode(String rawCode) {
        String code = MessageContextSupport.trimToNull(rawCode);
        if (code == null || !TEMPLATE_CODE_PATTERN.matcher(code).matches()) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    "模板编码仅允许小写字母、数字、下划线或短横线，且长度在 1 ~ 64 之间"
            );
        }
        return code;
    }

    /**
     * 校验通道类型、正文体裁、标题必填约束、变量 Schema 契约及模板占位符防注入合规性。
     *
     * @param channelType     适用通道类型
     * @param rawContentType  正文体裁编码
     * @param titleTemplate   标题/主题模板
     * @param contentTemplate 正文模板
     * @param variableSchema  声明变量列表
     * @param cardConfig      交互卡片配置（{@code CARD} 体裁可用）
     * @return 校验并归一化后的模板结构载体
     */
    public ValidatedTemplateSpec validateAndNormalizeTemplate(
            MessageChannelType channelType,
            String rawContentType,
            String titleTemplate,
            String contentTemplate,
            List<MessageTemplateVariableSchema> variableSchema,
            MessageCardConfig cardConfig
    ) {
        if (channelType == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID, "通道类型不能为空");
        }
        MessageContentType contentType = MessageContentType.fromCode(rawContentType);
        if (contentType == null) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID,
                    "不支持的正文体裁: " + rawContentType
            );
        }
        validateChannelContentTypeCombo(channelType, contentType);

        String normalizedTitle = MessageContextSupport.trimToNull(titleTemplate);
        String normalizedContent = contentTemplate != null ? contentTemplate.trim() : null;
        if (!StringUtils.hasText(normalizedContent)) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID, "正文模板内容不能为空");
        }
        if ((channelType == MessageChannelType.EMAIL || contentType == MessageContentType.CARD)
                && normalizedTitle == null) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID,
                    channelType == MessageChannelType.EMAIL ? "邮件模板必须填写主题模板" : "交互卡片模板必须填写主标题"
            );
        }

        List<MessageTemplateVariableSchema> normalizedSchema = normalizeVariableSchema(variableSchema);
        MessageCardConfig normalizedCard = contentType == MessageContentType.CARD
                ? normalizeAndValidateCardConfig(cardConfig)
                : null;

        // 1. 提取全部文本与卡片动作 URL 中引用的占位符，阻断 '.' 反射路径、'$!{}' 及非法变量名
        Set<String> referencedVars = collectReferencedVariables(normalizedTitle, normalizedContent, normalizedCard);
        Set<String> declaredKeys = new LinkedHashSet<>();
        for (MessageTemplateVariableSchema item : normalizedSchema) {
            declaredKeys.add(item.getKey());
        }

        for (String ref : referencedVars) {
            if (!declaredKeys.contains(ref)) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID,
                        "模板引用了未在变量 Schema 中声明的占位符: ${" + ref + "}"
                );
            }
        }

        return new ValidatedTemplateSpec(
                contentType,
                normalizedTitle,
                normalizedContent,
                normalizedSchema,
                normalizedCard
        );
    }

    /**
     * 唯一后端权威模板预览入口：校验模板体裁与占位符后，按 {@code 显式入参 > exampleValue > defaultValue > KEEP} 解析并执行分通道安全转义。
     *
     * @param request 权威预览请求
     * @return 预览渲染结果视图
     */
    public MessageTemplatePreviewVO preview(MessageTemplatePreviewRequest request) {
        if (request == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID, "预览请求不能为空");
        }
        MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(request.getChannelType());
        ValidatedTemplateSpec spec = validateAndNormalizeTemplate(
                channelType,
                request.getContentType(),
                request.getTitleTemplate(),
                request.getContentTemplate(),
                request.getVariableSchema(),
                request.getCardConfig()
        );

        Map<String, MessageTemplateVariableSchema> schemaMap = indexSchemaByKey(spec.variableSchema());
        Set<String> referencedVars = collectReferencedVariables(
                spec.titleTemplate(), spec.contentTemplate(), spec.cardConfig());

        Map<String, String> explicitVars = request.getVariables() != null ? request.getVariables() : Collections.emptyMap();
        Map<String, String> resolvedVars = new LinkedHashMap<>();
        List<String> missingVariables = new ArrayList<>();

        for (String varKey : referencedVars) {
            MessageTemplateVariableSchema schema = schemaMap.get(varKey);
            String candidate = resolvePreviewVariableValue(explicitVars.get(varKey), schema);
            if (candidate != null) {
                resolvedVars.put(varKey, candidate);
            } else {
                missingVariables.add(varKey);
            }
        }

        RenderedPayload rendered = renderInternal(
                channelType,
                spec.contentType(),
                spec.titleTemplate(),
                spec.contentTemplate(),
                spec.cardConfig(),
                resolvedVars,
                TemplateRenderUtil.MissingVariableStrategy.KEEP
        );

        return MessageTemplatePreviewVO.builder()
                .renderedSubject(rendered.renderedSubject())
                .renderedContent(rendered.renderedContent())
                .renderedCard(rendered.renderedCard())
                .missingVariables(Collections.unmodifiableList(missingVariables))
                .build();
    }

    /**
     * 严格模式模板渲染入口（供正式投递引擎调用：缺失必填变量与未覆盖占位符或 CRLF 注入立即抛出 {@code 118014}）。
     *
     * @param channelType     适用通道类型
     * @param contentType     正文体裁
     * @param titleTemplate   标题/主题模板
     * @param contentTemplate 正文模板
     * @param cardConfig      卡片配置
     * @param schemaList      变量 Schema 列表
     * @param rawVariables    调用方传入变量字典
     * @return 严格渲染结果
     */
    public RenderedPayload renderStrict(
            MessageChannelType channelType,
            MessageContentType contentType,
            String titleTemplate,
            String contentTemplate,
            MessageCardConfig cardConfig,
            List<MessageTemplateVariableSchema> schemaList,
            Map<String, String> rawVariables
    ) {
        Map<String, String> inputVars = rawVariables != null ? rawVariables : Collections.emptyMap();
        Map<String, String> effectiveVars = new LinkedHashMap<>(inputVars);

        // 1. 先按 Schema 回退 defaultValue（仅当调用方未传或为 null 时生效）并强校验 required=true 变量
        if (!CollectionUtils.isEmpty(schemaList)) {
            for (MessageTemplateVariableSchema schema : schemaList) {
                if (schema == null || !StringUtils.hasText(schema.getKey())) {
                    continue;
                }
                String key = schema.getKey();
                String currentVal = effectiveVars.get(key);
                if (currentVal == null && StringUtils.hasText(schema.getDefaultValue())) {
                    effectiveVars.put(key, schema.getDefaultValue());
                } else if (Boolean.TRUE.equals(schema.getRequired()) && !StringUtils.hasText(effectiveVars.get(key))) {
                    throw new BusinessException(
                            ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_MISSING,
                            "缺少模板必填变量: " + key
                    );
                }
            }
        }

        // 2. 执行严格模式防注入渲染
        return renderInternal(
                channelType,
                contentType,
                titleTemplate,
                contentTemplate,
                cardConfig,
                effectiveVars,
                TemplateRenderUtil.MissingVariableStrategy.STRICT
        );
    }

    /**
     * 按声明顺序提取 SMS 模板参数名称列表（对齐 {@code SmsChannel#templateParamOrders} 位置参数厂商）。
     *
     * @param schemaList 变量声明 Schema 列表
     * @return 有序参数键名列表
     */
    public List<String> extractSmsParamOrder(List<MessageTemplateVariableSchema> schemaList) {
        if (CollectionUtils.isEmpty(schemaList)) {
            return Collections.emptyList();
        }
        List<String> keys = new ArrayList<>(schemaList.size());
        for (MessageTemplateVariableSchema item : schemaList) {
            if (item != null && StringUtils.hasText(item.getKey())) {
                keys.add(item.getKey().trim());
            }
        }
        return Collections.unmodifiableList(keys);
    }

    /**
     * 反序列化变量声明 Schema JSON 数组；空值返回不可变空列表。
     *
     * @param json Schema JSON
     * @return Schema 列表
     */
    public List<MessageTemplateVariableSchema> deserializeVariableSchema(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        List<MessageTemplateVariableSchema> parsed = JsonUtil.parseList(json, MessageTemplateVariableSchema.class);
        return parsed != null ? parsed : Collections.emptyList();
    }

    /**
     * 序列化变量声明 Schema 列表为 JSON。
     *
     * @param schema Schema 列表
     * @return JSON 字符串或 {@code null}
     */
    public String serializeVariableSchema(List<MessageTemplateVariableSchema> schema) {
        if (CollectionUtils.isEmpty(schema)) {
            return null;
        }
        return JsonUtil.toJsonString(schema);
    }

    /**
     * 反序列化交互卡片扩展配置 JSON；空值返回 {@code null}。
     *
     * @param json 卡片配置 JSON
     * @return 卡片配置对象或 {@code null}
     */
    public MessageCardConfig deserializeCardConfig(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        return JsonUtil.parseObject(json, MessageCardConfig.class);
    }

    /**
     * 序列化交互卡片扩展配置为 JSON。
     *
     * @param cardConfig 卡片配置
     * @return JSON 字符串或 {@code null}
     */
    public String serializeCardConfig(MessageCardConfig cardConfig) {
        if (cardConfig == null) {
            return null;
        }
        return JsonUtil.toJsonString(cardConfig);
    }

    /**
     * 转换模板实体为列表项视图对象。
     *
     * @param entity 模板实体
     * @return 列表项 VO
     */
    public MessageTemplatePageItemVO toPageItemVO(ExtMessageTemplate entity) {
        MessageTemplatePageItemVO vo = new MessageTemplatePageItemVO();
        vo.setId(entity.getId());
        vo.setTenantId(entity.getTenantId());
        vo.setTemplateName(entity.getTemplateName());
        vo.setTemplateCode(entity.getTemplateCode());
        vo.setChannelType(entity.getChannelType());
        vo.setChannelId(entity.getChannelId());
        vo.setContentType(entity.getContentType());
        vo.setProviderTemplateId(entity.getProviderTemplateId());
        vo.setAllowMentionAll(entity.getAllowMentionAll());
        vo.setPlatformShared(entity.getPlatformShared());
        vo.setStatus(entity.getStatus());
        vo.setRemark(entity.getRemark());
        vo.setVersion(entity.getVersion());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    /**
     * 转换模板实体为详情视图对象。
     *
     * @param entity 模板实体
     * @return 详情 VO
     */
    public MessageTemplateDetailVO toDetailVO(ExtMessageTemplate entity) {
        MessageTemplateDetailVO vo = new MessageTemplateDetailVO();
        vo.setId(entity.getId());
        vo.setTenantId(entity.getTenantId());
        vo.setTemplateName(entity.getTemplateName());
        vo.setTemplateCode(entity.getTemplateCode());
        vo.setChannelType(entity.getChannelType());
        vo.setChannelId(entity.getChannelId());
        vo.setContentType(entity.getContentType());
        vo.setProviderTemplateId(entity.getProviderTemplateId());
        vo.setTitleTemplate(entity.getTitleTemplate());
        vo.setContentTemplate(entity.getContentTemplate());
        vo.setVariableSchema(deserializeVariableSchema(entity.getVariableSchemaJson()));
        vo.setCardConfig(deserializeCardConfig(entity.getCardConfigJson()));
        vo.setAllowMentionAll(entity.getAllowMentionAll());
        vo.setPlatformShared(entity.getPlatformShared());
        vo.setStatus(entity.getStatus());
        vo.setRemark(entity.getRemark());
        vo.setVersion(entity.getVersion());
        vo.setCreateBy(entity.getCreateBy());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateBy(entity.getUpdateBy());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    /**
     * 转换模板实体为下拉选项视图对象。
     *
     * @param entity 模板实体
     * @return 下拉选项 VO
     */
    public MessageTemplateOptionVO toOptionVO(ExtMessageTemplate entity) {
        return MessageTemplateOptionVO.builder()
                .id(entity.getId())
                .templateName(entity.getTemplateName())
                .templateCode(entity.getTemplateCode())
                .channelType(entity.getChannelType())
                .channelId(entity.getChannelId())
                .contentType(entity.getContentType())
                .providerTemplateId(entity.getProviderTemplateId())
                .allowMentionAll(entity.getAllowMentionAll())
                .variableSchema(deserializeVariableSchema(entity.getVariableSchemaJson()))
                .build();
    }

    private RenderedPayload renderInternal(
            MessageChannelType channelType,
            MessageContentType contentType,
            String titleTemplate,
            String contentTemplate,
            MessageCardConfig cardConfig,
            Map<String, String> variables,
            TemplateRenderUtil.MissingVariableStrategy missingStrategy
    ) {
        String renderedSubject = null;
        if (StringUtils.hasText(titleTemplate)) {
            TemplateRenderUtil.RenderOptions titleOptions = resolveTitleRenderOptions(
                    channelType, contentType, missingStrategy);
            Map<String, String> titleVars = resolveVariablesForMode(channelType, contentType, true, variables);
            renderedSubject = renderSafely(titleTemplate, titleVars, titleOptions);
        }

        TemplateRenderUtil.RenderOptions bodyOptions = resolveBodyRenderOptions(
                channelType, contentType, missingStrategy);
        Map<String, String> bodyVars = resolveVariablesForMode(channelType, contentType, false, variables);
        String renderedContent = renderSafely(contentTemplate, bodyVars, bodyOptions);

        MessageCardConfig renderedCard = null;
        if (contentType == MessageContentType.CARD && cardConfig != null) {
            TemplateRenderUtil.RenderOptions textOpts = TemplateRenderUtil.RenderOptions.builder()
                    .channelEscapeMode(TemplateRenderUtil.ChannelEscapeMode.PLAIN_TEXT)
                    .missingVariableStrategy(missingStrategy)
                    .build();
            renderedCard = renderCardConfig(cardConfig, variables, textOpts);
        }

        return new RenderedPayload(renderedSubject, renderedContent, renderedCard);
    }

    private MessageCardConfig renderCardConfig(
            MessageCardConfig src,
            Map<String, String> vars,
            TemplateRenderUtil.RenderOptions textOpts
    ) {
        MessageCardConfig.MessageCardConfigBuilder builder = MessageCardConfig.builder()
                .headerColor(src.getHeaderColor())
                .btnOrientation(src.getBtnOrientation())
                .singleActionText(src.getSingleActionText() != null
                        ? renderSafely(src.getSingleActionText(), vars, textOpts)
                        : null)
                .singleActionUrl(src.getSingleActionUrl() != null
                        ? validateRenderedActionUrl(renderSafely(src.getSingleActionUrl(), vars, textOpts))
                        : null)
                .mainImageUrl(src.getMainImageUrl() != null
                        ? validateRenderedActionUrl(renderSafely(src.getMainImageUrl(), vars, textOpts))
                        : null);

        List<MessageCardConfig.CardButtonItem> renderedButtons = new ArrayList<>();
        if (!CollectionUtils.isEmpty(src.getButtons())) {
            for (MessageCardConfig.CardButtonItem btn : src.getButtons()) {
                if (btn == null) {
                    continue;
                }
                renderedButtons.add(MessageCardConfig.CardButtonItem.builder()
                        .text(btn.getText() != null ? renderSafely(btn.getText(), vars, textOpts) : null)
                        .url(btn.getUrl() != null ? validateRenderedActionUrl(renderSafely(btn.getUrl(), vars, textOpts)) : null)
                        .type(btn.getType())
                        .build());
            }
        }
        builder.buttons(renderedButtons);
        return builder.build();
    }

    private static String renderSafely(
            String template,
            Map<String, String> variables,
            TemplateRenderUtil.RenderOptions options
    ) {
        try {
            return TemplateRenderUtil.render(template, variables, options);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_MISSING, ex.getMessage(), ex);
        }
    }

    private static TemplateRenderUtil.RenderOptions resolveTitleRenderOptions(
            MessageChannelType channelType,
            MessageContentType contentType,
            TemplateRenderUtil.MissingVariableStrategy missingStrategy
    ) {
        if (channelType == MessageChannelType.EMAIL) {
            return TemplateRenderUtil.RenderOptions.builder()
                    .channelEscapeMode(TemplateRenderUtil.ChannelEscapeMode.EMAIL_HEADER)
                    .missingVariableStrategy(missingStrategy)
                    .rejectEmailHeaderCrlf(true)
                    .build();
        }
        if (MessageContextSupport.isRobotChannel(channelType)
                && (contentType == MessageContentType.MARKDOWN || contentType == MessageContentType.CARD)) {
            return TemplateRenderUtil.RenderOptions.builder()
                    .channelEscapeMode(TemplateRenderUtil.ChannelEscapeMode.MARKDOWN)
                    .missingVariableStrategy(missingStrategy)
                    .escapeMarkdownMentions(true)
                    .sanitizeMarkdownDangerousProtocols(true)
                    .build();
        }
        return TemplateRenderUtil.RenderOptions.builder()
                .channelEscapeMode(TemplateRenderUtil.ChannelEscapeMode.PLAIN_TEXT)
                .missingVariableStrategy(missingStrategy)
                .build();
    }

    private static TemplateRenderUtil.RenderOptions resolveBodyRenderOptions(
            MessageChannelType channelType,
            MessageContentType contentType,
            TemplateRenderUtil.MissingVariableStrategy missingStrategy
    ) {
        if (channelType == MessageChannelType.SMS) {
            return TemplateRenderUtil.RenderOptions.builder()
                    .channelEscapeMode(TemplateRenderUtil.ChannelEscapeMode.SMS)
                    .missingVariableStrategy(missingStrategy)
                    .escapeSmsSignatureBrackets(true)
                    .stripSmsControlNewlines(true)
                    .build();
        }
        if (channelType == MessageChannelType.EMAIL) {
            TemplateRenderUtil.ChannelEscapeMode mode = contentType == MessageContentType.HTML
                    ? TemplateRenderUtil.ChannelEscapeMode.HTML
                    : TemplateRenderUtil.ChannelEscapeMode.PLAIN_TEXT;
            return TemplateRenderUtil.RenderOptions.builder()
                    .channelEscapeMode(mode)
                    .missingVariableStrategy(missingStrategy)
                    .build();
        }
        if (contentType == MessageContentType.MARKDOWN || contentType == MessageContentType.CARD) {
            return TemplateRenderUtil.RenderOptions.builder()
                    .channelEscapeMode(TemplateRenderUtil.ChannelEscapeMode.MARKDOWN)
                    .missingVariableStrategy(missingStrategy)
                    .escapeMarkdownMentions(true)
                    .sanitizeMarkdownDangerousProtocols(true)
                    .build();
        }
        return TemplateRenderUtil.RenderOptions.builder()
                .channelEscapeMode(TemplateRenderUtil.ChannelEscapeMode.PLAIN_TEXT)
                .missingVariableStrategy(missingStrategy)
                .build();
    }

    private static Map<String, String> resolveVariablesForMode(
            MessageChannelType channelType,
            MessageContentType contentType,
            boolean isTitle,
            Map<String, String> source
    ) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        // 群机器人 TEXT体裁 额外中和变量中的 @all / @user（在 @ 后插入零宽空格，防变量注入全员提及）
        boolean neutralizeRobotTextMentions = !isTitle
                && MessageContextSupport.isRobotChannel(channelType)
                && contentType == MessageContentType.TEXT;
        if (!neutralizeRobotTextMentions) {
            return source;
        }
        Map<String, String> neutralized = new LinkedHashMap<>(source.size());
        source.forEach((k, v) -> neutralized.put(k, neutralizeRobotMentions(v)));
        return neutralized;
    }

    private static String neutralizeRobotMentions(String raw) {
        if (raw == null || raw.indexOf('@') < 0) {
            return raw;
        }
        return ROBOT_PLAIN_MENTION_PATTERN.matcher(raw).replaceAll("@\u200B");
    }

    private static void validateChannelContentTypeCombo(
            MessageChannelType channelType,
            MessageContentType contentType
    ) {
        boolean valid = switch (channelType) {
            case SMS -> contentType == MessageContentType.TEXT;
            case EMAIL -> contentType == MessageContentType.TEXT || contentType == MessageContentType.HTML;
            case WECOM, DINGTALK, FEISHU -> contentType == MessageContentType.TEXT
                    || contentType == MessageContentType.MARKDOWN
                    || contentType == MessageContentType.CARD;
        };
        if (!valid) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID,
                    "通道类型 " + channelType.name() + " 不支持正文体裁 " + contentType.name()
            );
        }
    }

    private static List<MessageTemplateVariableSchema> normalizeVariableSchema(
            List<MessageTemplateVariableSchema> rawSchema
    ) {
        if (CollectionUtils.isEmpty(rawSchema)) {
            return Collections.emptyList();
        }
        List<MessageTemplateVariableSchema> result = new ArrayList<>(rawSchema.size());
        Set<String> seenKeys = new LinkedHashSet<>();
        for (MessageTemplateVariableSchema item : rawSchema) {
            if (item == null) {
                continue;
            }
            String key = MessageContextSupport.trimToNull(item.getKey());
            if (key == null || !VARIABLE_KEY_PATTERN.matcher(key).matches()) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID,
                        "变量声明键名非法（仅允许字母/下划线开头，含字母/数字/下划线）: " + item.getKey()
                );
            }
            if (!seenKeys.add(key)) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID,
                        "存在重复的变量声明键名: " + key
                );
            }
            result.add(MessageTemplateVariableSchema.builder()
                    .key(key)
                    .label(MessageContextSupport.trimToNull(item.getLabel()))
                    .required(item.getRequired() == null || item.getRequired())
                    .defaultValue(item.getDefaultValue())
                    .exampleValue(item.getExampleValue())
                    .build());
        }
        return Collections.unmodifiableList(result);
    }

    private static MessageCardConfig normalizeAndValidateCardConfig(MessageCardConfig raw) {
        if (raw == null) {
            return MessageCardConfig.builder().build();
        }
        String headerColor = normalizeEnumName(raw.getHeaderColor(), CardColor.class, "BLUE", "headerColor");
        String btnOrientation = normalizeEnumName(
                raw.getBtnOrientation(), CardButtonOrientation.class, "VERTICAL", "btnOrientation");

        String singleActionText = MessageContextSupport.trimToNull(raw.getSingleActionText());
        String singleActionUrl = validateTemplateActionUrl(raw.getSingleActionUrl(), "singleActionUrl");
        String mainImageUrl = validateTemplateActionUrl(raw.getMainImageUrl(), "mainImageUrl");

        List<MessageCardConfig.CardButtonItem> normalizedButtons = new ArrayList<>();
        if (!CollectionUtils.isEmpty(raw.getButtons())) {
            for (MessageCardConfig.CardButtonItem btn : raw.getButtons()) {
                if (btn == null) {
                    continue;
                }
                String text = MessageContextSupport.trimToNull(btn.getText());
                String url = validateTemplateActionUrl(btn.getUrl(), "button.url");
                if (text == null || url == null) {
                    throw new BusinessException(
                            ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID,
                            "卡片交互按钮的文案与跳转链接均不能为空"
                    );
                }
                String type = normalizeEnumName(btn.getType(), CardButtonType.class, "DEFAULT", "button.type");
                normalizedButtons.add(MessageCardConfig.CardButtonItem.builder()
                        .text(text)
                        .url(url)
                        .type(type)
                        .build());
            }
        }

        return MessageCardConfig.builder()
                .headerColor(headerColor)
                .btnOrientation(btnOrientation)
                .singleActionText(singleActionText)
                .singleActionUrl(singleActionUrl)
                .mainImageUrl(mainImageUrl)
                .buttons(normalizedButtons)
                .build();
    }

    private static <E extends Enum<E>> String normalizeEnumName(
            String raw,
            Class<E> enumType,
            String defaultName,
            String fieldName
    ) {
        String trimmed = MessageContextSupport.trimToNull(raw);
        if (trimmed == null) {
            return defaultName;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        for (E constant : enumType.getEnumConstants()) {
            if (constant.name().equals(upper)) {
                return constant.name();
            }
        }
        throw new BusinessException(
                ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID,
                "卡片字段 " + fieldName + " 取值不合法: " + trimmed
        );
    }

    private static String validateTemplateActionUrl(String rawUrl, String fieldName) {
        String url = MessageContextSupport.trimToNull(rawUrl);
        if (url == null) {
            return null;
        }
        String placeholderReplaced = PLACEHOLDER_ANY_PATTERN.matcher(url).replaceAll("placeholder");
        String lower = placeholderReplaced.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID,
                    "卡片链接字段 " + fieldName + " 仅允许 http:// 或 https:// 协议"
            );
        }
        return url;
    }

    private static String validateRenderedActionUrl(String renderedUrl) {
        String trimmed = MessageContextSupport.trimToNull(renderedUrl);
        if (trimmed == null) {
            return null;
        }
        if (trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\n') >= 0 || trimmed.indexOf('\0') >= 0) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_MISSING, "卡片跳转链接含非法控制字符");
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID,
                    "渲染后卡片跳转链接仅允许 http:// 或 https:// 协议"
            );
        }
        return trimmed;
    }

    private static Set<String> collectReferencedVariables(
            String titleTemplate,
            String contentTemplate,
            MessageCardConfig cardConfig
    ) {
        Set<String> vars = new LinkedHashSet<>();
        extractStrictVariablesInto(titleTemplate, vars);
        extractStrictVariablesInto(contentTemplate, vars);
        if (cardConfig != null) {
            extractStrictVariablesInto(cardConfig.getSingleActionText(), vars);
            extractStrictVariablesInto(cardConfig.getSingleActionUrl(), vars);
            extractStrictVariablesInto(cardConfig.getMainImageUrl(), vars);
            if (!CollectionUtils.isEmpty(cardConfig.getButtons())) {
                for (MessageCardConfig.CardButtonItem btn : cardConfig.getButtons()) {
                    if (btn != null) {
                        extractStrictVariablesInto(btn.getText(), vars);
                        extractStrictVariablesInto(btn.getUrl(), vars);
                    }
                }
            }
        }
        return Collections.unmodifiableSet(vars);
    }

    private static void extractStrictVariablesInto(String template, Set<String> target) {
        if (!StringUtils.hasText(template)) {
            return;
        }
        Set<String> extracted;
        try {
            extracted = TemplateRenderUtil.extractVariables(template);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID, ex.getMessage(), ex);
        }
        for (String name : extracted) {
            if (!VARIABLE_KEY_PATTERN.matcher(name).matches()) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID,
                        "模板占位符命名不符合安全规范（仅允许 ^[A-Za-z_][A-Za-z0-9_]*$）: ${" + name + "}"
                );
            }
            target.add(name);
        }
    }

    private static Map<String, MessageTemplateVariableSchema> indexSchemaByKey(
            List<MessageTemplateVariableSchema> schemaList
    ) {
        if (CollectionUtils.isEmpty(schemaList)) {
            return Collections.emptyMap();
        }
        Map<String, MessageTemplateVariableSchema> map = new LinkedHashMap<>(schemaList.size());
        for (MessageTemplateVariableSchema item : schemaList) {
            if (item != null && StringUtils.hasText(item.getKey())) {
                map.put(item.getKey(), item);
            }
        }
        return map;
    }

    private static String resolvePreviewVariableValue(String explicitValue, MessageTemplateVariableSchema schema) {
        if (StringUtils.hasText(explicitValue)) {
            return explicitValue;
        }
        if (schema != null && StringUtils.hasText(schema.getExampleValue())) {
            return schema.getExampleValue();
        }
        if (schema != null && StringUtils.hasText(schema.getDefaultValue())) {
            return schema.getDefaultValue();
        }
        return null;
    }

    /**
     * 经过校验并归一化的模板配置载体。
     *
     * @param contentType     正文体裁枚举
     * @param titleTemplate   归一化标题模板
     * @param contentTemplate 归一化正文模板
     * @param variableSchema  归一化变量 Schema 列表
     * @param cardConfig      归一化交互卡片配置
     */
    public record ValidatedTemplateSpec(
            MessageContentType contentType,
            String titleTemplate,
            String contentTemplate,
            List<MessageTemplateVariableSchema> variableSchema,
            MessageCardConfig cardConfig
    ) {
    }

    /**
     * 模板渲染后结构化结果。
     *
     * @param renderedSubject 渲染后标题或邮件主题
     * @param renderedContent 渲染后正文内容
     * @param renderedCard    渲染后卡片结构
     */
    public record RenderedPayload(
            String renderedSubject,
            String renderedContent,
            MessageCardConfig renderedCard
    ) {
    }
}
