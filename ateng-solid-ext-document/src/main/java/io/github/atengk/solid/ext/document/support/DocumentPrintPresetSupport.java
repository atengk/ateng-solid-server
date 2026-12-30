package io.github.atengk.solid.ext.document.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.model.DocPrintPresetDTO;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Set;

/**
 * 模板级本机打印预设（{@link DocPrintPresetDTO}）强类型解析、白名单边界校验与 JSON 编解码支撑。
 *
 * @author Ateng
 * @since 2026-12-30
 */
public class DocumentPrintPresetSupport {

    /**
     * 允许的纸张规格白名单
     */
    public static final Set<String> ALLOWED_PAPER_SIZES = Set.of("A4", "A5", "LETTER", "THERMAL_80MM");

    /**
     * 允许的打印方向白名单
     */
    public static final Set<String> ALLOWED_ORIENTATIONS = Set.of("PORTRAIT", "LANDSCAPE");

    public static final String DEFAULT_PAPER_SIZE = "A4";
    public static final String DEFAULT_ORIENTATION = "PORTRAIT";
    public static final int DEFAULT_MARGIN_MM = 10;
    public static final int MIN_MARGIN_MM = 0;
    public static final int MAX_MARGIN_MM = 100;
    public static final int DEFAULT_COPIES = 1;
    public static final int MIN_COPIES = 1;
    public static final int MAX_COPIES = 99;
    public static final int MIN_MAX_PRINT_COUNT = 1;
    public static final int MAX_MAX_PRINT_COUNT = 10_000;

    private final ObjectMapper objectMapper;

    /**
     * 构造打印预设编解码与校验支撑组件。
     *
     * @param objectMapper Jackson 序列化器
     */
    public DocumentPrintPresetSupport(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    /**
     * 解析并严格校验可选的打印预设 JSON 字符串（空串/空白返回 {@code null}，非法抛 {@code 124023}）。
     *
     * @param rawJson 客户端提交的打印预设 JSON 字符串
     * @return 归一化后的打印预设对象，未传或空白时返回 {@code null}
     */
    public DocPrintPresetDTO parseAndNormalizeJson(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return null;
        }
        try {
            DocPrintPresetDTO parsed = objectMapper.readValue(rawJson.trim(), DocPrintPresetDTO.class);
            return validateAndNormalize(parsed);
        } catch (BusinessException ex) {
            throw ex;
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PRINT_PRESET_INVALID, "模板打印预设 JSON 解析失败", ex);
        }
    }

    /**
     * 严格校验并归一化强类型打印预设对象（空对象返回 {@code null}，任一字段越界抛 {@code 124023}）。
     *
     * @param input 原始打印预设 DTO
     * @return 归一化后的打印预设对象或 {@code null}
     */
    public DocPrintPresetDTO validateAndNormalize(DocPrintPresetDTO input) {
        if (input == null) {
            return null;
        }
        String paperSize = normalizeEnumField(
                input.getPaperSize(), DEFAULT_PAPER_SIZE, ALLOWED_PAPER_SIZES, "纸张规格"
        );
        String orientation = normalizeEnumField(
                input.getOrientation(), DEFAULT_ORIENTATION, ALLOWED_ORIENTATIONS, "打印方向"
        );
        int marginTop = normalizeRange(input.getMarginTopMm(), DEFAULT_MARGIN_MM, MIN_MARGIN_MM, MAX_MARGIN_MM, "上边距");
        int marginRight = normalizeRange(input.getMarginRightMm(), DEFAULT_MARGIN_MM, MIN_MARGIN_MM, MAX_MARGIN_MM, "右边距");
        int marginBottom = normalizeRange(input.getMarginBottomMm(), DEFAULT_MARGIN_MM, MIN_MARGIN_MM, MAX_MARGIN_MM, "下边距");
        int marginLeft = normalizeRange(input.getMarginLeftMm(), DEFAULT_MARGIN_MM, MIN_MARGIN_MM, MAX_MARGIN_MM, "左边距");
        int defaultCopies = normalizeRange(input.getDefaultCopies(), DEFAULT_COPIES, MIN_COPIES, MAX_COPIES, "默认打印份数");

        Integer maxPrintCount = input.getMaxPrintCount();
        if (maxPrintCount != null && (maxPrintCount < MIN_MAX_PRINT_COUNT || maxPrintCount > MAX_MAX_PRINT_COUNT)) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PRINT_PRESET_INVALID,
                    "打印份数上限须位于 " + MIN_MAX_PRINT_COUNT + " ~ " + MAX_MAX_PRINT_COUNT + " 之间"
            );
        }

        return DocPrintPresetDTO.builder()
                .paperSize(paperSize)
                .orientation(orientation)
                .marginTopMm(marginTop)
                .marginRightMm(marginRight)
                .marginBottomMm(marginBottom)
                .marginLeftMm(marginLeft)
                .defaultCopies(defaultCopies)
                .maxPrintCount(maxPrintCount)
                .build();
    }

    /**
     * 将归一化后的打印预设对象序列化为紧凑 JSON（空对象返回 {@code null}）。
     *
     * @param preset 打印预设对象
     * @return JSON 字符串或 {@code null}
     */
    public String serialize(DocPrintPresetDTO preset) {
        if (preset == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(preset);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PRINT_PRESET_INVALID, "序列化模板打印预设失败", ex);
        }
    }

    /**
     * 从数据库持久化列反序列化打印预设（存量为空或损坏时安全返回 {@code null}，避免影响历史台账读取）。
     *
     * @param rawJson 数据库 {@code print_preset_json} 值
     * @return 打印预设对象或 {@code null}
     */
    public DocPrintPresetDTO deserializeSafely(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return null;
        }
        try {
            DocPrintPresetDTO parsed = objectMapper.readValue(rawJson.trim(), DocPrintPresetDTO.class);
            return parsed != null ? validateAndNormalize(parsed) : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String normalizeEnumField(
            String rawValue,
            String defaultValue,
            Set<String> whitelist,
            String fieldName
    ) {
        String trimmed = DocumentContextSupport.trimToNull(rawValue);
        if (trimmed == null) {
            return defaultValue;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (!whitelist.contains(upper)) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PRINT_PRESET_INVALID,
                    "不支持的" + fieldName + ": " + trimmed
            );
        }
        return upper;
    }

    private static int normalizeRange(Integer value, int defaultValue, int min, int max, String fieldName) {
        int resolved = value != null ? value : defaultValue;
        if (resolved < min || resolved > max) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PRINT_PRESET_INVALID,
                    fieldName + "须位于 " + min + " ~ " + max + " 之间"
            );
        }
        return resolved;
    }
}
