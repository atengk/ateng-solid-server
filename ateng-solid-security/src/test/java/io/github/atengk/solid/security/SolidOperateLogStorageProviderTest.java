package io.github.atengk.solid.security;

import io.github.atengk.boot.core.audit.OperateLogModel;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.solid.common.enums.LogStatusEnum;
import io.github.atengk.solid.system.api.command.OperateAuditCommand;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * {@link SolidOperateLogStorageProvider} 操作审计委派转换与异常隔离单元测试。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class SolidOperateLogStorageProviderTest {

    private RemoteAuditLogService remoteAuditLogService;
    private SolidOperateLogStorageProvider provider;

    @BeforeEach
    void setUp() {
        remoteAuditLogService = mock(RemoteAuditLogService.class);
        provider = new SolidOperateLogStorageProvider(remoteAuditLogService);
    }

    @Test
    @DisplayName("OperateLogModel 应当完整映射为带 UUID eventId 的 OperateAuditCommand 并委派 RemoteAuditLogService")
    void shouldMapOperateLogModelToCommandWithUuidAndDelegate() {
        LocalDateTime operateTime = LocalDateTime.of(2026, 11, 29, 11, 0, 0);
        OperateLogModel model = OperateLogModel.builder()
                .traceId("trace-sec-1")
                .tenantId("2001")
                .userId("9001")
                .userName("alice")
                .module("个人中心")
                .operateType(OperateTypeEnum.UPDATE)
                .description("修改个人资料")
                .requestMethod("PUT")
                .requestUrl("/admin/auth/profile")
                .clientIp("10.10.1.25")
                .operateLocation("内网IP")
                .browser("Chrome 131")
                .os("Windows 11")
                .requestParams("{\"nickname\":\"新昵称\"}")
                .responseResult("{\"code\":200}")
                .status(LogStatusEnum.SUCCESS.getCode())
                .costTime(35L)
                .errorMsg(null)
                .extra(Map.of("targetId", "9001"))
                .operateTime(operateTime)
                .build();

        provider.store(model);

        ArgumentCaptor<OperateAuditCommand> captor = ArgumentCaptor.forClass(OperateAuditCommand.class);
        verify(remoteAuditLogService).recordOperateLog(captor.capture());
        OperateAuditCommand cmd = captor.getValue();
        assertThat(cmd.getEventId()).isNotBlank();
        assertThatCode(() -> UUID.fromString(cmd.getEventId())).doesNotThrowAnyException();
        assertThat(cmd.getTraceId()).isEqualTo("trace-sec-1");
        assertThat(cmd.getTenantId()).isEqualTo(2001L);
        assertThat(cmd.getUserId()).isEqualTo(9001L);
        assertThat(cmd.getUserName()).isEqualTo("alice");
        assertThat(cmd.getModule()).isEqualTo("个人中心");
        assertThat(cmd.getOperateType()).isEqualTo(OperateTypeEnum.UPDATE.getCode());
        assertThat(cmd.getDescription()).isEqualTo("修改个人资料");
        assertThat(cmd.getRequestMethod()).isEqualTo("PUT");
        assertThat(cmd.getRequestUrl()).isEqualTo("/admin/auth/profile");
        assertThat(cmd.getClientIp()).isEqualTo("10.10.1.25");
        assertThat(cmd.getOperateLocation()).isEqualTo("内网IP");
        assertThat(cmd.getBrowser()).isEqualTo("Chrome 131");
        assertThat(cmd.getOs()).isEqualTo("Windows 11");
        assertThat(cmd.getRequestParams()).isEqualTo("{\"nickname\":\"新昵称\"}");
        assertThat(cmd.getResponseResult()).isEqualTo("{\"code\":200}");
        assertThat(cmd.getStatus()).isEqualTo(LogStatusEnum.SUCCESS.getCode());
        assertThat(cmd.getCostTime()).isEqualTo(35L);
        assertThat(cmd.getExtraJson()).contains("\"targetId\"", "\"9001\"");
        assertThat(cmd.getOperateTime()).isEqualTo(operateTime);
    }

    @Test
    @DisplayName("空模型应当静默跳过，非法数字 tenantId/userId 应当回退 0L/null，空 extra 转为 null")
    void shouldHandleNullModelInvalidNumericIdsAndEmptyExtra() {
        provider.store(null);
        verifyNoInteractions(remoteAuditLogService);

        provider.store(OperateLogModel.builder()
                .tenantId("invalid-tenant")
                .userId("invalid-user")
                .userName("raw-actor")
                .module("个人中心")
                .operateType(null)
                .extra(Map.of())
                .build());

        ArgumentCaptor<OperateAuditCommand> captor = ArgumentCaptor.forClass(OperateAuditCommand.class);
        verify(remoteAuditLogService).recordOperateLog(captor.capture());
        OperateAuditCommand cmd = captor.getValue();
        assertThat(cmd.getTenantId()).isEqualTo(0L);
        assertThat(cmd.getUserId()).isNull();
        assertThat(cmd.getUserName()).isEqualTo("raw-actor");
        assertThat(cmd.getOperateType()).isNull();
        assertThat(cmd.getExtraJson()).isNull();
    }

    @Test
    @DisplayName("远程审计调用抛出运行时异常时应当内部捕获并记日志，绝不阻断业务请求")
    void shouldSwallowRemoteExceptionWithoutBlockingCaller() {
        doThrow(new IllegalStateException("rpc unavailable"))
                .when(remoteAuditLogService)
                .recordOperateLog(any(OperateAuditCommand.class));

        OperateLogModel model = OperateLogModel.builder()
                .tenantId("0")
                .userId("1")
                .module("个人中心")
                .operateType(OperateTypeEnum.OTHER)
                .build();

        assertThatCode(() -> provider.store(model)).doesNotThrowAnyException();
        verify(remoteAuditLogService).recordOperateLog(any(OperateAuditCommand.class));

        // extra 含不可序列化对象时同样不向外抛异常
        OperateLogModel unserializableModel = OperateLogModel.builder()
                .tenantId("0")
                .userId("1")
                .module("个人中心")
                .extra(Map.of("bad", new Object()))
                .build();
        assertThatCode(() -> provider.store(unserializableModel)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("存在原始 User-Agent 时应当统一输出带版本号的浏览器与操作系统并回退空 UA 场景")
    void shouldNormalizeUserAgentWithVersionAndFallbackSafely() {
        String chromeWinUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36";
        OperateLogModel withRawUa = OperateLogModel.builder()
                .tenantId("0")
                .userId("1")
                .module("系统日志")
                .operateType(OperateTypeEnum.OTHER)
                .userAgent(chromeWinUa)
                .browser("Chrome")
                .os("Windows")
                .build();

        String overLimitMetric = "CustomClientWithVeryLongIdentifierExceedingSixtyFourCharactersLimit12345";
        OperateLogModel blankUaFallback = OperateLogModel.builder()
                .tenantId("0")
                .userId("1")
                .module("系统日志")
                .operateType(OperateTypeEnum.OTHER)
                .userAgent("   ")
                .browser(overLimitMetric)
                .os("Windows 11")
                .build();

        provider.store(withRawUa);
        provider.store(blankUaFallback);

        var captor = org.mockito.ArgumentCaptor.forClass(OperateAuditCommand.class);
        verify(remoteAuditLogService, org.mockito.Mockito.times(2)).recordOperateLog(captor.capture());

        OperateAuditCommand first = captor.getAllValues().get(0);
        org.assertj.core.api.Assertions.assertThat(first.getBrowser()).isEqualTo("Chrome 158.0.0.0");
        org.assertj.core.api.Assertions.assertThat(first.getOs()).isEqualTo("Windows 10/11");

        OperateAuditCommand second = captor.getAllValues().get(1);
        org.assertj.core.api.Assertions.assertThat(second.getBrowser()).hasSize(64);
        org.assertj.core.api.Assertions.assertThat(second.getOs()).isEqualTo("Windows 11");
    }
}
