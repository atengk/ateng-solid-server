package io.github.atengk.solid.ext.screen.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.common.spi.screen.ScreenCardType;
import io.github.atengk.solid.common.spi.screen.ScreenMetricDefinition;
import io.github.atengk.solid.ext.screen.enums.ExtScreenResultCode;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.schema.ScreenCanvasConfig;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetConfig;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetData;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetVisualConfig;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * {@code ScreenSchema v1} 强类型画布结构与安全校验器。
 * <p>
 * 强制校验 Schema 版本 {@code 1}、原始 JSON 体量上限、卡片数量上限、固定 24 列栅格几何边界、
 * 白名单指标与卡片形态兼容、采样周期下限、参数过滤校验，并彻底拒收裸图表 {@code option}、
 * JS 函数回调字符串与 HTML/XSS 危险载荷。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class ScreenSchemaValidator {

    private static final int SUPPORTED_SCHEMA_VERSION = 1;
    private static final int FIXED_GRID_COLUMNS = 24;
    private static final int MIN_CANVAS_WIDTH = 640;
    private static final int MAX_CANVAS_WIDTH = 7680;
    private static final int MIN_CANVAS_HEIGHT = 480;
    private static final int MAX_CANVAS_HEIGHT = 4320;
    private static final int MIN_ROW_HEIGHT = 20;
    private static final int MAX_ROW_HEIGHT = 200;
    private static final int MAX_GAP = 48;
    private static final int MAX_WIDGET_HEIGHT = 60;
    private static final int MAX_WIDGET_Y = 2000;

    private static final Set<String> ALLOWED_SCALE_MODES = Set.of("fit", "width", "fill");
    private static final Set<String> ALLOWED_THEMES = Set.of("ateng-screen-dark", "ateng-dark", "ateng-light");

    private static final Pattern SAFE_COLOR_PATTERN = Pattern.compile(
            "^(#[0-9a-fA-F]{3,8}|rgba?\\(\\s*[0-9]{1,3}(\\s*,\\s*[0-9]{1,3}){2}(\\s*,\\s*(0|1|0?\\.[0-9]+))?\\s*\\)|transparent)$"
    );
    private static final Pattern DANGEROUS_TEXT_PATTERN = Pattern.compile(
            "(?i)(<\\s*/?\\s*script\\b|<\\s*iframe\\b|<\\s*svg\\b|javascript\\s*:|\\bon[a-z]{2,20}\\s*=|=>|\\bfunction\\s*\\()"
    );

    private static final ObjectMapper SCHEMA_MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final SolidExtScreenProperties properties;
    private final ScreenMetricRegistry metricRegistry;

    /**
     * 构造画布 Schema 强校验器。
     *
     * @param properties     大屏扩展配置属性
     * @param metricRegistry 白名单指标注册表
     */
    public ScreenSchemaValidator(SolidExtScreenProperties properties, ScreenMetricRegistry metricRegistry) {
        this.properties = properties;
        this.metricRegistry = metricRegistry;
    }

    /**
     * 解析并强校验原始画布 JSON 字符串。
     *
     * @param rawJson          原始 Schema JSON 字符串
     * @param parseFailureCode 解析异常时使用的业务错误码（通常为 {@code SCREEN_SCHEMA_INVALID} 或 {@code SCREEN_IMPORT_INVALID}）
     * @return 归一化且校验通过的强类型画布模型
     */
    public ScreenSchema parseAndValidate(String rawJson, ExtScreenResultCode parseFailureCode) {
        if (!StringUtils.hasText(rawJson)) {
            throw new BusinessException(parseFailureCode, "大屏画布 JSON 不能为空");
        }
        assertByteLimit(rawJson);
        ScreenSchema parsed;
        try {
            parsed = SCHEMA_MAPPER.readValue(rawJson, ScreenSchema.class);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(parseFailureCode, "大屏画布 JSON 语法或字段格式不合法", ex);
        }
        return validateInternal(parsed);
    }

    /**
     * 解析存储库中可信或既有画布 JSON 字符串（仅当空白时回落空画布）。
     *
     * @param rawJson 持久化 Schema JSON
     * @return 强类型画布对象（为空时返回 {@code null}）
     */
    public ScreenSchema parseStoredNullable(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return null;
        }
        try {
            return SCHEMA_MAPPER.readValue(rawJson, ScreenSchema.class);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, "持久化大屏画布 JSON 解析失败", ex);
        }
    }

    /**
     * 校验已反序列化的强类型画布模型并返回标准化副本（过滤未声明指标参数并规范枚举大小写）。
     *
     * @param schema 待校验的画布模型
     * @return 校验并通过归一化后的画布模型
     */
    public ScreenSchema validate(ScreenSchema schema) {
        if (schema == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, "大屏画布配置不能为空");
        }
        String serialized = JsonUtil.toJsonString(schema);
        assertByteLimit(serialized);
        return validateInternal(schema);
    }

    /**
     * 将已校验的画布模型序列化为标准存储 JSON 字符串。
     *
     * @param validatedSchema 已校验通过的画布模型
     * @return 紧凑 JSON 字符串
     */
    public String serializeValidated(ScreenSchema validatedSchema) {
        String json = JsonUtil.toJsonString(validatedSchema);
        assertByteLimit(json);
        return json;
    }

    private void assertByteLimit(String json) {
        int byteLen = json.getBytes(StandardCharsets.UTF_8).length;
        int limit = properties.getMaxSchemaBytes();
        if (byteLen > limit) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "大屏画布 JSON 体积超出上限 (" + byteLen + " > " + limit + " bytes)"
            );
        }
    }

    private ScreenSchema validateInternal(ScreenSchema schema) {
        if (schema == null || !schema.getUnknownProperties().isEmpty()) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "画布顶层存在非法结构或未声明扩展键"
            );
        }
        if (schema.getVersion() == null || schema.getVersion() != SUPPORTED_SCHEMA_VERSION) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "仅支持 ScreenSchema v" + SUPPORTED_SCHEMA_VERSION
            );
        }

        ScreenCanvasConfig validatedCanvas = validateCanvas(schema.getCanvas());
        List<ScreenWidgetConfig> widgets = schema.getWidgets();
        if (widgets == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, "widgets 集合不能为空");
        }
        if (widgets.size() > properties.getMaxWidgetsPerScreen()) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "大屏卡片数量超出上限 (" + widgets.size() + " > " + properties.getMaxWidgetsPerScreen() + ")"
            );
        }

        Set<String> seenIds = new LinkedHashSet<>(widgets.size());
        List<ScreenWidgetConfig> normalizedWidgets = new ArrayList<>(widgets.size());
        for (ScreenWidgetConfig widget : widgets) {
            normalizedWidgets.add(validateWidget(widget, seenIds));
        }

        ScreenSchema normalized = new ScreenSchema();
        normalized.setVersion(SUPPORTED_SCHEMA_VERSION);
        normalized.setCanvas(validatedCanvas);
        normalized.setWidgets(normalizedWidgets);
        return normalized;
    }

    private static ScreenCanvasConfig validateCanvas(ScreenCanvasConfig canvas) {
        if (canvas == null || !canvas.getUnknownProperties().isEmpty()) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "画布配置缺失或包含非法未声明字段"
            );
        }
        validateIntRange(canvas.getWidth(), MIN_CANVAS_WIDTH, MAX_CANVAS_WIDTH, "canvas.width");
        validateIntRange(canvas.getHeight(), MIN_CANVAS_HEIGHT, MAX_CANVAS_HEIGHT, "canvas.height");
        if (canvas.getColumns() == null || canvas.getColumns() != FIXED_GRID_COLUMNS) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "画布栅格列数 columns 必须固定为 " + FIXED_GRID_COLUMNS
            );
        }
        validateIntRange(canvas.getRowHeight(), MIN_ROW_HEIGHT, MAX_ROW_HEIGHT, "canvas.rowHeight");
        validateIntRange(canvas.getGap(), 0, MAX_GAP, "canvas.gap");

        String scaleMode = normalizeAllowedEnum(canvas.getScaleMode(), ALLOWED_SCALE_MODES, "canvas.scaleMode");
        String theme = normalizeAllowedEnum(canvas.getTheme(), ALLOWED_THEMES, "canvas.theme");

        String backgroundColor = ScreenContextSupport.trimToNull(canvas.getBackgroundColor());
        if (backgroundColor != null) {
            assertSafeColor(backgroundColor, "canvas.backgroundColor");
        }
        String subtitle = validateSafeText(canvas.getSubtitle(), 200, "canvas.subtitle");

        ScreenCanvasConfig copy = new ScreenCanvasConfig();
        copy.setWidth(canvas.getWidth());
        copy.setHeight(canvas.getHeight());
        copy.setColumns(FIXED_GRID_COLUMNS);
        copy.setRowHeight(canvas.getRowHeight());
        copy.setGap(canvas.getGap());
        copy.setScaleMode(scaleMode);
        copy.setTheme(theme);
        copy.setBackgroundColor(backgroundColor != null ? backgroundColor : "#070b14");
        copy.setShowHeader(canvas.getShowHeader() == null ? Boolean.TRUE : canvas.getShowHeader());
        copy.setSubtitle(subtitle);
        return copy;
    }

    private ScreenWidgetConfig validateWidget(ScreenWidgetConfig widget, Set<String> seenIds) {
        if (widget == null || !widget.getUnknownProperties().isEmpty()) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "卡片节点缺失或包含非法未声明字段"
            );
        }
        String id = validateSafeText(widget.getId(), 64, "widget.id");
        if (id == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, "卡片 id 不能为空");
        }
        if (!seenIds.add(id)) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, "卡片 id 重复: " + id);
        }

        validateIntRange(widget.getX(), 0, FIXED_GRID_COLUMNS - 1, "widget.x");
        validateIntRange(widget.getY(), 0, MAX_WIDGET_Y, "widget.y");
        validateIntRange(widget.getW(), 1, FIXED_GRID_COLUMNS, "widget.w");
        validateIntRange(widget.getH(), 1, MAX_WIDGET_HEIGHT, "widget.h");
        if (widget.getX() + widget.getW() > FIXED_GRID_COLUMNS) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "卡片横向栅格越界 (x + w > 24): " + id
            );
        }
        if (widget.getMinW() != null) {
            validateIntRange(widget.getMinW(), 1, FIXED_GRID_COLUMNS, "widget.minW");
        }
        if (widget.getMinH() != null) {
            validateIntRange(widget.getMinH(), 1, MAX_WIDGET_HEIGHT, "widget.minH");
        }

        ScreenWidgetData validatedData = validateWidgetData(id, widget.getData());

        ScreenWidgetConfig copy = new ScreenWidgetConfig();
        copy.setId(id);
        copy.setX(widget.getX());
        copy.setY(widget.getY());
        copy.setW(widget.getW());
        copy.setH(widget.getH());
        copy.setMinW(widget.getMinW());
        copy.setMinH(widget.getMinH());
        copy.setLocked(Boolean.TRUE.equals(widget.getLocked()));
        copy.setData(validatedData);
        return copy;
    }

    private ScreenWidgetData validateWidgetData(String widgetId, ScreenWidgetData data) {
        if (data == null || !data.getUnknownProperties().isEmpty()) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "卡片 " + widgetId + " data 缺失或存在未声明扩展字段"
            );
        }
        String title = validateSafeText(data.getTitle(), 120, "widget.data.title");
        if (title == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, "卡片标题不能为空: " + widgetId);
        }

        ScreenWidgetVisualConfig validatedVisual = validateVisualConfig(widgetId, data.getVisualConfig());
        assertSafeRawParamsMap(data.getParams());

        String cardTypeRaw = ScreenContextSupport.trimToNull(data.getCardType());
        if (cardTypeRaw == null) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                    "卡片缺少视觉形态 cardType: " + widgetId
            );
        }
        ScreenCardType cardType;
        try {
            cardType = ScreenCardType.valueOf(cardTypeRaw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "不支持的卡片视觉形态 cardType: " + cardTypeRaw
            );
        }

        ScreenMetricDefinition def = metricRegistry.requireMetric(data.getMetricCode()).definition();
        if (!def.supportedCardTypes().contains(cardType)) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                    "指标 " + def.metricCode() + " 不支持卡片形态 " + cardTypeRaw
            );
        }

        int minInterval = Math.max(1, def.minIntervalSeconds());
        Integer interval = data.getRefreshIntervalSec();
        if (interval == null || interval < minInterval) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                    "指标 " + def.metricCode() + " 采样周期不得小于 " + minInterval + " 秒"
            );
        }

        Map<String, Object> sanitizedParams = metricRegistry.sanitizeAndValidateParams(def, data.getParams());

        ScreenWidgetData copy = new ScreenWidgetData();
        copy.setTitle(title);
        copy.setCardType(cardType.name().toLowerCase(Locale.ROOT));
        copy.setMetricCode(def.metricCode());
        copy.setParams(new LinkedHashMap<>(sanitizedParams));
        copy.setRefreshIntervalSec(interval);
        copy.setVisualConfig(validatedVisual);
        return copy;
    }

    private static ScreenWidgetVisualConfig validateVisualConfig(
            String widgetId,
            ScreenWidgetVisualConfig visual
    ) {
        if (visual == null) {
            return new ScreenWidgetVisualConfig();
        }
        if (!visual.getUnknownProperties().isEmpty()) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "卡片 " + widgetId + " visualConfig 包含禁止字段（禁止裸 option 或脚本回调）: "
                            + visual.getUnknownProperties()
            );
        }
        String unit = validateSafeText(visual.getUnit(), 32, "visualConfig.unit");
        if (visual.getDecimals() != null) {
            validateIntRange(visual.getDecimals(), 0, 6, "visualConfig.decimals");
        }
        String accentColor = ScreenContextSupport.trimToNull(visual.getAccentColor());
        if (accentColor != null) {
            assertSafeColor(accentColor, "visualConfig.accentColor");
        }
        List<String> sanitizedColors = null;
        if (!CollectionUtils.isEmpty(visual.getColors())) {
            if (visual.getColors().size() > 16) {
                throw new BusinessException(
                        ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                        "visualConfig.colors 调色盘颜色数量不得超过 16"
                );
            }
            sanitizedColors = new ArrayList<>(visual.getColors().size());
            for (String color : visual.getColors()) {
                String trimmed = ScreenContextSupport.trimToNull(color);
                if (trimmed == null) {
                    throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, "调色盘存在空颜色值");
                }
                assertSafeColor(trimmed, "visualConfig.colors");
                sanitizedColors.add(trimmed);
            }
        }
        if (visual.getMaxPoints() != null) {
            validateIntRange(visual.getMaxPoints(), 1, 500, "visualConfig.maxPoints");
        }
        if (visual.getTopN() != null) {
            validateIntRange(visual.getTopN(), 1, 50, "visualConfig.topN");
        }

        ScreenWidgetVisualConfig copy = new ScreenWidgetVisualConfig();
        copy.setUnit(unit);
        copy.setDecimals(visual.getDecimals());
        copy.setAccentColor(accentColor);
        copy.setColors(sanitizedColors);
        copy.setSmooth(visual.getSmooth());
        copy.setAreaStyle(visual.getAreaStyle());
        copy.setShowLegend(visual.getShowLegend());
        copy.setMaxPoints(visual.getMaxPoints());
        copy.setThresholdWarn(visual.getThresholdWarn());
        copy.setThresholdDanger(visual.getThresholdDanger());
        copy.setShowTrend(visual.getShowTrend());
        copy.setShowSubtitle(visual.getShowSubtitle());
        copy.setTopN(visual.getTopN());
        return copy;
    }

    private static void assertSafeRawParamsMap(Map<String, Object> params) {
        if (CollectionUtils.isEmpty(params)) {
            return;
        }
        for (Map.Entry<String, Object> entry : params.entrySet()) {
            Object val = entry.getValue();
            if (val instanceof String str && isDangerousText(str)) {
                throw new BusinessException(
                        ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                        "卡片参数包含危险脚本片段: " + entry.getKey()
                );
            }
        }
    }

    private static void validateIntRange(Integer value, int min, int max, String fieldName) {
        if (value == null || value < min || value > max) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    fieldName + " 数值越界（要求 [" + min + ", " + max + "]）"
            );
        }
    }

    private static String normalizeAllowedEnum(String value, Set<String> allowed, String fieldName) {
        String trimmed = ScreenContextSupport.trimToNull(value);
        if (trimmed == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, fieldName + " 不能为空");
        }
        String normalized = trimmed.toLowerCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    fieldName + " 不在允许值范围: " + trimmed
            );
        }
        return normalized;
    }

    private static void assertSafeColor(String color, String fieldName) {
        if (color.length() > 64 || isDangerousText(color) || !SAFE_COLOR_PATTERN.matcher(color).matches()) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    fieldName + " 颜色表达式不安全或格式非法: " + color
            );
        }
    }

    private static String validateSafeText(String raw, int maxLen, String fieldName) {
        String trimmed = ScreenContextSupport.trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        if (trimmed.length() > maxLen) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    fieldName + " 长度超出上限 " + maxLen
            );
        }
        if (trimmed.indexOf('<') >= 0 || trimmed.indexOf('>') >= 0 || isDangerousText(trimmed)) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    fieldName + " 包含禁止的 HTML 或脚本字符"
            );
        }
        return trimmed;
    }

    private static boolean isDangerousText(String text) {
        return text != null && DANGEROUS_TEXT_PATTERN.matcher(text).find();
    }
}
