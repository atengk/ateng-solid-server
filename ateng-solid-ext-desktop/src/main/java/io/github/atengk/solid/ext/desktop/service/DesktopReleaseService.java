package io.github.atengk.solid.ext.desktop.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.desktop.entity.ExtDesktopRelease;
import io.github.atengk.solid.ext.desktop.mapper.ExtDesktopReleaseMapper;
import io.github.atengk.solid.ext.desktop.properties.SolidExtDesktopProperties;
import io.github.atengk.solid.ext.desktop.request.DesktopReleaseCreateRequest;
import io.github.atengk.solid.ext.desktop.request.DesktopReleasePageQuery;
import io.github.atengk.solid.ext.desktop.request.DesktopReleaseStatusRequest;
import io.github.atengk.solid.ext.desktop.request.DesktopReleaseUpdateRequest;
import io.github.atengk.solid.ext.desktop.result.ExtDesktopResultCode;
import io.github.atengk.solid.ext.desktop.support.DesktopSemVerSupport;
import io.github.atengk.solid.ext.desktop.support.ExtDesktopPlatformAccessSupport;
import io.github.atengk.solid.ext.desktop.vo.DesktopReleaseVO;
import io.github.atengk.solid.ext.desktop.vo.DesktopUpdatePolicyVO;
import io.github.atengk.solid.ext.desktop.vo.TauriUpdaterManifestVO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 平台全局桌面版本发布治理、Tauri v2 原生更新清单与三态强制更新策略服务。
 * <p>
 * 管理态写读操作统一受 {@link ExtDesktopPlatformAccessSupport} 保护（仅平台默认租户 {@code 0L} 可操作）；
 * 公开更新检查严格按 SemVer 2.0 语义比较已发布记录，支持单平台独立热修并兼容企业内网 HTTPS 下载地址。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class DesktopReleaseService {

    /**
     * 发布状态常量：已发布
     */
    public static final int STATUS_PUBLISHED = 0;

    /**
     * 发布状态常量：草稿或下线
     */
    public static final int STATUS_DRAFT_OR_OFFLINE = 1;

    /**
     * 允许的发布通道白名单
     */
    public static final Set<String> ALLOWED_CHANNELS = Set.of("stable", "beta");

    /**
     * 允许的 Tauri 目标操作系统白名单
     */
    public static final Set<String> ALLOWED_TARGETS = Set.of("windows", "darwin", "linux");

    /**
     * 允许的 Tauri 目标架构白名单
     */
    public static final Set<String> ALLOWED_ARCHES = Set.of("x86_64", "aarch64");

    private static final int MAX_DOWNLOAD_URL_LENGTH = 1024;
    private static final int MAX_SIGNATURE_LENGTH = 2048;

    private final ExtDesktopReleaseMapper releaseMapper;
    private final SolidExtDesktopProperties properties;
    private final ExtDesktopPlatformAccessSupport platformAccessSupport;
    private final TransactionTemplate transactionTemplate;

    /**
     * 分页查询平台桌面版本发布记录（仅限平台默认租户管理员）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<DesktopReleaseVO> pageReleases(DesktopReleasePageQuery query) {
        platformAccessSupport.requirePlatformAdmin();
        LambdaQueryWrapper<ExtDesktopRelease> wrapper = Wrappers.<ExtDesktopRelease>lambdaQuery()
                .orderByDesc(ExtDesktopRelease::getPublishTime)
                .orderByDesc(ExtDesktopRelease::getCreateTime)
                .orderByDesc(ExtDesktopRelease::getId);
        if (query != null) {
            if (StringUtils.hasText(query.getChannel())) {
                wrapper.eq(ExtDesktopRelease::getChannel, normalizeChannel(query.getChannel()));
            }
            if (StringUtils.hasText(query.getTarget())) {
                wrapper.eq(ExtDesktopRelease::getTarget, normalizeTarget(query.getTarget()));
            }
            if (StringUtils.hasText(query.getArch())) {
                wrapper.eq(ExtDesktopRelease::getArch, normalizeArch(query.getArch()));
            }
            if (query.getStatus() != null) {
                wrapper.eq(ExtDesktopRelease::getStatus, normalizeStatus(query.getStatus(), STATUS_DRAFT_OR_OFFLINE));
            }
            if (StringUtils.hasText(query.getKeyword())) {
                String kw = query.getKeyword().trim();
                wrapper.and(q -> q.like(ExtDesktopRelease::getVersion, kw)
                        .or().like(ExtDesktopRelease::getReleaseNotes, kw)
                        .or().like(ExtDesktopRelease::getRemark, kw));
            }
        }
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        Page<ExtDesktopRelease> page = TenantContextHolder.runWithoutTenant(
                () -> releaseMapper.selectPage(new Page<>(pageNum, pageSize), wrapper)
        );
        List<DesktopReleaseVO> records = CollectionUtils.isEmpty(page.getRecords())
                ? Collections.emptyList()
                : page.getRecords().stream().map(DesktopReleaseService::toVO).toList();
        return PageResult.of(records, page.getTotal(), pageNum, pageSize);
    }

    /**
     * 查询单条桌面版本发布详情（仅限平台默认租户管理员）。
     *
     * @param id 版本主键
     * @return 版本发布视图
     */
    public DesktopReleaseVO getReleaseDetail(Long id) {
        platformAccessSupport.requirePlatformAdmin();
        return toVO(requireRelease(id));
    }

    /**
     * 新增桌面版本发布记录（缺省为草稿态 {@code status = 1}，显式传 {@code 0} 直接发布并记录 {@code publishTime}）。
     *
     * @param request 新增参数
     * @return 创建后的版本视图
     */
    public DesktopReleaseVO createRelease(DesktopReleaseCreateRequest request) {
        platformAccessSupport.requirePlatformAdmin();
        if (request == null) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID);
        }
        // 1. 校验白名单、SemVer 语义约束、签名格式与安全下载协议
        String channel = normalizeChannel(request.getChannel());
        String target = normalizeTarget(request.getTarget());
        String arch = normalizeArch(request.getArch());
        DesktopSemVerSupport.SemVer version = DesktopSemVerSupport.parseRequired(request.getVersion(), "版本号");
        DesktopSemVerSupport.SemVer minSupported = validateOptionalMinSupported(
                request.getMinSupportedVersion(), version
        );
        String downloadUrl = validateAndNormalizeDownloadUrl(request.getDownloadUrl());
        String signature = validateAndNormalizeSignature(request.getSignature());
        int status = normalizeStatus(request.getStatus(), STATUS_DRAFT_OR_OFFLINE);
        assertTupleUnique(channel, target, arch, version.raw(), null);

        // 2. 事务内落库并返回视图
        ExtDesktopRelease saved = executeWithoutTenantTx(() -> {
            ExtDesktopRelease entity = new ExtDesktopRelease();
            entity.setChannel(channel);
            entity.setTarget(target);
            entity.setArch(arch);
            entity.setVersion(version.raw());
            entity.setMinSupportedVersion(minSupported != null ? minSupported.raw() : null);
            entity.setDownloadUrl(downloadUrl);
            entity.setSignature(signature);
            entity.setReleaseNotes(trimToNull(request.getReleaseNotes()));
            entity.setStatus(status);
            if (status == STATUS_PUBLISHED) {
                entity.setPublishTime(LocalDateTime.now());
            }
            entity.setRemark(trimToNull(request.getRemark()));
            releaseMapper.insert(entity);
            return entity;
        });
        return toVO(saved);
    }

    /**
     * 编辑桌面版本发布记录（保留唯一性与全项参数合规校验）。
     *
     * @param id      版本主键
     * @param request 编辑参数
     * @return 更新后的版本视图
     */
    public DesktopReleaseVO updateRelease(Long id, DesktopReleaseUpdateRequest request) {
        platformAccessSupport.requirePlatformAdmin();
        if (request == null) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID);
        }
        // 1. 查询既有记录并规范化校验更新字段
        ExtDesktopRelease existing = requireRelease(id);
        String channel = StringUtils.hasText(request.getChannel())
                ? normalizeChannel(request.getChannel())
                : existing.getChannel();
        String target = StringUtils.hasText(request.getTarget())
                ? normalizeTarget(request.getTarget())
                : existing.getTarget();
        String arch = StringUtils.hasText(request.getArch())
                ? normalizeArch(request.getArch())
                : existing.getArch();
        DesktopSemVerSupport.SemVer version = DesktopSemVerSupport.parseRequired(request.getVersion(), "版本号");
        DesktopSemVerSupport.SemVer minSupported = validateOptionalMinSupported(
                request.getMinSupportedVersion(), version
        );
        String downloadUrl = validateAndNormalizeDownloadUrl(request.getDownloadUrl());
        String signature = validateAndNormalizeSignature(request.getSignature());
        int previousStatus = existing.getStatus() != null ? existing.getStatus() : STATUS_DRAFT_OR_OFFLINE;
        int nextStatus = normalizeStatus(request.getStatus(), previousStatus);
        assertTupleUnique(channel, target, arch, version.raw(), existing.getId());

        // 2. 事务内更新并刷新发布时间
        executeWithoutTenantTx(() -> {
            existing.setChannel(channel);
            existing.setTarget(target);
            existing.setArch(arch);
            existing.setVersion(version.raw());
            existing.setMinSupportedVersion(minSupported != null ? minSupported.raw() : null);
            existing.setDownloadUrl(downloadUrl);
            existing.setSignature(signature);
            existing.setReleaseNotes(trimToNull(request.getReleaseNotes()));
            existing.setStatus(nextStatus);
            if (nextStatus == STATUS_PUBLISHED
                    && (previousStatus != STATUS_PUBLISHED || existing.getPublishTime() == null)) {
                existing.setPublishTime(LocalDateTime.now());
            }
            existing.setRemark(trimToNull(request.getRemark()));
            releaseMapper.updateById(existing);
            return null;
        });
        return toVO(requireRelease(id));
    }

    /**
     * 切换桌面版本发布或下线状态（切换为已发布 {@code 0} 时自动刷新 {@code publishTime}）。
     *
     * @param id      版本主键
     * @param request 状态请求
     * @return 更新后的版本视图
     */
    public DesktopReleaseVO updateReleaseStatus(Long id, DesktopReleaseStatusRequest request) {
        ExtDesktopPlatformAccessSupport.PlatformActor actor = platformAccessSupport.requirePlatformAdmin();
        if (request == null || request.getStatus() == null) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "目标发布状态不能为空");
        }
        ExtDesktopRelease existing = requireRelease(id);
        int targetStatus = normalizeStatus(request.getStatus(), STATUS_DRAFT_OR_OFFLINE);
        LocalDateTime now = LocalDateTime.now();

        executeWithoutTenantTx(() -> {
            // 仅按条件更新状态与审计列，防止空实体触发 FieldStrategy.ALWAYS 误清空可选列
            LambdaUpdateWrapper<ExtDesktopRelease> wrapper = Wrappers.<ExtDesktopRelease>lambdaUpdate()
                    .eq(ExtDesktopRelease::getId, existing.getId())
                    .set(ExtDesktopRelease::getStatus, targetStatus)
                    .set(ExtDesktopRelease::getUpdateTime, now);
            if (targetStatus == STATUS_PUBLISHED) {
                wrapper.set(ExtDesktopRelease::getPublishTime, now);
            }
            if (StringUtils.hasText(actor.username())) {
                wrapper.set(ExtDesktopRelease::getUpdateBy, actor.username());
            }
            releaseMapper.update(null, wrapper);
            return null;
        });
        return toVO(requireRelease(id));
    }

    /**
     * 逻辑删除草稿或下线态桌面版本（已发布态直接拦截抛出 {@code 129004}）。
     *
     * @param id 版本主键
     */
    public void deleteRelease(Long id) {
        platformAccessSupport.requirePlatformAdmin();
        ExtDesktopRelease existing = requireRelease(id);
        if (Integer.valueOf(STATUS_PUBLISHED).equals(existing.getStatus())) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_PUBLISHED_CANNOT_DELETE);
        }
        executeWithoutTenantTx(() -> {
            releaseMapper.deleteById(existing.getId());
            return null;
        });
    }

    /**
     * 执行 Tauri v2 Updater 公开更新检查：存在更高已发布版本返回原生裸 JSON 清单，否则返回 {@code null}（由控制器响应 HTTP 204）。
     *
     * @param rawChannel        发布通道（stable / beta）
     * @param rawTarget         目标系统（windows / darwin / linux）
     * @param rawArch           目标架构（x86_64 / aarch64）
     * @param rawCurrentVersion 客户端当前 SemVer 2.0 版本号
     * @return Tauri 原生更新清单或 {@code null}（无需更新）
     */
    public TauriUpdaterManifestVO checkTauriUpdate(
            String rawChannel,
            String rawTarget,
            String rawArch,
            String rawCurrentVersion
    ) {
        String channel = normalizeChannel(rawChannel);
        String target = normalizeTarget(rawTarget);
        String arch = normalizeArch(rawArch);
        DesktopSemVerSupport.SemVer current = DesktopSemVerSupport.parseRequired(rawCurrentVersion, "当前版本号");

        LatestReleaseSelection latest = findLatestPublishedRelease(channel, target, arch);
        if (latest == null || latest.semVer().compareTo(current) <= 0) {
            return null;
        }
        ExtDesktopRelease entity = latest.entity();
        LocalDateTime effectivePublishTime = entity.getPublishTime() != null
                ? entity.getPublishTime()
                : (entity.getCreateTime() != null ? entity.getCreateTime() : LocalDateTime.now());
        Instant publishInstant = effectivePublishTime.atZone(ZoneId.systemDefault()).toInstant();
        return TauriUpdaterManifestVO.builder()
                .version(entity.getVersion())
                .notes(entity.getReleaseNotes() != null ? entity.getReleaseNotes() : "")
                .pubDate(DateTimeFormatter.ISO_INSTANT.format(publishInstant))
                .url(entity.getDownloadUrl())
                .signature(entity.getSignature())
                .build();
    }

    /**
     * 执行三态更新策略裁决（{@code UP_TO_DATE} / {@code OPTIONAL} / {@code FORCE}），供公开 {@code /policy} 与认证心跳复用。
     *
     * @param rawChannel        发布通道（stable / beta）
     * @param rawTarget         目标系统（windows / darwin / linux）
     * @param rawArch           目标架构（x86_64 / aarch64）
     * @param rawCurrentVersion 客户端当前 SemVer 2.0 版本号
     * @return 三态更新策略视图
     */
    public DesktopUpdatePolicyVO checkUpdatePolicy(
            String rawChannel,
            String rawTarget,
            String rawArch,
            String rawCurrentVersion
    ) {
        String channel = normalizeChannel(rawChannel);
        String target = normalizeTarget(rawTarget);
        String arch = normalizeArch(rawArch);
        DesktopSemVerSupport.SemVer current = DesktopSemVerSupport.parseRequired(rawCurrentVersion, "当前版本号");

        LatestReleaseSelection latest = findLatestPublishedRelease(channel, target, arch);
        if (latest == null) {
            return DesktopUpdatePolicyVO.builder()
                    .updateType(DesktopUpdatePolicyVO.UPDATE_TYPE_UP_TO_DATE)
                    .forceUpdate(false)
                    .build();
        }
        ExtDesktopRelease entity = latest.entity();
        DesktopSemVerSupport.SemVer minSupported = DesktopSemVerSupport.parseOptional(
                entity.getMinSupportedVersion(), "最低兼容版本号"
        );

        String updateType;
        if (minSupported != null && current.compareTo(minSupported) < 0) {
            updateType = DesktopUpdatePolicyVO.UPDATE_TYPE_FORCE;
        } else if (current.compareTo(latest.semVer()) < 0) {
            updateType = DesktopUpdatePolicyVO.UPDATE_TYPE_OPTIONAL;
        } else {
            updateType = DesktopUpdatePolicyVO.UPDATE_TYPE_UP_TO_DATE;
        }
        return DesktopUpdatePolicyVO.builder()
                .updateType(updateType)
                .forceUpdate(DesktopUpdatePolicyVO.UPDATE_TYPE_FORCE.equals(updateType))
                .latestVersion(entity.getVersion())
                .minSupportedVersion(entity.getMinSupportedVersion())
                .releaseNotes(entity.getReleaseNotes())
                .downloadUrl(entity.getDownloadUrl())
                .publishTime(entity.getPublishTime())
                .build();
    }

    private LatestReleaseSelection findLatestPublishedRelease(String channel, String target, String arch) {
        List<ExtDesktopRelease> published = TenantContextHolder.runWithoutTenant(() -> releaseMapper.selectList(
                Wrappers.<ExtDesktopRelease>lambdaQuery()
                        .eq(ExtDesktopRelease::getChannel, channel)
                        .eq(ExtDesktopRelease::getTarget, target)
                        .eq(ExtDesktopRelease::getArch, arch)
                        .eq(ExtDesktopRelease::getStatus, STATUS_PUBLISHED)
        ));
        if (CollectionUtils.isEmpty(published)) {
            return null;
        }
        LatestReleaseSelection best = null;
        for (ExtDesktopRelease item : published) {
            if (item == null || !StringUtils.hasText(item.getVersion())) {
                continue;
            }
            DesktopSemVerSupport.SemVer candidateVer = DesktopSemVerSupport.parseRequired(item.getVersion(), "版本号");
            if (best == null) {
                best = new LatestReleaseSelection(item, candidateVer);
                continue;
            }
            int cmp = candidateVer.compareTo(best.semVer());
            if (cmp > 0 || (cmp == 0 && compareIdDesc(item.getId(), best.entity().getId()) < 0)) {
                best = new LatestReleaseSelection(item, candidateVer);
            }
        }
        return best;
    }

    private ExtDesktopRelease requireRelease(Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_NOT_FOUND);
        }
        ExtDesktopRelease entity = TenantContextHolder.runWithoutTenant(() -> releaseMapper.selectById(id));
        if (entity == null) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_NOT_FOUND);
        }
        return entity;
    }

    private void assertTupleUnique(
            String channel,
            String target,
            String arch,
            String version,
            Long excludeId
    ) {
        LambdaQueryWrapper<ExtDesktopRelease> wrapper = Wrappers.<ExtDesktopRelease>lambdaQuery()
                .eq(ExtDesktopRelease::getChannel, channel)
                .eq(ExtDesktopRelease::getTarget, target)
                .eq(ExtDesktopRelease::getArch, arch)
                .eq(ExtDesktopRelease::getVersion, version);
        if (excludeId != null) {
            wrapper.ne(ExtDesktopRelease::getId, excludeId);
        }
        Long count = TenantContextHolder.runWithoutTenant(() -> releaseMapper.selectCount(wrapper));
        if (count != null && count > 0L) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_DUPLICATE);
        }
    }

    private String validateAndNormalizeDownloadUrl(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "安装包下载地址不能为空");
        }
        String trimmed = rawUrl.trim();
        if (trimmed.length() > MAX_DOWNLOAD_URL_LENGTH) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    "安装包下载地址长度不能超过 " + MAX_DOWNLOAD_URL_LENGTH
            );
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (Character.isISOControl(ch) || Character.isWhitespace(ch)) {
                throw new BusinessException(
                        ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                        "安装包下载地址不得包含空白或控制字符"
                );
            }
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "安装包下载地址格式非法", ex);
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        boolean allowHttp = properties != null && properties.isAllowHttpDownloadUrl();
        if (!"https".equals(scheme) && !(allowHttp && "http".equals(scheme))) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_DOWNLOAD_URL_INSECURE);
        }
        if (!StringUtils.hasText(uri.getHost())) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "安装包下载地址缺少有效主机名");
        }
        return trimmed;
    }

    private static String validateAndNormalizeSignature(String rawSignature) {
        if (!StringUtils.hasText(rawSignature)) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "Ed25519 签名文本不能为空");
        }
        String trimmed = rawSignature.trim();
        if (trimmed.length() > MAX_SIGNATURE_LENGTH) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    "Ed25519 签名文本长度不能超过 " + MAX_SIGNATURE_LENGTH
            );
        }
        String compact = trimmed.replaceAll("\\s+", "");
        if (compact.isEmpty()) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "Ed25519 签名文本不能为空");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(compact);
            if (decoded.length == 0) {
                throw new BusinessException(
                        ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                        "Ed25519 签名文本必须为有效的 Base64 编码"
                );
            }
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    "Ed25519 签名文本必须为有效的 Base64 编码",
                    ex
            );
        }
        return trimmed;
    }

    private static DesktopSemVerSupport.SemVer validateOptionalMinSupported(
            String rawMinSupported,
            DesktopSemVerSupport.SemVer currentVersion
    ) {
        DesktopSemVerSupport.SemVer minSupported = DesktopSemVerSupport.parseOptional(
                rawMinSupported, "最低兼容版本号"
        );
        if (minSupported != null && minSupported.compareTo(currentVersion) > 0) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    "最低兼容版本号不能大于当前发布版本号"
            );
        }
        return minSupported;
    }

    private static String normalizeChannel(String rawChannel) {
        if (!StringUtils.hasText(rawChannel)) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "发布通道不能为空");
        }
        String normalized = rawChannel.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_CHANNELS.contains(normalized)) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    "不支持的发布通道: " + rawChannel + "（仅支持 stable / beta）"
            );
        }
        return normalized;
    }

    private static String normalizeTarget(String rawTarget) {
        if (!StringUtils.hasText(rawTarget)) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "目标系统不能为空");
        }
        String normalized = rawTarget.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_TARGETS.contains(normalized)) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    "不支持的目标系统: " + rawTarget + "（仅支持 windows / darwin / linux）"
            );
        }
        return normalized;
    }

    private static String normalizeArch(String rawArch) {
        if (!StringUtils.hasText(rawArch)) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "目标架构不能为空");
        }
        String normalized = rawArch.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_ARCHES.contains(normalized)) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_RELEASE_INVALID,
                    "不支持的目标架构: " + rawArch + "（仅支持 x86_64 / aarch64）"
            );
        }
        return normalized;
    }

    private static int normalizeStatus(Integer rawStatus, int defaultStatus) {
        if (rawStatus == null) {
            return defaultStatus;
        }
        if (rawStatus != STATUS_PUBLISHED && rawStatus != STATUS_DRAFT_OR_OFFLINE) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID, "发布状态只能为 0 或 1");
        }
        return rawStatus;
    }

    private <T> T executeWithoutTenantTx(Supplier<T> action) {
        return TenantContextHolder.runWithoutTenant(() -> transactionTemplate.execute(status -> action.get()));
    }

    private static int compareIdDesc(Long left, Long right) {
        long l = left != null ? left : 0L;
        long r = right != null ? right : 0L;
        return Long.compare(r, l);
    }

    private static String trimToNull(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        return raw.trim();
    }

    private static DesktopReleaseVO toVO(ExtDesktopRelease entity) {
        return DesktopReleaseVO.builder()
                .id(entity.getId())
                .channel(entity.getChannel())
                .target(entity.getTarget())
                .arch(entity.getArch())
                .version(entity.getVersion())
                .minSupportedVersion(entity.getMinSupportedVersion())
                .downloadUrl(entity.getDownloadUrl())
                .signature(entity.getSignature())
                .releaseNotes(entity.getReleaseNotes())
                .status(entity.getStatus())
                .publishTime(entity.getPublishTime())
                .remark(entity.getRemark())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateBy(entity.getUpdateBy())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private record LatestReleaseSelection(ExtDesktopRelease entity, DesktopSemVerSupport.SemVer semVer) {
    }
}
