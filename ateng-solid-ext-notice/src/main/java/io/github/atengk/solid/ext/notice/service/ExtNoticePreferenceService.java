package io.github.atengk.solid.ext.notice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.notice.entity.ExtNoticeUserPref;
import io.github.atengk.solid.ext.notice.enums.ExtNoticeResultCode;
import io.github.atengk.solid.ext.notice.enums.NoticeTypeEnum;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeUserPrefMapper;
import io.github.atengk.solid.ext.notice.request.NoticeUserPrefUpdateRequest;
import io.github.atengk.solid.ext.notice.support.ExtNoticeContextSupport;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport.PersonalActor;
import io.github.atengk.solid.ext.notice.vo.NoticeUserPrefVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 用户跨端通知免打扰偏好管理服务（强锁定登录人 {@code ownerTenantId} 与租户套餐门控）。
 * <p>
 * 采用跨库零方言 Upsert（先查后改/插 + 唯一键冲突重试更新），兼容 MySQL、PostgreSQL 与 H2 双模，
 * 并在用户逻辑删除时提供按归属租户物理清理入口。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtNoticePreferenceService {

    private static final Pattern HH_MM_PATTERN = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private final ExtNoticeUserPrefMapper userPrefMapper;
    private final ExtNoticePersonalAccessSupport personalAccessSupport;

    /**
     * 获取当前登录人在归属租户下的跨端免打扰偏好（未配置过时返回默认关闭态且紧急穿透开启）。
     *
     * @return 免打扰偏好视图
     */
    public NoticeUserPrefVO getCurrentUserPreference() {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        ExtNoticeUserPref entity = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                selectOneByTenantAndUser(actor.ownerTenantId(), actor.userId())
        );
        return entity != null ? toVO(entity) : defaultPreferenceVO();
    }

    /**
     * 保存或更新当前登录人在归属租户下的跨端免打扰偏好（非法参数抛 {@code 111011}）。
     *
     * @param request 偏好更新请求体
     * @return 保存后的最新偏好视图
     */
    public NoticeUserPrefVO updateCurrentUserPreference(NoticeUserPrefUpdateRequest request) {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        NormalizedPref normalized = validateAndNormalize(request);
        LocalDateTime now = LocalDateTime.now();

        ExtNoticeUserPref persisted = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                upsertPreference(actor.ownerTenantId(), actor.userId(), normalized, now)
        );
        return toVO(persisted);
    }

    /**
     * 物理清理被删除用户在指定租户下的免打扰偏好记录（由 {@code UserDeletedEvent} 监听器调用）。
     *
     * @param tenantId 租户主键
     * @param userIds  被删除用户主键集合
     * @return 实际删除行数
     */
    public int deletePreferencesForUsers(Long tenantId, List<Long> userIds) {
        if (tenantId == null || CollectionUtils.isEmpty(userIds)) {
            return 0;
        }
        List<Long> validIds = userIds.stream()
                .filter(id -> id != null && id > 0L)
                .distinct()
                .toList();
        if (validIds.isEmpty()) {
            return 0;
        }
        return TenantContextHolder.runWithTenant(tenantId, () ->
                userPrefMapper.delete(
                        Wrappers.<ExtNoticeUserPref>lambdaQuery()
                                .eq(ExtNoticeUserPref::getTenantId, tenantId)
                                .in(ExtNoticeUserPref::getUserId, validIds)
                )
        );
    }

    private ExtNoticeUserPref upsertPreference(
            Long tenantId,
            Long userId,
            NormalizedPref normalized,
            LocalDateTime now
    ) {
        ExtNoticeUserPref existing = selectOneByTenantAndUser(tenantId, userId);
        if (existing != null) {
            updateExisting(tenantId, existing.getId(), normalized, now);
            return selectOneByTenantAndUser(tenantId, userId);
        }

        ExtNoticeUserPref created = new ExtNoticeUserPref();
        created.setTenantId(tenantId);
        created.setUserId(userId);
        created.setDndEnabled(normalized.dndEnabled() ? 1 : 0);
        created.setDndStartTime(normalized.dndStartTime());
        created.setDndEndTime(normalized.dndEndTime());
        created.setMutedTypesJson(serializeMutedTypes(normalized.mutedTypes()));
        created.setAllowUrgentBreakthrough(normalized.allowUrgentBreakthrough() ? 1 : 0);
        created.setCreateTime(now);
        created.setUpdateTime(now);
        try {
            userPrefMapper.insert(created);
            return created;
        } catch (DuplicateKeyException ex) {
            // 并发首次写入冲突时回查并执行幂等更新
            ExtNoticeUserPref concurrent = selectOneByTenantAndUser(tenantId, userId);
            if (concurrent == null) {
                throw ex;
            }
            updateExisting(tenantId, concurrent.getId(), normalized, now);
            return selectOneByTenantAndUser(tenantId, userId);
        }
    }

    private void updateExisting(Long tenantId, Long id, NormalizedPref normalized, LocalDateTime now) {
        userPrefMapper.update(
                null,
                Wrappers.<ExtNoticeUserPref>lambdaUpdate()
                        .eq(ExtNoticeUserPref::getTenantId, tenantId)
                        .eq(ExtNoticeUserPref::getId, id)
                        .set(ExtNoticeUserPref::getDndEnabled, normalized.dndEnabled() ? 1 : 0)
                        .set(ExtNoticeUserPref::getDndStartTime, normalized.dndStartTime())
                        .set(ExtNoticeUserPref::getDndEndTime, normalized.dndEndTime())
                        .set(ExtNoticeUserPref::getMutedTypesJson, serializeMutedTypes(normalized.mutedTypes()))
                        .set(ExtNoticeUserPref::getAllowUrgentBreakthrough, normalized.allowUrgentBreakthrough() ? 1 : 0)
                        .set(ExtNoticeUserPref::getUpdateTime, now)
        );
    }

    private ExtNoticeUserPref selectOneByTenantAndUser(Long tenantId, Long userId) {
        return userPrefMapper.selectOne(
                Wrappers.<ExtNoticeUserPref>lambdaQuery()
                        .eq(ExtNoticeUserPref::getTenantId, tenantId)
                        .eq(ExtNoticeUserPref::getUserId, userId)
        );
    }

    static NormalizedPref validateAndNormalize(NoticeUserPrefUpdateRequest request) {
        if (request == null) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_PREFERENCE_INVALID, "通知偏好请求体不能为空");
        }
        boolean dndEnabled = Boolean.TRUE.equals(request.getDndEnabled());
        boolean allowUrgentBreakthrough = request.getAllowUrgentBreakthrough() == null
                || Boolean.TRUE.equals(request.getAllowUrgentBreakthrough());

        String startTime = ExtNoticeContextSupport.trimToNull(request.getDndStartTime());
        String endTime = ExtNoticeContextSupport.trimToNull(request.getDndEndTime());
        if ((startTime == null) != (endTime == null)) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_PREFERENCE_INVALID,
                    "免打扰开始时间与结束时间须同时配置或同时留空"
            );
        }
        if (startTime != null) {
            if (!HH_MM_PATTERN.matcher(startTime).matches() || !HH_MM_PATTERN.matcher(endTime).matches()) {
                throw new BusinessException(
                        ExtNoticeResultCode.NOTICE_PREFERENCE_INVALID,
                        "免打扰时间段格式必须为合法 24 小时制 HH:mm"
                );
            }
            if (startTime.equals(endTime)) {
                throw new BusinessException(
                        ExtNoticeResultCode.NOTICE_PREFERENCE_INVALID,
                        "免打扰开始时间与结束时间不能相同"
                );
            }
        }

        List<String> mutedTypes = normalizeMutedTypes(request.getMutedTypes());
        return new NormalizedPref(dndEnabled, startTime, endTime, mutedTypes, allowUrgentBreakthrough);
    }

    private static List<String> normalizeMutedTypes(List<String> rawTypes) {
        if (CollectionUtils.isEmpty(rawTypes)) {
            return Collections.emptyList();
        }
        Set<String> unique = new LinkedHashSet<>(rawTypes.size());
        for (String raw : rawTypes) {
            String normalized = ExtNoticeContextSupport.trimUpperToNull(raw);
            if (normalized == null || !isValidNoticeTypeCode(normalized)) {
                throw new BusinessException(
                        ExtNoticeResultCode.NOTICE_PREFERENCE_INVALID,
                        "不支持的静音通知分类: " + raw
                );
            }
            unique.add(normalized);
        }
        return new ArrayList<>(unique);
    }

    private static boolean isValidNoticeTypeCode(String code) {
        for (NoticeTypeEnum item : NoticeTypeEnum.values()) {
            if (item.getCode().equals(code)) {
                return true;
            }
        }
        return false;
    }

    static String serializeMutedTypes(List<String> mutedTypes) {
        if (CollectionUtils.isEmpty(mutedTypes)) {
            return null;
        }
        return mutedTypes.stream()
                .map(code -> "\"" + code + "\"")
                .collect(Collectors.joining(",", "[", "]"));
    }

    static List<String> parseMutedTypes(String rawJson) {
        String trimmed = ExtNoticeContextSupport.trimToNull(rawJson);
        if (trimmed == null) {
            return Collections.emptyList();
        }
        String body = trimmed;
        if (body.startsWith("[") && body.endsWith("]")) {
            body = body.substring(1, body.length() - 1).trim();
        }
        if (body.isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = body.split(",");
        Set<String> result = new LinkedHashSet<>(parts.length);
        for (String part : parts) {
            String item = part.trim();
            if (item.startsWith("\"") && item.endsWith("\"") && item.length() >= 2) {
                item = item.substring(1, item.length() - 1).trim();
            }
            if (StringUtils.hasText(item)) {
                result.add(item);
            }
        }
        return result.isEmpty() ? Collections.emptyList() : new ArrayList<>(result);
    }

    private static NoticeUserPrefVO defaultPreferenceVO() {
        return NoticeUserPrefVO.builder()
                .dndEnabled(false)
                .dndStartTime(null)
                .dndEndTime(null)
                .mutedTypes(Collections.emptyList())
                .allowUrgentBreakthrough(true)
                .updateTime(null)
                .build();
    }

    private static NoticeUserPrefVO toVO(ExtNoticeUserPref entity) {
        return NoticeUserPrefVO.builder()
                .dndEnabled(Integer.valueOf(1).equals(entity.getDndEnabled()))
                .dndStartTime(entity.getDndStartTime())
                .dndEndTime(entity.getDndEndTime())
                .mutedTypes(parseMutedTypes(entity.getMutedTypesJson()))
                .allowUrgentBreakthrough(!Integer.valueOf(0).equals(entity.getAllowUrgentBreakthrough()))
                .updateTime(entity.getUpdateTime())
                .build();
    }

    record NormalizedPref(
            boolean dndEnabled,
            String dndStartTime,
            String dndEndTime,
            List<String> mutedTypes,
            boolean allowUrgentBreakthrough
    ) {
    }
}
