package io.github.atengk.solid.ext.i18n.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.i18n.codec.I18nJsonCodec;
import io.github.atengk.solid.ext.i18n.codec.I18nJsonCodec.JsonFlattenResult;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.enums.I18nJsonExportFormat;
import io.github.atengk.solid.ext.i18n.enums.I18nMessageCategory;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.vo.I18nImportErrorVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link I18nMessageKeyValidator} 与 {@link I18nJsonCodec} 规则与安全防线单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class I18nMessageKeyValidatorAndJsonCodecTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final I18nJsonCodec jsonCodec = new I18nJsonCodec(objectMapper);

    @Test
    @DisplayName("词条键名格式、长度、原型污染段、5类命名空间前缀与译文校验")
    void shouldValidateKeysCategoriesAndValues() {
        SolidExtI18nProperties props = new SolidExtI18nProperties();

        assertThat(I18nMessageKeyValidator.validateStrict(" ui.login.title-1_a ", I18nMessageCategory.UI, "登录", props))
                .isEqualTo("ui.login.title-1_a");
        assertThat(I18nMessageKeyValidator.validateStrict("error.125001", I18nMessageCategory.ERROR, "Not Found", props))
                .isEqualTo("error.125001");
        assertThat(I18nMessageKeyValidator.validateStrict("menu.64000.title", I18nMessageCategory.MENU, "多语言管理", props))
                .isEqualTo("menu.64000.title");
        assertThat(I18nMessageKeyValidator.validateStrict("dict.sys_user_gender.0", I18nMessageCategory.DICT, "男", props))
                .isEqualTo("dict.sys_user_gender.0");
        assertThat(I18nMessageKeyValidator.validateStrict("enum.CommonStatusEnum.NORMAL", I18nMessageCategory.ENUM, "正常", props))
                .isEqualTo("enum.CommonStatusEnum.NORMAL");

        // 非法首尾点、连续点、非法字符、超长均抛 125009
        for (String badKey : new String[]{"", " ", ".ui.a", "ui.a.", "ui..a", "ui.$bad", "a".repeat(192)}) {
            assertThatThrownBy(() -> I18nMessageKeyValidator.validateStrict(badKey, I18nMessageCategory.UI, "值", props))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ExtI18nResultCode.INVALID_MESSAGE_KEY.getCode());
        }

        // 原型污染高危段（不区分大小写）均抛 125009
        for (String protoKey : new String[]{"__proto__.x", "ui.__PROTO__.pollute", "ui.Constructor.name", "ui.prototype.fn"}) {
            assertThatThrownBy(() -> I18nMessageKeyValidator.validateStrict(protoKey, I18nMessageCategory.UI, "值", props))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ExtI18nResultCode.INVALID_MESSAGE_KEY.getCode());
        }

        // 5 类命名空间前缀不匹配均抛 125010
        assertThatThrownBy(() -> I18nMessageKeyValidator.validateStrict("error.400", I18nMessageCategory.UI, "Bad", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH.getCode());
        assertThatThrownBy(() -> I18nMessageKeyValidator.validateStrict("ui.err", I18nMessageCategory.ERROR, "Bad", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH.getCode());
        assertThatThrownBy(() -> I18nMessageKeyValidator.validateStrict("ui.menu", I18nMessageCategory.MENU, "Bad", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH.getCode());
        assertThatThrownBy(() -> I18nMessageKeyValidator.validateStrict("ui.dict", I18nMessageCategory.DICT, "Bad", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH.getCode());
        assertThatThrownBy(() -> I18nMessageKeyValidator.validateStrict("ui.enum", I18nMessageCategory.ENUM, "Bad", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH.getCode());

        // 空译文与超长译文抛 125015
        assertThatThrownBy(() -> I18nMessageKeyValidator.validateStrict("ui.ok", I18nMessageCategory.UI, "   ", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD.getCode());
        assertThatThrownBy(() -> I18nMessageKeyValidator.validateStrict("ui.ok", I18nMessageCategory.UI, "v".repeat(4001), props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD.getCode());
    }

    @Test
    @DisplayName("JSON 语言包平铺与嵌套混合展平及安全大小/深度/条数限流")
    void shouldFlattenMixedJsonAndEnforceSecurityLimits() {
        SolidExtI18nProperties props = new SolidExtI18nProperties();
        String json = """
                {
                  "ui.login.title": "Sign In",
                  "ui": {
                    "login": {
                      "submit": "Submit"
                    }
                  }
                }
                """;
        JsonFlattenResult result = jsonCodec.parseAndFlatten(
                json.getBytes(StandardCharsets.UTF_8), I18nMessageCategory.UI, props
        );
        assertThat(result.hasErrors()).isFalse();
        assertThat(result.totalCount()).isEqualTo(2);
        assertThat(result.entries()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "ui.login.title", "Sign In",
                "ui.login.submit", "Submit"
        ));

        // 体积超限 -> 125014
        SolidExtI18nProperties tinyBytes = new SolidExtI18nProperties();
        tinyBytes.setMaxJsonImportBytes(16L);
        assertThatThrownBy(() -> jsonCodec.parseAndFlatten(
                "{\"ui.a\":\"long enough text\"}".getBytes(StandardCharsets.UTF_8),
                I18nMessageCategory.UI, tinyBytes))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED.getCode());

        // 嵌套深度 > 10 -> 125014
        StringBuilder deep = new StringBuilder();
        for (int i = 1; i <= 11; i++) {
            deep.append("{\"n").append(i).append("\":");
        }
        deep.append("\"leaf\"");
        deep.append("}".repeat(11));
        assertThatThrownBy(() -> jsonCodec.parseAndFlatten(
                deep.toString().getBytes(StandardCharsets.UTF_8), I18nMessageCategory.UI, props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED.getCode());

        // 条数超限 -> 125014
        SolidExtI18nProperties smallRows = new SolidExtI18nProperties();
        smallRows.setMaxImportRows(2);
        String threeRows = "{\"ui.a\":\"1\",\"ui.b\":\"2\",\"ui.c\":\"3\"}";
        assertThatThrownBy(() -> jsonCodec.parseAndFlatten(
                threeRows.getBytes(StandardCharsets.UTF_8), I18nMessageCategory.UI, smallRows))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED.getCode());

        // 根节点非法或空对象 -> 125015
        assertThatThrownBy(() -> jsonCodec.parseAndFlatten("[1,2]".getBytes(StandardCharsets.UTF_8), I18nMessageCategory.UI, props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD.getCode());
        assertThatThrownBy(() -> jsonCodec.parseAndFlatten("{}".getBytes(StandardCharsets.UTF_8), I18nMessageCategory.UI, props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD.getCode());
    }

    @Test
    @DisplayName("JSON 整批原子拦截非文本标量、原型污染、分类越界及展平重复键且返回空 entries")
    void shouldCollectAllErrorsAtomicallyWithoutPartialEntries() {
        SolidExtI18nProperties props = new SolidExtI18nProperties();
        String invalidJson = """
                {
                  "ui.valid": "Valid",
                  "ui": {
                    "valid": "Duplicate From Nested",
                    "arr": ["a", "b"],
                    "num": 42,
                    "flag": true,
                    "nil": null,
                    "blank": "   ",
                    "emptyObj": {}
                  },
                  "__proto__": {
                    "x": "bad"
                  },
                  "error.wrong": "Wrong Category"
                }
                """;
        JsonFlattenResult result = jsonCodec.parseAndFlatten(
                invalidJson.getBytes(StandardCharsets.UTF_8), I18nMessageCategory.UI, props
        );
        assertThat(result.hasErrors()).isTrue();
        assertThat(result.entries()).isEmpty();
        assertThat(result.errors()).extracting(I18nImportErrorVO::getKeyPath)
                .contains("ui.valid", "ui.arr", "ui.num", "ui.flag", "ui.nil", "ui.blank", "ui.emptyObj", "__proto__", "error.wrong");
        assertThat(result.errors()).extracting(I18nImportErrorVO::getErrorCode)
                .contains(
                        ExtI18nResultCode.INVALID_IMPORT_PAYLOAD.getCode(),
                        ExtI18nResultCode.INVALID_MESSAGE_KEY.getCode(),
                        ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH.getCode()
                );
    }

    @Test
    @DisplayName("JSON FLAT 与 NESTED 双模导出序列化及前后缀冲突防御")
    void shouldEncodeFlatAndNestedJsonAndRejectPrefixConflicts() throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("ui.login.title", "Sign In");
        entries.put("ui.login.submit", "Submit");

        byte[] flatBytes = jsonCodec.encodeToBytes(entries, I18nJsonExportFormat.FLAT);
        JsonNode flatTree = objectMapper.readTree(flatBytes);
        assertThat(flatTree.get("ui.login.title").asText()).isEqualTo("Sign In");
        assertThat(flatTree.has("ui")).isFalse();

        byte[] nestedBytes = jsonCodec.encodeToBytes(entries, I18nJsonExportFormat.NESTED);
        JsonNode nestedTree = objectMapper.readTree(nestedBytes);
        assertThat(nestedTree.path("ui").path("login").path("title").asText()).isEqualTo("Sign In");
        assertThat(nestedTree.path("ui").path("login").path("submit").asText()).isEqualTo("Submit");

        // 前后缀冲突在 NESTED 模式下抛 125015，FLAT 模式可正常导出
        Map<String, String> conflict = new LinkedHashMap<>();
        conflict.put("ui.a", "Short");
        conflict.put("ui.a.b", "Nested");
        assertThat(objectMapper.readTree(jsonCodec.encodeToBytes(conflict, I18nJsonExportFormat.FLAT)).size()).isEqualTo(2);
        assertThatThrownBy(() -> jsonCodec.encodeToBytes(conflict, I18nJsonExportFormat.NESTED))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD.getCode());
    }
}
