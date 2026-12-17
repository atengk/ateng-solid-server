package io.github.atengk.solid.ext.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.entity.ExtPayRefund;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayRefundMapper;
import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.request.PayMerchantCreateRequest;
import io.github.atengk.solid.ext.pay.request.PayMerchantPageQuery;
import io.github.atengk.solid.ext.pay.request.PayMerchantStatusUpdateRequest;
import io.github.atengk.solid.ext.pay.request.PayMerchantUpdateRequest;
import io.github.atengk.solid.ext.pay.support.ExtPayMerchantCacheCoordinator;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import io.github.atengk.solid.ext.pay.support.PayMerchantCodec;
import io.github.atengk.solid.ext.pay.support.PayMerchantConfigValidator;
import io.github.atengk.solid.ext.pay.vo.PayMerchantDetailVO;
import io.github.atengk.solid.ext.pay.vo.PayMerchantOptionVO;
import io.github.atengk.solid.ext.pay.vo.PayMerchantPageItemVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 支付中心多租户商户双列加密托管与生命周期治理核心服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class PayMerchantService {

    private final ExtPayMerchantMapper merchantMapper;
    private final ExtPayOrderMapper orderMapper;
    private final ExtPayRefundMapper refundMapper;
    private final PayMerchantConfigValidator configValidator;
    private final PayMerchantCodec merchantCodec;
    private final ExtPayMerchantCacheCoordinator cacheCoordinator;
    private final SolidExtPayProperties properties;
    private final Environment environment;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 分页查询当前租户支付商户列表（仅返回配置状态布尔、掩码摘要与只读回调地址）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<PayMerchantPageItemVO> pageMerchants(PayMerchantPageQuery query) {
        Long tenantId = requireEffectiveTenantId();
        PayMerchantPageQuery safeQuery = query != null ? query : new PayMerchantPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtPayMerchant> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtPayMerchant::getTenantId, tenantId);
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayMerchant::getMerchantName, safeQuery.getMerchantName());
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayMerchant::getMerchantCode, safeQuery.getMerchantCode());

        String rawChannel = PayLogicalKeySupport.trimToNull(safeQuery.getChannelType());
        if (rawChannel != null) {
            PayChannelType channel = PayLogicalKeySupport.parseChannelTypeStrict(rawChannel);
            wrapper.eq(ExtPayMerchant::getChannelType, channel.name());
        }
        if (safeQuery.getStatus() != null) {
            wrapper.eq(ExtPayMerchant::getStatus, safeQuery.getStatus());
        }
        wrapper.orderByDesc(ExtPayMerchant::getIsDefault)
                .orderByDesc(ExtPayMerchant::getUpdateTime)
                .orderByDesc(ExtPayMerchant::getId);

        Page<ExtPayMerchant> page = merchantMapper.selectPage(new Page<>(current, size), wrapper);
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return PayLogicalKeySupport.toPageResult(page, merchantCodec::toPageItemVO);
    }

    /**
     * 查询当前租户启用态商户下拉选项。
     *
     * @param channelType 可选渠道类型过滤
     * @return 启用商户精简列表
     */
    public List<PayMerchantOptionVO> listMerchantOptions(String channelType) {
        Long tenantId = requireEffectiveTenantId();
        LambdaQueryWrapper<ExtPayMerchant> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtPayMerchant::getTenantId, tenantId)
                .eq(ExtPayMerchant::getStatus, 0);
        String rawChannel = PayLogicalKeySupport.trimToNull(channelType);
        if (rawChannel != null) {
            PayChannelType channel = PayLogicalKeySupport.parseChannelTypeStrict(rawChannel);
            wrapper.eq(ExtPayMerchant::getChannelType, channel.name());
        }
        wrapper.orderByDesc(ExtPayMerchant::getIsDefault)
                .orderByAsc(ExtPayMerchant::getMerchantName)
                .orderByAsc(ExtPayMerchant::getId);

        List<ExtPayMerchant> list = merchantMapper.selectList(wrapper);
        if (CollectionUtils.isEmpty(list)) {
            return Collections.emptyList();
        }
        return list.stream().map(merchantCodec::toOptionVO).toList();
    }

    /**
     * 查询单个支付商户详情（含公开配置与敏感凭据配置状态，永不返回明文密钥）。
     *
     * @param id 商户主键
     * @return 商户详情视图
     */
    public PayMerchantDetailVO getMerchantDetail(Long id) {
        Long tenantId = requireEffectiveTenantId();
        return merchantCodec.toDetailVO(requireMerchantInTenant(tenantId, id));
    }

    /**
     * 新增支付商户配置，强校验 PKCS#8 私钥、32 字节 APIv3Key 与 X.509 证书并生成唯一 24 位防伪回调令牌。
     *
     * @param request 新增参数
     * @return 创建后的商户详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PayMerchantDetailVO createMerchant(PayMerchantCreateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        String merchantCode = PayLogicalKeySupport.trimToNull(request.getMerchantCode());
        if (!PayLogicalKeySupport.isValidMerchantCode(merchantCode)) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    "商户编码格式不合法（须以字母或数字开头，仅限字母/数字/点/下划线/连字符，长度 1~64）");
        }
        PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(request.getChannelType());

        // 1. 校验同租户商户编码唯一性
        Long existsCount = merchantMapper.selectCount(Wrappers.<ExtPayMerchant>lambdaQuery()
                .eq(ExtPayMerchant::getTenantId, tenantId)
                .eq(ExtPayMerchant::getMerchantCode, merchantCode));
        if (existsCount != null && existsCount > 0L) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_CODE_EXISTS);
        }

        // 2. 校验、清洗并生成必要默认密钥（MOCK 留空自动生成 32B 随机密钥）
        PayMerchantConfigValidator.ValidatedConfigs validated = configValidator.validateAndMerge(
                channelType,
                request.getPublicConfig(),
                request.getSecretConfig(),
                null,
                null,
                true
        );

        boolean setDefault = Boolean.TRUE.equals(request.getIsDefault());
        if (setDefault) {
            clearChannelDefault(tenantId, channelType.name(), null);
        }

        ExtPayMerchant entity = new ExtPayMerchant();
        entity.setTenantId(tenantId);
        entity.setMerchantName(request.getMerchantName().trim());
        entity.setMerchantCode(merchantCode);
        entity.setChannelType(channelType.name());
        entity.setAppId(validated.publicConfig().getAppId());
        entity.setExternalMchId(validated.publicConfig().getMchId());
        entity.setNotifyToken(generateUniqueNotifyToken());
        entity.setPublicConfigJson(merchantCodec.encodePublic(validated.publicConfig()));
        entity.setSecretConfigJson(merchantCodec.encodeSecret(validated.secretConfig()));
        entity.setIsDefault(setDefault ? 1 : 0);
        entity.setStatus(Boolean.FALSE.equals(request.getEnabled()) ? 1 : 0);
        entity.setRemark(PayLogicalKeySupport.trimToNull(request.getRemark()));

        // 3. 落库并注册事务提交后缓存驱逐（抵消此前可能命中的注册表负缓存）
        try {
            merchantMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_CODE_EXISTS, ex);
        }
        cacheCoordinator.evictAfterCommit(tenantId, entity.getMerchantCode(), entity.getChannelType(), null);
        return merchantCodec.toDetailVO(entity);
    }

    /**
     * 编辑支付商户配置（编码与渠道不可变，敏感凭据留空保留原值，模式切换主动擦除旧模式密文）。
     *
     * @param id      商户主键
     * @param request 编辑参数
     * @return 更新后的商户详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PayMerchantDetailVO updateMerchant(Long id, PayMerchantUpdateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        ExtPayMerchant entity = requireMerchantInTenant(tenantId, id);
        PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(entity.getChannelType());
        PayMerchantSecretConfig existingSecret = merchantCodec.decodeSecret(entity.getSecretConfigJson());

        // 1. 合并增量密文并执行模式切换旧密文清理与格式强校验
        PayMerchantConfigValidator.ValidatedConfigs validated = configValidator.validateAndMerge(
                channelType,
                request.getPublicConfig(),
                request.getSecretConfig(),
                existingSecret,
                request.getClearSecretFields(),
                false
        );

        if (request.getIsDefault() != null) {
            if (Boolean.TRUE.equals(request.getIsDefault())) {
                clearChannelDefault(tenantId, entity.getChannelType(), entity.getId());
                entity.setIsDefault(1);
            } else {
                entity.setIsDefault(0);
            }
        }

        entity.setMerchantName(request.getMerchantName().trim());
        entity.setAppId(validated.publicConfig().getAppId());
        entity.setExternalMchId(validated.publicConfig().getMchId());
        entity.setPublicConfigJson(merchantCodec.encodePublic(validated.publicConfig()));
        entity.setSecretConfigJson(merchantCodec.encodeSecret(validated.secretConfig()));
        entity.setRemark(PayLogicalKeySupport.trimToNull(request.getRemark()));

        // 2. 更新记录并广播集群缓存热驱逐
        merchantMapper.updateById(entity);
        cacheCoordinator.evictAfterCommit(tenantId, entity.getMerchantCode(), entity.getChannelType(), entity.getNotifyToken());
        return merchantCodec.toDetailVO(entity);
    }

    /**
     * 切换支付商户启用/停用状态（停用仅拦截新收单，保障在途订单回调/退款/对账闭环）。
     *
     * @param id      商户主键
     * @param request 目标启停状态
     * @return 更新后的商户详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PayMerchantDetailVO updateMerchantStatus(Long id, PayMerchantStatusUpdateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        ExtPayMerchant entity = requireMerchantInTenant(tenantId, id);
        boolean enable = Boolean.TRUE.equals(request.getEnabled());
        if (enable
                && PayChannelType.MOCK.name().equals(entity.getChannelType())
                && PayLogicalKeySupport.isProductionProfile(environment)
                && !properties.isAllowMockInProd()) {
            throw new BusinessException(ExtPayResultCode.PAY_MOCK_FORBIDDEN_IN_PROD);
        }

        entity.setStatus(enable ? 0 : 1);
        merchantMapper.updateById(entity);
        cacheCoordinator.evictAfterCommit(tenantId, entity.getMerchantCode(), entity.getChannelType(), entity.getNotifyToken());
        return merchantCodec.toDetailVO(entity);
    }

    /**
     * 独立轮换 24 位高熵防伪回调令牌，并立即广播驱逐旧令牌路由缓存。
     *
     * @param id 商户主键
     * @return 更新后的商户详情视图（含新完整回调 URL）
     */
    @Transactional(rollbackFor = Exception.class)
    public PayMerchantDetailVO rotateNotifyToken(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtPayMerchant entity = requireMerchantInTenant(tenantId, id);
        String oldToken = entity.getNotifyToken();
        entity.setNotifyToken(generateUniqueNotifyToken());
        merchantMapper.updateById(entity);
        cacheCoordinator.evictAfterCommit(tenantId, entity.getMerchantCode(), entity.getChannelType(), oldToken);
        return merchantCodec.toDetailVO(entity);
    }

    /**
     * 软删无历史流水的支付商户（支持逗号分隔批量 ID；若存在任一订单或退款单则硬拦截）。
     *
     * @param rawIds 逗号分隔的商户主键列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteMerchants(String rawIds) {
        Long tenantId = requireEffectiveTenantId();
        List<Long> ids = parseIds(rawIds);
        List<ExtPayMerchant> targets = new ArrayList<>(ids.size());

        // 1. 逐一校验归属租户并强检无任何历史订单或退款单
        for (Long id : ids) {
            ExtPayMerchant entity = requireMerchantInTenant(tenantId, id);
            Long orderCount = orderMapper.selectCount(Wrappers.<ExtPayOrder>lambdaQuery()
                    .eq(ExtPayOrder::getTenantId, tenantId)
                    .eq(ExtPayOrder::getMerchantId, entity.getId()));
            Long refundCount = refundMapper.selectCount(Wrappers.<ExtPayRefund>lambdaQuery()
                    .eq(ExtPayRefund::getTenantId, tenantId)
                    .eq(ExtPayRefund::getMerchantId, entity.getId()));
            if ((orderCount != null && orderCount > 0L) || (refundCount != null && refundCount > 0L)) {
                throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_HAS_ORDERS);
            }
            targets.add(entity);
        }

        // 2. 执行逻辑删除（主键占位）并在事务提交后热驱逐缓存
        for (ExtPayMerchant target : targets) {
            merchantMapper.deleteById(target.getId());
            cacheCoordinator.evictAfterCommit(
                    tenantId, target.getMerchantCode(), target.getChannelType(), target.getNotifyToken());
        }
    }

    private void clearChannelDefault(Long tenantId, String channelType, Long excludeId) {
        LambdaUpdateWrapper<ExtPayMerchant> wrapper = Wrappers.lambdaUpdate();
        wrapper.eq(ExtPayMerchant::getTenantId, tenantId)
                .eq(ExtPayMerchant::getChannelType, channelType)
                .eq(ExtPayMerchant::getIsDefault, 1)
                .set(ExtPayMerchant::getIsDefault, 0);
        if (excludeId != null) {
            wrapper.ne(ExtPayMerchant::getId, excludeId);
        }
        merchantMapper.update(null, wrapper);
    }

    private String generateUniqueNotifyToken() {
        for (int attempt = 0; attempt < 5; attempt++) {
            String candidate = PayLogicalKeySupport.generateNotifyToken();
            Long count = TenantContextHolder.runWithoutTenant(() -> merchantMapper.selectCount(
                    Wrappers.<ExtPayMerchant>lambdaQuery().eq(ExtPayMerchant::getNotifyToken, candidate)));
            if (count == null || count == 0L) {
                return candidate;
            }
        }
        throw new IllegalStateException("生成全局唯一回调防伪令牌失败，请稍后重试");
    }

    private ExtPayMerchant requireMerchantInTenant(Long tenantId, Long id) {
        if (id == null) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
        }
        ExtPayMerchant entity = merchantMapper.selectOne(Wrappers.<ExtPayMerchant>lambdaQuery()
                .eq(ExtPayMerchant::getTenantId, tenantId)
                .eq(ExtPayMerchant::getId, id)
                .last("LIMIT 1"));
        if (entity == null) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
        }
        return entity;
    }

    private Long requireEffectiveTenantId() {
        Long tenantId = TenantContextHolder.getTenantIdAsLong();
        if (tenantId != null) {
            return tenantId;
        }
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前工作租户上下文");
    }

    private static List<Long> parseIds(String rawIds) {
        if (!StringUtils.hasText(rawIds)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "商户 ID 列表不能为空");
        }
        List<Long> ids = new ArrayList<>();
        for (String part : rawIds.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                ids.add(Long.parseLong(trimmed));
            } catch (NumberFormatException ex) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "非法的商户 ID: " + trimmed, ex);
            }
        }
        if (ids.isEmpty()) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "商户 ID 列表不能为空");
        }
        return ids;
    }
}
