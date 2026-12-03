package io.github.atengk.solid.system.support;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.vo.MenuTreeVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ExtensionMenuSupport} 扩展菜单三前缀识别、子树隐藏、空目录递归裁剪及停用授权保留辅助方法单元测试。
 *
 * @author Ateng
 * @since 2026-12-03
 */
class ExtensionMenuSupportTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        if (TableInfoHelper.getTableInfo(SysMenu.class) == null) {
            TableInfoHelper.initTableInfo(assistant, SysMenu.class);
        }
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("顶级扩展 M 目录仅凭 /ext/<id> 即应连同全部后代一并隐藏，同时保留已启用扩展与核心菜单")
    void shouldHideTopLevelDisabledExtensionDirectoryAndAllDescendants() {
        ExtensionMenuSupport support = createSupport(mock(SysMenuMapper.class), descriptor("Alpha"));

        SysMenu coreDir = menu(1000L, 0L, "M", "系统管理", "/system", null, null);
        SysMenu corePage = menu(1100L, 1000L, "C", "用户管理", "/system/user", "system/user/index", null);

        SysMenu alphaDir = menu(50000L, 0L, "M", "Alpha扩展", "/ext/alpha", null, null);
        SysMenu alphaPage = menu(50010L, 50000L, "C", "Alpha列表", "/ext/alpha/item", "ext/alpha/item/index", null);
        SysMenu alphaBtn = menu(50011L, 50010L, "F", "Alpha查询", null, null, "ext:alpha:item:list");

        // 顶级目录仅命中 /ext/beta，component 与 perms 均为空；子按钮故意不带 ext 前缀以验证整棵子树跟随父节点隐藏
        SysMenu betaDir = menu(51000L, 0L, "M", "Beta扩展", "/ext/beta", null, null);
        SysMenu betaPage = menu(51010L, 51000L, "C", "Beta页面", "/custom-beta", "custom/beta/index", null);
        SysMenu betaBtn = menu(51011L, 51010L, "F", "Beta按钮", null, null, "custom:beta:list");

        Set<Long> hidden = support.resolveDisabledExtensionHiddenMenuIds(
                List.of(coreDir, corePage, alphaDir, alphaPage, alphaBtn, betaDir, betaPage, betaBtn)
        );

        assertThat(support.getEnabledExtensionIds()).containsExactly("alpha");
        assertThat(hidden).containsExactlyInAnyOrder(51000L, 51010L, 51011L);
    }

    @Test
    @DisplayName("不带 /ext/ 前缀的多级中性 M 目录若唯一子孙属于停用扩展，应当自底向上递归标记隐藏")
    void shouldRecursivelyPropagateHidingToEmptiedNeutralDirectories() {
        ExtensionMenuSupport support = createSupport(mock(SysMenuMapper.class), descriptor("alpha"));

        SysMenu neutralOuterDir = menu(51020L, 0L, "M", "扩展聚合中心", "/hub-outer", null, null);
        SysMenu neutralInnerDir = menu(51021L, 51020L, "M", "Beta子模块", "/hub-inner", null, null);
        SysMenu betaComponentOnly = menu(51022L, 51021L, "C", "Beta组件页", "/custom-page", "ext/beta/hub/index", null);
        SysMenu betaPermsOnly = menu(51023L, 51022L, "F", "Beta查询", null, null, "ext:beta:hub:query");

        // 同目录下若混有正常核心页面，则上级中性目录应保留；若数据库原本就建了空核心 M 目录，同样应保留
        SysMenu mixedDir = menu(52000L, 0L, "M", "混合业务目录", "/mixed", null, null);
        SysMenu coreChild = menu(52010L, 52000L, "C", "核心保留页", "/mixed/core", "mixed/core/index", null);
        SysMenu betaChild = menu(52020L, 52000L, "C", "Beta附庸页", "/mixed/beta", "ext/beta/addon/index", null);
        SysMenu emptyCoreDir = menu(53000L, 0L, "M", "新建空核心目录", "/empty-core", null, null);

        Set<Long> hidden = support.resolveDisabledExtensionHiddenMenuIds(List.of(
                neutralOuterDir, neutralInnerDir, betaComponentOnly, betaPermsOnly,
                mixedDir, coreChild, betaChild, emptyCoreDir
        ));

        assertThat(hidden).containsExactlyInAnyOrder(51020L, 51021L, 51022L, 51023L, 52020L);
    }

    @Test
    @DisplayName("核心 C 页面下挂载停用扩展 F 按钮时仅隐藏扩展按钮、不影响核心 C 与祖先 M；多前缀冲突按 fail-closed 隐藏")
    void shouldHideDisabledAddonButtonWithoutHidingCorePageAndFailClosedOnMixedPrefixes() {
        ExtensionMenuSupport support = createSupport(mock(SysMenuMapper.class), descriptor("alpha"));

        SysMenu coreDir = menu(1000L, 0L, "M", "系统管理", "/system", null, null);
        SysMenu corePage = menu(1100L, 1000L, "C", "用户管理", "/system/user", "system/user/index", null);
        SysMenu betaAddonBtn = menu(51030L, 1100L, "F", "Beta用户同步", null, null, "ext:beta:user-addon:sync");

        // 同时命中已启用 alpha 与未启用 beta，遵循 fail-closed 隐藏
        SysMenu mixedPrefixPage = menu(54000L, 1000L, "C", "跨扩展页面", "/ext/alpha/bridge", "ext/beta/bridge/index", null);

        Set<Long> hidden = support.resolveDisabledExtensionHiddenMenuIds(
                List.of(coreDir, corePage, betaAddonBtn, mixedPrefixPage)
        );

        assertThat(hidden).containsExactlyInAnyOrder(51030L, 54000L);
    }

    @Test
    @DisplayName("存在脏数据父子环路或未 stub 的 ObjectProvider 时应当安全终止且不抛空指针")
    void shouldHandleCyclesAndUnstubbedProviderSafely() {
        SysMenuMapper menuMapper = mock(SysMenuMapper.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<SolidExtensionDescriptor> unstubbedProvider = mock(ObjectProvider.class);
        ExtensionMenuSupport safeSupport = new ExtensionMenuSupport(unstubbedProvider, menuMapper);

        SysMenu dir1 = menu(1L, 0L, "M", "目录1", "/dir1", null, null);
        SysMenu dir2 = menu(2L, 1L, "M", "目录2", "/dir2", null, null);
        SysMenu backEdge = menu(1L, 2L, "M", "环边", "/dir1", null, null);
        SysMenu disabledExt = menu(3L, 2L, "C", "停用扩展", "/ext/beta", "ext/beta/index", null);
        when(menuMapper.selectList(any())).thenReturn(List.of(dir1, dir2, backEdge, disabledExt));

        assertThat(safeSupport.getEnabledExtensionIds()).isEmpty();
        assertThat(safeSupport.loadDisabledExtensionHiddenMenuIds()).containsExactlyInAnyOrder(1L, 2L, 3L);
    }

    @Test
    @DisplayName("授权保留辅助方法与筛选后空 M 目录递归裁剪应当保序去重且不吞非法入参")
    void shouldPreserveIdsWithoutSwallowingInvalidInputsAndPruneEmptiedDirectories() {
        List<Long> preserved = ExtensionMenuSupport.extractPreservedIds(
                List.of(1000L, 51000L, 51010L, 51010L, 1100L),
                Set.of(51000L, 51010L, 51020L)
        );
        assertThat(preserved).containsExactly(51000L, 51010L);

        List<Long> excludedWithInvalid = ExtensionMenuSupport.excludeIds(
                Arrays.asList(1000L, 51000L, null, -5L, 1100L),
                preserved
        );
        assertThat(excludedWithInvalid).containsExactly(1000L, null, -5L, 1100L);

        List<Long> merged = ExtensionMenuSupport.mergePreservedIds(
                List.of(1000L, 1200L),
                List.of(51000L, 1200L, 51010L)
        );
        assertThat(merged).containsExactly(1000L, 1200L, 51000L, 51010L);

        // 原始有子节点的混合 M 目录经状态/平台筛选后子孙为空 -> 递归裁剪；新建空核心 M 目录 -> 保留
        MenuTreeVO emptiedInner = MenuTreeVO.builder().id(52001L).menuType("M").title("内层混合目录").build();
        MenuTreeVO emptiedOuter = MenuTreeVO.builder()
                .id(52000L)
                .menuType("M")
                .title("外层混合目录")
                .children(List.of(emptiedInner))
                .build();
        MenuTreeVO brandNewEmptyDir = MenuTreeVO.builder().id(53000L).menuType("M").title("新建空目录").build();
        MenuTreeVO activeLeaf = MenuTreeVO.builder().id(1100L).menuType("C").title("用户管理").build();
        MenuTreeVO coreDir = MenuTreeVO.builder()
                .id(1000L)
                .menuType("M")
                .title("系统管理")
                .children(List.of(activeLeaf))
                .build();

        List<MenuTreeVO> pruned = ExtensionMenuSupport.pruneEmptiedDirectories(
                List.of(emptiedOuter, brandNewEmptyDir, coreDir),
                Set.of(1000L, 52000L, 52001L)
        );
        assertThat(pruned).extracting(MenuTreeVO::getId).containsExactly(53000L, 1000L);

        // id 为 null 的容错节点与循环引用树搭配不可变 Set.of(...) 均不得抛 NPE 或栈溢出
        MenuTreeVO nullIdNode = MenuTreeVO.builder().id(null).menuType("M").title("容错空主键目录").build();
        List<MenuTreeVO> safePruned = ExtensionMenuSupport.pruneEmptiedDirectories(
                List.of(nullIdNode, activeLeaf),
                Set.of(1000L)
        );
        assertThat(safePruned).hasSize(2);
    }

    @Test
    @DisplayName("半选模式下共享核心 M 目录仅绑定停用扩展子孙时应随扩展一并休眠脱敏，绑定了可见核心兄弟则不休眠")
    void shouldResolveDormantSharedDirectoriesOnlyWhenSupportedSolelyByDisabledExtensions() {
        ExtensionMenuSupport support = createSupport(mock(SysMenuMapper.class), descriptor("alpha"));

        SysMenu sharedConfigDir = menu(2000L, 0L, "M", "基础配置", "/config", null, null);
        SysMenu visibleConfigPage = menu(2200L, 2000L, "C", "系统参数", "/system/config", "system/config/index", null);
        SysMenu visibleConfigBtn = menu(2201L, 2200L, "F", "参数查询", null, null, "system:config:list");
        SysMenu betaConfigPage = menu(51040L, 2000L, "C", "Beta配置扩展", "/ext/beta/config", "ext/beta/config/index", null);

        List<SysMenu> allMenus = List.of(sharedConfigDir, visibleConfigPage, visibleConfigBtn, betaConfigPage);
        Set<Long> disabledHiddenIds = support.resolveDisabledExtensionHiddenMenuIds(allMenus);
        assertThat(disabledHiddenIds).containsExactly(51040L);

        // 角色仅绑定 [2000, 51040]（未绑定同目录可见核心 2200/2201）：2000 须一并纳入休眠保留集合
        List<Long> dormantOnly = ExtensionMenuSupport.resolveDormantPreservedMenuIds(
                List.of(2000L, 51040L), allMenus, disabledHiddenIds
        );
        assertThat(dormantOnly).containsExactly(2000L, 51040L);

        // 角色同时绑定 [2000, 2200, 2201, 51040]：因 2000 仍有可见绑定子孙 2200，仅 51040 休眠
        List<Long> withVisibleSibling = ExtensionMenuSupport.resolveDormantPreservedMenuIds(
                List.of(2000L, 2200L, 2201L, 51040L), allMenus, disabledHiddenIds
        );
        assertThat(withVisibleSibling).containsExactly(51040L);

        // 角色仅绑定可见核心菜单：零停用扩展依赖，返回空集
        assertThat(ExtensionMenuSupport.resolveDormantPreservedMenuIds(
                List.of(2000L, 2200L, 2201L), allMenus, disabledHiddenIds
        )).isEmpty();
    }

    private static ExtensionMenuSupport createSupport(
            SysMenuMapper menuMapper,
            SolidExtensionDescriptor... descriptors
    ) {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        for (int i = 0; i < descriptors.length; i++) {
            beanFactory.addBean("extDescriptor" + i, descriptors[i]);
        }
        return new ExtensionMenuSupport(beanFactory.getBeanProvider(SolidExtensionDescriptor.class), menuMapper);
    }

    private static SolidExtensionDescriptor descriptor(String extensionId) {
        return () -> extensionId;
    }

    private static SysMenu menu(
            Long id,
            Long parentId,
            String type,
            String title,
            String path,
            String component,
            String perms
    ) {
        SysMenu menu = new SysMenu();
        menu.setId(id);
        menu.setParentId(parentId);
        menu.setMenuType(type);
        menu.setTitle(title);
        menu.setPath(path);
        menu.setComponent(component);
        menu.setPerms(perms);
        menu.setStatus(CommonStatusEnum.NORMAL.getCode());
        menu.setVisible(0);
        menu.setPlatformOnly(0);
        return menu;
    }
}
