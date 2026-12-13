package io.github.atengk.solid.ext.message.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.entity.ExtMessageTemplate;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageTemplateMapper;
import io.github.atengk.solid.ext.message.request.MessageStatusUpdateRequest;
import io.github.atengk.solid.ext.message.request.MessageTemplateCreateRequest;
import io.github.atengk.solid.ext.message.request.MessageTemplatePageQuery;
import io.github.atengk.solid.ext.message.request.MessageTemplatePreviewRequest;
import io.github.atengk.solid.ext.message.request.MessageTemplateUpdateRequest;
import io.github.atengk.solid.ext.message.support.MessageContextSupport;
import io.github.atengk.solid.ext.message.support.MessageTemplateRenderEngine;
import io.github.atengk.solid.ext.message.vo.MessageTemplateDetailVO;
import io.github.atengk.solid.ext.message.vo.MessageTemplateOptionVO;
import io.github.atengk.solid.ext.message.vo.MessageTemplatePageItemVO;
import io.github.atengk.solid.ext.message.vo.MessageTemplatePreviewVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 消息模板中心治理核心服务（CRUD、通道×体裁与绑定渠道一致性校验、防注入占位符校验及权威实时预览）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RequiredArgsConstructor
public class MessageTemplateService {

    private final ExtMessageTemplateMapper extMessageTemplateMapper;
    private final ExtMessageChannelMapper extMessageChannelMapper;
    private final MessageTemplateRenderEngine renderEngine;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 分页查询当前工作租户下的消息模板列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<MessageTemplatePageItemVO> pageTemplates(MessageTemplatePageQuery query) {
        Long tenantId = requireEffectiveTenantId();
        MessageTemplatePageQuery safeQuery = query != null ? query : new MessageTemplatePageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtMessageTemplate> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtMessageTemplate::getTenantId, tenantId);
        MessageContextSupport.applyContainsLike(wrapper, ExtMessageTemplate::getTemplateName, safeQuery.getTemplateName());
        MessageContextSupport.applyContainsLike(wrapper, ExtMessageTemplate::getTemplateCode, safeQuery.getTemplateCode());

        String channelType = MessageContextSupport.trimToNull(safeQuery.getChannelType());
        if (channelType != null) {
            MessageChannelType parsedType = MessageContextSupport.parseChannelTypeStrict(channelType);
            wrapper.eq(ExtMessageTemplate::getChannelType, parsedType.name());
        }
        if (safeQuery.getStatus() != null) {
            wrapper.eq(ExtMessageTemplate::getStatus, safeQuery.getStatus());
        }
        wrapper.orderByDesc(ExtMessageTemplate::getUpdateTime).orderByDesc(ExtMessageTemplate::getId);

        Page<ExtMessageTemplate> page = extMessageTemplateMapper.selectPage(new Page<>(current, size), wrapper);
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return MessageContextSupport.toPageResult(page, renderEngine::toPageItemVO);
    }

    /**
     * 查询当前工作租户可用启用态模板下拉选项（含 {@code variableSchema} 供发信抽屉动态生成表单）。
     *
     * @param channelType 可选通道类型筛选
     * @return 启用模板选项集合
     */
    public List<MessageTemplateOptionVO> listTemplateOptions(String channelType) {
        Long tenantId = requireEffectiveTenantId();
        LambdaQueryWrapper<ExtMessageTemplate> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtMessageTemplate::getTenantId, tenantId)
                .eq(ExtMessageTemplate::getStatus, 0);
        String trimmedType = MessageContextSupport.trimToNull(channelType);
        if (trimmedType != null) {
            MessageChannelType parsedType = MessageContextSupport.parseChannelTypeStrict(trimmedType);
            wrapper.eq(ExtMessageTemplate::getChannelType, parsedType.name());
        }
        wrapper.orderByAsc(ExtMessageTemplate::getTemplateName).orderByAsc(ExtMessageTemplate::getId);

        List<ExtMessageTemplate> list = extMessageTemplateMapper.selectList(wrapper);
        if (CollectionUtils.isEmpty(list)) {
            return Collections.emptyList();
        }
        return list.stream().map(renderEngine::toOptionVO).toList();
    }

    /**
     * 查询单个消息模板完整详情。
     *
     * @param id 模板主键
     * @return 模板详情视图
     */
    public MessageTemplateDetailVO getTemplateDetail(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageTemplate entity = requireOwnedTemplate(tenantId, id);
        return renderEngine.toDetailVO(entity);
    }

    /**
     * 新增消息模板（校验编码唯一、通道×体裁合法、绑定渠道归属一致、变量 Schema 与安全占位符及平台共享权限）。
     *
     * @param request 新增模板请求
     * @return 创建后的模板详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public MessageTemplateDetailVO createTemplate(MessageTemplateCreateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        String templateCode = renderEngine.validateAndNormalizeTemplateCode(request.getTemplateCode());
        MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(request.getChannelType());
        int platformShared = normalizeFlag(request.getPlatformShared());
        validatePlatformSharedAllowed(tenantId, channelType, platformShared);

        assertTemplateCodeUnique(tenantId, templateCode);
        validateBoundChannel(tenantId, request.getChannelId(), channelType, platformShared);

        MessageTemplateRenderEngine.ValidatedTemplateSpec spec = renderEngine.validateAndNormalizeTemplate(
                channelType,
                request.getContentType(),
                request.getTitleTemplate(),
                request.getContentTemplate(),
                request.getVariableSchema(),
                request.getCardConfig()
        );

        int allowMentionAll = resolveAllowMentionAll(channelType, request.getAllowMentionAll());

        ExtMessageTemplate entity = new ExtMessageTemplate();
        entity.setTenantId(tenantId);
        entity.setTemplateName(requireTrimmed(request.getTemplateName(), "模板名称不能为空"));
        entity.setTemplateCode(templateCode);
        entity.setChannelType(channelType.name());
        entity.setChannelId(request.getChannelId());
        entity.setContentType(spec.contentType().name());
        entity.setProviderTemplateId(MessageContextSupport.trimToNull(request.getProviderTemplateId()));
        entity.setTitleTemplate(spec.titleTemplate());
        entity.setContentTemplate(spec.contentTemplate());
        entity.setVariableSchemaJson(renderEngine.serializeVariableSchema(spec.variableSchema()));
        entity.setCardConfigJson(renderEngine.serializeCardConfig(spec.cardConfig()));
        entity.setAllowMentionAll(allowMentionAll);
        entity.setPlatformShared(platformShared);
        entity.setStatus(normalizeFlag(request.getStatus()));
        entity.setRemark(MessageContextSupport.trimToNull(request.getRemark()));

        try {
            extMessageTemplateMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_TEMPLATE_CODE_EXISTS,
                    "模板编码已存在: " + templateCode,
                    ex
            );
        }

        ExtMessageTemplate saved = requireOwnedTemplate(tenantId, entity.getId());
        return renderEngine.toDetailVO(saved);
    }

    /**
     * 编辑消息模板（锁定 {@code templateCode} 与 {@code channelType} 不可变更；若设为平台共享则校验绑定渠道不冲突）。
     *
     * @param id      模板主键
     * @param request 编辑模板请求
     * @return 更新后的模板详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public MessageTemplateDetailVO updateTemplate(Long id, MessageTemplateUpdateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageTemplate entity = requireOwnedTemplate(tenantId, id);
        assertExpectedVersion(entity, request.getVersion());

        String requestedCode = MessageContextSupport.trimToNull(request.getTemplateCode());
        if (requestedCode != null && !requestedCode.equals(entity.getTemplateCode())) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    "模板编码创建后不允许修改"
            );
        }
        String requestedType = MessageContextSupport.trimToNull(request.getChannelType());
        if (requestedType != null && !requestedType.equalsIgnoreCase(entity.getChannelType())) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    "适用通道类型创建后不允许修改"
            );
        }

        MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(entity.getChannelType());
        int platformShared = normalizeFlag(request.getPlatformShared());
        validatePlatformSharedAllowed(tenantId, channelType, platformShared);
        validateBoundChannel(tenantId, request.getChannelId(), channelType, platformShared);

        MessageTemplateRenderEngine.ValidatedTemplateSpec spec = renderEngine.validateAndNormalizeTemplate(
                channelType,
                request.getContentType(),
                request.getTitleTemplate(),
                request.getContentTemplate(),
                request.getVariableSchema(),
                request.getCardConfig()
        );

        entity.setTemplateName(requireTrimmed(request.getTemplateName(), "模板名称不能为空"));
        entity.setChannelId(request.getChannelId());
        entity.setContentType(spec.contentType().name());
        entity.setProviderTemplateId(MessageContextSupport.trimToNull(request.getProviderTemplateId()));
        entity.setTitleTemplate(spec.titleTemplate());
        entity.setContentTemplate(spec.contentTemplate());
        entity.setVariableSchemaJson(renderEngine.serializeVariableSchema(spec.variableSchema()));
        entity.setCardConfigJson(renderEngine.serializeCardConfig(spec.cardConfig()));
        entity.setAllowMentionAll(resolveAllowMentionAll(channelType, request.getAllowMentionAll()));
        entity.setPlatformShared(platformShared);
        entity.setRemark(MessageContextSupport.trimToNull(request.getRemark()));

        updateWithOptimisticLock(entity);
        return renderEngine.toDetailVO(requireOwnedTemplate(tenantId, id));
    }

    /**
     * 切换消息模板启用/停用状态。
     *
     * @param id      模板主键
     * @param request 目标状态请求
     * @return 更新后的模板详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public MessageTemplateDetailVO updateTemplateStatus(Long id, MessageStatusUpdateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageTemplate entity = requireOwnedTemplate(tenantId, id);
        int targetStatus = normalizeFlag(request.getStatus());

        if (!Objects.equals(entity.getStatus(), targetStatus)) {
            entity.setStatus(targetStatus);
            updateWithOptimisticLock(entity);
        }
        return renderEngine.toDetailVO(requireOwnedTemplate(tenantId, id));
    }

    /**
     * 逻辑删除消息模板（不影响历史发送台账冗余字段）。
     *
     * @param id 模板主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteTemplate(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageTemplate entity = requireOwnedTemplate(tenantId, id);
        extMessageTemplateMapper.deleteById(entity.getId());
    }

    /**
     * 执行唯一后端权威模板防注入渲染预览。
     *
     * @param request 模板预览请求
     * @return 权威预览渲染结果视图
     */
    public MessageTemplatePreviewVO previewTemplate(MessageTemplatePreviewRequest request) {
        requireEffectiveTenantId();
        return renderEngine.preview(request);
    }

    private Long requireEffectiveTenantId() {
        return MessageContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
    }

    private ExtMessageTemplate requireOwnedTemplate(Long tenantId, Long id) {
        if (id == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_NOT_FOUND);
        }
        ExtMessageTemplate entity = extMessageTemplateMapper.selectOne(
                new LambdaQueryWrapper<ExtMessageTemplate>()
                        .eq(ExtMessageTemplate::getTenantId, tenantId)
                        .eq(ExtMessageTemplate::getId, id)
        );
        if (entity == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_NOT_FOUND);
        }
        return entity;
    }

    private void assertTemplateCodeUnique(Long tenantId, String templateCode) {
        Long count = extMessageTemplateMapper.selectCount(
                new LambdaQueryWrapper<ExtMessageTemplate>()
                        .eq(ExtMessageTemplate::getTenantId, tenantId)
                        .eq(ExtMessageTemplate::getTemplateCode, templateCode)
        );
        if (count != null && count > 0L) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_TEMPLATE_CODE_EXISTS,
                    "模板编码已存在: " + templateCode
            );
        }
    }

    private void validateBoundChannel(
            Long tenantId,
            Long channelId,
            MessageChannelType expectedType,
            int templatePlatformShared
    ) {
        if (channelId == null) {
            return;
        }
        ExtMessageChannel channel = extMessageChannelMapper.selectOne(
                new LambdaQueryWrapper<ExtMessageChannel>()
                        .eq(ExtMessageChannel::getTenantId, tenantId)
                        .eq(ExtMessageChannel::getId, channelId)
        );
        if (channel == null) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_NOT_FOUND,
                    "绑定的默认渠道不存在或不属于当前租户"
            );
        }
        if (!expectedType.name().equalsIgnoreCase(channel.getChannelType())) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID,
                    "绑定渠道通道类型 (" + channel.getChannelType() + ") 与模板通道类型 (" + expectedType.name() + ") 不一致"
            );
        }
        if (templatePlatformShared == 1 && !Objects.equals(channel.getPlatformShared(), 1)) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_SHARE_FORBIDDEN,
                    "平台共享模板若绑定默认渠道，该渠道也必须开启平台共享标识"
            );
        }
    }

    private static void validatePlatformSharedAllowed(
            Long tenantId,
            MessageChannelType channelType,
            int platformShared
    ) {
        if (platformShared != 1) {
            return;
        }
        boolean isPlatformTenant = Objects.equals(tenantId, SolidConstants.PLATFORM_TENANT_ID);
        boolean isAllowedType = channelType == MessageChannelType.SMS || channelType == MessageChannelType.EMAIL;
        if (!isPlatformTenant || !isAllowedType) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_SHARE_FORBIDDEN,
                    "仅平台默认租户（tenant_id = 0）下的 SMS 或 EMAIL 模板允许开启平台共享兜底"
            );
        }
    }

    private static int resolveAllowMentionAll(MessageChannelType channelType, Integer rawFlag) {
        if (!MessageContextSupport.isRobotChannel(channelType)) {
            return 0;
        }
        return normalizeFlag(rawFlag);
    }

    private void updateWithOptimisticLock(ExtMessageTemplate entity) {
        int affected = extMessageTemplateMapper.updateById(entity);
        if (affected == 0) {
            throw new BusinessException(CommonResultCode.CONFLICT, "模板已被其他操作修改，请刷新后重试");
        }
    }

    private static void assertExpectedVersion(ExtMessageTemplate entity, Integer expectedVersion) {
        if (expectedVersion != null && !Objects.equals(entity.getVersion(), expectedVersion)) {
            throw new BusinessException(CommonResultCode.CONFLICT, "模板已被其他操作修改，请刷新后重试");
        }
    }

    private static int normalizeFlag(Integer value) {
        return value != null && value == 1 ? 1 : 0;
    }

    private static String requireTrimmed(String raw, String message) {
        String trimmed = MessageContextSupport.trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID, message);
        }
        return trimmed;
    }
}
