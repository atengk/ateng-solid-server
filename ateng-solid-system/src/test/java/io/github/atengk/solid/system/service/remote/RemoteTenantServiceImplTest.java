package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.support.TenantStatusCache;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RemoteTenantServiceImpl} 可用租户清单实时查询、忽略租户边界与空安全单元测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class RemoteTenantServiceImplTest {

    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(SysTenant.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            TableInfoHelper.initTableInfo(assistant, SysTenant.class);
        }
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    private static SysTenant tenantWithId(Long id) {
        SysTenant tenant = new SysTenant();
        tenant.setId(id);
        return tenant;
    }

    @Test
    @DisplayName("listAvailableTenantIds 应当忽略租户上下文实时查库，按主键升序返回含平台租户 0 的有效租户主键列表并恢复原租户上下文")
    @SuppressWarnings("unchecked")
    void shouldListAvailableTenantIdsWithoutTenantFilterAndCache() {
        SysTenantMapper mapper = mock(SysTenantMapper.class);
        TenantStatusCache statusCache = mock(TenantStatusCache.class);
        RemoteTenantServiceImpl service = new RemoteTenantServiceImpl(mapper, statusCache);

        TenantContextHolder.setTenantId(2001L);
        when(mapper.selectList(any())).thenAnswer(invocation -> {
            assertThat(TenantContextHolder.isIgnoreTenant()).isTrue();
            return List.of(tenantWithId(0L), tenantWithId(1001L), tenantWithId(2002L));
        });

        List<Long> result = service.listAvailableTenantIds();

        assertThat(result).containsExactly(0L, 1001L, 2002L);
        assertThat(TenantContextHolder.getTenantIdAsLong()).isEqualTo(2001L);
        assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
        verifyNoInteractions(statusCache);

        ArgumentCaptor<LambdaQueryWrapper<SysTenant>> wrapperCaptor =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectList(wrapperCaptor.capture());

        LambdaQueryWrapper<SysTenant> wrapper = wrapperCaptor.getValue();
        assertThat(wrapper.getSqlSelect()).contains("id");
        assertThat(wrapper.getSqlSegment()).contains("status", "expire_time", "IS NULL", "ORDER BY", "ASC");
        assertThat(wrapper.getParamNameValuePairs().values()).contains(CommonStatusEnum.NORMAL.getCode());
    }

    @Test
    @DisplayName("listAvailableTenantIds 在无匹配记录、返回 null 或仅含空主键记录时应当保底返回空集合")
    void shouldReturnEmptyListWhenNoAvailableTenantsOrNullId() {
        SysTenantMapper mapper = mock(SysTenantMapper.class);
        TenantStatusCache statusCache = mock(TenantStatusCache.class);
        RemoteTenantServiceImpl service = new RemoteTenantServiceImpl(mapper, statusCache);

        when(mapper.selectList(any()))
                .thenReturn(null)
                .thenReturn(Collections.emptyList())
                .thenReturn(List.of(tenantWithId(null)));

        assertThat(service.listAvailableTenantIds()).isNotNull().isEmpty();
        assertThat(service.listAvailableTenantIds()).isNotNull().isEmpty();
        assertThat(service.listAvailableTenantIds()).isNotNull().isEmpty();
        verifyNoInteractions(statusCache);
    }

    @Test
    @DisplayName("listAvailableTenantIds 连续调用应当始终直连查询数据库而不命中本地缓存")
    void shouldAlwaysQueryDatabaseWithoutLocalCache() {
        SysTenantMapper mapper = mock(SysTenantMapper.class);
        TenantStatusCache statusCache = mock(TenantStatusCache.class);
        RemoteTenantServiceImpl service = new RemoteTenantServiceImpl(mapper, statusCache);

        when(mapper.selectList(any()))
                .thenReturn(List.of(tenantWithId(0L), tenantWithId(1001L)))
                .thenReturn(List.of(tenantWithId(0L)));

        assertThat(service.listAvailableTenantIds()).containsExactly(0L, 1001L);
        assertThat(service.listAvailableTenantIds()).containsExactly(0L);

        verify(mapper, times(2)).selectList(any());
        verifyNoInteractions(statusCache);
    }
}
