package io.github.atengk.solid.ext.desktop.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.desktop.result.ExtDesktopResultCode;
import org.springframework.util.StringUtils;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 标准 SemVer 2.0 语义版本号解析与比较支持工具（严格杜绝按字符串字典序比较导致 {@code 1.10.0 < 1.2.0} 缺陷）。
 * <p>
 * 支持格式 {@code MAJOR.MINOR.PATCH} 及可选预发布后缀 {@code -prerelease}（遵循 SemVer 2.0 优先级规则：
 * 正式版高于同主次补丁号的预发布版；预发布纯数字段按数值比较且低于含字母段）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
public final class DesktopSemVerSupport {

    /**
     * 规范 SemVer 2.0 匹配正则（数字段禁止非零前导零，可选 {@code -[0-9A-Za-z.-]+} 预发布段）
     */
    private static final Pattern SEMVER_PATTERN = Pattern.compile(
            "^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?$"
    );

    private static final Pattern NUMERIC_ONLY_PATTERN = Pattern.compile("^\\d+$");
    private static final int MAX_VERSION_LENGTH = 32;

    private DesktopSemVerSupport() {
    }

    /**
     * 校验并解析 SemVer 2.0 版本字符串，格式非法时抛出业务异常 {@code 129002}。
     *
     * @param rawVersion 原始版本字符串（不允许带 {@code v} 前缀或构建元数据）
     * @param fieldLabel 字段中文提示名（用于精准错误消息）
     * @return 解析后的不可变语义版本对象
     */
    public static SemVer parseRequired(String rawVersion, String fieldLabel) {
        if (!StringUtils.hasText(rawVersion)) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, fieldLabel + "不能为空");
        }
        String trimmed = rawVersion.trim();
        if (trimmed.length() > MAX_VERSION_LENGTH) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    fieldLabel + "长度不能超过 " + MAX_VERSION_LENGTH
            );
        }
        Matcher matcher = SEMVER_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    fieldLabel + "必须符合标准 SemVer 2.0 格式（如 1.2.0 或 1.2.0-beta.1）"
            );
        }
        int major;
        int minor;
        int patch;
        try {
            major = Integer.parseInt(matcher.group(1));
            minor = Integer.parseInt(matcher.group(2));
            patch = Integer.parseInt(matcher.group(3));
        } catch (NumberFormatException ex) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    fieldLabel + "版本号数值超出范围",
                    ex
            );
        }
        String prereleaseRaw = matcher.group(4);
        List<String> prereleaseIds = List.of();
        if (prereleaseRaw != null) {
            String[] parts = prereleaseRaw.split("\\.");
            for (String part : parts) {
                if (NUMERIC_ONLY_PATTERN.matcher(part).matches() && part.length() > 1 && part.startsWith("0")) {
                    throw new BusinessException(
                            ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                            fieldLabel + "预发布数字标识符不允许包含前导零"
                    );
                }
            }
            prereleaseIds = Arrays.asList(parts);
        }
        return new SemVer(trimmed, major, minor, patch, prereleaseIds);
    }

    /**
     * 校验可选 SemVer 2.0 版本字符串（空白返回 {@code null}）。
     *
     * @param rawVersion 原始可选版本字符串
     * @param fieldLabel 字段中文提示名
     * @return 解析后的版本对象或 {@code null}
     */
    public static SemVer parseOptional(String rawVersion, String fieldLabel) {
        if (!StringUtils.hasText(rawVersion)) {
            return null;
        }
        return parseRequired(rawVersion, fieldLabel);
    }

    /**
     * 比较两个已通过校验的 SemVer 2.0 版本字符串大小。
     *
     * @param left  左侧版本
     * @param right 右侧版本
     * @return 小于返回负值、相等返回 {@code 0}、大于返回正值
     */
    public static int compare(String left, String right) {
        return parseRequired(left, "版本号").compareTo(parseRequired(right, "版本号"));
    }

    /**
     * 不可变 SemVer 2.0 语义版本值对象。
     *
     * @param raw           已去除首尾空白的原始版本串
     * @param major         主版本号
     * @param minor         次版本号
     * @param patch         补丁版本号
     * @param prereleaseIds 预发布标识符列表（正式版为空列表）
     */
    public record SemVer(
            String raw,
            int major,
            int minor,
            int patch,
            List<String> prereleaseIds
    ) implements Comparable<SemVer> {

        @Override
        public int compareTo(SemVer other) {
            int cmp = Integer.compare(this.major, other.major);
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(this.minor, other.minor);
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(this.patch, other.patch);
            if (cmp != 0) {
                return cmp;
            }
            // SemVer 2.0 §11.3：正式版（无预发布后缀）高于预发布版
            boolean thisPre = !this.prereleaseIds.isEmpty();
            boolean otherPre = !other.prereleaseIds.isEmpty();
            if (!thisPre && !otherPre) {
                return 0;
            }
            if (!thisPre) {
                return 1;
            }
            if (!otherPre) {
                return -1;
            }
            int minLen = Math.min(this.prereleaseIds.size(), other.prereleaseIds.size());
            for (int i = 0; i < minLen; i++) {
                String a = this.prereleaseIds.get(i);
                String b = other.prereleaseIds.get(i);
                if (a.equals(b)) {
                    continue;
                }
                boolean aNum = NUMERIC_ONLY_PATTERN.matcher(a).matches();
                boolean bNum = NUMERIC_ONLY_PATTERN.matcher(b).matches();
                if (aNum && bNum) {
                    int numCmp = new BigInteger(a).compareTo(new BigInteger(b));
                    if (numCmp != 0) {
                        return numCmp;
                    }
                } else if (aNum) {
                    // SemVer 2.0 §11.4.3：纯数字标识符优先级低于非数字标识符
                    return -1;
                } else if (bNum) {
                    return 1;
                } else {
                    return a.compareTo(b);
                }
            }
            return Integer.compare(this.prereleaseIds.size(), other.prereleaseIds.size());
        }
    }
}
