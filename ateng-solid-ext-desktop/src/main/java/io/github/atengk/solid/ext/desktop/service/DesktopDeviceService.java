package io.github.atengk.solid.ext.desktop.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.spi.auth.AuthLogoutReasons;
import io.github.atengk.solid.ext.desktop.entity.ExtDesktopDevice;
import io.github.atengk.solid.ext.desktop.enums.DesktopDeviceTrustStatus;
import io.github.atengk.solid.ext.desktop.enums.DesktopOsType;
import io.github.atengk.solid.ext.desktop.enums.DesktopProofAction;
import io.github.atengk.solid.ext.desktop.mapper.ExtDesktopDeviceMapper;
import io.github.atengk.solid.ext.desktop.request.DesktopDeviceActionRequest;
import io.github.atengk.solid.ext.desktop.request.DesktopDeviceHeartbeatRequest;
import io.github.atengk.solid.ext.desktop.request.DesktopDevicePageQuery;
import io.github.atengk.solid.ext.desktop.request.DesktopDeviceProofRequest;
import io.github.atengk.solid.ext.desktop.result.ExtDesktopResultCode;
import io.github.atengk.solid.ext.desktop.support.DesktopDeviceProofSupport;
import io.github.atengk.solid.ext.desktop.support.DesktopDeviceSessionSupport;
import io.github.atengk.solid.ext.desktop.support.DesktopSemVerSupport;
import io.github.atengk.solid.ext.desktop.support.ExtDesktopDeviceAccessSupport;
import io.github.atengk.solid.ext.desktop.support.ExtDesktopDeviceAccessSupport.DeviceActor;
import io.github.atengk.solid.ext.desktop.vo.DesktopDeviceHeartbeatVO;
import io.github.atengk.solid.ext.desktop.vo.DesktopDeviceVO;
import io.github.atengk.solid.ext.desktop.vo.DesktopUpdatePolicyVO;
import io.github.atengk.solid.ext.desktop.vo.DesktopWipeAckVO;
import io.github.atengk.solid.ext.desktop.vo.DesktopWipeCheckVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 企业桌面终端信任台账、认证心跳即时拦截与防伪匿名远程擦除治理核心服务（零 Servlet 依赖）。
 * <p>
 * 主流程概览：
 * <ul>
 *     <li>认证心跳（{@link #heartbeat}）：强锁定真实归属租户 {@code ownerTenantId} 与 {@code X-Client-Device=DESKTOP}，
 *         首次建档或管理员恢复信任后一次性签发明文 {@code deviceSecret}（库内经 {@code StrictEncryptTypeHandler} 密文落盘），
 *         命中 {@code REVOKED}/{@code WIPE_PENDING}/{@code WIPED} 立刻强退并叠加末会话护栏。</li>
 *     <li>匿名防伪擦除（{@link #wipeCheck} / {@link #wipeAck}）：凭 {@code deviceRecordId} 消歧共享工位多账号，
 *         严格校验动作前缀 HMAC-SHA256、时间窗与一次性 {@code nonce}（任一失败统一返 {@code 129012}），
 *         刻意不阻断离职或停租户终端以保障离线隔离库穿透擦除闭环。</li>
 *     <li>员工自助与租户管理员治理：支持本人历史设备查看与遗失自擦、管理员吊销/远程擦除/恢复信任强轮换密钥，
 *         严防自擦当前正在操作的本机设备。</li>
 * </ul>
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class DesktopDeviceService {

    private static final int MAX_DEVICE_NAME_LENGTH = 128;
    private static final int MAX_OS_VERSION_LENGTH = 64;
    private static final int MAX_REASON_LENGTH = 255;
    private static final String DEFAULT_CHANNEL = "stable";
    private static final String DEFAULT_SELF_WIPE_REASON = "员工自助发起远程擦除";
    private static final String USER_DELETED_WIPE_REASON = "账号已删除，自动触发远程擦除";

    private final ExtDesktopDeviceMapper deviceMapper;
    private final DesktopReleaseService releaseService;
    private final ExtDesktopDeviceAccessSupport accessSupport;
    private final DesktopDeviceProofSupport proofSupport;
    private final DesktopDeviceSessionSupport sessionSupport;
    private final TransactionTemplate transactionTemplate;

    // ==================== 1. 客户端认证心跳 ====================

    /**
     * 处理桌面客户端认证心跳：校验请求头与元数据，首次建档或恢复信任后一次性签发防伪密钥，
     * 命中非信任态立即按设备指纹强退并抛出锁定业务错码（{@code 129009}/{@code 129010}/{@code 129011}）。
     *
     * @param request            心跳设备元数据请求体
     * @param clientDeviceHeader 请求头 {@code X-Client-Device}（须为 {@code DESKTOP}）
     * @param deviceIdHeader     请求头 {@code X-Device-Id}
     * @param clientIp           客户端来源 IP（由控制器提取）
     * @return 含 {@code deviceRecordId}、一次性 {@code deviceSecret} 及轻量更新策略的心跳响应
     */
    public DesktopDeviceHeartbeatVO heartbeat(
            DesktopDeviceHeartbeatRequest request,
            String clientDeviceHeader,
            String deviceIdHeader,
            String clientIp
    ) {
        // 1. 强制校验 DESKTOP 请求头与设备元数据参数（任何缺失/越界统一抛 129007）
        String deviceId = accessSupport.requireDesktopHeartbeatDeviceId(clientDeviceHeader, deviceIdHeader);
        NormalizedHeartbeatPayload payload = validateHeartbeatPayload(request);
        DeviceActor actor = accessSupport.requireAuthenticatedOwner();
        String normalizedIp = truncateOrNull(clientIp, 64);
        LocalDateTime now = LocalDateTime.now();

        // 2. 在归属租户上下文内按 (ownerTenantId, userId, deviceId) 检索并处理 4 态机
        HeartbeatOutcome outcome = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                handleHeartbeatInOwnerTenant(actor, deviceId, payload, normalizedIp, now)
        );

        // 3. 若命中非 ACTIVE 态，在事务外即时强退该终端会话（叠加末会话护栏）并抛出锁定错误码
        if (outcome.blockedCode() != null) {
            sessionSupport.kickoutDeviceWithLastSessionGuard(
                    actor.ownerTenantId(),
                    actor.userId(),
                    deviceId,
                    AuthLogoutReasons.ADMIN_KICKOUT
            );
            throw new BusinessException(outcome.blockedCode());
        }

        // 4. 正常 ACTIVE 心跳附带当前通道/系统/架构的轻量更新策略摘要
        DesktopUpdatePolicyVO policy = resolveUpdatePolicyQuietly(
                payload.channel(),
                payload.osType().getReleaseTarget(),
                payload.arch(),
                payload.appVersion()
        );
        return DesktopDeviceHeartbeatVO.builder()
                .deviceRecordId(outcome.deviceRecordId())
                .deviceSecret(outcome.issuedSecret())
                .trustStatus(DesktopDeviceTrustStatus.ACTIVE.getCode())
                .serverTime(now)
                .updateType(policy.getUpdateType())
                .forceUpdate(policy.isForceUpdate())
                .latestVersion(policy.getLatestVersion())
                .minSupportedVersion(policy.getMinSupportedVersion())
                .build();
    }

    // ==================== 2. 匿名防伪远程擦除闭环（离职/停租户穿透） ====================

    /**
     * 匿名防伪远程擦除状态核验（{@code POST /public/ext/desktop/devices/wipe-check}）：
     * 刻意不校验关联用户软删态或租户停用态，确保离职与停服场景下仍可靠穿透下发 {@code 129010}。
     *
     * @param request 防伪签名请求体
     * @return 非 {@code WIPE_PENDING} 状态时返回核验结果；命中 {@code WIPE_PENDING} 直接抛出 {@code 129010}
     */
    public DesktopWipeCheckVO wipeCheck(DesktopDeviceProofRequest request) {
        ExtDesktopDevice record = verifyAnonymousProofOrThrow(request, DesktopProofAction.WIPE_CHECK);
        DesktopDeviceTrustStatus status = DesktopDeviceTrustStatus.fromCode(record.getTrustStatus());
        if (status == DesktopDeviceTrustStatus.WIPE_PENDING) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_DEVICE_WIPE_REQUIRED);
        }
        return DesktopWipeCheckVO.builder()
                .deviceRecordId(record.getId())
                .trustStatus(record.getTrustStatus())
                .wipeRequired(false)
                .revokeReason(record.getRevokeReason())
                .build();
    }

    /**
     * 匿名防伪远程擦除完成审计回执（{@code POST /public/ext/desktop/devices/wipe-ack}）：
     * 原子推进 {@code WIPE_PENDING -> WIPED} 并记录 {@code wipedAt}，对已 {@code WIPED} 设备幂等返回成功。
     *
     * @param request 防伪签名请求体
     * @return 确认后的 {@code WIPED} 状态与回执时间
     */
    public DesktopWipeAckVO wipeAck(DesktopDeviceProofRequest request) {
        ExtDesktopDevice record = verifyAnonymousProofOrThrow(request, DesktopProofAction.WIPE_ACK);
        DesktopDeviceTrustStatus status = DesktopDeviceTrustStatus.fromCode(record.getTrustStatus());
        if (status == DesktopDeviceTrustStatus.WIPED) {
            return DesktopWipeAckVO.builder()
                    .deviceRecordId(record.getId())
                    .trustStatus(DesktopDeviceTrustStatus.WIPED.getCode())
                    .wipedAt(record.getWipedAt())
                    .build();
        }
        if (status != DesktopDeviceTrustStatus.WIPE_PENDING) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                    "仅待擦除（WIPE_PENDING）终端允许上报擦除回执"
            );
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime effectiveWipedAt = TenantContextHolder.runWithoutTenant(() ->
                transactionTemplate.execute(txStatus -> {
                    int updated = deviceMapper.update(
                            null,
                            Wrappers.<ExtDesktopDevice>lambdaUpdate()
                                    .eq(ExtDesktopDevice::getId, record.getId())
                                    .eq(ExtDesktopDevice::getTrustStatus, DesktopDeviceTrustStatus.WIPE_PENDING.getCode())
                                    .set(ExtDesktopDevice::getTrustStatus, DesktopDeviceTrustStatus.WIPED.getCode())
                                    .set(ExtDesktopDevice::getWipedAt, now)
                                    .set(ExtDesktopDevice::getUpdateBy, record.getUsername())
                                    .set(ExtDesktopDevice::getUpdateTime, now)
                    );
                    if (updated > 0) {
                        return now;
                    }
                    // 并发重复回执时回查当前终态保持幂等
                    ExtDesktopDevice refreshed = deviceMapper.selectById(record.getId());
                    if (refreshed != null
                            && DesktopDeviceTrustStatus.WIPED.getCode().equals(refreshed.getTrustStatus())) {
                        return refreshed.getWipedAt();
                    }
                    throw new BusinessException(
                            ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                            "终端状态已变更，无法完成擦除回执"
                    );
                })
        );
        return DesktopWipeAckVO.builder()
                .deviceRecordId(record.getId())
                .trustStatus(DesktopDeviceTrustStatus.WIPED.getCode())
                .wipedAt(effectiveWipedAt)
                .build();
    }

    // ==================== 3. 员工个人终端自服务 ====================

    /**
     * 查询当前登录员工在真实归属租户下的全部历史登记桌面终端列表（标注 {@code currentDevice}，绝不暴露密钥）。
     *
     * @param currentDeviceIdHeader 当前请求携带的可选 {@code X-Device-Id}
     * @return 按最近心跳时间倒序排列的个人终端列表
     */
    public List<DesktopDeviceVO> listMyDevices(String currentDeviceIdHeader) {
        DeviceActor actor = accessSupport.requireAuthenticatedOwner();
        String currentDeviceId = ExtDesktopDeviceAccessSupport.normalizeOptionalDeviceId(currentDeviceIdHeader);
        List<ExtDesktopDevice> devices = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                deviceMapper.selectList(
                        Wrappers.<ExtDesktopDevice>lambdaQuery()
                                .eq(ExtDesktopDevice::getTenantId, actor.ownerTenantId())
                                .eq(ExtDesktopDevice::getUserId, actor.userId())
                                .orderByDesc(ExtDesktopDevice::getLastHeartbeatTime)
                                .orderByDesc(ExtDesktopDevice::getId)
                )
        );
        if (CollectionUtils.isEmpty(devices)) {
            return Collections.emptyList();
        }
        return devices.stream()
                .map(item -> toVO(item, currentDeviceId != null && currentDeviceId.equals(item.getDeviceId())))
                .toList();
    }

    /**
     * 员工对本人名下其他遗失终端发起自助远程擦除（严禁自擦当前发起请求的本机设备，违者抛 {@code 129008}）。
     *
     * @param id                    目标终端记录主键
     * @param request               可选擦除原因请求体
     * @param currentDeviceIdHeader 当前请求携带的 {@code X-Device-Id}
     * @return 更新后的终端视图
     */
    public DesktopDeviceVO wipeMyDevice(
            Long id,
            DesktopDeviceActionRequest request,
            String currentDeviceIdHeader
    ) {
        DeviceActor actor = accessSupport.requireAuthenticatedOwner();
        String reason = normalizeOptionalReason(request != null ? request.getReason() : null, DEFAULT_SELF_WIPE_REASON);
        String currentDeviceId = ExtDesktopDeviceAccessSupport.normalizeOptionalDeviceId(currentDeviceIdHeader);
        LocalDateTime now = LocalDateTime.now();

        ExtDesktopDevice target = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () -> {
            ExtDesktopDevice existing = requireOwnedDevice(actor.ownerTenantId(), actor.userId(), id);
            if (currentDeviceId != null && currentDeviceId.equals(existing.getDeviceId())) {
                throw new BusinessException(
                        ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                        "禁止对当前正在使用的本机设备发起远程擦除"
                );
            }
            DesktopDeviceTrustStatus status = DesktopDeviceTrustStatus.fromCode(existing.getTrustStatus());
            if (status == DesktopDeviceTrustStatus.WIPED) {
                throw new BusinessException(
                        ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                        "目标终端已完成擦除，无需重复发起"
                );
            }
            transactionTemplate.executeWithoutResult(tx -> deviceMapper.update(
                    null,
                    Wrappers.<ExtDesktopDevice>lambdaUpdate()
                            .eq(ExtDesktopDevice::getId, existing.getId())
                            .eq(ExtDesktopDevice::getTenantId, actor.ownerTenantId())
                            .eq(ExtDesktopDevice::getUserId, actor.userId())
                            .set(ExtDesktopDevice::getTrustStatus, DesktopDeviceTrustStatus.WIPE_PENDING.getCode())
                            .set(ExtDesktopDevice::getRevokeReason, reason)
                            .set(ExtDesktopDevice::getWipeRequestedBy, actor.username())
                            .set(ExtDesktopDevice::getWipeRequestedTime, now)
                            .set(ExtDesktopDevice::getUpdateBy, actor.username())
                            .set(ExtDesktopDevice::getUpdateTime, now)
            ));
            return requireOwnedDevice(actor.ownerTenantId(), actor.userId(), id);
        });

        sessionSupport.kickoutDeviceWithLastSessionGuard(
                actor.ownerTenantId(),
                actor.userId(),
                target.getDeviceId(),
                AuthLogoutReasons.USER_LOGOUT
        );
        return toVO(target, false);
    }

    // ==================== 4. 管理端租户终端治理 ====================

    /**
     * 按当前生效工作租户分页查询桌面终端信任台账。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<DesktopDeviceVO> pageDevices(DesktopDevicePageQuery query) {
        DeviceActor actor = accessSupport.requireEffectiveTenantAdmin();
        LambdaQueryWrapper<ExtDesktopDevice> wrapper = Wrappers.<ExtDesktopDevice>lambdaQuery()
                .eq(ExtDesktopDevice::getTenantId, actor.effectiveTenantId())
                .orderByDesc(ExtDesktopDevice::getLastHeartbeatTime)
                .orderByDesc(ExtDesktopDevice::getId);

        if (query != null) {
            if (StringUtils.hasText(query.getTrustStatus())) {
                DesktopDeviceTrustStatus status = DesktopDeviceTrustStatus.fromCode(query.getTrustStatus());
                if (status == null) {
                    throw new BusinessException(
                            ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                            "不支持的信任状态筛选值: " + query.getTrustStatus()
                    );
                }
                wrapper.eq(ExtDesktopDevice::getTrustStatus, status.getCode());
            }
            if (StringUtils.hasText(query.getOsType())) {
                DesktopOsType osType = DesktopOsType.fromCode(query.getOsType());
                if (osType == null) {
                    throw new BusinessException(
                            ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                            "不支持的操作系统筛选值: " + query.getOsType()
                    );
                }
                wrapper.eq(ExtDesktopDevice::getOsType, osType.getCode());
            }
            if (StringUtils.hasText(query.getKeyword())) {
                String kw = query.getKeyword().trim();
                wrapper.and(q -> q.like(ExtDesktopDevice::getUsername, kw)
                        .or().like(ExtDesktopDevice::getDeviceName, kw)
                        .or().like(ExtDesktopDevice::getDeviceId, kw));
            }
        }

        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        Page<ExtDesktopDevice> page = TenantContextHolder.runWithTenant(
                actor.effectiveTenantId(),
                () -> deviceMapper.selectPage(new Page<>(pageNum, pageSize), wrapper)
        );
        List<DesktopDeviceVO> records = CollectionUtils.isEmpty(page.getRecords())
                ? Collections.emptyList()
                : page.getRecords().stream().map(item -> toVO(item, false)).toList();
        return PageResult.of(records, page.getTotal(), pageNum, pageSize);
    }

    /**
     * 按当前生效工作租户查询单条桌面终端审计详情。
     *
     * @param id 终端记录主键
     * @return 终端详情视图
     */
    public DesktopDeviceVO getDeviceDetail(Long id) {
        DeviceActor actor = accessSupport.requireEffectiveTenantAdmin();
        ExtDesktopDevice entity = TenantContextHolder.runWithTenant(
                actor.effectiveTenantId(),
                () -> requireTenantDevice(actor.effectiveTenantId(), id)
        );
        return toVO(entity, false);
    }

    /**
     * 管理端仅吊销终端信任（{@code ACTIVE -> REVOKED}），保留本地隔离库并立即强退该终端会话。
     *
     * @param id      终端记录主键
     * @param request 可选吊销原因
     * @return 更新后的终端视图
     */
    public DesktopDeviceVO revokeDevice(Long id, DesktopDeviceActionRequest request) {
        DeviceActor actor = accessSupport.requireEffectiveTenantAdmin();
        String reason = normalizeOptionalReason(request != null ? request.getReason() : null, null);
        LocalDateTime now = LocalDateTime.now();

        ExtDesktopDevice updated = TenantContextHolder.runWithTenant(actor.effectiveTenantId(), () -> {
            ExtDesktopDevice existing = requireTenantDevice(actor.effectiveTenantId(), id);
            DesktopDeviceTrustStatus status = DesktopDeviceTrustStatus.fromCode(existing.getTrustStatus());
            if (status != DesktopDeviceTrustStatus.ACTIVE) {
                throw new BusinessException(
                        ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                        "仅正常受信任（ACTIVE）终端可执行吊销操作"
                );
            }
            transactionTemplate.executeWithoutResult(tx -> {
                int rows = deviceMapper.update(
                        null,
                        Wrappers.<ExtDesktopDevice>lambdaUpdate()
                                .eq(ExtDesktopDevice::getId, existing.getId())
                                .eq(ExtDesktopDevice::getTenantId, actor.effectiveTenantId())
                                .eq(ExtDesktopDevice::getTrustStatus, DesktopDeviceTrustStatus.ACTIVE.getCode())
                                .set(ExtDesktopDevice::getTrustStatus, DesktopDeviceTrustStatus.REVOKED.getCode())
                                .set(ExtDesktopDevice::getRevokeReason, reason)
                                .set(ExtDesktopDevice::getRevokedBy, actor.username())
                                .set(ExtDesktopDevice::getRevokedTime, now)
                                .set(ExtDesktopDevice::getUpdateBy, actor.username())
                                .set(ExtDesktopDevice::getUpdateTime, now)
                );
                if (rows == 0) {
                    throw new BusinessException(
                            ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                            "终端状态已并发变更，无法执行吊销"
                    );
                }
            });
            return requireTenantDevice(actor.effectiveTenantId(), id);
        });

        sessionSupport.kickoutDeviceWithLastSessionGuard(
                updated.getTenantId(),
                updated.getUserId(),
                updated.getDeviceId(),
                AuthLogoutReasons.ADMIN_KICKOUT
        );
        return toVO(updated, false);
    }

    /**
     * 管理端发起远程安全擦除（{@code ACTIVE|REVOKED -> WIPE_PENDING}），立即强退该终端会话；
     * 严禁管理员误擦自己当前正在发起请求的本机桌面设备（违者抛 {@code 129008}）。
     *
     * @param id                    终端记录主键
     * @param request               可选擦除原因
     * @param currentDeviceIdHeader 管理员当前请求携带的可选 {@code X-Device-Id}
     * @return 更新后的终端视图
     */
    public DesktopDeviceVO wipeDevice(
            Long id,
            DesktopDeviceActionRequest request,
            String currentDeviceIdHeader
    ) {
        DeviceActor actor = accessSupport.requireEffectiveTenantAdmin();
        String reason = normalizeOptionalReason(request != null ? request.getReason() : null, null);
        String currentDeviceId = ExtDesktopDeviceAccessSupport.normalizeOptionalDeviceId(currentDeviceIdHeader);
        LocalDateTime now = LocalDateTime.now();

        ExtDesktopDevice updated = TenantContextHolder.runWithTenant(actor.effectiveTenantId(), () -> {
            ExtDesktopDevice existing = requireTenantDevice(actor.effectiveTenantId(), id);
            if (currentDeviceId != null
                    && Objects.equals(existing.getTenantId(), actor.ownerTenantId())
                    && Objects.equals(existing.getUserId(), actor.userId())
                    && currentDeviceId.equals(existing.getDeviceId())) {
                throw new BusinessException(
                        ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                        "禁止对管理员自身当前正在操作的本机设备发起远程擦除"
                );
            }
            DesktopDeviceTrustStatus status = DesktopDeviceTrustStatus.fromCode(existing.getTrustStatus());
            if (status != DesktopDeviceTrustStatus.ACTIVE && status != DesktopDeviceTrustStatus.REVOKED) {
                throw new BusinessException(
                        ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                        "仅正常（ACTIVE）或已吊销（REVOKED）终端可发起远程擦除"
                );
            }
            transactionTemplate.executeWithoutResult(tx -> {
                int rows = deviceMapper.update(
                        null,
                        Wrappers.<ExtDesktopDevice>lambdaUpdate()
                                .eq(ExtDesktopDevice::getId, existing.getId())
                                .eq(ExtDesktopDevice::getTenantId, actor.effectiveTenantId())
                                .in(
                                        ExtDesktopDevice::getTrustStatus,
                                        DesktopDeviceTrustStatus.ACTIVE.getCode(),
                                        DesktopDeviceTrustStatus.REVOKED.getCode()
                                )
                                .set(ExtDesktopDevice::getTrustStatus, DesktopDeviceTrustStatus.WIPE_PENDING.getCode())
                                .set(ExtDesktopDevice::getRevokeReason, reason)
                                .set(ExtDesktopDevice::getWipeRequestedBy, actor.username())
                                .set(ExtDesktopDevice::getWipeRequestedTime, now)
                                .set(ExtDesktopDevice::getUpdateBy, actor.username())
                                .set(ExtDesktopDevice::getUpdateTime, now)
                );
                if (rows == 0) {
                    throw new BusinessException(
                            ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                            "终端状态已并发变更，无法发起远程擦除"
                    );
                }
            });
            return requireTenantDevice(actor.effectiveTenantId(), id);
        });

        sessionSupport.kickoutDeviceWithLastSessionGuard(
                updated.getTenantId(),
                updated.getUserId(),
                updated.getDeviceId(),
                AuthLogoutReasons.ADMIN_KICKOUT
        );
        return toVO(updated, false);
    }

    /**
     * 管理端恢复终端信任（仅允许 {@code REVOKED|WIPED -> ACTIVE}）：
     * 强制清空既有 {@code device_secret_enc} 使旧防伪密钥立即作废，迫使终端下次认证心跳重新换领全新密钥。
     *
     * @param id 终端记录主键
     * @return 恢复信任后的终端视图
     */
    public DesktopDeviceVO trustDevice(Long id) {
        DeviceActor actor = accessSupport.requireEffectiveTenantAdmin();
        LocalDateTime now = LocalDateTime.now();

        ExtDesktopDevice updated = TenantContextHolder.runWithTenant(actor.effectiveTenantId(), () -> {
            ExtDesktopDevice existing = requireTenantDevice(actor.effectiveTenantId(), id);
            DesktopDeviceTrustStatus status = DesktopDeviceTrustStatus.fromCode(existing.getTrustStatus());
            if (status != DesktopDeviceTrustStatus.REVOKED && status != DesktopDeviceTrustStatus.WIPED) {
                throw new BusinessException(
                        ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                        "仅已吊销（REVOKED）或已擦除（WIPED）终端允许恢复信任"
                );
            }
            transactionTemplate.executeWithoutResult(tx -> {
                int rows = deviceMapper.update(
                        null,
                        Wrappers.<ExtDesktopDevice>lambdaUpdate()
                                .eq(ExtDesktopDevice::getId, existing.getId())
                                .eq(ExtDesktopDevice::getTenantId, actor.effectiveTenantId())
                                .in(
                                        ExtDesktopDevice::getTrustStatus,
                                        DesktopDeviceTrustStatus.REVOKED.getCode(),
                                        DesktopDeviceTrustStatus.WIPED.getCode()
                                )
                                .set(ExtDesktopDevice::getTrustStatus, DesktopDeviceTrustStatus.ACTIVE.getCode())
                                // 强制清空旧防伪密钥密文，立即废止泄露凭据并触发下次心跳重签
                                .set(ExtDesktopDevice::getDeviceSecretEnc, null)
                                .set(ExtDesktopDevice::getRevokeReason, null)
                                .set(ExtDesktopDevice::getRevokedBy, null)
                                .set(ExtDesktopDevice::getRevokedTime, null)
                                .set(ExtDesktopDevice::getWipeRequestedBy, null)
                                .set(ExtDesktopDevice::getWipeRequestedTime, null)
                                .set(ExtDesktopDevice::getWipedAt, null)
                                .set(ExtDesktopDevice::getUpdateBy, actor.username())
                                .set(ExtDesktopDevice::getUpdateTime, now)
                );
                if (rows == 0) {
                    throw new BusinessException(
                            ExtDesktopResultCode.DESKTOP_DEVICE_STATE_INVALID,
                            "终端状态已并发变更，无法恢复信任"
                    );
                }
            });
            return requireTenantDevice(actor.effectiveTenantId(), id);
        });
        return toVO(updated, false);
    }

    // ==================== 5. 离职用户删除联动 ====================

    /**
     * 响应 {@code UserDeletedEvent} 将离职员工在指定租户下的全部 {@code ACTIVE}/{@code REVOKED} 桌面终端
     * 批量推进至 {@code WIPE_PENDING}，并按设备指纹执行会话强退。
     *
     * @param tenantId 离职员工所属租户主键
     * @param userIds  被删除员工主键集合
     * @return 本次推进为 {@code WIPE_PENDING} 的终端台数
     */
    public int markDevicesWipePendingForDeletedUsers(Long tenantId, List<Long> userIds) {
        if (tenantId == null || CollectionUtils.isEmpty(userIds)) {
            return 0;
        }
        List<Long> validIds = userIds.stream()
                .filter(uid -> uid != null && uid > 0L)
                .distinct()
                .toList();
        if (validIds.isEmpty()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();

        List<ExtDesktopDevice> affected = TenantContextHolder.runWithTenant(tenantId, () ->
                transactionTemplate.execute(tx -> {
                    List<ExtDesktopDevice> targets = deviceMapper.selectList(
                            Wrappers.<ExtDesktopDevice>lambdaQuery()
                                    .eq(ExtDesktopDevice::getTenantId, tenantId)
                                    .in(ExtDesktopDevice::getUserId, validIds)
                                    .in(
                                            ExtDesktopDevice::getTrustStatus,
                                            DesktopDeviceTrustStatus.ACTIVE.getCode(),
                                            DesktopDeviceTrustStatus.REVOKED.getCode()
                                    )
                    );
                    if (CollectionUtils.isEmpty(targets)) {
                        return Collections.emptyList();
                    }
                    List<Long> deviceRecordIds = targets.stream().map(ExtDesktopDevice::getId).toList();
                    deviceMapper.update(
                            null,
                            Wrappers.<ExtDesktopDevice>lambdaUpdate()
                                    .eq(ExtDesktopDevice::getTenantId, tenantId)
                                    .in(ExtDesktopDevice::getId, deviceRecordIds)
                                    .in(
                                            ExtDesktopDevice::getTrustStatus,
                                            DesktopDeviceTrustStatus.ACTIVE.getCode(),
                                            DesktopDeviceTrustStatus.REVOKED.getCode()
                                    )
                                    .set(ExtDesktopDevice::getTrustStatus, DesktopDeviceTrustStatus.WIPE_PENDING.getCode())
                                    .set(ExtDesktopDevice::getRevokeReason, USER_DELETED_WIPE_REASON)
                                    .set(ExtDesktopDevice::getWipeRequestedBy, "SYSTEM")
                                    .set(ExtDesktopDevice::getWipeRequestedTime, now)
                                    .set(ExtDesktopDevice::getUpdateBy, "SYSTEM")
                                    .set(ExtDesktopDevice::getUpdateTime, now)
                    );
                    return targets;
                })
        );
        if (CollectionUtils.isEmpty(affected)) {
            return 0;
        }
        for (ExtDesktopDevice device : affected) {
            sessionSupport.kickoutDeviceOnly(tenantId, device.getUserId(), device.getDeviceId());
        }
        return affected.size();
    }

    // ==================== 内部辅助方法 ====================

    private HeartbeatOutcome handleHeartbeatInOwnerTenant(
            DeviceActor actor,
            String deviceId,
            NormalizedHeartbeatPayload payload,
            String clientIp,
            LocalDateTime now
    ) {
        ExtDesktopDevice existing = selectByOwnerAndDeviceId(actor.ownerTenantId(), actor.userId(), deviceId);
        if (existing == null) {
            try {
                return createInitialDeviceInTx(actor, deviceId, payload, clientIp, now);
            } catch (DuplicateKeyException ex) {
                // 并发首次心跳命中唯一约束时回查既有记录并按当前状态分支处理
                existing = selectByOwnerAndDeviceId(actor.ownerTenantId(), actor.userId(), deviceId);
                if (existing == null) {
                    throw ex;
                }
            }
        }

        DesktopDeviceTrustStatus status = DesktopDeviceTrustStatus.fromCode(existing.getTrustStatus());
        if (status == DesktopDeviceTrustStatus.REVOKED) {
            return HeartbeatOutcome.blocked(ExtDesktopResultCode.DESKTOP_DEVICE_REVOKED);
        }
        if (status == DesktopDeviceTrustStatus.WIPE_PENDING) {
            return HeartbeatOutcome.blocked(ExtDesktopResultCode.DESKTOP_DEVICE_WIPE_REQUIRED);
        }
        if (status == DesktopDeviceTrustStatus.WIPED) {
            return HeartbeatOutcome.blocked(ExtDesktopResultCode.DESKTOP_DEVICE_ALREADY_WIPED);
        }

        // ACTIVE 状态：仅当管理员刚执行“恢复信任”清空了旧密钥时重新签发并经 updateById 加密落盘
        boolean needRotateSecret = !StringUtils.hasText(existing.getDeviceSecretEnc());
        ExtDesktopDevice activeRecord = existing;
        String rotatedSecret = transactionTemplate.execute(tx -> {
            if (needRotateSecret) {
                String newSecret = proofSupport.generateDeviceSecret();
                activeRecord.setUsername(actor.username());
                activeRecord.setDeviceName(payload.deviceName());
                activeRecord.setOsType(payload.osType().getCode());
                activeRecord.setOsVersion(payload.osVersion());
                activeRecord.setArch(payload.arch());
                activeRecord.setAppVersion(payload.appVersion());
                activeRecord.setChannel(payload.channel());
                activeRecord.setDeviceSecretEnc(newSecret);
                activeRecord.setLastIp(clientIp);
                activeRecord.setLastHeartbeatTime(now);
                activeRecord.setUpdateBy(actor.username());
                activeRecord.setUpdateTime(now);
                // 走 updateById 确保 StrictEncryptTypeHandler 对新密钥透明加密落库
                deviceMapper.updateById(activeRecord);
                return newSecret;
            }
            // 常规活跃心跳仅刷新元数据与心跳时间，绝不触碰 device_secret_enc 密文列
            deviceMapper.update(
                    null,
                    Wrappers.<ExtDesktopDevice>lambdaUpdate()
                            .eq(ExtDesktopDevice::getId, activeRecord.getId())
                            .eq(ExtDesktopDevice::getTenantId, actor.ownerTenantId())
                            .eq(ExtDesktopDevice::getUserId, actor.userId())
                            .set(ExtDesktopDevice::getUsername, actor.username())
                            .set(ExtDesktopDevice::getDeviceName, payload.deviceName())
                            .set(ExtDesktopDevice::getOsType, payload.osType().getCode())
                            .set(ExtDesktopDevice::getOsVersion, payload.osVersion())
                            .set(ExtDesktopDevice::getArch, payload.arch())
                            .set(ExtDesktopDevice::getAppVersion, payload.appVersion())
                            .set(ExtDesktopDevice::getChannel, payload.channel())
                            .set(ExtDesktopDevice::getLastIp, clientIp)
                            .set(ExtDesktopDevice::getLastHeartbeatTime, now)
                            .set(ExtDesktopDevice::getUpdateBy, actor.username())
                            .set(ExtDesktopDevice::getUpdateTime, now)
            );
            return null;
        });

        return HeartbeatOutcome.active(activeRecord.getId(), rotatedSecret);
    }

    private HeartbeatOutcome createInitialDeviceInTx(
            DeviceActor actor,
            String deviceId,
            NormalizedHeartbeatPayload payload,
            String clientIp,
            LocalDateTime now
    ) {
        return transactionTemplate.execute(tx -> {
            String plainSecret = proofSupport.generateDeviceSecret();
            ExtDesktopDevice created = new ExtDesktopDevice();
            created.setTenantId(actor.ownerTenantId());
            created.setUserId(actor.userId());
            created.setUsername(actor.username());
            created.setDeviceId(deviceId);
            created.setDeviceName(payload.deviceName());
            created.setOsType(payload.osType().getCode());
            created.setOsVersion(payload.osVersion());
            created.setArch(payload.arch());
            created.setAppVersion(payload.appVersion());
            created.setChannel(payload.channel());
            // insert 经 StrictEncryptTypeHandler 自动随机 IV 加密落库
            created.setDeviceSecretEnc(plainSecret);
            created.setTrustStatus(DesktopDeviceTrustStatus.ACTIVE.getCode());
            created.setLastIp(clientIp);
            created.setLastHeartbeatTime(now);
            created.setCreateBy(actor.username());
            created.setCreateTime(now);
            created.setUpdateBy(actor.username());
            created.setUpdateTime(now);
            deviceMapper.insert(created);
            return HeartbeatOutcome.active(created.getId(), plainSecret);
        });
    }

    /**
     * 执行匿名防伪擦除统一核验（防枚举：记录缺失、设备号不匹配、密钥已轮换清空、时钟超窗、签名无效或 nonce 重放均统一抛 129012）。
     */
    private ExtDesktopDevice verifyAnonymousProofOrThrow(
            DesktopDeviceProofRequest request,
            DesktopProofAction action
    ) {
        if (request == null
                || request.getDeviceRecordId() == null
                || request.getDeviceRecordId() <= 0L
                || !ExtDesktopDeviceAccessSupport.isValidDeviceId(request.getDeviceId())
                || !proofSupport.isTimestampWithinSkew(request.getTimestamp())
                || !proofSupport.isValidNonceFormat(request.getNonce())
                || !StringUtils.hasText(request.getSignature())) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_DEVICE_PROOF_INVALID);
        }

        String trimmedDeviceId = request.getDeviceId().trim();
        String trimmedNonce = request.getNonce().trim();

        // 绕过租户拦截器按主键直查记录，且刻意不复核员工软删与租户停用态（保障离职/停租户穿透擦除）
        ExtDesktopDevice record = TenantContextHolder.runWithoutTenant(
                () -> deviceMapper.selectById(request.getDeviceRecordId())
        );
        if (record == null
                || !trimmedDeviceId.equals(record.getDeviceId())
                || !StringUtils.hasText(record.getDeviceSecretEnc())) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_DEVICE_PROOF_INVALID);
        }

        // 先恒定时间验签再抢占一次性 nonce，防止无效伪造请求耗尽合法终端的随机串
        boolean signatureValid = proofSupport.verifySignature(
                record.getDeviceSecretEnc(),
                action,
                record.getId(),
                record.getDeviceId(),
                request.getTimestamp(),
                trimmedNonce,
                request.getSignature()
        );
        if (!signatureValid || !proofSupport.tryConsumeNonce(record.getId(), trimmedNonce)) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_DEVICE_PROOF_INVALID);
        }
        return record;
    }

    private DesktopUpdatePolicyVO resolveUpdatePolicyQuietly(
            String channel,
            String target,
            String arch,
            String appVersion
    ) {
        if (!StringUtils.hasText(arch)) {
            return DesktopUpdatePolicyVO.builder()
                    .updateType(DesktopUpdatePolicyVO.UPDATE_TYPE_UP_TO_DATE)
                    .forceUpdate(false)
                    .build();
        }
        return releaseService.checkUpdatePolicy(channel, target, arch, appVersion);
    }

    private ExtDesktopDevice selectByOwnerAndDeviceId(Long tenantId, Long userId, String deviceId) {
        return deviceMapper.selectOne(
                Wrappers.<ExtDesktopDevice>lambdaQuery()
                        .eq(ExtDesktopDevice::getTenantId, tenantId)
                        .eq(ExtDesktopDevice::getUserId, userId)
                        .eq(ExtDesktopDevice::getDeviceId, deviceId)
        );
    }

    private ExtDesktopDevice requireOwnedDevice(Long tenantId, Long userId, Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_DEVICE_NOT_FOUND);
        }
        ExtDesktopDevice entity = deviceMapper.selectOne(
                Wrappers.<ExtDesktopDevice>lambdaQuery()
                        .eq(ExtDesktopDevice::getId, id)
                        .eq(ExtDesktopDevice::getTenantId, tenantId)
                        .eq(ExtDesktopDevice::getUserId, userId)
        );
        if (entity == null) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_DEVICE_NOT_FOUND);
        }
        return entity;
    }

    private ExtDesktopDevice requireTenantDevice(Long tenantId, Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_DEVICE_NOT_FOUND);
        }
        ExtDesktopDevice entity = deviceMapper.selectOne(
                Wrappers.<ExtDesktopDevice>lambdaQuery()
                        .eq(ExtDesktopDevice::getId, id)
                        .eq(ExtDesktopDevice::getTenantId, tenantId)
        );
        if (entity == null) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_DEVICE_NOT_FOUND);
        }
        return entity;
    }

    private static NormalizedHeartbeatPayload validateHeartbeatPayload(DesktopDeviceHeartbeatRequest request) {
        if (request == null) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                    "心跳请求体不能为空"
            );
        }
        DesktopOsType osType = DesktopOsType.fromCode(request.getOsType());
        if (osType == null) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                    "操作系统类型必须为 WINDOWS、MACOS 或 LINUX"
            );
        }
        String appVersion;
        try {
            appVersion = DesktopSemVerSupport.parseRequired(request.getAppVersion(), "客户端版本号").raw();
        } catch (BusinessException ex) {
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID, ex.getMessage(), ex);
        }

        String channel = StringUtils.hasText(request.getChannel())
                ? request.getChannel().trim().toLowerCase(Locale.ROOT)
                : DEFAULT_CHANNEL;
        if (!DesktopReleaseService.ALLOWED_CHANNELS.contains(channel)) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                    "客户端订阅通道仅支持 stable 或 beta"
            );
        }

        String arch = null;
        if (StringUtils.hasText(request.getArch())) {
            arch = request.getArch().trim().toLowerCase(Locale.ROOT);
            if (!DesktopReleaseService.ALLOWED_ARCHES.contains(arch)) {
                throw new BusinessException(
                        ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                        "客户端架构仅支持 x86_64 或 aarch64"
                );
            }
        }

        String deviceName = trimToNull(request.getDeviceName());
        if (deviceName != null && deviceName.length() > MAX_DEVICE_NAME_LENGTH) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                    "终端名称长度不能超过 " + MAX_DEVICE_NAME_LENGTH + " 字符"
            );
        }
        String osVersion = trimToNull(request.getOsVersion());
        if (osVersion != null && osVersion.length() > MAX_OS_VERSION_LENGTH) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                    "系统版本摘要长度不能超过 " + MAX_OS_VERSION_LENGTH + " 字符"
            );
        }
        return new NormalizedHeartbeatPayload(deviceName, osType, osVersion, arch, appVersion, channel);
    }

    private static String normalizeOptionalReason(String rawReason, String defaultReason) {
        String trimmed = trimToNull(rawReason);
        if (trimmed == null) {
            return defaultReason;
        }
        if (trimmed.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                    "操作原因长度不能超过 " + MAX_REASON_LENGTH + " 字符"
            );
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }

    private static String truncateOrNull(String value, int maxLen) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }

    private static DesktopDeviceVO toVO(ExtDesktopDevice entity, boolean currentDevice) {
        return DesktopDeviceVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .username(entity.getUsername())
                .deviceId(entity.getDeviceId())
                .deviceName(entity.getDeviceName())
                .osType(entity.getOsType())
                .osVersion(entity.getOsVersion())
                .arch(entity.getArch())
                .appVersion(entity.getAppVersion())
                .channel(entity.getChannel())
                .trustStatus(entity.getTrustStatus())
                .lastIp(entity.getLastIp())
                .lastHeartbeatTime(entity.getLastHeartbeatTime())
                .revokeReason(entity.getRevokeReason())
                .revokedBy(entity.getRevokedBy())
                .revokedTime(entity.getRevokedTime())
                .wipeRequestedBy(entity.getWipeRequestedBy())
                .wipeRequestedTime(entity.getWipeRequestedTime())
                .wipedAt(entity.getWipedAt())
                .currentDevice(currentDevice)
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private record NormalizedHeartbeatPayload(
            String deviceName,
            DesktopOsType osType,
            String osVersion,
            String arch,
            String appVersion,
            String channel
    ) {
    }

    private record HeartbeatOutcome(
            Long deviceRecordId,
            String issuedSecret,
            ExtDesktopResultCode blockedCode
    ) {
        private static HeartbeatOutcome active(Long id, String issuedSecret) {
            return new HeartbeatOutcome(id, issuedSecret, null);
        }

        private static HeartbeatOutcome blocked(ExtDesktopResultCode code) {
            return new HeartbeatOutcome(null, null, code);
        }
    }
}
