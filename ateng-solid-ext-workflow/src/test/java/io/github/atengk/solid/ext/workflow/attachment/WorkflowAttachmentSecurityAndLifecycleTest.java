package io.github.atengk.solid.ext.workflow.attachment;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.model.PrefixCleanupResult;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionVersionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.entity.ExtWfAttachment;
import io.github.atengk.solid.ext.workflow.enums.WorkflowAttachmentStatus;
import io.github.atengk.solid.ext.workflow.mapper.ExtWfAttachmentMapper;
import io.github.atengk.solid.ext.workflow.scheduler.LocalWorkflowDistributedLock;
import io.github.atengk.solid.ext.workflow.scheduler.WorkflowAttachmentCleanupScheduler;
import io.github.atengk.solid.ext.workflow.security.WorkflowFormReadMasker;
import io.github.atengk.solid.ext.workflow.security.WorkflowInstanceAccessGuard;
import io.github.atengk.solid.ext.workflow.security.WorkflowParticipantView;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.Environment;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 审批附件安全守卫、三模上传、{@code DRAFT -> BOUND} CAS 防嫁接、{@code HIDDEN} 拒签与孤儿清理测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class WorkflowAttachmentSecurityAndLifecycleTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ExtWfAttachment.class);
    }

    @Test
    @DisplayName("附件安全守卫应校验扩展名黑名单、大小限制、8KB 文件头魔数与精确分片流计数")
    void shouldGuardDangerousExtensionsMagicBytesAndExactLengthStreams() throws IOException {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        WorkflowAttachmentSecurityGuard guard = new WorkflowAttachmentSecurityGuard(props);

        // 1. 禁止 svg / html / js / exe 扩展名 -> 120014
        assertThatThrownBy(() -> guard.validateInit("xss.svg", "image/svg+xml", 128L))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID.getCode());
        assertThatThrownBy(() -> guard.validateInit("run.exe", "application/octet-stream", 128L))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID.getCode());

        // 2. PDF 魔数放行 & HTML 伪装 PDF 拒止
        byte[] validPdfHeader = "%PDF-1.7\n1 0 obj\n".getBytes(StandardCharsets.US_ASCII);
        assertThat(guard.inspectHeaderBytes("invoice.pdf", validPdfHeader, "application/pdf"))
                .isEqualTo("application/pdf");

        byte[] fakePdfHtml = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> guard.inspectHeaderBytes("invoice.pdf", fakePdfHtml, "application/pdf"))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID.getCode());

        // 3. ExactLengthWorkflowInputStream 字节不足或超出声明长度 -> 120018
        try (ExactLengthWorkflowInputStream shortStream =
                     new ExactLengthWorkflowInputStream(new ByteArrayInputStream(new byte[5]), 10L)) {
            assertThatThrownBy(() -> shortStream.readAllBytes())
                    .isInstanceOf(BusinessException.class).extracting("code")
                    .isEqualTo(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID.getCode());
        }
        try (ExactLengthWorkflowInputStream longStream =
                     new ExactLengthWorkflowInputStream(new ByteArrayInputStream(new byte[12]), 10L)) {
            assertThatThrownBy(() -> longStream.readAllBytes())
                    .isInstanceOf(BusinessException.class).extracting("code")
                    .isEqualTo(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID.getCode());
        }
    }

    @Test
    @DisplayName("三模初始化、完成校验落库 DRAFT、防嫁接 CAS 绑定与 HIDDEN 下载拒签闭环")
    void shouldEnforceUploadCompleteBindAntiGraftAndHiddenDownloadDefense() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        props.setEnabled(true);
        WorkflowAttachmentSecurityGuard guard = new WorkflowAttachmentSecurityGuard(props);
        StaticListableBeanFactory emptyBeans = new StaticListableBeanFactory();
        WorkflowAttachmentUploadSessionStore sessionStore = new DefaultWorkflowAttachmentUploadSessionStore(
                emptyBeans.getBeanProvider(Environment.class), null);

        ExtWfAttachmentMapper mapper = mock(ExtWfAttachmentMapper.class);
        ProcessInstanceRepository instanceRepo = mock(ProcessInstanceRepository.class);
        ProcessDefinitionVersionRepository versionRepo = mock(ProcessDefinitionVersionRepository.class);
        WorkflowInstanceAccessGuard accessGuard = mock(WorkflowInstanceAccessGuard.class);
        StorageOperations storage = mock(StorageOperations.class);

        StaticListableBeanFactory storageBeans = new StaticListableBeanFactory();
        storageBeans.addBean("storageOperations", storage);
        StorageProperties storageProps = new StorageProperties();
        storageProps.setType("s3");
        storageBeans.addBean("storageProperties", storageProps);

        WorkflowAttachmentService service = new WorkflowAttachmentService(
                props,
                guard,
                sessionStore,
                mapper,
                instanceRepo,
                versionRepo,
                accessGuard,
                new WorkflowFormReadMasker(),
                storageBeans.getBeanProvider(StorageOperations.class),
                storageBeans.getBeanProvider(StorageProperties.class),
                FIXED_CLOCK
        );

        // 1. 初始化单直传并校验剥离禁止请求头
        when(storage.getPresignedUploadUrl(any(PresignedUploadRequest.class)))
                .thenReturn(PresignedUrl.builder()
                        .url("https://s3.example.test/upload")
                        .headers(Map.of("Host", "bad.host", "Content-Type", "application/pdf", "Content-Length", "1024"))
                        .build());

        WorkflowAttachmentInitResult init = service.initUpload(2L, 2L, 1001L, "contract.pdf", 1024L, "application/pdf");
        assertThat(init.uploadMode()).isEqualTo(WorkflowAttachmentSecurityGuard.MODE_PRESIGNED_SINGLE);
        assertThat(init.uploadHeaders()).containsEntry("Content-Type", "application/pdf")
                .doesNotContainKeys("Host", "Content-Length");

        // 2. 完成上传校验魔数并返回不含 objectKey 的脱敏 Item
        byte[] pdfBytes = "%PDF-1.7\n%...".getBytes(StandardCharsets.US_ASCII);
        when(storage.getMetadata(any())).thenReturn(StorageObject.builder().size(1024L).build());
        when(storage.download(any(), eq(0L), eq(1024L))).thenReturn(new ByteArrayInputStream(pdfBytes));

        WorkflowAttachmentItem completed = service.completeUpload(2L, 1001L, init.uploadToken());
        assertThat(completed.fileId()).isNotNull();
        assertThat(completed.fileName()).isEqualTo("contract.pdf");
        assertThat(completed.contentType()).isEqualTo("application/pdf");
        verify(mapper).insert(any(ExtWfAttachment.class));

        // 3. DRAFT -> BOUND 防嫁接：提交他人 DRAFT 或跨实例 BOUND 均应抛出 120015
        ExtWfAttachment myDraft = new ExtWfAttachment();
        myDraft.setId(501L);
        myDraft.setTenantId(2L);
        myDraft.setUploaderId(1001L);
        myDraft.setStatus(WorkflowAttachmentStatus.DRAFT.getCode());

        ExtWfAttachment otherInstanceBound = new ExtWfAttachment();
        otherInstanceBound.setId(502L);
        otherInstanceBound.setTenantId(2L);
        otherInstanceBound.setUploaderId(1001L);
        otherInstanceBound.setStatus(WorkflowAttachmentStatus.BOUND.getCode());
        otherInstanceBound.setInstanceId(999L);
        otherInstanceBound.setFieldKey("invoices");

        Map<String, Object> schema = Map.of("widgets", List.of(
                Map.of("type", "file-upload", "modelKey", "invoices")
        ));
        when(mapper.selectList(any())).thenReturn(List.of(myDraft));
        when(mapper.bindDraftAttachment(eq(501L), eq(2L), eq(1001L), eq(100L), eq("invoices"), any()))
                .thenReturn(1);
        assertThatCode(() -> service.bindDraftAttachments(
                2L, 1001L, 100L, schema, Map.of("invoices", FieldPermission.EDITABLE),
                Map.of("invoices", List.of(Map.of("fileId", "501")))
        )).doesNotThrowAnyException();

        when(mapper.selectList(any())).thenReturn(List.of(otherInstanceBound));
        assertThatThrownBy(() -> service.bindDraftAttachments(
                2L, 1001L, 100L, schema, Map.of("invoices", FieldPermission.EDITABLE),
                Map.of("invoices", List.of(Map.of("fileId", "502")))
        )).isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.ATTACHMENT_OWNERSHIP_DENIED.getCode());

        // 4. 下载权限：BOUND 附件在当前查看者视角对应字段为 HIDDEN 时拒绝下载 -> 120016
        ExtWfAttachment boundSecret = new ExtWfAttachment();
        boundSecret.setId(600L);
        boundSecret.setTenantId(2L);
        boundSecret.setInstanceId(100L);
        boundSecret.setFieldKey("secretFiles");
        boundSecret.setObjectKey("workflow/attachments/2/20261215/600.pdf");
        boundSecret.setFileName("secret.pdf");
        boundSecret.setFileExt("pdf");
        boundSecret.setContentType("application/pdf");
        boundSecret.setFileSize(1024L);
        boundSecret.setStatus(WorkflowAttachmentStatus.BOUND.getCode());

        ProcessInstance inst = ProcessInstance.builder().id(100L).tenantId("2").processKey("p1").versionNo(1).build();
        ProcessDefinitionVersion ver = ProcessDefinitionVersion.builder()
                .fieldPermissions(Map.of("legal", Map.of("secretFiles", FieldPermission.HIDDEN)))
                .build();
        when(mapper.selectOne(any())).thenReturn(boundSecret);
        when(instanceRepo.findById("2", 100L)).thenReturn(inst);
        when(versionRepo.findByProcessKeyAndVersion("2", "p1", 1)).thenReturn(ver);
        when(accessGuard.resolveParticipation("2", inst, ver, 2002L))
                .thenReturn(new WorkflowParticipantView(false, java.util.Set.of("legal"), java.util.Set.of(), false));

        assertThatThrownBy(() -> service.createDownloadUrl(2L, 2002L, false, 600L))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.ATTACHMENT_ACCESS_DENIED.getCode());

        // 监控管理员视角允许签发 5m Content-Disposition: attachment 短链
        when(storage.getPresignedUrl(any(PresignedDownloadRequest.class)))
                .thenReturn(PresignedUrl.builder().url("https://s3.example.test/dl/600").build());
        WorkflowAttachmentDownloadResult dl = service.createDownloadUrl(2L, 99L, true, 600L);
        assertThat(dl.downloadUrl()).isEqualTo("https://s3.example.test/dl/600");

        // 5. 低峰孤儿清理只扫 DRAFT 并协同 B67 前缀清理
        when(mapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<ExtWfAttachment>()
                .setRecords(List.of(myDraft)));
        when(storage.delete(myDraft.getObjectKey())).thenReturn(true);
        when(mapper.delete(any())).thenReturn(1);
        when(storage.cleanExpiredObjects(eq(WorkflowAttachmentSecurityGuard.TEMP_CLEANUP_PREFIX), any()))
                .thenReturn(PrefixCleanupResult.builder().deletedCount(2L).build());

        WorkflowAttachmentCleanupScheduler scheduler = new WorkflowAttachmentCleanupScheduler(
                mapper, props, new LocalWorkflowDistributedLock(),
                storageBeans.getBeanProvider(StorageOperations.class), FIXED_CLOCK);
        WorkflowAttachmentCleanupScheduler.CleanupSummary summary = scheduler.runCleanup();
        assertThat(summary.lockAcquired()).isTrue();
        assertThat(summary.deletedDrafts()).isEqualTo(1L);
        assertThat(summary.sweptTempOrphans()).isEqualTo(2L);
    }
}
