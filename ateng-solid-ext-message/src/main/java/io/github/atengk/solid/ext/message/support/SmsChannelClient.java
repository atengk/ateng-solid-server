package io.github.atengk.solid.ext.message.support;

import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;

import java.util.List;
import java.util.Map;

/**
 * 短信底座可选扩展隔离桥接契约（避免核心业务类直接依赖 {@code optional=true} 的 {@code ateng-boot-sms} 类）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public interface SmsChannelClient {

    /**
     * 按调用方业务租户与目标短信渠道维度预检并原子扣减单日发送配额（超限直接抛出 {@code 118019} 熔断异常）。
     *
     * @param callerTenantId          发起请求的业务租户主键
     * @param channelCode             实际投递短信渠道编码
     * @param count                   本次拟发信条数
     * @param channelDailyQuota       渠道自身配置的每日配额（可为空或 0 表示继承全局）
     * @param defaultTenantDailyQuota 全局默认租户每日配额上限（0 表示不额外封顶）
     */
    void checkDailyBudget(
            Long callerTenantId,
            String channelCode,
            long count,
            Long channelDailyQuota,
            long defaultTenantDailyQuota
    );

    /**
     * 使用最新有效渠道配置正式发送单条模板短信（支持按变量 Schema 顺序传递位置参数）。
     *
     * @param logicalChannelName 逻辑渠道名称（{@code extmsg:t{tenantId}:{channelCode}}）
     * @param publicConfig       公开配置
     * @param secretConfig       解密敏感凭据
     * @param phone              目标手机号码
     * @param providerTemplateId 厂商审核模板标识
     * @param paramOrder         模板声明参数顺序列表（可为空）
     * @param variables          扁平变量键值映射
     * @return 单次短信投递回执
     */
    ChannelDeliveryOutcome sendSms(
            String logicalChannelName,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String phone,
            String providerTemplateId,
            List<String> paramOrder,
            Map<String, String> variables
    );

    /**
     * 使用瞬态或已保存合并后的短信渠道配置执行直发连通性测试（不写入静态或动态渠道注册表）。
     *
     * @param logicalChannelName 逻辑渠道名称（{@code extmsg:t{tenantId}:{channelCode}}）
     * @param channelEntity      可选持久层渠道实体
     * @param publicConfig       公开配置
     * @param secretConfig       解密敏感凭据
     * @param phone              测试手机号
     * @param providerTemplateId 厂商审核模板标识
     * @param variables          扁平测试参数
     * @return 测试投递回执
     */
    ChannelDeliveryOutcome sendTestSms(
            String logicalChannelName,
            ExtMessageChannel channelEntity,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String phone,
            String providerTemplateId,
            Map<String, String> variables
    );

    /**
     * 触发指定逻辑渠道名的集群缓存与熔断器热驱逐。
     *
     * @param logicalChannelName 逻辑渠道名称
     */
    void evictChannel(String logicalChannelName);

    /**
     * 单次底座直调投递回执摘要。
     *
     * @param success       是否投递成功
     * @param providerMsgId 网关返回回执编号
     * @param errorCode     错误码
     * @param errorMessage  错误摘要
     */
    record ChannelDeliveryOutcome(
            boolean success,
            String providerMsgId,
            String errorCode,
            String errorMessage
    ) {
    }
}
