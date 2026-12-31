package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.web.captcha.model.CaptchaResult;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.solid.common.spi.message.MessageSendCommand;
import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.common.spi.notice.NoticeSendCommand;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.ext.portal.cache.PortalAntiSpamStore;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntry;
import io.github.atengk.solid.ext.portal.entity.ExtPortalLead;
import io.github.atengk.solid.ext.portal.entity.ExtPortalLeadLog;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalEntryStatusEnum;
import io.github.atengk.solid.ext.portal.enums.PortalEntryTypeEnum;
import io.github.atengk.solid.ext.portal.enums.PortalLeadActionTypeEnum;
import io.github.atengk.solid.ext.portal.enums.PortalLeadStatusEnum;
import io.github.atengk.solid.ext.portal.enums.PortalLeadTypeEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalLeadLogMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalLeadMapper;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import io.github.atengk.solid.ext.portal.request.PortalLeadSubmitRequest;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalLeadCryptoHelper;
import io.github.atengk.solid.ext.portal.support.PortalRequestContext;
import io.github.atengk.solid.ext.portal.support.PortalSiteResolver;
import io.github.atengk.solid.ext.portal.vo.PortalCaptchaVO;
import io.github.atengk.solid.ext.portal.vo.PortalLeadSubmitVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 门户公开匿名商机留资与场景隔离图形验证码服务（严禁调用 {@link TenantContextHolder#getTenantId()}，全部经 {@link PortalSiteResolver} 双实时门控后在 {@code runWithTenant} 内执行）。
 * <p>
 * 纵深五层防刷闭环：
 * 1. 按站点租户物理隔离验证码场景 {@code scene = "pl_" + siteTenantId}，杜绝与后台登录及跨站点验证码混用重放；
 * 2. 隐藏蜜罐 {@code websiteTrap} 命中即刻返回伪造雪花流水号的静默假成功，零落库、零发通知、零污染统计；
 * 3. 校验手机与邮箱至少填写一项并归一化校验格式，按联系方式摘要执行小时级防轰炸频控（超限返回 {@code 131015}）；
 * 4. 校验一次性图形验证码（失败或失效返回锁定错码 {@code 131012}）；
 * 5. 手机/邮箱确定性加密落库 + 只追加写入首条 {@code CREATE} 日志 + {@code afterCommit} 零编译耦合弱联动 {@link NoticeSendService} 与 {@link MessageSendService}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class PortalPublicLeadService {

    /**
     * 门户留资验证码物理隔离场景前缀（拼接租户 ID 最长 22 字符，严格满足底座 32 字符上限）
     */
    public static final String CAPTCHA_SCENE_PREFIX = "pl_";

    private static final String LEAD_ADMIN_BIZ_URL = "/ext/portal/leads";

    private final PortalSiteResolver siteResolver;
    private final SolidExtPortalProperties properties;
    private final ObjectProvider<CaptchaTemplate> captchaTemplateProvider;
    private final PortalAntiSpamStore antiSpamStore;
    private final PortalSiteCacheService cacheService;
    private final ExtPortalLeadMapper leadMapper;
    private final ExtPortalLeadLogMapper leadLogMapper;
    private final ExtPortalEntryMapper entryMapper;
    private final ObjectProvider<NoticeSendService> noticeSendServiceProvider;
    private final ObjectProvider<MessageSendService> messageSendServiceProvider;
    private final ObjectMapper objectMapper;

    /**
     * 构造指定租户站点独占的留资验证码物理隔离场景名（{@code pl_<tenantId>}）。
     *
     * @param siteTenantId 目标站点租户主键
     * @return 场景标识
     */
    public static String captchaScene(Long siteTenantId) {
        return CAPTCHA_SCENE_PREFIX + (siteTenantId != null ? siteTenantId : 0L);
    }

    /**
     * 签发按当前访问站点物理隔离的一次性 SVG 留资图形验证码（{@code GET /portal/captcha}）。
     *
     * @param context Web 边界提取的只读请求上下文
     * @return 验证码键、SVG Base64 图片与过期秒数
     */
    public PortalCaptchaVO generateCaptcha(PortalRequestContext context) {
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, false);
        requireLeadEnabled();
        if (!isLeadCaptchaEnabled()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_DISABLED, "当前站点未启用留资图形验证码");
        }
        CaptchaTemplate captchaTemplate = captchaTemplateProvider != null
                ? captchaTemplateProvider.getIfAvailable()
                : null;
        if (captchaTemplate == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_CAPTCHA_INVALID, "验证码服务暂不可用");
        }
        CaptchaResult generated = captchaTemplate.generate(captchaScene(resolved.tenantId()));
        return PortalCaptchaVO.builder()
                .captchaKey(generated.captchaKey())
                .imageBase64(generated.imageBase64())
                .expireSeconds(generated.expireSeconds())
                .build();
    }

    /**
     * 受理匿名商务留资提交（含蜜罐静默假成功、手机/邮箱必填、同联系方式防轰炸、场景隔离验证码、确定性加密入库及双通知弱联动）。
     *
     * @param context 请求上下文
     * @param request 留资提交参数
     * @return 线索雪花流水号回执
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalLeadSubmitVO submitLead(PortalRequestContext context, PortalLeadSubmitRequest request) {
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, false);
        requireLeadEnabled();

        // 1. 蜜罐防刷层：机器人填充隐藏字段时返回静默假成功（不落库、不发通知、不计频控）
        if (StringUtils.hasText(request.getWebsiteTrap())) {
            log.debug("门户留资命中隐藏蜜罐，已返回静默假成功拦截机器灌水: tenantId={}", resolved.tenantId());
            return PortalLeadSubmitVO.builder()
                    .leadId(IdWorker.getId())
                    .createdAt(LocalDateTime.now())
                    .build();
        }

        // 2. 校验联系电话与企业邮箱至少填写一项，非空均严校格式
        String phone = PortalLeadCryptoHelper.normalizeAndValidatePhone(request.getPhone());
        String email = PortalLeadCryptoHelper.normalizeAndValidateEmail(request.getEmail());
        if (phone == null && email == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_CONTACT_REQUIRED);
        }

        // 3. 校验场景隔离一次性图形验证码（失败抛锁定错码 131012，先验码避免攻击者探测或刷爆他人联系方式配额）
        if (isLeadCaptchaEnabled()) {
            verifyScopedCaptcha(resolved.tenantId(), request.getCaptchaKey(), request.getCaptchaCode());
        }

        // 4. 校验归一化联系方式小时级防轰炸频控（超限返回 131015）
        int hourlyLimit = resolveContactHourlyLimit();
        if (phone != null) {
            String phoneHash = PortalLeadCryptoHelper.hashSingleContact("phone", phone);
            if (!antiSpamStore.tryConsumeContactHourlyQuota(resolved.tenantId(), phoneHash, hourlyLimit)) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_CONTACT_RATE_LIMITED);
            }
        }
        if (email != null) {
            String emailHash = PortalLeadCryptoHelper.hashSingleContact("email", email);
            if (!antiSpamStore.tryConsumeContactHourlyQuota(resolved.tenantId(), emailHash, hourlyLimit)) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_CONTACT_RATE_LIMITED);
            }
        }

        String primaryContactHash = PortalLeadCryptoHelper.computePrimaryContactHash(phone, email);
        PortalLeadTypeEnum leadType = StringUtils.hasText(request.getLeadType())
                ? PortalLeadTypeEnum.fromCode(request.getLeadType())
                : PortalLeadTypeEnum.DEMO;
        if (leadType == null) {
            leadType = PortalLeadTypeEnum.OTHER;
        }

        final PortalLeadTypeEnum finalLeadType = leadType;
        return TenantContextHolder.runWithTenant(String.valueOf(resolved.tenantId()), () ->
                persistLeadAndScheduleNotifications(resolved, context, request, finalLeadType, phone, email, primaryContactHash)
        );
    }

    private PortalLeadSubmitVO persistLeadAndScheduleNotifications(
            PortalSiteResolver.ResolvedPortalSite resolved,
            PortalRequestContext context,
            PortalLeadSubmitRequest request,
            PortalLeadTypeEnum leadType,
            String phone,
            String email,
            String contactHash
    ) {
        Long tenantId = resolved.tenantId();
        ExtPortalSite site = resolved.site();

        // 尝试按 productSlug 反查已发布产品 ID（未命中仅保留 Slug 快照，不阻断客户留资）
        String productSlug = trimToNull(request.getProductSlug());
        Long productEntryId = null;
        if (productSlug != null) {
            String normalizedSlug = productSlug.toLowerCase(Locale.ROOT);
            ExtPortalEntry product = entryMapper.selectOne(
                    Wrappers.<ExtPortalEntry>lambdaQuery()
                            .select(ExtPortalEntry::getId)
                            .eq(ExtPortalEntry::getTenantId, tenantId)
                            .eq(ExtPortalEntry::getEntryType, PortalEntryTypeEnum.PRODUCT.getCode())
                            .eq(ExtPortalEntry::getSlug, normalizedSlug)
                            .eq(ExtPortalEntry::getStatus, PortalEntryStatusEnum.PUBLISHED.getCode())
                            .last("LIMIT 1")
            );
            productSlug = normalizedSlug;
            if (product != null) {
                productEntryId = product.getId();
            }
        }

        ExtPortalLead lead = new ExtPortalLead();
        lead.setTenantId(tenantId);
        lead.setLeadType(leadType.getCode());
        lead.setProductEntryId(productEntryId);
        lead.setProductSlug(productSlug);
        lead.setContactName(request.getContactName().trim());
        lead.setCompanyName(request.getCompanyName().trim());
        lead.setPhone(phone);
        lead.setEmail(email);
        lead.setContactHash(contactHash);
        lead.setRequirement(trimToNull(request.getRequirement()));
        lead.setSourcePage(trimToNull(request.getSourcePage()));
        lead.setSourceLocale(StringUtils.hasText(request.getSourceLocale())
                ? request.getSourceLocale().trim()
                : resolved.resolvedLocale());
        lead.setUtmSource(trimToNull(request.getUtmSource()));
        lead.setUtmMedium(trimToNull(request.getUtmMedium()));
        lead.setUtmCampaign(trimToNull(request.getUtmCampaign()));
        lead.setClientIp(context != null ? trimToNull(context.clientIp()) : null);
        lead.setStatus(PortalLeadStatusEnum.NEW.getCode());
        leadMapper.insert(lead);

        // 写入首条不可篡改的创建跟进审计日志
        ExtPortalLeadLog createLog = new ExtPortalLeadLog();
        createLog.setTenantId(tenantId);
        createLog.setLeadId(lead.getId());
        createLog.setActionType(PortalLeadActionTypeEnum.CREATE.getCode());
        createLog.setToStatus(PortalLeadStatusEnum.NEW.getCode());
        createLog.setOperatorName("官网访客");
        createLog.setContent("访客提交" + leadType.getLabel() + "商机留资（企业：" + lead.getCompanyName() + "）");
        leadLogMapper.insert(createLog);

        // 事务提交后弱联动站内通知中心（NoticeSendService）与外部消息通道（MessageSendService）
        scheduleAfterCommitNotifications(tenantId, site, lead, leadType);

        LocalDateTime createdAt = lead.getCreateTime() != null ? lead.getCreateTime() : LocalDateTime.now();
        return PortalLeadSubmitVO.builder()
                .leadId(lead.getId())
                .createdAt(createdAt)
                .build();
    }

    private void scheduleAfterCommitNotifications(
            Long tenantId,
            ExtPortalSite site,
            ExtPortalLead lead,
            PortalLeadTypeEnum leadType
    ) {
        List<Long> notifyUserIds = PortalJsonHelper.parseLongList(objectMapper, site.getLeadNotifyUserIdsJson());
        String templateCode = trimToNull(site.getLeadMessageTemplateCode());
        List<String> messageReceivers = PortalJsonHelper.parseStringList(objectMapper, site.getLeadMessageReceiversJson());

        // 1. 弱联动外部消息中心（其自身 sendAfterCommit 挂接 afterCommit 异步发送，Noop 实现零报错）
        MessageSendService messageSendService = messageSendServiceProvider != null
                ? messageSendServiceProvider.getIfAvailable()
                : null;
        if (messageSendService != null && templateCode != null
                && (!CollectionUtils.isEmpty(messageReceivers) || !CollectionUtils.isEmpty(notifyUserIds))) {
            Map<String, String> variables = new LinkedHashMap<>();
            variables.put("leadId", String.valueOf(lead.getId()));
            variables.put("leadType", leadType.getLabel());
            variables.put("companyName", lead.getCompanyName());
            variables.put("contactName", lead.getContactName());
            variables.put("siteCode", site.getSiteCode() != null ? site.getSiteCode() : "");
            if (lead.getProductSlug() != null) {
                variables.put("productSlug", lead.getProductSlug());
            }
            try {
                messageSendService.sendAfterCommit(new MessageSendCommand(
                        tenantId,
                        templateCode,
                        null,
                        messageReceivers,
                        notifyUserIds,
                        variables,
                        "PORTAL_LEAD",
                        String.valueOf(lead.getId()),
                        List.of(),
                        List.of(),
                        false
                ));
            } catch (RuntimeException ex) {
                log.warn("门户新留资触发外部消息触达失败（已忽略保留主事务）: leadId={}, msg={}", lead.getId(), ex.getMessage());
            }
        }

        // 2. 弱联动站内通知中心（afterCommit 发送 MESSAGE 体裁站内信，严禁在站内信正文暴露完整敏感号段）
        NoticeSendService noticeSendService = noticeSendServiceProvider != null
                ? noticeSendServiceProvider.getIfAvailable()
                : null;
        if (noticeSendService != null && noticeSendService.isAvailable() && !CollectionUtils.isEmpty(notifyUserIds)) {
            String title = "新商机留资：" + lead.getCompanyName() + "（" + leadType.getLabel() + "）";
            String content = "联系人 " + lead.getContactName() + " 提交了" + leadType.getLabel()
                    + "咨询（流水号：" + lead.getId() + "），请前往门户留资线索台账查看并及时跟进。";
            cacheService.runAfterCommit(() -> {
                try {
                    TenantContextHolder.runWithTenant(String.valueOf(tenantId), () -> noticeSendService.sendNotice(
                            NoticeSendCommand.builder()
                                    .tenantId(tenantId)
                                    .title(title)
                                    .content(content)
                                    .noticeType("MESSAGE")
                                    .level("IMPORTANT")
                                    .targetType("USER")
                                    .targetIds(notifyUserIds)
                                    .bizUrl(LEAD_ADMIN_BIZ_URL)
                                    .publishUserName("官网留资助手")
                                    .build()
                    ));
                } catch (RuntimeException ex) {
                    log.warn("门户新留资触发站内信提醒失败（已忽略保留主事务）: leadId={}, msg={}", lead.getId(), ex.getMessage());
                }
            });
        }
    }

    private void verifyScopedCaptcha(Long siteTenantId, String captchaKey, String captchaCode) {
        if (!StringUtils.hasText(captchaKey) || !StringUtils.hasText(captchaCode)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_CAPTCHA_INVALID);
        }
        CaptchaTemplate captchaTemplate = captchaTemplateProvider != null
                ? captchaTemplateProvider.getIfAvailable()
                : null;
        if (captchaTemplate == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_CAPTCHA_INVALID);
        }
        boolean matched = captchaTemplate.verify(
                captchaScene(siteTenantId),
                captchaKey.trim(),
                captchaCode.trim()
        );
        if (!matched) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_CAPTCHA_INVALID);
        }
    }

    private void requireLeadEnabled() {
        boolean enabled = properties == null || properties.getLead() == null || properties.getLead().isEnabled();
        if (!enabled) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_DISABLED);
        }
    }

    private boolean isLeadCaptchaEnabled() {
        return properties == null || properties.getLead() == null || properties.getLead().isCaptchaEnabled();
    }

    private int resolveContactHourlyLimit() {
        if (properties == null || properties.getLead() == null) {
            return 3;
        }
        return properties.getLead().getContactHashHourlyLimit();
    }

    private static String trimToNull(String raw) {
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }
}
