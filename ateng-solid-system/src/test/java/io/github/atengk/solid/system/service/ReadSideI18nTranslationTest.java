package io.github.atengk.solid.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.i18n.SolidI18nTranslator;
import io.github.atengk.solid.system.api.dto.RouteMenuDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.entity.SysDictData;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.mapper.SysDictDataMapper;
import io.github.atengk.solid.system.mapper.SysDictTypeMapper;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import io.github.atengk.solid.system.service.remote.RemotePermissionServiceImpl;
import io.github.atengk.solid.system.support.DictDataCache;
import io.github.atengk.solid.system.support.ExtensionMenuSupport;
import io.github.atengk.solid.system.support.SystemContextSupport;
import io.github.atengk.solid.system.vo.DictDataVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 动态字典与动态路由读侧无污染翻译边缘接缝单元测试（验证零缓存原地修改、单次批量查键、未命中回退与管理态保持原文）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ReadSideI18nTranslationTest {

    @BeforeAll
    static void initMybatisPlusTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysMenu.class);
        TableInfoHelper.initTableInfo(assistant, SysDictData.class);
    }

    @Test
    @DisplayName("字典翻译口禁用时直接返回原缓存列表且不触发 translateBatch")
    void shouldSkipDictTranslationWhenDisabled() {
        DictFixtures fixtures = newDictFixtures();
        when(fixtures.translator().isEnabled()).thenReturn(false);
        List<DictDataVO> cached = List.of(dictItem(1L, "0", "男"));
        when(fixtures.cache().getOrLoad(eq("sys_user_gender"), any())).thenReturn(cached);

        List<DictDataVO> result = fixtures.service().listActiveDataByType("sys_user_gender");

        assertThat(result).isSameAs(cached);
        assertThat(result.get(0).getDictLabel()).isEqualTo("男");
        verify(fixtures.translator(), never()).translateBatch(anyCollection());
    }

    @Test
    @DisplayName("字典翻译口启用时应单次去重批量查键、返回全新拷贝实例且严禁原地污染缓存对象")
    void shouldTranslateDictDataIntoFreshCopiesWithoutMutatingCache() {
        DictFixtures fixtures = newDictFixtures();
        when(fixtures.translator().isEnabled()).thenReturn(true);

        LocalDateTime createdAt = LocalDateTime.of(2026, 12, 17, 10, 0);
        DictDataVO male = DictDataVO.builder()
                .id(1L)
                .dictType("sys_user_gender")
                .dictLabel("男")
                .dictValue("0")
                .tagType("primary")
                .cssClass("gender-male")
                .sort(1)
                .isDefault(1)
                .status(0)
                .remark("男性")
                .createTime(createdAt)
                .build();
        DictDataVO female = dictItem(2L, "1", "女");
        DictDataVO unknown = dictItem(3L, "2", "未知");
        DictDataVO duplicateMale = dictItem(4L, " 0 ", "男(重复)");
        List<DictDataVO> cached = List.of(male, female, unknown, duplicateMale);
        when(fixtures.cache().getOrLoad(eq("sys_user_gender"), any())).thenReturn(cached);
        when(fixtures.translator().translateBatch(anyCollection())).thenReturn(Map.of(
                "dict.sys_user_gender.0", "Male",
                "dict.sys_user_gender.1", "   "
        ));

        List<DictDataVO> result = fixtures.service().listActiveDataByType(" sys_user_gender ");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<String>> keysCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(fixtures.translator(), times(1)).translateBatch(keysCaptor.capture());
        assertThat(keysCaptor.getValue())
                .containsExactly("dict.sys_user_gender.0", "dict.sys_user_gender.1", "dict.sys_user_gender.2");

        assertThat(result).hasSize(4);
        assertThat(result.get(0)).isNotSameAs(male);
        assertThat(result.get(0).getDictLabel()).isEqualTo("Male");
        assertThat(result.get(0).getId()).isEqualTo(1L);
        assertThat(result.get(0).getDictType()).isEqualTo("sys_user_gender");
        assertThat(result.get(0).getDictValue()).isEqualTo("0");
        assertThat(result.get(0).getTagType()).isEqualTo("primary");
        assertThat(result.get(0).getCssClass()).isEqualTo("gender-male");
        assertThat(result.get(0).getSort()).isEqualTo(1);
        assertThat(result.get(0).getIsDefault()).isEqualTo(1);
        assertThat(result.get(0).getStatus()).isEqualTo(0);
        assertThat(result.get(0).getRemark()).isEqualTo("男性");
        assertThat(result.get(0).getCreateTime()).isEqualTo(createdAt);

        assertThat(result.get(1)).isNotSameAs(female);
        assertThat(result.get(1).getDictLabel()).isEqualTo("女");
        assertThat(result.get(2)).isNotSameAs(unknown);
        assertThat(result.get(2).getDictLabel()).isEqualTo("未知");
        assertThat(result.get(3)).isNotSameAs(duplicateMale);
        assertThat(result.get(3).getDictLabel()).isEqualTo("Male");

        // 严禁原地修改 DictDataCache 内共享对象
        assertThat(male.getDictLabel()).isEqualTo("男");
        assertThat(female.getDictLabel()).isEqualTo("女");
        assertThat(unknown.getDictLabel()).isEqualTo("未知");
        assertThat(duplicateMale.getDictLabel()).isEqualTo("男(重复)");
    }

    @Test
    @DisplayName("字典翻译口启用但批量返回空映射时应安全回退原缓存列表")
    void shouldFallbackToCachedDictListWhenBatchReturnsEmpty() {
        DictFixtures fixtures = newDictFixtures();
        when(fixtures.translator().isEnabled()).thenReturn(true);
        List<DictDataVO> cached = List.of(dictItem(1L, "0", "男"));
        when(fixtures.cache().getOrLoad(eq("sys_user_gender"), any())).thenReturn(cached);
        when(fixtures.translator().translateBatch(anyCollection())).thenReturn(Collections.emptyMap());

        List<DictDataVO> result = fixtures.service().listActiveDataByType("sys_user_gender");

        assertThat(result).isSameAs(cached);
        assertThat(result.get(0).getDictLabel()).isEqualTo("男");
    }

    @Test
    @DisplayName("管理态字典详情接口保持原文且严禁触达动态翻译口")
    void shouldKeepOriginalLabelForAdminDictDetail() {
        DictFixtures fixtures = newDictFixtures();
        SysDictData entity = new SysDictData();
        entity.setId(10L);
        entity.setDictType("sys_user_gender");
        entity.setDictLabel("男");
        entity.setDictValue("0");
        when(fixtures.dataMapper().selectById(10L)).thenReturn(entity);

        DictDataVO detail = fixtures.service().getDictDataDetail(10L);

        assertThat(detail.getDictLabel()).isEqualTo("男");
        verifyNoInteractions(fixtures.translator());
    }

    @Test
    @DisplayName("动态路由翻译口禁用时跳过批量查询并保持原菜单标题")
    void shouldSkipRouteMenuTranslationWhenDisabled() {
        MenuFixtures fixtures = newMenuFixtures();
        when(fixtures.translator().isEnabled()).thenReturn(false);
        when(fixtures.menuMapper().selectList(any())).thenReturn(sampleMenuTree());

        List<RouteMenuDTO> routes = fixtures.service().getRouteMenusByUserId(
                SolidConstants.PLATFORM_TENANT_ID, SolidConstants.PLATFORM_TENANT_ID, 1L, true, true
        );

        assertThat(routes).hasSize(1);
        assertThat(routes.get(0).getTitle()).isEqualTo("系统管理");
        assertThat(routes.get(0).getChildren()).hasSize(2);
        assertThat(routes.get(0).getChildren().get(0).getTitle()).isEqualTo("用户管理");
        verify(fixtures.translator(), never()).translateBatch(anyCollection());
    }

    @Test
    @DisplayName("动态路由翻译口启用时应单次批量翻译父子菜单并在未命中或空白时回退原文")
    void shouldBatchTranslateRouteMenuTreeWithFallback() {
        MenuFixtures fixtures = newMenuFixtures();
        when(fixtures.translator().isEnabled()).thenReturn(true);
        when(fixtures.menuMapper().selectList(any())).thenReturn(sampleMenuTree());
        when(fixtures.translator().translateBatch(anyCollection())).thenReturn(Map.of(
                "menu.10.title", "System",
                "menu.11.title", "Users",
                "menu.12.title", "  "
        ));

        List<RouteMenuDTO> routes = fixtures.service().getRouteMenusByUserId(
                SolidConstants.PLATFORM_TENANT_ID, SolidConstants.PLATFORM_TENANT_ID, 1L, true, true
        );

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<String>> keysCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(fixtures.translator(), times(1)).translateBatch(keysCaptor.capture());
        assertThat(keysCaptor.getValue())
                .containsExactly("menu.10.title", "menu.11.title", "menu.12.title");

        assertThat(routes).hasSize(1);
        RouteMenuDTO root = routes.get(0);
        assertThat(root.getTitle()).isEqualTo("System");
        assertThat(root.getName()).isEqualTo("SystemDir");
        assertThat(root.getPath()).isEqualTo("/system");
        assertThat(root.getIcon()).isEqualTo("setting");
        assertThat(root.getSort()).isEqualTo(1);
        assertThat(root.getChildren()).hasSize(2);

        RouteMenuDTO users = root.getChildren().get(0);
        assertThat(users.getTitle()).isEqualTo("Users");
        assertThat(users.getName()).isEqualTo("SysUser");
        assertThat(users.getComponent()).isEqualTo("system/user/index");
        assertThat(users.getKeepAlive()).isTrue();

        RouteMenuDTO roles = root.getChildren().get(1);
        assertThat(roles.getTitle()).isEqualTo("角色管理");
    }

    @Test
    @DisplayName("RemotePermissionServiceImpl 10 参向下兼容构造器应缺省禁用动态翻译")
    void shouldSupportLegacyTenArgConstructor() {
        SysMenuMapper menuMapper = mock(SysMenuMapper.class);
        when(menuMapper.selectList(any())).thenReturn(sampleMenuTree());
        ExtensionMenuSupport extSupport = new ExtensionMenuSupport(
                new StaticListableBeanFactory().getBeanProvider(SolidExtensionDescriptor.class),
                menuMapper
        );
        RemotePermissionServiceImpl legacyService = new RemotePermissionServiceImpl(
                mock(SysUserRoleMapper.class),
                mock(SysRoleMapper.class),
                mock(SysRoleMenuMapper.class),
                menuMapper,
                mock(SysTenantPackageMapper.class),
                mock(SysTenantPackageMenuMapper.class),
                mock(RemoteTenantService.class),
                new SolidTenantProperties(),
                extSupport,
                mock(SysUserMapper.class)
        );

        List<RouteMenuDTO> routes = legacyService.getRouteMenusByUserId(
                SolidConstants.PLATFORM_TENANT_ID, SolidConstants.PLATFORM_TENANT_ID, 1L, true, true
        );
        assertThat(routes).hasSize(1);
        assertThat(routes.get(0).getTitle()).isEqualTo("系统管理");
    }

    private static DictFixtures newDictFixtures() {
        SystemContextSupport contextSupport = mock(SystemContextSupport.class);
        SysDictTypeMapper typeMapper = mock(SysDictTypeMapper.class);
        SysDictDataMapper dataMapper = mock(SysDictDataMapper.class);
        DictDataCache cache = mock(DictDataCache.class);
        SolidI18nTranslator translator = mock(SolidI18nTranslator.class);
        SysDictQueryService service = new SysDictQueryService(
                contextSupport, typeMapper, dataMapper, cache, translator
        );
        return new DictFixtures(service, dataMapper, cache, translator);
    }

    private static MenuFixtures newMenuFixtures() {
        SysMenuMapper menuMapper = mock(SysMenuMapper.class);
        SolidI18nTranslator translator = mock(SolidI18nTranslator.class);
        ExtensionMenuSupport extSupport = new ExtensionMenuSupport(
                new StaticListableBeanFactory().getBeanProvider(SolidExtensionDescriptor.class),
                menuMapper
        );
        RemotePermissionServiceImpl service = new RemotePermissionServiceImpl(
                mock(SysUserRoleMapper.class),
                mock(SysRoleMapper.class),
                mock(SysRoleMenuMapper.class),
                menuMapper,
                mock(SysTenantPackageMapper.class),
                mock(SysTenantPackageMenuMapper.class),
                mock(RemoteTenantService.class),
                new SolidTenantProperties(),
                extSupport,
                mock(SysUserMapper.class),
                translator
        );
        return new MenuFixtures(service, menuMapper, translator);
    }

    private static DictDataVO dictItem(Long id, String value, String label) {
        return DictDataVO.builder()
                .id(id)
                .dictType("sys_user_gender")
                .dictValue(value)
                .dictLabel(label)
                .tagType("")
                .status(0)
                .build();
    }

    private static List<SysMenu> sampleMenuTree() {
        SysMenu dir = new SysMenu();
        dir.setId(10L);
        dir.setParentId(0L);
        dir.setMenuType("M");
        dir.setTitle("系统管理");
        dir.setName("SystemDir");
        dir.setPath("/system");
        dir.setIcon("setting");
        dir.setSort(1);
        dir.setVisible(0);
        dir.setStatus(CommonStatusEnum.NORMAL.getCode());
        dir.setPlatformOnly(0);

        SysMenu user = new SysMenu();
        user.setId(11L);
        user.setParentId(10L);
        user.setMenuType("C");
        user.setTitle("用户管理");
        user.setName("SysUser");
        user.setPath("/system/user");
        user.setComponent("system/user/index");
        user.setKeepAlive(1);
        user.setIsExternal(0);
        user.setSort(1);
        user.setVisible(0);
        user.setStatus(CommonStatusEnum.NORMAL.getCode());
        user.setPlatformOnly(0);

        SysMenu role = new SysMenu();
        role.setId(12L);
        role.setParentId(10L);
        role.setMenuType("C");
        role.setTitle("角色管理");
        role.setName("SysRole");
        role.setPath("/system/role");
        role.setComponent("system/role/index");
        role.setSort(2);
        role.setVisible(0);
        role.setStatus(CommonStatusEnum.NORMAL.getCode());
        role.setPlatformOnly(0);

        return List.of(dir, user, role);
    }

    private record DictFixtures(
            SysDictQueryService service,
            SysDictDataMapper dataMapper,
            DictDataCache cache,
            SolidI18nTranslator translator
    ) {
    }

    private record MenuFixtures(
            RemotePermissionServiceImpl service,
            SysMenuMapper menuMapper,
            SolidI18nTranslator translator
    ) {
    }
}
