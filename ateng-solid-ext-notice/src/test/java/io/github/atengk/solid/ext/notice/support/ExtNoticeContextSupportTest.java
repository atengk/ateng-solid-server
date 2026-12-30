package io.github.atengk.solid.ext.notice.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.notice.enums.ExtNoticeResultCode;
import io.github.atengk.solid.ext.notice.enums.NoticeTargetTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ExtNoticeContextSupport} 路由防外链、目标规范化与批删参数单元测试。
 *
 * @author Ateng
 * @since 2026-12-05
 */
class ExtNoticeContextSupportTest {

    @Test
    @DisplayName("bizUrl 仅接受单斜杠站内相对路径与安全白名单查询串，空白归一为 null，拒绝外链协议双斜杠穿越或非法查询串")
    void shouldValidateAndNormalizeBizUrlStrictly() {
        assertThat(ExtNoticeContextSupport.validateAndNormalizeBizUrl(null)).isNull();
        assertThat(ExtNoticeContextSupport.validateAndNormalizeBizUrl("   ")).isNull();
        assertThat(ExtNoticeContextSupport.validateAndNormalizeBizUrl(" /system/user ")).isEqualTo("/system/user");
        assertThat(ExtNoticeContextSupport.validateAndNormalizeBizUrl("/ext/task-center?taskId=123"))
                .isEqualTo("/ext/task-center?taskId=123");
        assertThat(ExtNoticeContextSupport.validateAndNormalizeBizUrl(
                " /ext/workflow/workbench?tab=todo&instanceId=1&taskId=2 "
        )).isEqualTo("/ext/workflow/workbench?tab=todo&instanceId=1&taskId=2");
        assertThat(ExtNoticeContextSupport.validateAndNormalizeBizUrl("/ext/file?fileId=doc_1.2-3"))
                .isEqualTo("/ext/file?fileId=doc_1.2-3");

        String oversized = "/ext/notice?key=" + "a".repeat(250);
        List<String> invalidUrls = List.of(
                "system/user",
                "//evil.example.com/phish",
                "https://example.com/notice",
                "http://localhost:8080/a",
                "javascript:alert(1)",
                "data:text/html,<script>",
                "/ext/../system/user",
                "/ext\\notice",
                "/ext/notice#section",
                "/ext/notice with space",
                "/ext/notice?",
                "/ext/notice?a=1&",
                "/ext/notice?a=1&&b=2",
                "/ext/notice?a=",
                "/ext/notice?=1",
                "/ext/notice?a=1=2",
                "/ext/notice?a=1?b=2",
                "/ext/notice?redirect=https://evil.com",
                "/ext/notice?payload=<script>",
                "/ext/notice?q=hello%20world",
                oversized
        );
        for (String bad : invalidUrls) {
            assertThatThrownBy(() -> ExtNoticeContextSupport.validateAndNormalizeBizUrl(bad))
                    .as("非法 bizUrl 应当被拦截: %s", bad)
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtNoticeResultCode.NOTICE_BIZ_URL_INVALID.getCode());
        }
    }

    @Test
    @DisplayName("非 ALL 投递范围须提供有效正整数目标主键并保持有序去重")
    void shouldNormalizeAndSerializeTargetIds() {
        assertThat(ExtNoticeContextSupport.normalizeTargetIds(NoticeTargetTypeEnum.ALL, List.of(1L, 2L))).isEmpty();

        List<Long> normalized = ExtNoticeContextSupport.normalizeTargetIds(
                NoticeTargetTypeEnum.USER, Arrays.asList(10L, 20L, 10L, 30L)
        );
        assertThat(normalized).containsExactly(10L, 20L, 30L);
        String serialized = ExtNoticeContextSupport.serializeTargetIds(normalized);
        assertThat(serialized).isEqualTo("[10,20,30]");
        assertThat(ExtNoticeContextSupport.parseSerializedTargetIds(serialized)).containsExactly(10L, 20L, 30L);

        assertThatThrownBy(() -> ExtNoticeContextSupport.normalizeTargetIds(NoticeTargetTypeEnum.DEPT, List.of()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtNoticeResultCode.NOTICE_TARGET_REQUIRED.getCode());
    }

    @Test
    @DisplayName("批量删除主键数量超限时应当抛出 111004 错误码")
    void shouldRejectOversizedBatchDeleteIds() {
        assertThat(ExtNoticeContextSupport.parseBatchDeleteIds("1,2,2,3", 5)).containsExactly(1L, 2L, 3L);
        assertThatThrownBy(() -> ExtNoticeContextSupport.parseBatchDeleteIds("1,2,3", 2))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtNoticeResultCode.NOTICE_DELETE_BATCH_TOO_LARGE.getCode());
    }
}
