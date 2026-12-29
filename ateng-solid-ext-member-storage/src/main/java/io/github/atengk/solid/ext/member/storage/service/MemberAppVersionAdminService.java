package io.github.atengk.solid.ext.member.storage.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberAppVersion;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberAppVersionMapper;
import io.github.atengk.solid.ext.member.storage.request.MemberAppVersionCreateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberAppVersionPageQuery;
import io.github.atengk.solid.ext.member.storage.request.MemberAppVersionUpdateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberStatusUpdateRequest;
import io.github.atengk.solid.ext.member.storage.vo.MemberAppVersionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 后台 C 端原生 App 三态版本发布治理与匿名版本检查服务（支持 {@code ANDROID}/{@code IOS}、
 * 构建号唯一校验、商店协议白名单、已发布版本禁删及三态更新裁决）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@RequiredArgsConstructor
public class MemberAppVersionAdminService {

    /**
     * 运行平台常量：Android
     */
    public static final String PLATFORM_ANDROID = "ANDROID";

    /**
     * 运行平台常量：iOS
     */
    public static final String PLATFORM_IOS = "IOS";

    /**
     * 状态常量：已发布
     */
    public static final int STATUS_PUBLISHED = 0;

    /**
     * 状态常量：草稿或下线
     */
    public static final int STATUS_DRAFT_OR_OFFLINE = 1;

    private static final int MAX_DOWNLOAD_URL_LENGTH = 512;
    private static final Set<String> ALLOWED_PLATFORMS = Set.of(PLATFORM_ANDROID, PLATFORM_IOS);
    private static final Set<String> ALLOWED_DOWNLOAD_SCHEMES = Set.of("https", "itms-apps", "market");

    private final ExtMemberAppVersionMapper versionMapper;
    private final TransactionTemplate transactionTemplate;

    /**
     * 分页查询当前租户的应用版本列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<MemberAppVersionVO> pageVersions(MemberAppVersionPageQuery query) {
        long tenantId = currentTenantId();
        LambdaQueryWrapper<ExtMemberAppVersion> wrapper = Wrappers.<ExtMemberAppVersion>lambdaQuery()
                .eq(ExtMemberAppVersion::getTenantId, tenantId)
                .orderByAsc(ExtMemberAppVersion::getPlatform)
                .orderByDesc(ExtMemberAppVersion::getVersionCode)
                .orderByDesc(ExtMemberAppVersion::getId);
        if (query != null) {
            if (StringUtils.hasText(query.getPlatform())) {
                wrapper.eq(ExtMemberAppVersion::getPlatform, query.getPlatform().trim().toUpperCase(Locale.ROOT));
            }
            if (query.getStatus() != null) {
                wrapper.eq(ExtMemberAppVersion::getStatus, query.getStatus());
            }
            if (StringUtils.hasText(query.getKeyword())) {
                String kw = query.getKeyword().trim();
                wrapper.and(q -> q.like(ExtMemberAppVersion::getVersionName, kw)
                        .or().like(ExtMemberAppVersion::getUpdateLog, kw)
                        .or().like(ExtMemberAppVersion::getRemark, kw));
            }
        }
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        Page<ExtMemberAppVersion> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> versionMapper.selectPage(new Page<>(pageNum, pageSize), wrapper)
        );
        List<MemberAppVersionVO> records = CollectionUtils.isEmpty(page.getRecords())
                ? Collections.emptyList()
                : page.getRecords().stream().map(MemberAppVersionAdminService::toVO).toList();
        return PageResult.of(records, page.getTotal(), pageNum, pageSize);
    }

    /**
     * 查询当前租户下指定版本详情。
     *
     * @param id 版本主键
     * @return 版本视图
     */
    public MemberAppVersionVO getVersionDetail(Long id) {
        return toVO(requireVersion(currentTenantId(), id));
    }

    /**
     * 新增原生 App 版本记录（缺省为草稿态 {@code status = 1}，显式传 {@code 0} 直接发布并自动写入 {@code publishTime}）。
     *
     * @param request 新增参数
     * @return 创建后版本视图
     */
    public MemberAppVersionVO createVersion(MemberAppVersionCreateRequest request) {
        if (request == null) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID);
        }
        long tenantId = currentTenantId();
        String platform = normalizeAndValidatePlatform(request.getPlatform());
        String versionName = requireTrimmed(request.getVersionName(), "展示版本号不能为空");
        validateVersionCodes(request.getVersionCode(), request.getMinSupportedCode());
        String downloadUrl = validateAndNormalizeDownloadUrl(request.getDownloadUrl());
        int status = normalizeOptionalStatus(request.getStatus(), STATUS_DRAFT_OR_OFFLINE);
        assertVersionCodeUnique(tenantId, platform, request.getVersionCode(), null);

        ExtMemberAppVersion saved = executeInTenantTx(tenantId, () -> {
            ExtMemberAppVersion entity = new ExtMemberAppVersion();
            entity.setTenantId(tenantId);
            entity.setPlatform(platform);
            entity.setVersionName(versionName);
            entity.setVersionCode(request.getVersionCode());
            entity.setMinSupportedCode(request.getMinSupportedCode());
            entity.setUpdateLog(trimToNull(request.getUpdateLog()));
            entity.setDownloadUrl(downloadUrl);
            entity.setStatus(status);
            if (status == STATUS_PUBLISHED) {
                entity.setPublishTime(LocalDateTime.now());
            }
            entity.setRemark(trimToNull(request.getRemark()));
            versionMapper.insert(entity);
            return entity;
        });
        return toVO(saved);
    }

    /**
     * 编辑当前租户下的原生 App 版本记录（保持构建号唯一性与参数合规校验）。
     *
     * @param id      版本主键
     * @param request 编辑参数
     * @return 更新后版本视图
     */
    public MemberAppVersionVO updateVersion(Long id, MemberAppVersionUpdateRequest request) {
        if (request == null) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID);
        }
        long tenantId = currentTenantId();
        ExtMemberAppVersion existing = requireVersion(tenantId, id);
        String platform = StringUtils.hasText(request.getPlatform())
                ? normalizeAndValidatePlatform(request.getPlatform())
                : existing.getPlatform();
        String versionName = requireTrimmed(request.getVersionName(), "展示版本号不能为空");
        validateVersionCodes(request.getVersionCode(), request.getMinSupportedCode());
        String downloadUrl = validateAndNormalizeDownloadUrl(request.getDownloadUrl());
        int previousStatus = existing.getStatus() != null ? existing.getStatus() : STATUS_DRAFT_OR_OFFLINE;
        int nextStatus = normalizeOptionalStatus(request.getStatus(), previousStatus);
        assertVersionCodeUnique(tenantId, platform, request.getVersionCode(), existing.getId());

        executeInTenantTx(tenantId, () -> {
            existing.setPlatform(platform);
            existing.setVersionName(versionName);
            existing.setVersionCode(request.getVersionCode());
            existing.setMinSupportedCode(request.getMinSupportedCode());
            existing.setUpdateLog(trimToNull(request.getUpdateLog()));
            existing.setDownloadUrl(downloadUrl);
            existing.setStatus(nextStatus);
            if (nextStatus == STATUS_PUBLISHED
                    && (previousStatus != STATUS_PUBLISHED || existing.getPublishTime() == null)) {
                existing.setPublishTime(LocalDateTime.now());
            }
            existing.setRemark(trimToNull(request.getRemark()));
            versionMapper.updateById(existing);
            return null;
        });
        return getVersionDetail(id);
    }

    /**
     * 切换版本发布/下线状态（切换为已发布 {@code 0} 时自动刷新 {@code publishTime}）。
     *
     * @param id      版本主键
     * @param request 状态请求
     * @return 更新后版本视图
     */
    public MemberAppVersionVO updateVersionStatus(Long id, MemberStatusUpdateRequest request) {
        if (request == null || request.getStatus() == null) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID);
        }
        long tenantId = currentTenantId();
        ExtMemberAppVersion existing = requireVersion(tenantId, id);
        int targetStatus = normalizeOptionalStatus(request.getStatus(), STATUS_DRAFT_OR_OFFLINE);
        LocalDateTime now = LocalDateTime.now();
        String operator = resolveCurrentAdminOperator();
        executeInTenantTx(tenantId, () -> {
            // 仅按条件更新状态与审计列，严禁传入空实体触发 FieldStrategy.ALWAYS 将 updateLog / remark 误清空为 NULL
            var wrapper = Wrappers.<ExtMemberAppVersion>lambdaUpdate()
                    .eq(ExtMemberAppVersion::getTenantId, tenantId)
                    .eq(ExtMemberAppVersion::getId, existing.getId())
                    .set(ExtMemberAppVersion::getStatus, targetStatus)
                    .set(ExtMemberAppVersion::getUpdateTime, now);
            if (targetStatus == STATUS_PUBLISHED) {
                wrapper.set(ExtMemberAppVersion::getPublishTime, now);
            }
            if (operator != null) {
                wrapper.set(ExtMemberAppVersion::getUpdateBy, operator);
            }
            versionMapper.update(null, wrapper);
            return null;
        });
        return getVersionDetail(id);
    }

    /**
     * 逻辑删除草稿或下线态版本（已发布版本直接拒绝并抛 {@code 127029}）。
     *
     * @param id 版本主键
     */
    public void deleteVersion(Long id) {
        long tenantId = currentTenantId();
        ExtMemberAppVersion existing = requireVersion(tenantId, id);
        if (Integer.valueOf(STATUS_PUBLISHED).equals(existing.getStatus())) {
            throw new BusinessException(ExtMemberResultCode.VERSION_PUBLISHED_CANNOT_DELETE);
        }
        executeInTenantTx(tenantId, () -> {
            versionMapper.deleteById(existing.getId());
            return null;
        });
    }

    /**
     * 在已定界目标租户内执行原生 App 三态版本检查。
     *
     * @param targetTenantId     目标归属租户ID（独立品牌取归属租户，其余固定 0）
     * @param rawPlatform        运行平台（ANDROID / IOS）
     * @param currentVersionCode 当前客户端构建号（须为正整数）
     * @return 三态更新引导 DTO
     */
    public MemberAppVersionCheckDTO checkAppVersionForTenant(
            long targetTenantId,
            String rawPlatform,
            Integer currentVersionCode
    ) {
        String platform = normalizeAndValidatePlatform(rawPlatform);
        if (currentVersionCode == null || currentVersionCode <= 0) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "当前版本构建号必须为正整数");
        }
        ExtMemberAppVersion latest = TenantContextHolder.runWithTenant(targetTenantId, () -> versionMapper.selectOne(
                Wrappers.<ExtMemberAppVersion>lambdaQuery()
                        .eq(ExtMemberAppVersion::getTenantId, targetTenantId)
                        .eq(ExtMemberAppVersion::getPlatform, platform)
                        .eq(ExtMemberAppVersion::getStatus, STATUS_PUBLISHED)
                        .orderByDesc(ExtMemberAppVersion::getVersionCode)
                        .orderByDesc(ExtMemberAppVersion::getId)
                        .last("LIMIT 1")
        ));
        if (latest == null) {
            return MemberAppVersionCheckDTO.builder()
                    .updateType(MemberAppVersionCheckDTO.UPDATE_TYPE_UP_TO_DATE)
                    .build();
        }
        String updateType;
        if (currentVersionCode < latest.getMinSupportedCode()) {
            updateType = MemberAppVersionCheckDTO.UPDATE_TYPE_FORCE;
        } else if (currentVersionCode < latest.getVersionCode()) {
            updateType = MemberAppVersionCheckDTO.UPDATE_TYPE_OPTIONAL;
        } else {
            updateType = MemberAppVersionCheckDTO.UPDATE_TYPE_UP_TO_DATE;
        }
        return MemberAppVersionCheckDTO.builder()
                .updateType(updateType)
                .latestVersionName(latest.getVersionName())
                .latestVersionCode(latest.getVersionCode())
                .minSupportedCode(latest.getMinSupportedCode())
                .updateLog(latest.getUpdateLog())
                .downloadUrl(latest.getDownloadUrl())
                .publishTime(latest.getPublishTime())
                .build();
    }

    /**
     * 校验并归一化运行平台（仅允许 {@code ANDROID} / {@code IOS}，非法抛 {@code 127031}）。
     *
     * @param rawPlatform 原始平台文本
     * @return 归一化大写平台名
     */
    public static String normalizeAndValidatePlatform(String rawPlatform) {
        if (!StringUtils.hasText(rawPlatform)) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "运行平台仅支持 ANDROID 或 IOS");
        }
        String normalized = rawPlatform.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_PLATFORMS.contains(normalized)) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "运行平台仅支持 ANDROID 或 IOS");
        }
        return normalized;
    }

    /**
     * 校验下载链接仅使用 {@code https://} / {@code itms-apps://} / {@code market://} 白名单协议且包含合法主机名。
     *
     * @param rawUrl 原始下载链接
     * @return 去除首尾空白后的合法下载链接
     */
    public static String validateAndNormalizeDownloadUrl(String rawUrl) {
        String trimmed = trimToNull(rawUrl);
        if (trimmed == null || trimmed.length() > MAX_DOWNLOAD_URL_LENGTH) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "下载链接不合法或超过长度限制");
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "下载链接格式不合法");
        }
        String scheme = uri.getScheme();
        if (!StringUtils.hasText(scheme)
                || !ALLOWED_DOWNLOAD_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT))
                || !StringUtils.hasText(uri.getHost())) {
            throw new BusinessException(
                    ExtMemberResultCode.APP_VERSION_INVALID,
                    "下载链接仅允许 https://、itms-apps:// 或 market:// 白名单协议"
            );
        }
        return trimmed;
    }

    private static void validateVersionCodes(Integer versionCode, Integer minSupportedCode) {
        if (versionCode == null || versionCode <= 0) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "版本构建号必须为正整数");
        }
        if (minSupportedCode == null || minSupportedCode <= 0) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "最低兼容构建号必须为正整数");
        }
        if (minSupportedCode > versionCode) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "最低兼容构建号不能大于版本构建号");
        }
    }

    private void assertVersionCodeUnique(long tenantId, String platform, int versionCode, Long excludeId) {
        Long count = TenantContextHolder.runWithTenant(tenantId, () -> {
            var wrapper = Wrappers.<ExtMemberAppVersion>lambdaQuery()
                    .eq(ExtMemberAppVersion::getTenantId, tenantId)
                    .eq(ExtMemberAppVersion::getPlatform, platform)
                    .eq(ExtMemberAppVersion::getVersionCode, versionCode);
            if (excludeId != null) {
                wrapper.ne(ExtMemberAppVersion::getId, excludeId);
            }
            return versionMapper.selectCount(wrapper);
        });
        if (count != null && count > 0) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_DUPLICATE);
        }
    }

    private ExtMemberAppVersion requireVersion(long tenantId, Long id) {
        if (id == null) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_NOT_FOUND);
        }
        ExtMemberAppVersion entity = TenantContextHolder.runWithTenant(tenantId, () -> versionMapper.selectOne(
                Wrappers.<ExtMemberAppVersion>lambdaQuery()
                        .eq(ExtMemberAppVersion::getTenantId, tenantId)
                        .eq(ExtMemberAppVersion::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_NOT_FOUND);
        }
        return entity;
    }

    private <T> T executeInTenantTx(long tenantId, Supplier<T> action) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            if (transactionTemplate == null) {
                return action.get();
            }
            return transactionTemplate.execute(status -> action.get());
        });
    }

    private static int normalizeOptionalStatus(Integer status, int defaultValue) {
        if (status == null) {
            return defaultValue;
        }
        if (status != STATUS_PUBLISHED && status != STATUS_DRAFT_OR_OFFLINE) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "状态值只能为 0 或 1");
        }
        return status;
    }

    private static String requireTrimmed(String value, String message) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, message);
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static long currentTenantId() {
        Long tenantId = TenantContextHolder.getTenantIdAsLong();
        return tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
    }

    private static String resolveCurrentAdminOperator() {
        try {
            return trimToNull(LoginHelper.getUserId(SolidConstants.ADMIN_LOGIN_TYPE));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static MemberAppVersionVO toVO(ExtMemberAppVersion entity) {
        return MemberAppVersionVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .platform(entity.getPlatform())
                .versionName(entity.getVersionName())
                .versionCode(entity.getVersionCode())
                .minSupportedCode(entity.getMinSupportedCode())
                .updateLog(entity.getUpdateLog())
                .downloadUrl(entity.getDownloadUrl())
                .status(entity.getStatus())
                .publishTime(entity.getPublishTime())
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }
}
