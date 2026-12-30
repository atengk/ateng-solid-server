package io.github.atengk.solid.ext.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.workspace.properties.SolidExtWorkspaceProperties;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPullRequest;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPushItemRequest;
import io.github.atengk.solid.ext.workspace.result.ExtWorkspaceResultCode;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator.NormalizedNotePayload;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator.NormalizedPullQuery;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator.NormalizedSnippetPayload;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator.NormalizedTodoPayload;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 个人效率工作空间同步协议入参、游标夹逼、标签编解码及正文/枚举边界纯单元测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class WorkspaceSyncValidationAndProtocolTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SolidExtWorkspaceProperties properties = new SolidExtWorkspaceProperties();

    @Test
    @DisplayName("拉取游标与分页上限应支持缺省回退、上限夹逼并拦截负游标与非正分页")
    void shouldNormalizeAndValidatePullQuery() {
        NormalizedPullQuery defaultQuery = WorkspaceSyncValidator.normalizePullQuery(null, properties);
        assertThat(defaultQuery.cursor()).isZero();
        assertThat(defaultQuery.limit()).isEqualTo(100);

        WorkspaceSyncPullRequest overMax = new WorkspaceSyncPullRequest();
        overMax.setCursor(15L);
        overMax.setLimit(999);
        NormalizedPullQuery clamped = WorkspaceSyncValidator.normalizePullQuery(overMax, properties);
        assertThat(clamped.cursor()).isEqualTo(15L);
        assertThat(clamped.limit()).isEqualTo(200);

        WorkspaceSyncPullRequest negativeCursor = new WorkspaceSyncPullRequest();
        negativeCursor.setCursor(-1L);
        assertThatThrownBy(() -> WorkspaceSyncValidator.normalizePullQuery(negativeCursor, properties))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_SYNC_CURSOR_INVALID.getCode());

        WorkspaceSyncPullRequest zeroLimit = new WorkspaceSyncPullRequest();
        zeroLimit.setLimit(0);
        assertThatThrownBy(() -> WorkspaceSyncValidator.normalizePullQuery(zeroLimit, properties))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_SYNC_CURSOR_INVALID.getCode());
    }

    @Test
    @DisplayName("推送公共信封应校验实体类型、同步动作、clientUid 安全字符及 clientUpdatedAt")
    void shouldValidatePushEnvelopeStrictContract() {
        WorkspaceSyncPushItemRequest badEntity = new WorkspaceSyncPushItemRequest();
        badEntity.setEntityType("CALENDAR");
        badEntity.setAction("UPSERT");
        badEntity.setClientUid("uid-1");
        badEntity.setClientUpdatedAt(LocalDateTime.of(2026, 12, 30, 10, 0, 0));
        assertThatThrownBy(() -> WorkspaceSyncValidator.validatePushEnvelope(badEntity))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_UNSUPPORTED_ENTITY_OR_ACTION.getCode());

        WorkspaceSyncPushItemRequest badUid = new WorkspaceSyncPushItemRequest();
        badUid.setEntityType("NOTE");
        badUid.setAction("UPSERT");
        badUid.setClientUid("bad uid with spaces!");
        badUid.setClientUpdatedAt(LocalDateTime.of(2026, 12, 30, 10, 0, 0));
        assertThatThrownBy(() -> WorkspaceSyncValidator.validatePushEnvelope(badUid))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID.getCode());

        WorkspaceSyncPushItemRequest missingTime = new WorkspaceSyncPushItemRequest();
        missingTime.setEntityType("NOTE");
        missingTime.setAction("UPSERT");
        missingTime.setClientUid("note_01:abc.def-2");
        assertThatThrownBy(() -> WorkspaceSyncValidator.validatePushEnvelope(missingTime))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID.getCode());
    }

    @Test
    @DisplayName("便签载荷应正确去重编码标签并拦截正文、标签数量及单标签长度超限")
    void shouldValidateNotePayloadAndTagsConstraints() {
        WorkspaceSyncPushItemRequest valid = new WorkspaceSyncPushItemRequest();
        valid.setTitle("  季度复盘  ");
        valid.setContent("# 复盘要点");
        valid.setPinned(true);
        valid.setTags(List.of("规划", " 规划 ", "核心\"标签\"", "  "));

        NormalizedNotePayload payload = WorkspaceSyncValidator.validateNoteUpsert(valid, properties, objectMapper);
        assertThat(payload.title()).isEqualTo("季度复盘");
        assertThat(payload.pinned()).isEqualTo(1);
        assertThat(WorkspaceSyncValidator.parseTags(payload.tagsJson(), objectMapper))
                .containsExactly("规划", "核心\"标签\"");

        WorkspaceSyncPushItemRequest tooManyTags = new WorkspaceSyncPushItemRequest();
        tooManyTags.setTitle("标签超限");
        tooManyTags.setContent("ok");
        tooManyTags.setTags(IntStream.rangeClosed(1, 11).mapToObj(i -> "tag-" + i).toList());
        assertThatThrownBy(() -> WorkspaceSyncValidator.validateNoteUpsert(tooManyTags, properties, objectMapper))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED.getCode());

        WorkspaceSyncPushItemRequest tooLongTag = new WorkspaceSyncPushItemRequest();
        tooLongTag.setTitle("单标签超长");
        tooLongTag.setContent("ok");
        tooLongTag.setTags(List.of("a".repeat(33)));
        assertThatThrownBy(() -> WorkspaceSyncValidator.validateNoteUpsert(tooLongTag, properties, objectMapper))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED.getCode());

        WorkspaceSyncPushItemRequest tooLongContent = new WorkspaceSyncPushItemRequest();
        tooLongContent.setTitle("正文超长");
        tooLongContent.setContent("x".repeat(properties.getMaxNoteContentLength() + 1));
        assertThatThrownBy(() -> WorkspaceSyncValidator.validateNoteUpsert(tooLongContent, properties, objectMapper))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED.getCode());
    }

    @Test
    @DisplayName("待办与文本片段载荷应提供默认状态/优先级并拦截非法枚举与长度越界")
    void shouldValidateTodoAndSnippetPayloads() {
        WorkspaceSyncPushItemRequest todoReq = new WorkspaceSyncPushItemRequest();
        todoReq.setTitle("同步协议联调");
        NormalizedTodoPayload todo = WorkspaceSyncValidator.validateTodoUpsert(todoReq);
        assertThat(todo.status()).isEqualTo("TODO");
        assertThat(todo.priority()).isEqualTo("MEDIUM");
        assertThat(todo.sortOrder()).isZero();

        todoReq.setStatus("ARCHIVED");
        assertThatThrownBy(() -> WorkspaceSyncValidator.validateTodoUpsert(todoReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID.getCode());

        WorkspaceSyncPushItemRequest snippetReq = new WorkspaceSyncPushItemRequest();
        snippetReq.setTitle("邮件签名");
        snippetReq.setShortcut("/sig");
        snippetReq.setCategory("沟通");
        snippetReq.setContent("Best regards, Ateng");
        NormalizedSnippetPayload snippet = WorkspaceSyncValidator.validateSnippetUpsert(snippetReq, properties);
        assertThat(snippet.useCount()).isZero();
        assertThat(snippet.shortcut()).isEqualTo("/sig");

        snippetReq.setUseCount(-1);
        assertThatThrownBy(() -> WorkspaceSyncValidator.validateSnippetUpsert(snippetReq, properties))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID.getCode());
    }
}
