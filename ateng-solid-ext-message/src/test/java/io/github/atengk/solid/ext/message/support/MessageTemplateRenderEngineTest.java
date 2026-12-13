package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import io.github.atengk.solid.ext.message.model.MessageTemplateVariableSchema;
import io.github.atengk.solid.ext.message.request.MessageTemplatePreviewRequest;
import io.github.atengk.solid.ext.message.vo.MessageTemplatePreviewVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link MessageTemplateRenderEngine} 通道体裁校验、防注入占位符拦截与分通道权威预览单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class MessageTemplateRenderEngineTest {

    private final MessageTemplateRenderEngine engine = new MessageTemplateRenderEngine();

    @Test
    @DisplayName("应当拦截非法通道体裁组合、反射 '.' 路径、'$!{}' 裸输出及未声明变量")
    void shouldRejectInvalidCombosAndUnsafePlaceholders() {
        MessageTemplatePreviewRequest badCombo = new MessageTemplatePreviewRequest();
        badCombo.setChannelType("SMS");
        badCombo.setContentType("HTML");
        badCombo.setContentTemplate("您好");
        assertThatThrownBy(() -> engine.preview(badCombo))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID.getCode());

        MessageTemplatePreviewRequest reflectionReq = new MessageTemplatePreviewRequest();
        reflectionReq.setChannelType("WECOM");
        reflectionReq.setContentType("TEXT");
        reflectionReq.setContentTemplate("用户 ${user.password}");
        reflectionReq.setVariableSchema(List.of(schema("user", true, "a", "b")));
        assertThatThrownBy(() -> engine.preview(reflectionReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID.getCode());

        MessageTemplatePreviewRequest unescapedReq = new MessageTemplatePreviewRequest();
        unescapedReq.setChannelType("EMAIL");
        unescapedReq.setContentType("HTML");
        unescapedReq.setTitleTemplate("通知");
        unescapedReq.setContentTemplate("你好 $!{name}");
        unescapedReq.setVariableSchema(List.of(schema("name", true, "a", "b")));
        assertThatThrownBy(() -> engine.preview(unescapedReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID.getCode());

        MessageTemplatePreviewRequest undeclaredReq = new MessageTemplatePreviewRequest();
        undeclaredReq.setChannelType("WECOM");
        undeclaredReq.setContentType("TEXT");
        undeclaredReq.setContentTemplate("订单 ${orderNo}");
        assertThatThrownBy(() -> engine.preview(undeclaredReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID.getCode());
    }

    @Test
    @DisplayName("应当按 显式 > exampleValue > defaultValue > KEEP 回退渲染并按通道转义高危注入字符")
    void shouldPreviewWithFallbackPriorityAndChannelSpecificEscaping() {
        MessageTemplatePreviewRequest emailReq = new MessageTemplatePreviewRequest();
        emailReq.setChannelType("EMAIL");
        emailReq.setContentType("HTML");
        emailReq.setTitleTemplate("工单 ${orderNo} 状态变更");
        emailReq.setContentTemplate("<p>${summary}</p><p>备注:${remark}</p><p>未填:${emptyVar}</p>");
        emailReq.setVariableSchema(List.of(
                schema("orderNo", true, "DEFAULT_ORDER", "SO20261213001"),
                schema("summary", true, "默认摘要", "<script>alert(1)</script>"),
                schema("remark", false, "无备注", ""),
                schema("emptyVar", false, "", "")
        ));
        emailReq.setVariables(Map.of("summary", "<img src=x onerror=alert(1)>"));

        MessageTemplatePreviewVO emailPreview = engine.preview(emailReq);
        assertThat(emailPreview.getRenderedSubject()).isEqualTo("工单 SO20261213001 状态变更");
        assertThat(emailPreview.getRenderedContent()).contains("&lt;img src=x onerror=alert(1)&gt;");
        assertThat(emailPreview.getRenderedContent()).contains("<p>备注:无备注</p>");
        assertThat(emailPreview.getRenderedContent()).contains("<p>未填:${emptyVar}</p>");
        assertThat(emailPreview.getMissingVariables()).containsExactly("emptyVar");

        // 邮件头含 CRLF 必须被拦截抛出 118014
        emailReq.setVariables(Map.of("orderNo", "SO123\r\nBcc: evil@example.com"));
        assertThatThrownBy(() -> engine.preview(emailReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_MISSING.getCode());

        // 群机器人 TEXT 中和 @all，SMS 剥离控制换行与转义签名括号
        MessageTemplatePreviewRequest robotReq = new MessageTemplatePreviewRequest();
        robotReq.setChannelType("WECOM");
        robotReq.setContentType("TEXT");
        robotReq.setContentTemplate("告警: ${msg}");
        robotReq.setVariableSchema(List.of(schema("msg", true, "", "@all 服务器异常")));
        MessageTemplatePreviewVO robotPreview = engine.preview(robotReq);
        assertThat(robotPreview.getRenderedContent()).contains("@\u200Ball");

        MessageTemplatePreviewRequest smsReq = new MessageTemplatePreviewRequest();
        smsReq.setChannelType("SMS");
        smsReq.setContentType("TEXT");
        smsReq.setContentTemplate("您的进度: ${detail}");
        smsReq.setVariableSchema(List.of(schema("detail", true, "", "【假签名】第一行\n第二行")));
        MessageTemplatePreviewVO smsPreview = engine.preview(smsReq);
        assertThat(smsPreview.getRenderedContent()).doesNotContain("【").doesNotContain("】").doesNotContain("\n");
    }

    @Test
    @DisplayName("CARD 模板空按钮时不填充外链，并阻断 javascript: 伪协议链接")
    void shouldValidateCardUrlsAndKeepEmptyButtonsWithoutFakeLinks() {
        MessageTemplatePreviewRequest cardReq = new MessageTemplatePreviewRequest();
        cardReq.setChannelType("DINGTALK");
        cardReq.setContentType("CARD");
        cardReq.setTitleTemplate("审批提醒 ${orderNo}");
        cardReq.setContentTemplate("请审批订单 **${orderNo}**");
        cardReq.setVariableSchema(List.of(schema("orderNo", true, "", "SO-100")));
        cardReq.setCardConfig(MessageCardConfig.builder().headerColor("BLUE").build());

        MessageTemplatePreviewVO preview = engine.preview(cardReq);
        assertThat(preview.getRenderedCard()).isNotNull();
        assertThat(preview.getRenderedCard().getButtons()).isEmpty();

        cardReq.setCardConfig(MessageCardConfig.builder()
                .singleActionText("恶意跳转")
                .singleActionUrl("javascript:alert(1)")
                .build());
        assertThatThrownBy(() -> engine.preview(cardReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_TEMPLATE_VARIABLE_INVALID.getCode());
    }

    private static MessageTemplateVariableSchema schema(
            String key,
            boolean required,
            String defaultValue,
            String exampleValue
    ) {
        return MessageTemplateVariableSchema.builder()
                .key(key)
                .label(key)
                .required(required)
                .defaultValue(defaultValue)
                .exampleValue(exampleValue)
                .build();
    }
}
