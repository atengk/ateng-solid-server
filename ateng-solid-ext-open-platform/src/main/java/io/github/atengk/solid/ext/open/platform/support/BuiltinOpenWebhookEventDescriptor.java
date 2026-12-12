package io.github.atengk.solid.ext.open.platform.support;

import io.github.atengk.solid.common.spi.open.OpenWebhookEventDefinition;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDescriptor;

import java.util.List;

/**
 * 开放平台内置标准出站 Webhook 事件目录声明器，注册 {@code open.ping.test} 与零 PII 骨架 {@code system.user.deleted}。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class BuiltinOpenWebhookEventDescriptor implements OpenWebhookEventDescriptor {

    /**
     * 管理台连通性测试事件编码
     */
    public static final String EVENT_OPEN_PING_TEST = "open.ping.test";

    /**
     * 系统用户逻辑删除零 PII 骨架事件编码
     */
    public static final String EVENT_SYSTEM_USER_DELETED = "system.user.deleted";

    @Override
    public List<OpenWebhookEventDefinition> getEventDefinitions() {
        return List.of(
                new OpenWebhookEventDefinition(
                        EVENT_OPEN_PING_TEST,
                        "开放平台",
                        "连通性测试推送",
                        "管理台发起测试推送或验证出站回调连通性与双密钥签名校验链路",
                        "{\"message\":\"pong\",\"webhookId\":\"10001\"}"
                ),
                new OpenWebhookEventDefinition(
                        EVENT_SYSTEM_USER_DELETED,
                        "系统管理",
                        "系统用户删除",
                        "系统用户逻辑删除事务提交后触发，严格仅携带零 PII 骨架主键字段",
                        "{\"userId\":\"10001\"}"
                )
        );
    }
}
