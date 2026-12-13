package io.github.atengk.solid.common.spi.message;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 跨模块编程式发信指令（仅支持扁平键值变量映射，严禁传入嵌套 {@code .} 路径对象）。
 * <p>
 * 构造函数自动归一化可空集合/映射为不可变空集合与不可变映射，并过滤 {@code null} 元素；
 * 覆写 {@link #toString()} 严禁输出原始收件人与变量明文值。
 * </p>
 *
 * @param tenantId       显式定界的租户主键（为 {@code null} 时由实现按当前租户上下文解析并缺省回落 {@code 0L}）
 * @param templateCode   消息模板唯一编码
 * @param channelCode    显式指定渠道编码（可选；为空时按模板绑定默认渠道或租户默认规则解析）
 * @param receivers      显式目标联系地址或机器人标识列表
 * @param userIds        目标系统内部用户主键列表（仅由服务端后台解析为联系地址）
 * @param variables      模板渲染扁平变量键值映射
 * @param bizType        上游业务域标识（用于台账归因与检索）
 * @param bizId          上游业务单据主键
 * @param mentionMobiles 群机器人需 {@code @} 提醒的手机号列表
 * @param mentionUserIds 群机器人需 {@code @} 提醒的用户标识列表
 * @param mentionAll     群机器人是否触发全员 {@code @} 提醒
 * @author Ateng
 * @since 2026-12-13
 */
public record MessageSendCommand(
        Long tenantId,
        String templateCode,
        String channelCode,
        List<String> receivers,
        List<Long> userIds,
        Map<String, String> variables,
        String bizType,
        String bizId,
        List<String> mentionMobiles,
        List<String> mentionUserIds,
        boolean mentionAll
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public MessageSendCommand {
        receivers = normalizeList(receivers);
        userIds = normalizeList(userIds);
        variables = normalizeMap(variables);
        mentionMobiles = normalizeList(mentionMobiles);
        mentionUserIds = normalizeList(mentionUserIds);
    }

    @Override
    public String toString() {
        return "MessageSendCommand[tenantId=" + tenantId
                + ", templateCode=" + templateCode
                + ", channelCode=" + channelCode
                + ", receiverCount=" + receivers.size()
                + ", userIdCount=" + userIds.size()
                + ", variableKeys=" + variables.keySet()
                + ", bizType=" + bizType
                + ", bizId=" + bizId
                + ", mentionAll=" + mentionAll + "]";
    }

    private static <T> List<T> normalizeList(List<T> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.stream()
                .filter(Objects::nonNull)
                .toList();
    }

    private static Map<String, String> normalizeMap(Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, String> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, String> entry : source.entrySet()) {
            if (entry != null && entry.getKey() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
    }
}
