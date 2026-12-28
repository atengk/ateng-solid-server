package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.redis.idempotent.RedisIdempotentTemplate;
import io.github.atengk.boot.redis.idempotent.enums.IdempotentStatus;
import io.github.atengk.boot.redis.properties.RedisProperties;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.LogStatusEnum;
import io.github.atengk.solid.common.event.LoginAuditEvent;
import io.github.atengk.solid.system.api.command.LoginAuditCommand;
import io.github.atengk.solid.system.api.command.OperateAuditCommand;
import io.github.atengk.solid.system.entity.SysLoginLog;
import io.github.atengk.solid.system.entity.SysOperLog;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysLoginLogMapper;
import io.github.atengk.solid.system.mapper.SysOperLogMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.support.AdaptiveRedisSupport;
import io.github.atengk.solid.system.support.SystemContextSupport;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static io.github.atengk.solid.system.support.CacheTestFixtures.adaptiveSupport;
import static io.github.atengk.solid.system.support.CacheTestFixtures.emptyEnvProvider;
import static io.github.atengk.solid.system.support.CacheTestFixtures.redisDisabledEnvProvider;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RemoteAuditLogServiceImpl} 基于 {@link RedisIdempotentTemplate} 幂等去重、操作审计落库与离线降级 Layer 1 单元测试。
 *
 * @author Ateng
 * @since 2026-11-27
 */
class RemoteAuditLogServiceImplTest {

    @BeforeAll
    static void initMyBatisPlusTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
    }

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    private static AdaptiveRedisSupport adaptiveWithIdempotent(
            RedisIdempotentTemplate idempotentTemplate,
            ObjectProvider<Environment> envProvider
    ) {
        return adaptiveSupport(null, null, null, idempotentTemplate, envProvider);
    }

    private static TransactionTemplate immediateTxTemplate() {
        TransactionTemplate txTemplate = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Consumer<TransactionStatus> action = invocation.getArgument(0);
            action.accept(mock(TransactionStatus.class));
            return null;
        }).when(txTemplate).executeWithoutResult(any());
        return txTemplate;
    }

    private static final class InMemoryIdempotentScript {
        final Map<String, String> store = new ConcurrentHashMap<>();
        int acquireCalls;
        int transitionCalls;
        int deleteCalls;
        RuntimeException failOnAcquire;

        RScript asMock() {
            return mock(RScript.class, inv -> {
                if (!"eval".equals(inv.getMethod().getName())) {
                    return null;
                }
                RScript.ReturnType returnType = inv.getArgument(2);
                @SuppressWarnings("unchecked")
                List<Object> keys = inv.getArgument(3);
                String key = String.valueOf(keys.get(0));
                Object[] rawArgs = inv.getRawArguments();
                Object[] values = (rawArgs.length == 5 && rawArgs[4] instanceof Object[] arr)
                        ? arr
                        : java.util.Arrays.copyOfRange(inv.getArguments(), 4, inv.getArguments().length);
                if (returnType == RScript.ReturnType.MULTI) {
                    acquireCalls++;
                    if (failOnAcquire != null) {
                        throw failOnAcquire;
                    }
                    String tryingVal = String.valueOf(values[0]);
                    String existing = store.putIfAbsent(key, tryingVal);
                    return existing == null ? List.of(1L, "") : List.of(0L, existing);
                }
                if (values.length >= 3) {
                    transitionCalls++;
                    String expected = String.valueOf(values[0]);
                    String target = String.valueOf(values[1]);
                    return store.replace(key, expected, target) ? 1L : 0L;
                }
                deleteCalls++;
                String expected = String.valueOf(values[0]);
                return store.remove(key, expected) ? 1L : 0L;
            });
        }
    }

    private static RedisIdempotentTemplate realTemplateBackedByScript(
            RedissonClient redissonClient,
            String keyPrefix,
            InMemoryIdempotentScript scriptState
    ) {
        RedisProperties properties = new RedisProperties();
        properties.setKeyPrefix(keyPrefix);
        RScript scriptMock = scriptState.asMock();
        when(redissonClient.getScript(StringCodec.INSTANCE)).thenReturn(scriptMock);
        return new RedisIdempotentTemplate(redissonClient, properties);
    }

    private static LoginAuditCommand sampleCommand(String eventId) {
        return LoginAuditCommand.builder()
                .eventId(eventId)
                .occurredAt(LocalDateTime.of(2026, 11, 27, 8, 45, 0))
                .tenantId(1001L)
                .traceId("trace-audit-1")
                .userId(9001L)
                .username("alice")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .clientIp("10.10.0.8")
                .userAgent("Mozilla/5.0 Chrome/131.0")
                .status(LogStatusEnum.SUCCESS.getCode())
                .message("登录成功")
                .build();
    }

    @Test
    @DisplayName("Redis 启用时应当通过相对键 audit:login:{eventId} 抢占 TRYING、成功置 SUCCESS 终态并静默跳过重复投递")
    void shouldAcquireTryingTransitionToSuccessAndSkipDuplicateSilently() {
        RedissonClient redissonClient = mock(RedissonClient.class);
        InMemoryIdempotentScript scriptState = new InMemoryIdempotentScript();
        RedisIdempotentTemplate idempotentTemplate = realTemplateBackedByScript(redissonClient, "solid:", scriptState);

        String relativeKey = RemoteAuditLogServiceImpl.buildEventIdempotentKey("evt-100");
        assertThat(relativeKey).isEqualTo("audit:login:evt-100");
        assertThat(relativeKey).doesNotContain("ateng:solid:");
        assertThat(idempotentTemplate.formatKey(relativeKey)).isEqualTo("solid:idempotent:audit:login:evt-100");

        SysLoginLogMapper loginLogMapper = mock(SysLoginLogMapper.class);
        SysOperLogMapper operLogMapper = mock(SysOperLogMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                loginLogMapper,
                operLogMapper,
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(idempotentTemplate, emptyEnvProvider())
        );

        service.recordLoginAudit(sampleCommand("evt-100"));
        service.recordLoginAudit(sampleCommand("evt-100"));

        assertThat(scriptState.acquireCalls).isEqualTo(2);
        assertThat(scriptState.transitionCalls).isEqualTo(1);
        assertThat(scriptState.deleteCalls).isZero();
        assertThat(scriptState.store.get("solid:idempotent:audit:login:evt-100"))
                .startsWith(IdempotentStatus.SUCCESS.name());
        verify(loginLogMapper, times(1)).insert(any(SysLoginLog.class));
        verify(userMapper, times(1)).update(any(), any());
    }

    @Test
    @DisplayName("落库异常时 deleteOnFailure=true 应当自动删除 Redis 幂等键并重抛异常允许上游重试")
    void shouldDeleteRedisKeyOnPersistenceFailureAndAllowRetry() {
        RedissonClient redissonClient = mock(RedissonClient.class);
        InMemoryIdempotentScript scriptState = new InMemoryIdempotentScript();
        RedisIdempotentTemplate idempotentTemplate = realTemplateBackedByScript(redissonClient, "solid:", scriptState);

        SysLoginLogMapper loginLogMapper = mock(SysLoginLogMapper.class);
        when(loginLogMapper.insert(any(SysLoginLog.class)))
                .thenThrow(new IllegalStateException("db write timeout"))
                .thenReturn(1);
        SysUserMapper userMapper = mock(SysUserMapper.class);

        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                loginLogMapper,
                mock(SysOperLogMapper.class),
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(idempotentTemplate, emptyEnvProvider())
        );

        assertThatThrownBy(() -> service.recordLoginAudit(sampleCommand("evt-retry-1")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(scriptState.deleteCalls).isEqualTo(1);
        assertThat(scriptState.transitionCalls).isZero();
        assertThat(scriptState.store).doesNotContainKey("solid:idempotent:audit:login:evt-retry-1");

        // 重试成功置终态
        service.recordLoginAudit(sampleCommand("evt-retry-1"));
        assertThat(scriptState.transitionCalls).isEqualTo(1);
        assertThat(scriptState.store.get("solid:idempotent:audit:login:evt-retry-1"))
                .startsWith(IdempotentStatus.SUCCESS.name());
        verify(loginLogMapper, times(2)).insert(any(SysLoginLog.class));
    }

    @Test
    @DisplayName("Redis 抢占阶段故障应当降级本地有界去重表执行，且不因异常触发重复落库")
    void shouldFallbackToBoundedLocalDedupWhenRedisAcquireFails() {
        RedissonClient redissonClient = mock(RedissonClient.class);
        InMemoryIdempotentScript scriptState = new InMemoryIdempotentScript();
        scriptState.failOnAcquire = new IllegalStateException("redis unreachable");
        RedisIdempotentTemplate idempotentTemplate = realTemplateBackedByScript(redissonClient, "solid:", scriptState);

        SysLoginLogMapper loginLogMapper = mock(SysLoginLogMapper.class);
        SysOperLogMapper operLogMapper = mock(SysOperLogMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                loginLogMapper,
                operLogMapper,
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(idempotentTemplate, emptyEnvProvider())
        );

        service.recordLoginAudit(sampleCommand("evt-fallback-1"));
        service.recordLoginAudit(sampleCommand("evt-fallback-1"));

        verify(loginLogMapper, times(1)).insert(any(SysLoginLog.class));
    }

    @Test
    @DisplayName("ateng.boot.redis.enabled=false 时应当忽略 RedisIdempotentTemplate 并在本地失败回滚后允许重试")
    void shouldBypassRedisTemplateWhenDisabledAndRollbackLocalDedupOnFailure() {
        RedisIdempotentTemplate idempotentTemplate = mock(RedisIdempotentTemplate.class);

        SysLoginLogMapper loginLogMapper = mock(SysLoginLogMapper.class);
        when(loginLogMapper.insert(any(SysLoginLog.class)))
                .thenThrow(new IllegalStateException("transient db error"))
                .thenReturn(1);
        SysUserMapper userMapper = mock(SysUserMapper.class);

        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                loginLogMapper,
                mock(SysOperLogMapper.class),
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(idempotentTemplate, redisDisabledEnvProvider())
        );

        assertThatThrownBy(() -> service.recordLoginAudit(sampleCommand("evt-local-1")))
                .isInstanceOf(IllegalStateException.class);
        service.recordLoginAudit(sampleCommand("evt-local-1"));
        service.recordLoginAudit(sampleCommand("evt-local-1"));

        verify(loginLogMapper, times(2)).insert(any(SysLoginLog.class));
        verifyNoInteractions(idempotentTemplate);
    }

    @Test
    @DisplayName("空事件或空白 eventId 应当安全跳过或直写；离线有界去重表超过 10000 上限应当自动淘汰旧键")
    void shouldHandleNullOrBlankEventIdAndEnforceLocalDedupCapacityCap() {
        SysLoginLogMapper loginLogMapper = mock(SysLoginLogMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                loginLogMapper,
                mock(SysOperLogMapper.class),
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(null, emptyEnvProvider())
        );

        service.recordLoginAudit(null);
        service.recordLoginAudit(sampleCommand("  "));
        verify(loginLogMapper, times(1)).insert(any(SysLoginLog.class));
        assertThat(service.localDedupSize()).isZero();

        for (int i = 0; i < 10_040; i++) {
            service.recordLoginAudit(sampleCommand("cap-evt-" + i));
        }
        assertThat(service.localDedupSize()).isLessThanOrEqualTo(AdaptiveRedisSupport.DEFAULT_LOCAL_MAX_CAPACITY);
    }

    @Test
    @DisplayName("action=LOGOUT 成功审计应当仅记录登录日志，绝不回写 sys_user 最近登录 IP 与时间")
    void shouldNotOverwriteUserLastLoginWhenActionIsLogout() {
        SysLoginLogMapper loginLogMapper = mock(SysLoginLogMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                loginLogMapper,
                mock(SysOperLogMapper.class),
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(null, emptyEnvProvider())
        );

        LoginAuditCommand logoutCmd = LoginAuditCommand.builder()
                .eventId("evt-logout-1")
                .occurredAt(LocalDateTime.of(2026, 11, 27, 9, 0, 0))
                .tenantId(1001L)
                .traceId("trace-logout-1")
                .userId(9001L)
                .username("alice")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .clientIp("203.0.113.99")
                .userAgent("Mozilla/5.0 Chrome/131.0")
                .status(LogStatusEnum.SUCCESS.getCode())
                .action(LoginAuditEvent.ACTION_LOGOUT)
                .message("退出登录成功")
                .build();

        service.recordLoginAudit(logoutCmd);

        verify(loginLogMapper, times(1)).insert(any(SysLoginLog.class));
        verifyNoInteractions(userMapper);
    }

    @Test
    @DisplayName("recordOperateLog 应当通过 audit:operate:{eventId} 实现幂等防重，并在写库异常时释放键且内部吞并异常")
    void shouldPersistOperateLogIdempotentlyAndSwallowPersistenceFailureSafely() {
        assertThat(RemoteAuditLogServiceImpl.OPERATE_EVENT_IDEMPOTENT_PREFIX).isEqualTo("audit:operate:");
        assertThat(RemoteAuditLogServiceImpl.buildOperateEventIdempotentKey("  ")).isNull();
        assertThat(RemoteAuditLogServiceImpl.buildOperateEventIdempotentKey(null)).isNull();

        RedissonClient redissonClient = mock(RedissonClient.class);
        InMemoryIdempotentScript scriptState = new InMemoryIdempotentScript();
        RedisIdempotentTemplate idempotentTemplate = realTemplateBackedByScript(redissonClient, "solid:", scriptState);

        String relativeKey = RemoteAuditLogServiceImpl.buildOperateEventIdempotentKey("evt-op-100");
        assertThat(relativeKey).isEqualTo("audit:operate:evt-op-100");
        assertThat(idempotentTemplate.formatKey(relativeKey)).isEqualTo("solid:idempotent:audit:operate:evt-op-100");

        SysOperLogMapper operLogMapper = mock(SysOperLogMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                mock(SysLoginLogMapper.class),
                operLogMapper,
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(idempotentTemplate, emptyEnvProvider())
        );

        OperateAuditCommand cmd = OperateAuditCommand.builder()
                .eventId("evt-op-100")
                .tenantId(2001L)
                .userId(9001L)
                .userName("alice")
                .module("个人中心")
                .operateType(OperateTypeEnum.UPDATE.getCode())
                .description("更新资料")
                .status(LogStatusEnum.SUCCESS.getCode())
                .build();

        service.recordOperateLog(cmd);
        service.recordOperateLog(cmd);

        assertThat(scriptState.acquireCalls).isEqualTo(2);
        assertThat(scriptState.transitionCalls).isEqualTo(1);
        assertThat(scriptState.store.get("solid:idempotent:audit:operate:evt-op-100"))
                .startsWith(IdempotentStatus.SUCCESS.name());
        verify(operLogMapper, times(1)).insert(any(SysOperLog.class));

        // 写库失败：释放 Redis 幂等键但绝不向上抛异常阻断调用方；同 eventId 后续重试成功
        InMemoryIdempotentScript retryScriptState = new InMemoryIdempotentScript();
        RedisIdempotentTemplate retryTemplate = realTemplateBackedByScript(redissonClient, "solid:", retryScriptState);

        SysOperLogMapper failingOnceMapper = mock(SysOperLogMapper.class);
        when(failingOnceMapper.insert(any(SysOperLog.class)))
                .thenThrow(new IllegalStateException("db oper write error"))
                .thenReturn(1);

        RemoteAuditLogServiceImpl retryService = new RemoteAuditLogServiceImpl(
                mock(SysLoginLogMapper.class),
                failingOnceMapper,
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(retryTemplate, emptyEnvProvider())
        );

        OperateAuditCommand retryCmd = OperateAuditCommand.builder()
                .eventId("evt-op-retry-1")
                .tenantId(0L)
                .module("个人中心")
                .status(LogStatusEnum.SUCCESS.getCode())
                .build();
        assertThatCode(() -> retryService.recordOperateLog(retryCmd)).doesNotThrowAnyException();
        assertThat(retryScriptState.deleteCalls).isEqualTo(1);
        assertThat(retryScriptState.transitionCalls).isZero();
        assertThat(retryScriptState.store).doesNotContainKey("solid:idempotent:audit:operate:evt-op-retry-1");

        retryService.recordOperateLog(retryCmd);
        assertThat(retryScriptState.transitionCalls).isEqualTo(1);
        assertThat(retryScriptState.store.get("solid:idempotent:audit:operate:evt-op-retry-1"))
                .startsWith(IdempotentStatus.SUCCESS.name());
        verify(failingOnceMapper, times(2)).insert(any(SysOperLog.class));
    }

    @Test
    @DisplayName("recordOperateLog 在脱离 HTTP 上下文线程中应当回查真实用户名、支持超管切租户回查平台租户 0 并清理上下文")
    void shouldResolveRealUsernameInDetachedThreadAndFallbackPlatformTenantForSuperAdmin() {
        SysOperLogMapper operLogMapper = mock(SysOperLogMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        when(userMapper.selectUsernameById(9001L)).thenAnswer(inv -> {
            assertThat(TenantContextHolder.getTenantIdAsLong()).isEqualTo(2001L);
            assertThat(DataPermissionContextHolder.isIgnore()).isTrue();
            return "alice";
        });
        when(userMapper.selectUsernameById(1L)).thenAnswer(inv -> {
            if (Long.valueOf(0L).equals(TenantContextHolder.getTenantIdAsLong())) {
                return "superadmin";
            }
            return null;
        });

        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                mock(SysLoginLogMapper.class),
                operLogMapper,
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(null, emptyEnvProvider())
        );

        LocalDateTime operateTime = LocalDateTime.of(2026, 11, 29, 10, 30, 0);
        OperateAuditCommand detachedCmd = OperateAuditCommand.builder()
                .eventId("evt-op-detached-1")
                .traceId("trace-op-detached-1")
                .tenantId(2001L)
                .userId(9001L)
                .userName("9001")
                .module("岗位管理")
                .operateType(OperateTypeEnum.UPDATE.getCode())
                .description("修改岗位状态")
                .requestMethod("PUT")
                .requestUrl("/admin/system/post/1/status")
                .clientIp("10.10.1.25")
                .operateLocation("内网IP")
                .browser("Chrome 131")
                .os("Windows 11")
                .requestParams("{\"status\":1}")
                .responseResult("{\"code\":200}")
                .status(0)
                .costTime(42L)
                .extraJson("{\"targetId\":\"1\"}")
                .operateTime(operateTime)
                .build();

        CompletableFuture.runAsync(() -> {
            RequestContextHolder.resetRequestAttributes();
            service.recordOperateLog(detachedCmd);
        }).join();

        ArgumentCaptor<SysOperLog> captor = ArgumentCaptor.forClass(SysOperLog.class);
        verify(operLogMapper).insert(captor.capture());
        SysOperLog saved = captor.getValue();
        assertThat(saved.getTenantId()).isEqualTo(2001L);
        assertThat(saved.getTraceId()).isEqualTo("trace-op-detached-1");
        assertThat(saved.getUserId()).isEqualTo(9001L);
        assertThat(saved.getUserName()).isEqualTo("alice");
        assertThat(saved.getModule()).isEqualTo("岗位管理");
        assertThat(saved.getOperateType()).isEqualTo(OperateTypeEnum.UPDATE.getCode());
        assertThat(saved.getOperateLocation()).isEqualTo("内网IP");
        assertThat(saved.getExtraJson()).isEqualTo("{\"targetId\":\"1\"}");
        assertThat(saved.getOperateTime()).isEqualTo(operateTime);
        assertThat(TenantContextHolder.getTenantId()).isNull();
        assertThat(DataPermissionContextHolder.isIgnore()).isFalse();

        // 超管切换至租户 2001 操作，在 2001 查不到时自动回查平台租户 0
        service.recordOperateLog(OperateAuditCommand.builder()
                .eventId("evt-op-super-1")
                .tenantId(2001L)
                .userId(1L)
                .userName("1")
                .module("系统参数")
                .operateType(OperateTypeEnum.INSERT.getCode())
                .status(0)
                .build());

        verify(operLogMapper, times(2)).insert(captor.capture());
        SysOperLog superSaved = captor.getValue();
        assertThat(superSaved.getTenantId()).isEqualTo(2001L);
        assertThat(superSaved.getUserName()).isEqualTo("superadmin");
    }

    @Test
    @DisplayName("recordOperateLog 应当执行空值兜底、SQL/堆栈脱敏、字段长度截断与本地有界去重")
    void shouldSanitizeTruncateAndBoundLocalDedupForOperateLog() {
        SysOperLogMapper operLogMapper = mock(SysOperLogMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        when(userMapper.selectUsernameById(404L)).thenReturn(null);

        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                mock(SysLoginLogMapper.class),
                operLogMapper,
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(null, redisDisabledEnvProvider())
        );

        service.recordOperateLog(null);
        verify(operLogMapper, never()).insert(any(SysOperLog.class));

        String masked = "系统内部处理异常，详情请检索服务端日志";
        String overShort = "A".repeat(120);
        String overMethod = "METHOD_TOO_LONG_123456";
        String overLoc = "L".repeat(200);
        String overDesc = "D".repeat(320);
        String overUrl = "/admin/" + "U".repeat(600);
        String overText = "P".repeat(17_000);

        service.recordOperateLog(OperateAuditCommand.builder()
                .eventId("  ")
                .traceId(overShort)
                .userId(404L)
                .userName("fallback-actor")
                .requestMethod(overMethod)
                .operateLocation(overLoc)
                .description(overDesc)
                .requestUrl(overUrl)
                .clientIp(overShort)
                .browser(overShort)
                .os(overShort)
                .requestParams(overText)
                .responseResult(overText)
                .extraJson(overText)
                .errorMsg("SELECT password FROM sys_user WHERE id = 1")
                .build());

        ArgumentCaptor<SysOperLog> captor = ArgumentCaptor.forClass(SysOperLog.class);
        verify(operLogMapper, times(1)).insert(captor.capture());
        SysOperLog first = captor.getValue();
        assertThat(first.getTenantId()).isEqualTo(0L);
        assertThat(first.getUserName()).isEqualTo("fallback-actor");
        assertThat(first.getModule()).isEmpty();
        assertThat(first.getOperateType()).isEqualTo(OperateTypeEnum.OTHER.getCode());
        assertThat(first.getStatus()).isEqualTo(LogStatusEnum.SUCCESS.getCode());
        assertThat(first.getCostTime()).isZero();
        assertThat(first.getOperateTime()).isNotNull();
        assertThat(first.getTraceId()).hasSize(64);
        assertThat(first.getRequestMethod()).hasSize(16);
        assertThat(first.getOperateLocation()).hasSize(128);
        assertThat(first.getDescription()).hasSize(255);
        assertThat(first.getRequestUrl()).hasSize(500);
        assertThat(first.getClientIp()).hasSize(64);
        assertThat(first.getBrowser()).hasSize(64);
        assertThat(first.getOs()).hasSize(64);
        assertThat(first.getRequestParams()).hasSize(16_000);
        assertThat(first.getResponseResult()).hasSize(16_000);
        assertThat(first.getExtraJson()).hasSize(16_000);
        assertThat(first.getErrorMsg()).isEqualTo(masked);
        assertThat(service.localOperateDedupSize()).isZero();

        // 堆栈信息脱敏
        service.recordOperateLog(OperateAuditCommand.builder()
                .eventId("evt-op-stack-1")
                .module("个人中心")
                .status(1)
                .errorMsg("RuntimeException: fail\n\tat io.github.atengk.Test.call(Test.java:12)")
                .build());
        verify(operLogMapper, times(2)).insert(captor.capture());
        assertThat(captor.getValue().getErrorMsg()).isEqualTo(masked);

        // 本地去重表超过 10000 上限自动淘汰
        for (int i = 0; i < 10_040; i++) {
            service.recordOperateLog(OperateAuditCommand.builder()
                    .eventId("evt-op-cap-" + i)
                    .module("测试")
                    .status(0)
                    .build());
        }
        assertThat(service.localOperateDedupSize()).isLessThanOrEqualTo(AdaptiveRedisSupport.DEFAULT_LOCAL_MAX_CAPACITY);
    }

    @Test
    @DisplayName("sanitizeAuditErrorMsg 应当拦截不含 SQLException 字样的 PostgreSQL 驱动异常信息")
    void shouldSanitizePostgresDriverErrorWithoutSqlException() {
        String masked = "系统内部处理异常，详情请检索服务端日志";
        String rawPgError = "org.postgresql.util.ServerErrorMessage: relation \"sys_user\" does not exist";

        String sanitized = SystemContextSupport.sanitizeAuditErrorMsg(rawPgError);
        assertThat(sanitized).isEqualTo(masked)
                .doesNotContain("sys_user")
                .doesNotContain("org.postgresql.");
    }

    @Test
    @DisplayName("登录审计应当与操作审计使用同一 User-Agent 解析器输出带版本号的浏览器与操作系统")
    void shouldFormatLoginAuditClientMetricsConsistentlyWithOperateAudit() {
        SysLoginLogMapper loginLogMapper = mock(SysLoginLogMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        RemoteAuditLogServiceImpl service = new RemoteAuditLogServiceImpl(
                loginLogMapper,
                mock(SysOperLogMapper.class),
                userMapper,
                immediateTxTemplate(),
                adaptiveWithIdempotent(null, emptyEnvProvider())
        );

        String chromeWinUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36";
        LoginAuditCommand chromeCmd = sampleCommand("evt-ua-unify-1");
        chromeCmd.setAction(LoginAuditEvent.ACTION_LOGOUT);
        chromeCmd.setUserAgent(chromeWinUa);

        LoginAuditCommand blankCmd = sampleCommand("evt-ua-unify-2");
        blankCmd.setAction(LoginAuditEvent.ACTION_LOGOUT);
        blankCmd.setUserAgent(null);

        service.recordLoginAudit(chromeCmd);
        service.recordLoginAudit(blankCmd);

        var captor = org.mockito.ArgumentCaptor.forClass(SysLoginLog.class);
        verify(loginLogMapper, times(2)).insert(captor.capture());

        SysLoginLog parsedLog = captor.getAllValues().get(0);
        assertThat(parsedLog.getBrowser()).isEqualTo("Chrome 158.0.0.0");
        assertThat(parsedLog.getOs()).isEqualTo("Windows 10/11");

        SysLoginLog blankLog = captor.getAllValues().get(1);
        assertThat(blankLog.getBrowser()).isEqualTo("Unknown");
        assertThat(blankLog.getOs()).isEqualTo("Unknown");
    }
}
