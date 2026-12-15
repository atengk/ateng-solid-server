package io.github.atengk.solid.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.auth.AuthLogoutReasons;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.security.SolidDataPermissionHandler;
import io.github.atengk.solid.system.support.RbacPrivilegeGuard;
import io.github.atengk.solid.system.support.RbacPrivilegeGuard.ActorPrivilegeContext;
import io.github.atengk.solid.system.support.SystemAuditDiffRecorder;
import io.github.atengk.solid.system.support.SystemContextSupport;
import io.github.atengk.solid.system.support.TenantQuotaGuard;
import io.github.atengk.solid.system.support.UserContactAndDictSupport;
import io.github.atengk.solid.system.support.UserRelationSupport;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.MDC;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link SysUserService#deleteUsers} 同物理事务发布 {@link UserDeletedEvent} 领域事件单元测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class SysUserDeleteEventUnitTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
    }

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("deleteUsers 应当在删除主记录与关系表之后、提交前会话强退之前发布 UserDeletedEvent")
    @SuppressWarnings("unchecked")
    void shouldPublishUserDeletedEventInsideDeleteTransaction() {
        SystemContextSupport contextSupport = mock(SystemContextSupport.class);
        UserContactAndDictSupport contactAndDictSupport = mock(UserContactAndDictSupport.class);
        SysUserMapper sysUserMapper = mock(SysUserMapper.class);
        TenantQuotaGuard tenantQuotaGuard = mock(TenantQuotaGuard.class);
        UserRelationSupport relationSupport = mock(UserRelationSupport.class);
        SolidDataPermissionHandler dataPermissionHandler = mock(SolidDataPermissionHandler.class);
        RbacPrivilegeGuard rbacPrivilegeGuard = mock(RbacPrivilegeGuard.class);
        TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);
        DomainEventPublisher domainEventPublisher = mock(DomainEventPublisher.class);

        when(contextSupport.requireEffectiveTenantId()).thenReturn(2001L);
        when(contextSupport.resolveCurrentActorUserId()).thenReturn(1L);
        doAnswer(invocation -> {
            Consumer<TransactionStatus> callback = invocation.getArgument(0);
            callback.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());

        List<Long> targetIds = List.of(101L, 102L);
        when(sysUserMapper.selectVisibleUserIdsByIdsWithDataScope(2001L, targetIds)).thenReturn(targetIds);
        when(relationSupport.findBuiltinSuperAdminUserIds(2001L, targetIds)).thenReturn(Collections.emptySet());
        when(rbacPrivilegeGuard.resolveActorContext(2001L, 1L)).thenReturn(ActorPrivilegeContext.UNRESTRICTED);

        SysUserService service = new SysUserService(
                contextSupport,
                contactAndDictSupport,
                sysUserMapper,
                tenantQuotaGuard,
                relationSupport,
                dataPermissionHandler,
                rbacPrivilegeGuard,
                transactionTemplate,
                domainEventPublisher,
                SystemAuditDiffRecorder.noop()
        );

        MDC.put("traceId", "trace-del-184");
        service.deleteUsers("101,102");

        ArgumentCaptor<UserDeletedEvent> eventCaptor = ArgumentCaptor.forClass(UserDeletedEvent.class);
        InOrder order = inOrder(sysUserMapper, relationSupport, domainEventPublisher);
        order.verify(sysUserMapper).deleteByIds(targetIds);
        order.verify(relationSupport).clearUserAssociationsOnDelete(2001L, targetIds);
        order.verify(domainEventPublisher).publish(eventCaptor.capture());
        order.verify(relationSupport).evictAndLogoutAfterCommit(
                2001L, targetIds, true, true, AuthLogoutReasons.USER_DELETED);
        verify(domainEventPublisher).publish(any(UserDeletedEvent.class));

        UserDeletedEvent published = eventCaptor.getValue();
        assertThat(published.getTenantId()).isEqualTo(2001L);
        assertThat(published.getUserIds()).containsExactly(101L, 102L);
        assertThat(published.getEventId()).isNotBlank();
        assertThat(published.getOccurredAt()).isNotNull();
    }
}
