package io.github.atengk.solid.ext.mall.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.mall.enums.MallSpecMode;
import io.github.atengk.solid.ext.mall.request.MallDetailBlockDTO;
import io.github.atengk.solid.ext.mall.request.MallSpecGroupDTO;
import io.github.atengk.solid.ext.mall.request.MallSpecValueDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 商品规格定义、轮播图、纯结构化详情图文块 JSON 编解码与安全校验协作者。
 * <p>
 * 强制校验 {@code detail_blocks_json} 仅为 {@code TEXT}/{@code IMAGE} 结构化块数组，严禁 HTML 标签与危险脚本协议落盘。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallProductJsonCodec {

    /**
     * 单规格默认展示文案
     */
    public static final String DEFAULT_SINGLE_SPEC_LABEL = "默认规格";

    private static final String EMPTY_JSON_ARRAY = "[]";
    private static final String BLOCK_TYPE_TEXT = "TEXT";
    private static final String BLOCK_TYPE_IMAGE = "IMAGE";
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<\\s*[a-zA-Z/!?][^>]*>");
    private static final Pattern JS_PROTOCOL_PATTERN = Pattern.compile("(?i)javascript\\s*:");
    private static final int MAX_TEXT_LENGTH = 2000;
    private static final int MAX_CAPTION_LENGTH = 200;

    private final MallMediaStorageHelper mediaStorageHelper;

    /**
     * 校验并编码 SPU 规格维度定义 JSON（单规格固定返回 {@code "[]"}）。
     *
     * @param mode   规格模式
     * @param groups 维度定义列表
     * @return 规范化 JSON 字符串
     */
    public String encodeSpecSchema(MallSpecMode mode, List<MallSpecGroupDTO> groups) {
        if (mode == MallSpecMode.SINGLE) {
            return EMPTY_JSON_ARRAY;
        }
        if (CollectionUtils.isEmpty(groups)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "多规格商品至少需要定义一个规格维度");
        }
        Set<String> seenGroupNames = new LinkedHashSet<>();
        List<MallSpecGroupDTO> normalized = new ArrayList<>(groups.size());
        for (MallSpecGroupDTO group : groups) {
            if (group == null || !StringUtils.hasText(group.getName())) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "规格维度名称不能为空");
            }
            String name = group.getName().trim();
            if (!seenGroupNames.add(name)) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "规格维度名称不能重复: " + name);
            }
            if (CollectionUtils.isEmpty(group.getValues())) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "规格维度可选值不能为空: " + name);
            }
            Set<String> uniqueValues = new LinkedHashSet<>();
            for (String rawVal : group.getValues()) {
                if (!StringUtils.hasText(rawVal)) {
                    throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "规格可选值不能为空: " + name);
                }
                uniqueValues.add(rawVal.trim());
            }
            normalized.add(new MallSpecGroupDTO(name, new ArrayList<>(uniqueValues)));
        }
        return JsonUtil.toJsonString(normalized);
    }

    /**
     * 反序列化 SPU 规格维度定义 JSON。
     *
     * @param json JSON 字符串
     * @return 维度列表（空或空串返回不可变空列表）
     */
    public List<MallSpecGroupDTO> decodeSpecSchema(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        List<MallSpecGroupDTO> parsed = JsonUtil.parseList(json, MallSpecGroupDTO.class);
        return parsed != null ? parsed : Collections.emptyList();
    }

    /**
     * 校验并编码商品轮播图数组 JSON（逐项拒绝临时预签名 URL 与非法路径）。
     *
     * @param tenantId  所属租户 ID
     * @param imageKeys 图片引用列表
     * @return 规范化 JSON 字符串
     */
    public String encodeSliderImages(Long tenantId, List<String> imageKeys) {
        if (CollectionUtils.isEmpty(imageKeys)) {
            return EMPTY_JSON_ARRAY;
        }
        List<String> normalized = new ArrayList<>(imageKeys.size());
        for (String key : imageKeys) {
            String valid = mediaStorageHelper.validatePersistablePublicMediaKey(tenantId, key, true, "商品轮播图");
            normalized.add(valid);
        }
        return JsonUtil.toJsonString(normalized);
    }

    /**
     * 反序列化字符串数组 JSON（轮播图等）。
     *
     * @param json JSON 字符串
     * @return 字符串列表
     */
    public List<String> decodeStringList(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        List<String> parsed = JsonUtil.parseList(json, String.class);
        return parsed != null ? parsed : Collections.emptyList();
    }

    /**
     * 校验并编码纯结构化详情图文块 JSON（仅允许 {@code TEXT}/{@code IMAGE}，严禁 HTML 标签）。
     *
     * @param tenantId 所属租户 ID
     * @param blocks   详情块列表
     * @return 规范化 JSON 字符串
     */
    public String encodeDetailBlocks(Long tenantId, List<MallDetailBlockDTO> blocks) {
        if (CollectionUtils.isEmpty(blocks)) {
            return EMPTY_JSON_ARRAY;
        }
        List<MallDetailBlockDTO> normalized = new ArrayList<>(blocks.size());
        for (MallDetailBlockDTO block : blocks) {
            if (block == null || !StringUtils.hasText(block.getType())) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "详情块类型仅支持 TEXT 或 IMAGE");
            }
            String type = block.getType().trim().toUpperCase(Locale.ROOT);
            if (BLOCK_TYPE_TEXT.equals(type)) {
                if (!StringUtils.hasText(block.getContent())) {
                    throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "TEXT 详情块内容不能为空");
                }
                String content = block.getContent().trim();
                if (content.length() > MAX_TEXT_LENGTH) {
                    throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "TEXT 详情块内容不能超过 2000 字");
                }
                assertNoHtml(content, "详情文本块");
                normalized.add(new MallDetailBlockDTO(BLOCK_TYPE_TEXT, content, null, null));
            } else if (BLOCK_TYPE_IMAGE.equals(type)) {
                String validKey = mediaStorageHelper.validatePersistablePublicMediaKey(
                        tenantId,
                        block.getImageUrl(),
                        true,
                        "详情图片块"
                );
                String caption = null;
                if (StringUtils.hasText(block.getCaption())) {
                    caption = block.getCaption().trim();
                    if (caption.length() > MAX_CAPTION_LENGTH) {
                        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "详情图片说明不能超过 200 字");
                    }
                    assertNoHtml(caption, "详情图片说明");
                }
                normalized.add(new MallDetailBlockDTO(BLOCK_TYPE_IMAGE, null, validKey, caption));
            } else {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "详情块类型仅支持 TEXT 或 IMAGE");
            }
        }
        return JsonUtil.toJsonString(normalized);
    }

    /**
     * 反序列化纯结构化详情图文块 JSON。
     *
     * @param json JSON 字符串
     * @return 详情块列表
     */
    public List<MallDetailBlockDTO> decodeDetailBlocks(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        List<MallDetailBlockDTO> parsed = JsonUtil.parseList(json, MallDetailBlockDTO.class);
        return parsed != null ? parsed : Collections.emptyList();
    }

    /**
     * 规范化单个 SKU 的规格展示文案、键值 JSON 与组合去重指纹。
     *
     * @param mode         SPU 规格模式
     * @param specValues   原始规格键值列表
     * @param rawSpecLabel 可选自定义文案
     * @return 规范化结果
     */
    public NormalizedSkuSpec normalizeSkuSpec(
            MallSpecMode mode,
            List<MallSpecValueDTO> specValues,
            String rawSpecLabel
    ) {
        if (mode == MallSpecMode.SINGLE) {
            return new NormalizedSkuSpec(DEFAULT_SINGLE_SPEC_LABEL, EMPTY_JSON_ARRAY, DEFAULT_SINGLE_SPEC_LABEL);
        }
        if (CollectionUtils.isEmpty(specValues)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "多规格 SKU 的规格键值不能为空");
        }
        Set<String> seenNames = new LinkedHashSet<>();
        List<MallSpecValueDTO> normalized = new ArrayList<>(specValues.size());
        for (MallSpecValueDTO item : specValues) {
            if (item == null || !StringUtils.hasText(item.getName()) || !StringUtils.hasText(item.getValue())) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "SKU 规格维度名和值不能为空");
            }
            String name = item.getName().trim();
            String value = item.getValue().trim();
            if (!seenNames.add(name)) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "同一 SKU 内规格维度不能重复: " + name);
            }
            normalized.add(new MallSpecValueDTO(name, value));
        }
        String label = StringUtils.hasText(rawSpecLabel)
                ? rawSpecLabel.trim()
                : normalized.stream().map(MallSpecValueDTO::getValue).collect(Collectors.joining(" / "));
        String fingerprint = normalized.stream()
                .map(v -> v.getName() + "=" + v.getValue())
                .sorted()
                .collect(Collectors.joining("|"));
        return new NormalizedSkuSpec(label, JsonUtil.toJsonString(normalized), fingerprint);
    }

    /**
     * 反序列化 SKU 规格键值 JSON。
     *
     * @param json JSON 字符串
     * @return 规格键值列表
     */
    public List<MallSpecValueDTO> decodeSpecValues(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        List<MallSpecValueDTO> parsed = JsonUtil.parseList(json, MallSpecValueDTO.class);
        return parsed != null ? parsed : Collections.emptyList();
    }

    /**
     * 校验纯文本内容不含 HTML 标签与 {@code javascript:} 协议。
     *
     * @param text       文本内容
     * @param fieldLabel 字段说明
     */
    public static void assertNoHtml(String text, String fieldLabel) {
        if (HTML_TAG_PATTERN.matcher(text).find() || JS_PROTOCOL_PATTERN.matcher(text).find()) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, fieldLabel + "严禁包含 HTML 标签或脚本");
        }
    }

    /**
     * 规范化后的 SKU 规格信息。
     *
     * @param specLabel      展示文案
     * @param specValuesJson 键值数组 JSON
     * @param fingerprint    组合去重指纹
     */
    public record NormalizedSkuSpec(String specLabel, String specValuesJson, String fingerprint) {
    }
}
