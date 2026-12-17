package io.github.atengk.solid.ext.document.support;

import com.deepoove.poi.config.Configure;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.document.pdf.PdfTemplate;
import io.github.atengk.boot.document.pdf.model.PdfFormFieldDescriptor;
import io.github.atengk.boot.document.properties.DocumentProperties;
import io.github.atengk.boot.document.properties.DocumentWordProperties;
import io.github.atengk.boot.document.word.WordTemplate;
import io.github.atengk.solid.common.spi.document.DocumentTemplateType;
import io.github.atengk.solid.ext.document.enums.DocumentFieldRenderKind;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.model.DocTemplateFieldSchema;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 文档模板变量逆向抽取、覆写合并、防 SSRF 校验与 JSON 编解码工具（强制禁用 SpringEL）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class DocumentFieldSchemaSupport {

    private static final TypeReference<List<DocTemplateFieldSchema>> SCHEMA_LIST_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;
    private final WordTemplate wordTemplate;
    private final PdfTemplate pdfTemplate;

    /**
     * 构造文档模板 Schema 解析器（确保内嵌安全 Word 引擎永久关闭 SpringEL）。
     *
     * @param objectMapper         Jackson 序列化器
     * @param wordTemplateProvider 可选注入底座 Word 引擎
     * @param pdfTemplateProvider  可选注入底座 PDF 引擎
     */
    public DocumentFieldSchemaSupport(
            ObjectMapper objectMapper,
            ObjectProvider<WordTemplate> wordTemplateProvider,
            ObjectProvider<PdfTemplate> pdfTemplateProvider
    ) {
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        WordTemplate injectedWord = wordTemplateProvider != null ? wordTemplateProvider.getIfAvailable() : null;
        this.wordTemplate = injectedWord != null ? injectedWord : createSafeWordTemplate();
        PdfTemplate injectedPdf = pdfTemplateProvider != null ? pdfTemplateProvider.getIfAvailable() : null;
        this.pdfTemplate = injectedPdf != null ? injectedPdf : PdfTemplate.of();
    }

    /**
     * 构造强制关闭 SpringEL 并开启 OOXML Zip 炸弹防线的默认 Word 模板引擎。
     *
     * @return 安全配置后的 {@link WordTemplate}
     */
    public WordTemplate getWordTemplate() {
        return wordTemplate;
    }

    /**
     * 在强制禁用 SpringEL 的前提下，从上传模板文件中逆向抽取去重保序变量列表。
     *
     * @param templateType 模板类型
     * @param bytes        模板源文件字节数组
     * @return 提取到的初始变量元数据集合
     */
    public List<DocTemplateFieldSchema> extractFields(DocumentTemplateType templateType, byte[] bytes) {
        if (templateType == DocumentTemplateType.WORD_DOCX) {
            return extractWordVariables(bytes);
        }
        return extractPdfFormFields(bytes);
    }

    /**
     * 覆写模板文件时按变量名称保留历史管理员配置的标签、渲染策略、必填、默认值与示例值。
     *
     * @param existing  旧版本 Schema 列表
     * @param extracted 新文件逆向抽取的 Schema 列表
     * @return 合并后的 Schema 列表
     */
    public List<DocTemplateFieldSchema> mergeOnOverwrite(
            List<DocTemplateFieldSchema> existing,
            List<DocTemplateFieldSchema> extracted
    ) {
        if (CollectionUtils.isEmpty(extracted)) {
            return Collections.emptyList();
        }
        Map<String, DocTemplateFieldSchema> existingByName = new LinkedHashMap<>();
        if (!CollectionUtils.isEmpty(existing)) {
            for (DocTemplateFieldSchema item : existing) {
                if (item != null && StringUtils.hasText(item.getName())) {
                    existingByName.put(item.getName().trim(), item);
                }
            }
        }
        List<DocTemplateFieldSchema> merged = new ArrayList<>(extracted.size());
        for (DocTemplateFieldSchema fresh : extracted) {
            DocTemplateFieldSchema old = existingByName.get(fresh.getName());
            if (old == null) {
                merged.add(fresh);
                continue;
            }
            merged.add(DocTemplateFieldSchema.builder()
                    .name(fresh.getName())
                    .label(StringUtils.hasText(old.getLabel()) ? old.getLabel() : fresh.getLabel())
                    .renderKind(old.getRenderKind() != null ? old.getRenderKind() : fresh.getRenderKind())
                    .required(old.getRequired() != null ? old.getRequired() : fresh.getRequired())
                    .defaultValue(old.getDefaultValue() != null ? old.getDefaultValue() : fresh.getDefaultValue())
                    .exampleValue(old.getExampleValue() != null ? old.getExampleValue() : fresh.getExampleValue())
                    .childFields(!CollectionUtils.isEmpty(old.getChildFields())
                            ? old.getChildFields()
                            : fresh.getChildFields())
                    .build());
        }
        return merged;
    }

    /**
     * 校验并归一化管理员保存的变量元数据配置（拦截重名、PDF 非法渲染类型及外部 URL 防 SSRF）。
     *
     * @param templateType 模板类型
     * @param input        输入变量元数据列表
     * @return 规范化后的变量元数据列表
     */
    public List<DocTemplateFieldSchema> validateAndNormalizeSchema(
            DocumentTemplateType templateType,
            List<DocTemplateFieldSchema> input
    ) {
        if (CollectionUtils.isEmpty(input)) {
            return Collections.emptyList();
        }
        Set<String> seenNames = new LinkedHashSet<>();
        List<DocTemplateFieldSchema> result = new ArrayList<>(input.size());
        for (DocTemplateFieldSchema item : input) {
            if (item == null || !StringUtils.hasText(item.getName())) {
                throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID, "变量名称不能为空");
            }
            String name = item.getName().trim();
            if (!seenNames.add(name)) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID,
                        "模板变量名称存在重复: " + name
                );
            }
            DocumentFieldRenderKind kind = item.getRenderKind() != null
                    ? item.getRenderKind()
                    : DocumentFieldRenderKind.TEXT;
            if (templateType == DocumentTemplateType.PDF_FORM && kind != DocumentFieldRenderKind.TEXT) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID,
                        "PDF 表单字段 " + name + " 仅允许 TEXT 渲染类型"
                );
            }
            String defaultVal = DocumentContextSupport.trimToNull(item.getDefaultValue());
            String exampleVal = DocumentContextSupport.trimToNull(item.getExampleValue());
            if (kind == DocumentFieldRenderKind.IMAGE || kind == DocumentFieldRenderKind.FLOATING_SEAL) {
                assertNoExternalUrl(name, defaultVal);
                assertNoExternalUrl(name, exampleVal);
            }
            List<DocTemplateFieldSchema> normalizedChildren = normalizeChildFields(item.getChildFields());
            result.add(DocTemplateFieldSchema.builder()
                    .name(name)
                    .label(StringUtils.hasText(item.getLabel()) ? item.getLabel().trim() : name)
                    .renderKind(kind)
                    .required(Boolean.TRUE.equals(item.getRequired()))
                    .defaultValue(defaultVal)
                    .exampleValue(exampleVal)
                    .childFields(normalizedChildren)
                    .build());
        }
        return result;
    }

    /**
     * 将变量元数据列表序列化为紧凑 JSON 数组字符串。
     *
     * @param fields 变量元数据列表
     * @return JSON 数组字符串
     */
    public String serializeSchema(List<DocTemplateFieldSchema> fields) {
        List<DocTemplateFieldSchema> safeList = CollectionUtils.isEmpty(fields) ? Collections.emptyList() : fields;
        try {
            return objectMapper.writeValueAsString(safeList);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID, "序列化模板变量结构失败", ex);
        }
    }

    /**
     * 反序列化变量元数据 JSON 字符串。
     *
     * @param json JSON 字符串
     * @return 变量元数据列表（空时返回不可变空集合）
     */
    public List<DocTemplateFieldSchema> deserializeSchema(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            List<DocTemplateFieldSchema> parsed = objectMapper.readValue(json, SCHEMA_LIST_TYPE);
            return parsed != null ? parsed : Collections.emptyList();
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID, "解析模板变量结构失败", ex);
        }
    }

    private List<DocTemplateFieldSchema> extractWordVariables(byte[] bytes) {
        // 显式关闭 SpringEL，防止任何恶意模板占位符表达式在解析/编译阶段触发求值
        Configure safeConfigure = wordTemplate.configureBuilder(false).build();
        List<String> rawNames;
        try {
            rawNames = wordTemplate.listVariableNames(new ByteArrayInputStream(bytes), safeConfigure);
        } catch (Exception ex) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "解析 Word 模板变量失败或触发安全拦截",
                    ex
            );
        }
        if (CollectionUtils.isEmpty(rawNames)) {
            return Collections.emptyList();
        }
        Set<String> deduped = new LinkedHashSet<>();
        List<DocTemplateFieldSchema> schemas = new ArrayList<>(rawNames.size());
        for (String rawName : rawNames) {
            if (!StringUtils.hasText(rawName)) {
                continue;
            }
            String cleanName = rawName.trim();
            if (!deduped.add(cleanName)) {
                continue;
            }
            schemas.add(DocTemplateFieldSchema.builder()
                    .name(cleanName)
                    .label(cleanName)
                    .renderKind(DocumentFieldRenderKind.TEXT)
                    .required(Boolean.FALSE)
                    .childFields(Collections.emptyList())
                    .build());
        }
        return schemas;
    }

    private List<DocTemplateFieldSchema> extractPdfFormFields(byte[] bytes) {
        List<PdfFormFieldDescriptor> descriptors;
        try {
            descriptors = pdfTemplate.listFormFields(bytes);
        } catch (Exception ex) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "读取 PDF 表单 AcroForm 字段失败",
                    ex
            );
        }
        if (CollectionUtils.isEmpty(descriptors)) {
            return Collections.emptyList();
        }
        Set<String> deduped = new LinkedHashSet<>();
        List<DocTemplateFieldSchema> schemas = new ArrayList<>(descriptors.size());
        for (PdfFormFieldDescriptor desc : descriptors) {
            if (desc == null) {
                continue;
            }
            String name = StringUtils.hasText(desc.getFullyQualifiedName())
                    ? desc.getFullyQualifiedName().trim()
                    : DocumentContextSupport.trimToNull(desc.getName());
            if (name == null || !deduped.add(name)) {
                continue;
            }
            schemas.add(DocTemplateFieldSchema.builder()
                    .name(name)
                    .label(name)
                    .renderKind(DocumentFieldRenderKind.TEXT)
                    .required(desc.isRequired())
                    .defaultValue(DocumentContextSupport.trimToNull(desc.getDefaultValue()))
                    .exampleValue(DocumentContextSupport.trimToNull(desc.getValue()))
                    .childFields(Collections.emptyList())
                    .build());
        }
        return schemas;
    }

    private static List<DocTemplateFieldSchema> normalizeChildFields(List<DocTemplateFieldSchema> children) {
        if (CollectionUtils.isEmpty(children)) {
            return Collections.emptyList();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<DocTemplateFieldSchema> normalized = new ArrayList<>(children.size());
        for (DocTemplateFieldSchema child : children) {
            if (child == null || !StringUtils.hasText(child.getName())) {
                throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID, "子字段名称不能为空");
            }
            String name = child.getName().trim();
            if (!seen.add(name)) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID,
                        "子字段名称存在重复: " + name
                );
            }
            DocumentFieldRenderKind childKind = child.getRenderKind() != null
                    ? child.getRenderKind()
                    : DocumentFieldRenderKind.TEXT;
            String defaultVal = DocumentContextSupport.trimToNull(child.getDefaultValue());
            String exampleVal = DocumentContextSupport.trimToNull(child.getExampleValue());
            if (childKind == DocumentFieldRenderKind.IMAGE || childKind == DocumentFieldRenderKind.FLOATING_SEAL) {
                assertNoExternalUrl(name, defaultVal);
                assertNoExternalUrl(name, exampleVal);
            }
            normalized.add(DocTemplateFieldSchema.builder()
                    .name(name)
                    .label(StringUtils.hasText(child.getLabel()) ? child.getLabel().trim() : name)
                    .renderKind(childKind)
                    .required(Boolean.TRUE.equals(child.getRequired()))
                    .defaultValue(defaultVal)
                    .exampleValue(exampleVal)
                    .childFields(Collections.emptyList())
                    .build());
        }
        return normalized;
    }

    private static void assertNoExternalUrl(String fieldName, String value) {
        if (value == null) {
            return;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.contains("http://") || lower.contains("https://")) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID,
                    "图片/印章字段 " + fieldName + " 禁止传入外部 HTTP/HTTPS URL，仅允许绑定受权视觉印章 ID"
            );
        }
    }

    private static WordTemplate createSafeWordTemplate() {
        DocumentProperties props = new DocumentProperties();
        DocumentWordProperties wordProps = new DocumentWordProperties();
        wordProps.setSpringElEnabled(false);
        wordProps.setSpringElStrict(false);
        wordProps.setMinInflateRatio(DocumentSecurityGuard.MIN_DOCX_INFLATE_RATIO);
        wordProps.setMaxEntrySize(DataSize.ofMegabytes(50));
        wordProps.setMaxEntryCount(DocumentSecurityGuard.MAX_DOCX_ENTRY_COUNT);
        props.setWord(wordProps);
        return WordTemplate.of(props);
    }
}
