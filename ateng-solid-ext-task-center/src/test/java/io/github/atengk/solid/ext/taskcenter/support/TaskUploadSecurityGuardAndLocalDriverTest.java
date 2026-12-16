package io.github.atengk.solid.ext.taskcenter.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.driver.LocalDriver;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.storage.template.StorageTemplate;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.taskcenter.engine.TaskHandlerRegistry;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.enums.TaskUploadMode;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.request.TaskUploadInitRequest;
import io.github.atengk.solid.ext.taskcenter.service.TaskUploadService;
import io.github.atengk.solid.ext.taskcenter.session.DefaultTaskUploadSessionStore;
import io.github.atengk.solid.ext.taskcenter.session.InMemoryTaskUploadSessionStore;
import io.github.atengk.solid.ext.taskcenter.session.RedisTaskUploadSessionStore;
import io.github.atengk.solid.ext.taskcenter.session.TaskUploadSession;
import io.github.atengk.solid.ext.taskcenter.session.TaskUploadSessionStore;
import io.github.atengk.solid.ext.taskcenter.vo.TaskUploadInitVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskUploadPartVO;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 异步任务导入源文件三模上传裁决、真实 {@link LocalDriver} 流式分片代理上传、
 * 提交一步四步安全闸及 Redis 会话存储 Fail-Closed 单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class TaskUploadSecurityGuardAndLocalDriverTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-15T02:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("真实 LocalDriver 应当裁决 SERVER_PROXY 并完成多片代理上传与 ZIP 魔数一步消费")
    void shouldUploadChunkedViaLocalDriverAndPassOneStepSecurityGate() {
        SolidExtTaskCenterProperties properties = new SolidExtTaskCenterProperties();
        properties.setEnabled(true);
        properties.setUploadMode(TaskUploadMode.AUTO);

        LocalDriver localDriver = new LocalDriver(tempDir.toString());
        StorageTemplate storageTemplate = new StorageTemplate(localDriver);

        StorageProperties storageProperties = new StorageProperties();
        storageProperties.setType("local");

        TaskUploadService service = createUploadService(
                properties,
                storageTemplate,
                storageProperties,
                new InMemoryTaskUploadSessionStore(),
                allowAllPermissions()
        );
        TaskOperatorContext operator = new TaskOperatorContext(100L, 100L, 200L, "importer", false);
        SolidAsyncTaskHandler handler = importHandler();

        long partSize = properties.resolveEffectiveProxyPartSizeBytes();
        long totalBytes = partSize + 1024L;

        // 严格阻断路径穿越字符 ".."
        TaskUploadInitRequest traversalReq = new TaskUploadInitRequest();
        traversalReq.setTaskCode(handler.getTaskCode());
        traversalReq.setOriginalName("../evil_prefix/users.xlsx");
        traversalReq.setFileSize(totalBytes);
        assertThatThrownBy(() -> service.initUpload(operator, traversalReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID.getCode());

        // 剥离浏览器伪路径前缀（如 fakepath/），保留纯安全文件名 users.xlsx
        TaskUploadInitRequest initReq = new TaskUploadInitRequest();
        initReq.setTaskCode(handler.getTaskCode());
        initReq.setOriginalName("fakepath/users.xlsx");
        initReq.setFileSize(totalBytes);

        TaskUploadInitVO initVo = service.initUpload(operator, initReq);
        assertThat(initVo.getUploadMode()).isEqualTo(TaskObjectKeySupport.MODE_SERVER_PROXY);
        assertThat(initVo.getTotalParts()).isEqualTo(2);
        assertThat(initVo.getObjectKey()).startsWith("task-center/input/100/");
        assertThat(initVo.getObjectKey()).endsWith(".xlsx").doesNotContain(".tmp");

        byte[] part1 = new byte[(int) partSize];
        // 标准 ZIP/XLSX PK 头
        part1[0] = 0x50;
        part1[1] = 0x4B;
        part1[2] = 0x03;
        part1[3] = 0x04;
        TaskUploadPartVO p1 = service.uploadProxyPart(
                operator, initVo.getUploadToken(), 1, partSize, new ByteArrayInputStream(part1));
        assertThat(p1.getPartNumber()).isEqualTo(1);

        byte[] part2 = new byte[1024];
        TaskUploadPartVO p2 = service.uploadProxyPart(
                operator, initVo.getUploadToken(), 2, 1024L, new ByteArrayInputStream(part2));
        assertThat(p2.getPartNumber()).isEqualTo(2);

        TaskUploadService.ConsumedSourceFile consumed = service.consumeForTaskSubmission(
                operator, handler, initVo.getUploadToken()
        );
        assertThat(consumed.objectKey()).isEqualTo(initVo.getObjectKey());
        assertThat(consumed.fileSize()).isEqualTo(totalBytes);
        assertThat(consumed.filename()).isEqualTo("users.xlsx");
        assertThat(storageTemplate.exists(consumed.objectKey())).isTrue();

        // 不可重复消费同一个 uploadToken
        assertThatThrownBy(() -> service.consumeForTaskSubmission(operator, handler, initVo.getUploadToken()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("一步消费安全闸遇 HTML 脚本伪装为 xlsx 应当抛出 119013 并立即删除存储对象")
    void shouldRejectDisguisedHtmlAsXlsxAndDeleteUploadedObjectImmediately() {
        SolidExtTaskCenterProperties properties = new SolidExtTaskCenterProperties();
        properties.setEnabled(true);

        LocalDriver localDriver = new LocalDriver(tempDir.toString());
        StorageTemplate storageTemplate = new StorageTemplate(localDriver);
        StorageProperties storageProperties = new StorageProperties();
        storageProperties.setType("local");

        TaskUploadService service = createUploadService(
                properties,
                storageTemplate,
                storageProperties,
                new InMemoryTaskUploadSessionStore(),
                allowAllPermissions()
        );
        TaskOperatorContext operator = new TaskOperatorContext(100L, 100L, 200L, "attacker", false);
        SolidAsyncTaskHandler handler = importHandler();

        byte[] disguisedPayload = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
        TaskUploadInitRequest initReq = new TaskUploadInitRequest();
        initReq.setTaskCode(handler.getTaskCode());
        initReq.setOriginalName("xss.xlsx");
        initReq.setFileSize((long) disguisedPayload.length);

        TaskUploadInitVO initVo = service.initUpload(operator, initReq);
        service.uploadProxyPart(
                operator, initVo.getUploadToken(), 1, disguisedPayload.length,
                new ByteArrayInputStream(disguisedPayload)
        );
        assertThat(storageTemplate.exists(initVo.getObjectKey())).isTrue();

        assertThatThrownBy(() -> service.consumeForTaskSubmission(operator, handler, initVo.getUploadToken()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID.getCode());
        assertThat(storageTemplate.exists(initVo.getObjectKey())).isFalse();
    }

    @Test
    @DisplayName("S3 存储模式下低于 20MB 走单直传且剥离浏览器禁传头；超 20MB 走分片直传")
    void shouldDispatchPresignedSingleAndMultipartUnderS3AndSanitizeHeaders() {
        SolidExtTaskCenterProperties properties = new SolidExtTaskCenterProperties();
        properties.setEnabled(true);
        properties.setUploadMode(TaskUploadMode.AUTO);

        StorageOperations mockS3 = mock(StorageOperations.class);
        when(mockS3.getPresignedUploadUrl(any(PresignedUploadRequest.class)))
                .thenReturn(PresignedUrl.builder()
                        .url("https://s3.example.com/upload")
                        .headers(Map.of(
                                "Host", "s3.example.com",
                                "Content-Length", "1024",
                                "x-amz-meta-test", "ok"
                        ))
                        .build());
        when(mockS3.initiateChunkedUpload(anyString())).thenReturn("mp-id-1");
        when(mockS3.getPresignedUploadPartUrl(anyString(), anyString(), anyInt(), any(Duration.class)))
                .thenAnswer(inv -> PresignedUrl.builder()
                        .url("https://s3.example.com/part/" + inv.getArgument(2))
                        .headers(Map.of("Connection", "keep-alive", "x-amz-part", "yes"))
                        .build());

        StorageProperties s3Props = new StorageProperties();
        s3Props.setType("s3");

        TaskUploadService service = createUploadService(
                properties, mockS3, s3Props, new InMemoryTaskUploadSessionStore(), allowAllPermissions());
        TaskOperatorContext operator = new TaskOperatorContext(10L, 10L, 1L, "alice", false);

        TaskUploadInitRequest smallReq = new TaskUploadInitRequest();
        smallReq.setTaskCode("test_user_import");
        smallReq.setOriginalName("small.xlsx");
        smallReq.setFileSize(1024L * 1024L);
        TaskUploadInitVO singleVo = service.initUpload(operator, smallReq);
        assertThat(singleVo.getUploadMode()).isEqualTo(TaskObjectKeySupport.MODE_PRESIGNED_SINGLE);
        assertThat(singleVo.getUploadHeaders())
                .containsEntry("x-amz-meta-test", "ok")
                .doesNotContainKeys("Host", "Content-Length");

        TaskUploadInitRequest bigReq = new TaskUploadInitRequest();
        bigReq.setTaskCode("test_user_import");
        bigReq.setOriginalName("big.xlsx");
        bigReq.setFileSize(25L * 1024 * 1024);
        TaskUploadInitVO multiVo = service.initUpload(operator, bigReq);
        assertThat(multiVo.getUploadMode()).isEqualTo(TaskObjectKeySupport.MODE_PRESIGNED_MULTIPART);
        assertThat(multiVo.getTotalParts()).isEqualTo(5);
        assertThat(multiVo.getPartUrls()).hasSize(5);
        assertThat(multiVo.getPartUrls().getFirst().getHeaders()).doesNotContainKey("Connection");

        // verify step 3 failure when storage object size differs from declared size
        when(mockS3.getMetadata(singleVo.getObjectKey()))
                .thenReturn(StorageObject.builder().path(singleVo.getObjectKey()).size(999L).build());
        assertThatThrownBy(() -> service.consumeForTaskSubmission(
                operator, importHandler(), singleVo.getUploadToken()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED.getCode());
    }

    @Test
    @DisplayName("Redis 上传会话存储故障时严格 Fail-Closed 抛出 119017，禁止静默降级内存")
    void shouldFailClosedWith119017WhenRedisSessionStoreUnavailable() {
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        when(brokenRedis.execute(any(), anyList(), any(Object[].class)))
                .thenThrow(new QueryTimeoutException("redis timeout"));

        RedisTaskUploadSessionStore redisStore = new RedisTaskUploadSessionStore(brokenRedis, new ObjectMapper());
        MockEnvironment env = new MockEnvironment().withProperty("ateng.boot.redis.enabled", "true");
        TaskUploadSessionStore store = new DefaultTaskUploadSessionStore(fixedProvider(env), redisStore);

        TaskUploadSession session = TaskUploadSession.builder()
                .uploadToken("tok123")
                .tenantId(1L)
                .operatorUserId(2L)
                .operatorUsername("u")
                .taskCode("test_user_import")
                .originalName("a.xlsx")
                .objectKey("task-center/input/1/20261215/tok123.xlsx")
                .declaredSize(100L)
                .uploadMode(TaskObjectKeySupport.MODE_SERVER_PROXY)
                .partSize(5_000_000L)
                .totalParts(1)
                .build();

        assertThatThrownBy(() -> store.create(session, Duration.ofHours(1)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE.getCode());
    }

    private TaskUploadService createUploadService(
            SolidExtTaskCenterProperties properties,
            StorageOperations storageOperations,
            StorageProperties storageProperties,
            TaskUploadSessionStore sessionStore,
            RemotePermissionService permissionService
    ) {
        return new TaskUploadService(
                properties,
                new TaskHandlerRegistry(List.of(importHandler())),
                new TaskUploadSecurityGuard(properties),
                sessionStore,
                fixedProvider(storageOperations),
                fixedProvider(storageProperties),
                fixedProvider(permissionService),
                FIXED_CLOCK
        );
    }

    private static RemotePermissionService allowAllPermissions() {
        RemotePermissionService mock = mock(RemotePermissionService.class);
        when(mock.checkActorExecution(anyLong(), anyLong(), anyLong(), anyString()))
                .thenReturn(new ActorExecutionCheckDTO(true, false, true));
        return mock;
    }

    private static SolidAsyncTaskHandler importHandler() {
        return new SolidAsyncTaskHandler() {
            @Override
            public String getTaskCode() {
                return "test_user_import";
            }

            @Override
            public String getDisplayName() {
                return "测试导入";
            }

            @Override
            public AsyncTaskType getTaskType() {
                return AsyncTaskType.IMPORT;
            }

            @Override
            public AsyncTaskCommitMode getCommitMode() {
                return AsyncTaskCommitMode.PARTIAL_COMMIT;
            }

            @Override
            public String getRequiredPermission() {
                return "system:user:import";
            }

            @Override
            public boolean isSourceFileRequired() {
                return true;
            }

            @Override
            public Set<String> getAllowedSourceExtensions() {
                return Set.of("xlsx");
            }

            @Override
            public void execute(SolidAsyncTaskContext context) {
                // no-op
            }
        };
    }

    private static <T> ObjectProvider<T> fixedProvider(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getObject(Object... args) {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }

            @Override
            public Iterator<T> iterator() {
                return value == null ? Stream.<T>empty().iterator() : Stream.of(value).iterator();
            }
        };
    }
}
