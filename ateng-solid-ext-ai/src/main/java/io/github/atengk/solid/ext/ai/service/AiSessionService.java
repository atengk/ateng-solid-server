package io.github.atengk.solid.ext.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.entity.ExtAiAssistant;
import io.github.atengk.solid.ext.ai.entity.ExtAiMessage;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.entity.ExtAiSession;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAssistantMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiMessageMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiSessionMapper;
import io.github.atengk.solid.ext.ai.request.AiSessionCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiSessionPageQuery;
import io.github.atengk.solid.ext.ai.request.AiSessionUpdateRequest;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.support.AiVisibilityEvaluator;
import io.github.atengk.solid.ext.ai.vo.AiCitationVO;
import io.github.atengk.solid.ext.ai.vo.AiMessageVO;
import io.github.atengk.solid.ext.ai.vo.AiSessionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 强隐私个人对话会话管理服务：
 * 严格锁定 {@code (tenant_id, user_id)} 双键归属，绝对禁止跨用户读取或跨租户观察态发起会话与消息读写（违者抛 {@code 123019}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiSessionService {

    private static final String DEFAULT_SESSION_TITLE = "新对话";
    private static final TypeReference<List<AiCitationVO>> CITATION_LIST_TYPE = new TypeReference<>() {
    };

    private final ExtAiSessionMapper sessionMapper;
    private final ExtAiMessageMapper messageMapper;
    private final ExtAiAssistantMapper assistantMapper;
    private final ExtAiModelMapper modelMapper;
    private final AiAssistantService assistantService;
    private final AiVisibilityEvaluator visibilityEvaluator;
    private final ObjectMapper objectMapper;

    /**
     * 分页查询当前登录用户本人的个人对话会话列表（置顶优先，按最近交互时间倒序；自动初始化租户默认助手）。
     *
     * @param query    分页筛选条件
     * @param operator 当前操作人上下文
     * @return 会话分页结果
     */
    public PageResult<AiSessionVO> pageSessions(AiSessionPageQuery query, AiOperatorContext operator) {
        assertPersonalChatAllowed(operator);
        Long workTenantId = operator.workTenantId();
        assistantService.ensureDefaultAssistant(workTenantId);

        AiSessionPageQuery safeQuery = query != null ? query : new AiSessionPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtAiSession> wrapper = Wrappers.<ExtAiSession>lambdaQuery()
                .eq(ExtAiSession::getTenantId, workTenantId)
                .eq(ExtAiSession::getUserId, operator.userId());
        if (safeQuery.getAssistantId() != null && safeQuery.getAssistantId() > 0L) {
            wrapper.eq(ExtAiSession::getAssistantId, safeQuery.getAssistantId());
        }
        AiContextSupport.applyContainsLike(wrapper, ExtAiSession::getTitle, safeQuery.getTitle());
        wrapper.orderByDesc(ExtAiSession::getPinned)
                .orderByDesc(ExtAiSession::getLastMessageTime)
                .orderByDesc(ExtAiSession::getId);

        Page<ExtAiSession> page = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> sessionMapper.selectPage(new Page<>(current, size), wrapper)
        );
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        Map<Long, String> assistantNames = resolveAssistantNames(workTenantId, page.getRecords());
        return AiContextSupport.toPageResult(page, row -> toSessionVO(row, assistantNames.get(row.getAssistantId())));
    }

    /**
     * 查询本人指定会话下全部未被末尾重生成替换的有效消息列表（严禁跨人偷窥，含思考链与引用溯源）。
     *
     * @param sessionId 会话主键
     * @param operator  当前操作人上下文
     * @return 单线有效消息列表
     */
    public List<AiMessageVO> listMessages(Long sessionId, AiOperatorContext operator) {
        assertPersonalChatAllowed(operator);
        ExtAiSession session = requireOwnedSession(sessionId, operator);
        List<ExtAiMessage> messages = messageMapper.selectActiveBySession(
                session.getTenantId(), session.getId(), operator.userId()
        );
        if (CollectionUtils.isEmpty(messages)) {
            return Collections.emptyList();
        }
        return messages.stream().map(this::toMessageVO).toList();
    }

    /**
     * 新建空个人对话会话。
     *
     * @param request  新建会话请求体
     * @param operator 当前操作人上下文
     * @return 会话视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiSessionVO createSession(AiSessionCreateRequest request, AiOperatorContext operator) {
        assertPersonalChatAllowed(operator);
        Long workTenantId = operator.workTenantId();
        ExtAiAssistant defaultAssistant = assistantService.ensureDefaultAssistant(workTenantId);

        AiSessionCreateRequest safeReq = request != null ? request : new AiSessionCreateRequest();
        ExtAiAssistant targetAssistant = safeReq.getAssistantId() != null && safeReq.getAssistantId() > 0L
                ? requireVisibleActiveAssistant(safeReq.getAssistantId(), operator)
                : requireVisibleActiveAssistant(defaultAssistant.getId(), operator);

        Long overrideModelId = normalizeOverrideModel(safeReq.getOverrideModelId(), workTenantId);
        String title = StringUtils.hasText(safeReq.getTitle())
                ? AiContextSupport.requireNonBlankText(safeReq.getTitle(), 120, "会话标题")
                : DEFAULT_SESSION_TITLE;

        LocalDateTime now = LocalDateTime.now();
        ExtAiSession entity = new ExtAiSession();
        entity.setTenantId(workTenantId);
        entity.setUserId(operator.userId());
        entity.setAssistantId(targetAssistant.getId());
        entity.setTitle(title);
        entity.setOverrideModelId(overrideModelId);
        entity.setMessageCount(0);
        entity.setLastMessageTime(now);
        entity.setPinned(0);

        TenantContextHolder.runWithTenant(workTenantId, () -> sessionMapper.insert(entity));
        return toSessionVO(entity, targetAssistant.getAssistantName());
    }

    /**
     * 更新本人个人会话属性（重命名、置顶、临时切换或恢复助手默认模型）。
     *
     * @param sessionId 会话主键
     * @param request   更新请求体
     * @param operator  当前操作人上下文
     * @return 更新后的会话视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiSessionVO updateSession(Long sessionId, AiSessionUpdateRequest request, AiOperatorContext operator) {
        assertPersonalChatAllowed(operator);
        ExtAiSession existing = requireOwnedSession(sessionId, operator);

        if (request != null) {
            if (StringUtils.hasText(request.getTitle())) {
                existing.setTitle(AiContextSupport.requireNonBlankText(request.getTitle(), 120, "会话标题"));
            }
            if (request.getPinned() != null) {
                existing.setPinned(Boolean.TRUE.equals(request.getPinned()) ? 1 : 0);
            }
            if (Boolean.TRUE.equals(request.getClearOverrideModel())) {
                existing.setOverrideModelId(null);
            } else if (request.getOverrideModelId() != null) {
                existing.setOverrideModelId(normalizeOverrideModel(request.getOverrideModelId(), operator.workTenantId()));
            }
        }

        TenantContextHolder.runWithTenant(operator.workTenantId(), () -> sessionMapper.updateById(existing));
        ExtAiAssistant assistant = assistantMapper.selectActiveByIdAndTenant(existing.getAssistantId(), existing.getTenantId());
        return toSessionVO(existing, assistant != null ? assistant.getAssistantName() : null);
    }

    /**
     * 软删本人个人对话会话（他人或观察态访问抛 {@code 123019}）。
     *
     * @param sessionId 会话主键
     * @param operator  当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteSession(Long sessionId, AiOperatorContext operator) {
        assertPersonalChatAllowed(operator);
        ExtAiSession existing = requireOwnedSession(sessionId, operator);
        TenantContextHolder.runWithTenant(existing.getTenantId(), () -> sessionMapper.deleteById(existing.getId()));
    }

    /**
     * 禁止跨租户观察态发起个人会话读写与对话。
     */
    static void assertPersonalChatAllowed(AiOperatorContext operator) {
        if (operator == null || operator.userId() == null || operator.userId() <= 0L || operator.isObserving()) {
            throw new BusinessException(ExtAiResultCode.AI_SESSION_FORBIDDEN);
        }
    }

    ExtAiSession requireOwnedSession(Long sessionId, AiOperatorContext operator) {
        if (sessionId == null || sessionId <= 0L) {
            throw new BusinessException(ExtAiResultCode.AI_SESSION_FORBIDDEN);
        }
        ExtAiSession session = sessionMapper.selectOwnedSession(sessionId, operator.workTenantId(), operator.userId());
        if (session == null) {
            throw new BusinessException(ExtAiResultCode.AI_SESSION_FORBIDDEN);
        }
        return session;
    }

    ExtAiAssistant requireVisibleActiveAssistant(Long assistantId, AiOperatorContext operator) {
        ExtAiAssistant assistant = assistantMapper.selectActiveByIdAndTenant(assistantId, operator.workTenantId());
        if (assistant == null || !Integer.valueOf(0).equals(assistant.getStatus())) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "指定的企业助手不存在或已停用");
        }
        AiVisibilityEvaluator.UserVisibilityContext userCtx = visibilityEvaluator.resolveUserScope(
                operator.workTenantId(), operator.userId(), operator.superAdmin()
        );
        boolean visible = visibilityEvaluator.isVisible(
                userCtx,
                assistant.getTenantId(),
                assistant.getVisibilityScope(),
                AiContextSupport.parseIdListJson(objectMapper, assistant.getVisibilityDeptIdsJson()),
                AiContextSupport.parseIdListJson(objectMapper, assistant.getVisibilityRoleIdsJson()),
                assistant.getOwnerUserId()
        );
        if (!visible) {
            throw new BusinessException(ExtAiResultCode.AI_SESSION_FORBIDDEN, "当前用户无权使用该企业助手");
        }
        return assistant;
    }

    Long normalizeOverrideModel(Long overrideModelId, Long workTenantId) {
        if (overrideModelId == null || overrideModelId <= 0L) {
            return null;
        }
        ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(overrideModelId);
        if (model == null || !Integer.valueOf(0).equals(model.getStatus())
                || !AiModelType.CHAT.name().equals(model.getModelType())) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "指定的对话模型不存在或已停用");
        }
        boolean visible = Objects.equals(workTenantId, model.getTenantId())
                || (SolidConstants.PLATFORM_TENANT_ID.equals(model.getTenantId())
                && Integer.valueOf(1).equals(model.getPlatformShared()));
        if (!visible) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_NOT_FOUND, "无权使用指定的对话模型");
        }
        return model.getId();
    }

    private Map<Long, String> resolveAssistantNames(Long tenantId, List<ExtAiSession> sessions) {
        Map<Long, String> map = new HashMap<>();
        for (ExtAiSession session : sessions) {
            Long aid = session.getAssistantId();
            if (aid != null && !map.containsKey(aid)) {
                ExtAiAssistant assistant = assistantMapper.selectActiveByIdAndTenant(aid, tenantId);
                if (assistant != null) {
                    map.put(aid, assistant.getAssistantName());
                }
            }
        }
        return map;
    }

    private static AiSessionVO toSessionVO(ExtAiSession e, String assistantName) {
        return AiSessionVO.builder()
                .id(e.getId())
                .tenantId(e.getTenantId())
                .userId(e.getUserId())
                .assistantId(e.getAssistantId())
                .assistantName(assistantName)
                .title(e.getTitle())
                .overrideModelId(e.getOverrideModelId())
                .messageCount(e.getMessageCount())
                .pinned(Integer.valueOf(1).equals(e.getPinned()))
                .lastMessageTime(e.getLastMessageTime())
                .createTime(e.getCreateTime())
                .build();
    }

    private AiMessageVO toMessageVO(ExtAiMessage e) {
        return AiMessageVO.builder()
                .id(e.getId())
                .sessionId(e.getSessionId())
                .role(e.getRole())
                .content(e.getContent())
                .reasoningContent(e.getReasoningContent())
                .citations(parseCitations(e.getCitationsJson()))
                .status(e.getStatus())
                .modelId(e.getModelId())
                .modelNameSnapshot(e.getModelNameSnapshot())
                .promptTokens(e.getPromptTokens())
                .completionTokens(e.getCompletionTokens())
                .totalTokens(e.getTotalTokens())
                .durationMs(e.getDurationMs())
                .traceId(e.getTraceId())
                .errorMessage(e.getErrorMessage())
                .createTime(e.getCreateTime())
                .build();
    }

    private List<AiCitationVO> parseCitations(String rawJson) {
        if (!StringUtils.hasText(rawJson) || objectMapper == null) {
            return Collections.emptyList();
        }
        try {
            List<AiCitationVO> parsed = objectMapper.readValue(rawJson, CITATION_LIST_TYPE);
            return parsed != null ? parsed : Collections.emptyList();
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }
}
