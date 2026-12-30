package io.github.atengk.solid.system.service.remote;

import io.github.atengk.boot.core.util.DesensitizeUtil;
import io.github.atengk.solid.system.api.dto.ColleagueCardDTO;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysUserPostMapper;
import io.github.atengk.solid.system.mapper.UserPostNameRow;
import io.github.atengk.solid.system.support.AvatarUrlResolver;
import io.github.atengk.solid.system.support.ContactFieldCrypto;
import io.github.atengk.solid.system.support.SystemContextSupport;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 全员只读脱敏同事卡片组装、密文联系检索解析与强制预脱敏无状态协作者。
 *
 * @author Ateng
 * @since 2026-12-30
 */
final class ColleagueDirectorySupport {

    /**
     * 11 位中国大陆手机号形态判定正则（仅用于触发确定性密文精确匹配与标准手机脱敏）
     */
    private static final Pattern MOBILE_11_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    private ColleagueDirectorySupport() {
    }

    /**
     * 解析同事通讯录检索关键字：生成转义模糊串，并在输入命中完整手机号或邮箱形态时生成确定性密文。
     *
     * @param rawKeyword 原始检索关键字（可为空）
     * @return 解析后的模糊与精确密文检索载体
     */
    static ResolvedColleagueKeyword resolveKeyword(String rawKeyword) {
        String trimmed = SystemContextSupport.trimToNull(rawKeyword);
        if (trimmed == null) {
            return ResolvedColleagueKeyword.EMPTY;
        }
        String likeKeyword = SystemContextSupport.toLikeContainsPattern(trimmed);
        String encryptedPhone = MOBILE_11_PATTERN.matcher(trimmed).matches()
                ? ContactFieldCrypto.encryptPhoneForQuery(trimmed)
                : null;
        String encryptedEmail = isEmailLike(trimmed)
                ? ContactFieldCrypto.encryptEmailForQuery(trimmed)
                : null;
        return new ResolvedColleagueKeyword(likeKeyword, encryptedPhone, encryptedEmail);
    }

    /**
     * 批量加载指定用户集合的启用态岗位名称映射（单次 SQL 查询消除 N+1）。
     *
     * @param tenantId          目标租户主键
     * @param users             目标用户列表
     * @param sysUserPostMapper 用户岗位关联 Mapper（兼容旧构造器可为空）
     * @return {@code userId -> 有序不可变岗位名称列表} 映射
     */
    static Map<Long, List<String>> batchLoadActivePostNames(
            Long tenantId,
            List<SysUser> users,
            SysUserPostMapper sysUserPostMapper
    ) {
        if (sysUserPostMapper == null || CollectionUtils.isEmpty(users)) {
            return Collections.emptyMap();
        }
        List<Long> userIds = new ArrayList<>(users.size());
        for (SysUser user : users) {
            if (user != null && user.getId() != null) {
                userIds.add(user.getId());
            }
        }
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<UserPostNameRow> rows = sysUserPostMapper.selectActivePostNamesByUserIds(tenantId, userIds);
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyMap();
        }
        Map<Long, List<String>> grouped = new LinkedHashMap<>();
        for (UserPostNameRow row : rows) {
            if (row == null || row.getUserId() == null || !StringUtils.hasText(row.getPostName())) {
                continue;
            }
            grouped.computeIfAbsent(row.getUserId(), key -> new ArrayList<>()).add(row.getPostName());
        }
        if (grouped.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, List<String>> immutable = new LinkedHashMap<>(grouped.size());
        grouped.forEach((uid, names) -> immutable.put(uid, List.copyOf(names)));
        return Collections.unmodifiableMap(immutable);
    }

    /**
     * 将在职用户实体转换为服务层已强制预脱敏的 {@link ColleagueCardDTO}。
     *
     * @param user              在职未删用户实体
     * @param deptNameMap       批量装载的部门名称映射
     * @param postNamesMap      批量装载的启用岗位名称映射
     * @param avatarUrlResolver 头像访问地址解析器（兼容旧构造器可为空）
     * @return 脱敏同事卡片数据传输对象
     */
    static ColleagueCardDTO toColleagueCard(
            SysUser user,
            Map<Long, String> deptNameMap,
            Map<Long, List<String>> postNamesMap,
            AvatarUrlResolver avatarUrlResolver
    ) {
        Long deptId = user.getDeptId();
        String avatar = null;
        if (StringUtils.hasText(user.getAvatar())) {
            avatar = avatarUrlResolver != null ? avatarUrlResolver.resolve(user.getAvatar()) : user.getAvatar().trim();
        }
        List<String> postNames = postNamesMap.getOrDefault(user.getId(), Collections.emptyList());
        return ColleagueCardDTO.builder()
                .userId(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .avatar(avatar)
                .gender(user.getGender())
                .deptId(deptId)
                .deptName(deptId != null ? deptNameMap.get(deptId) : null)
                .postNames(postNames)
                .phone(maskPhone(user.getPhone()))
                .email(maskEmail(user.getEmail()))
                .build();
    }

    /**
     * 在服务层边界内对手机号强制脱敏（空或空白返回 {@code null}，绝不返回明文）。
     *
     * @param rawPhone 解密后的原始手机号
     * @return 脱敏展示手机号或 {@code null}
     */
    static String maskPhone(String rawPhone) {
        String trimmed = SystemContextSupport.trimToNull(rawPhone);
        if (trimmed == null) {
            return null;
        }
        if (MOBILE_11_PATTERN.matcher(trimmed).matches()) {
            return DesensitizeUtil.mobilePhone(trimmed);
        }
        if (trimmed.length() <= 4) {
            return "****";
        }
        return DesensitizeUtil.keepHeadAndTail(trimmed, 3, 2);
    }

    /**
     * 在服务层边界内对电子邮箱强制脱敏（空或空白返回 {@code null}，绝不返回明文）。
     *
     * @param rawEmail 解密后的原始电子邮箱
     * @return 脱敏展示邮箱或 {@code null}
     */
    static String maskEmail(String rawEmail) {
        String trimmed = SystemContextSupport.trimToNull(rawEmail);
        if (trimmed == null) {
            return null;
        }
        if (trimmed.contains("@")) {
            return DesensitizeUtil.email(trimmed);
        }
        if (trimmed.length() <= 4) {
            return "****";
        }
        return DesensitizeUtil.keepHeadAndTail(trimmed, 2, 2);
    }

    private static boolean isEmailLike(String value) {
        int atIndex = value.indexOf('@');
        return atIndex > 0 && atIndex < value.length() - 1;
    }

    /**
     * 解析后的同事检索条件组合。
     *
     * @param likeKeyword    账号/昵称模糊匹配串（已做通配符转义与首尾 % 拼接）
     * @param encryptedPhone 手机号确定性密文（仅命中 11 位中国大陆手机号形态时非空）
     * @param encryptedEmail 邮箱确定性密文（仅命中含 {@code @} 邮箱形态时非空）
     */
    record ResolvedColleagueKeyword(String likeKeyword, String encryptedPhone, String encryptedEmail) {
        static final ResolvedColleagueKeyword EMPTY = new ResolvedColleagueKeyword(null, null, null);
    }
}
