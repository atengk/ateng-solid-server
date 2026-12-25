package io.github.atengk.solid.ext.mall;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.mall.controller.MallBannerAdminController;
import io.github.atengk.solid.ext.mall.controller.MallCategoryAdminController;
import io.github.atengk.solid.ext.mall.controller.MallMediaAdminController;
import io.github.atengk.solid.ext.mall.controller.MallProductAdminController;
import io.github.atengk.solid.ext.mall.controller.MallPublicController;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallBanner;
import io.github.atengk.solid.ext.mall.entity.ExtMallCategory;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallBannerMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCategoryMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallBannerSaveRequest;
import io.github.atengk.solid.ext.mall.request.MallCategorySaveRequest;
import io.github.atengk.solid.ext.mall.request.MallDetailBlockDTO;
import io.github.atengk.solid.ext.mall.request.MallProductSaveRequest;
import io.github.atengk.solid.ext.mall.request.MallProductStatusRequest;
import io.github.atengk.solid.ext.mall.request.MallSkuSaveItemDTO;
import io.github.atengk.solid.ext.mall.request.MallSpecGroupDTO;
import io.github.atengk.solid.ext.mall.request.MallSpecValueDTO;
import io.github.atengk.solid.ext.mall.service.MallBannerAdminService;
import io.github.atengk.solid.ext.mall.service.MallCategoryAdminService;
import io.github.atengk.solid.ext.mall.service.MallProductAdminService;
import io.github.atengk.solid.ext.mall.service.MallPublicBrowseService;
import io.github.atengk.solid.ext.mall.support.MallMediaStorageHelper;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallProductJsonCodec;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallPublicHomeVO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 后台轮播、两级分类、商品 SPU+SKU 聚合与公开只读浏览业务规则及控制器注解/MockMvc 测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
class MallCatalogAndPublicBrowseUnitTest {

    @BeforeAll
    static void initMybatisTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, ExtMallBanner.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallCategory.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallSpu.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallSku.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallOrderItem.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallOrder.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallAfterSale.class);
    }

    @Test
    @DisplayName("轮播白名单校验非法目标应抛 128003，公开首页对失效轮播自动降级为 NONE")
    void shouldValidateBannerTargetAndDegradeOnPublicHome() {
        ExtMallBannerMapper bannerMapper = mock(ExtMallBannerMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        ExtMallCategoryMapper categoryMapper = mock(ExtMallCategoryMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);

        MallTenantGuardSupport tenantGuard = singleTenantGuard();
        MallMediaUrlResolver urlResolver = new MallMediaUrlResolver(emptyProvider(), emptyProvider(), new SolidExtMallProperties());
        MallMediaStorageHelper mediaHelper = new MallMediaStorageHelper(emptyProvider(), urlResolver, new SolidExtMallProperties());
        MallProductJsonCodec codec = new MallProductJsonCodec(mediaHelper);

        MallBannerAdminService adminService = new MallBannerAdminService(
                bannerMapper, spuMapper, categoryMapper, tenantGuard, mediaHelper, urlResolver
        );

        MallBannerSaveRequest invalidReq = new MallBannerSaveRequest();
        invalidReq.setTitle("活动页");
        invalidReq.setImageUrl("public/0/mall/banner/1.png");
        invalidReq.setLinkType("EXTERNAL_URL");
        invalidReq.setLinkTarget("https://evil.example.com");
        assertThatThrownBy(() -> adminService.createBanner(invalidReq))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.BANNER_TARGET_INVALID.getCode());

        MallBannerSaveRequest missingSpuReq = new MallBannerSaveRequest();
        missingSpuReq.setTitle("新品推荐");
        missingSpuReq.setImageUrl("public/0/mall/banner/1.png");
        missingSpuReq.setLinkType("PRODUCT");
        missingSpuReq.setLinkTarget("1001");
        when(spuMapper.selectCount(any())).thenReturn(0L);
        assertThatThrownBy(() -> adminService.createBanner(missingSpuReq))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.BANNER_TARGET_INVALID.getCode());

        // 公开首页自动降级下架商品轮播为 NONE
        ExtMallBanner offSaleBanner = new ExtMallBanner();
        offSaleBanner.setId(10L);
        offSaleBanner.setTitle("旧活动");
        offSaleBanner.setImageUrl("public/0/mall/banner/old.png");
        offSaleBanner.setLinkType("PRODUCT");
        offSaleBanner.setLinkTarget("999");
        offSaleBanner.setSort(1);
        offSaleBanner.setStatus(0);
        when(bannerMapper.selectList(any())).thenReturn(List.of(offSaleBanner));
        when(spuMapper.selectList(any())).thenReturn(List.of());
        when(categoryMapper.selectList(any())).thenReturn(List.of());

        MallPublicBrowseService publicService = new MallPublicBrowseService(
                bannerMapper, categoryMapper, spuMapper, skuMapper, tenantGuard, urlResolver, codec
        );
        MallPublicHomeVO home = publicService.getHome(null);
        assertThat(home.getBanners()).hasSize(1);
        assertThat(home.getBanners().get(0).getLinkType()).isEqualTo("NONE");
        assertThat(home.getBanners().get(0).getLinkTarget()).isNull();
    }

    @Test
    @DisplayName("分类应严控最多两级（128005）、同级防重（128006）及有子/有商品禁删（128007）")
    void shouldEnforceCategoryGuards() {
        ExtMallCategoryMapper categoryMapper = mock(ExtMallCategoryMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        MallMediaUrlResolver urlResolver = new MallMediaUrlResolver(emptyProvider(), emptyProvider(), new SolidExtMallProperties());
        MallMediaStorageHelper mediaHelper = new MallMediaStorageHelper(emptyProvider(), urlResolver, new SolidExtMallProperties());

        MallCategoryAdminService service = new MallCategoryAdminService(
                categoryMapper, spuMapper, singleTenantGuard(), mediaHelper, urlResolver
        );

        // 禁止三级分类
        ExtMallCategory secondLevelParent = new ExtMallCategory();
        secondLevelParent.setId(20L);
        secondLevelParent.setTenantId(0L);
        secondLevelParent.setParentId(10L);
        when(categoryMapper.selectOne(any())).thenReturn(secondLevelParent);

        MallCategorySaveRequest level3Req = new MallCategorySaveRequest();
        level3Req.setParentId(20L);
        level3Req.setCategoryName("三级类目");
        assertThatThrownBy(() -> service.createCategory(level3Req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.CATEGORY_LEVEL_EXCEEDED.getCode());

        // 同级重名
        when(categoryMapper.selectCount(any())).thenReturn(1L);
        MallCategorySaveRequest dupReq = new MallCategorySaveRequest();
        dupReq.setParentId(0L);
        dupReq.setCategoryName("数码");
        assertThatThrownBy(() -> service.createCategory(dupReq))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.CATEGORY_NAME_DUPLICATE.getCode());

        // 有未删 SPU 禁删
        ExtMallCategory existing = new ExtMallCategory();
        existing.setId(30L);
        existing.setTenantId(0L);
        existing.setParentId(0L);
        when(categoryMapper.selectOne(any())).thenReturn(existing);
        when(categoryMapper.selectCount(any())).thenReturn(0L);
        when(spuMapper.selectCount(any())).thenReturn(2L);
        assertThatThrownBy(() -> service.deleteCategory(30L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.CATEGORY_HAS_CHILDREN_OR_PRODUCTS.getCode());
    }

    @Test
    @DisplayName("商品聚合编辑保留既有 SKU 库存与销量、拦截 HTML 详情块、校验上架有效性与删除护栏")
    void shouldEnforceProductAggregateAndGuards() {
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallCategoryMapper categoryMapper = mock(ExtMallCategoryMapper.class);
        ExtMallOrderItemMapper orderItemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallAfterSaleMapper afterSaleMapper = mock(ExtMallAfterSaleMapper.class);

        MallMediaUrlResolver urlResolver = new MallMediaUrlResolver(emptyProvider(), emptyProvider(), new SolidExtMallProperties());
        MallMediaStorageHelper mediaHelper = new MallMediaStorageHelper(emptyProvider(), urlResolver, new SolidExtMallProperties());
        MallProductJsonCodec codec = new MallProductJsonCodec(mediaHelper);

        MallProductAdminService service = new MallProductAdminService(
                spuMapper, skuMapper, categoryMapper, orderItemMapper, orderMapper, afterSaleMapper,
                singleTenantGuard(), mediaHelper, urlResolver, codec, null
        );

        when(categoryMapper.selectCount(any())).thenReturn(1L);

        // 零 HTML 详情块拦截
        MallProductSaveRequest xssReq = buildSingleProductRequest("public/0/mall/product/c.png", new BigDecimal("19.90"));
        xssReq.setDetailBlocks(List.of(new MallDetailBlockDTO("TEXT", "<script>alert(1)</script>", null, null)));
        assertThatThrownBy(() -> service.createProduct(xssReq))
                .isInstanceOf(BusinessException.class);

        // 上架无启用正价 SKU 拦截（128012）
        ExtMallSpu draftSpu = new ExtMallSpu();
        draftSpu.setId(500L);
        draftSpu.setTenantId(0L);
        draftSpu.setSaleStatus("DRAFT");
        when(spuMapper.selectOne(any())).thenReturn(draftSpu);
        ExtMallSku zeroSku = new ExtMallSku();
        zeroSku.setId(501L);
        zeroSku.setPrice(BigDecimal.ZERO);
        zeroSku.setStatus(0);
        when(skuMapper.selectList(any())).thenReturn(List.of(zeroSku));
        assertThatThrownBy(() -> service.updateProductStatus(500L, new MallProductStatusRequest("ON_SALE")))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.PRODUCT_ON_SALE_INVALID.getCode());

        // 编辑差量保留历史库存与销量
        ExtMallSku retainedSku = new ExtMallSku();
        retainedSku.setId(502L);
        retainedSku.setSpuId(500L);
        retainedSku.setSkuCode("SKU-KEEP");
        retainedSku.setStock(88);
        retainedSku.setSoldCount(33);
        retainedSku.setStatus(0);
        ExtMallSku removedSku = new ExtMallSku();
        removedSku.setId(503L);
        removedSku.setSpuId(500L);
        removedSku.setSkuCode("SKU-DROP");
        removedSku.setStock(15);
        removedSku.setSoldCount(4);
        removedSku.setStatus(0);
        when(skuMapper.selectList(any())).thenReturn(List.of(retainedSku, removedSku));

        MallProductSaveRequest editReq = new MallProductSaveRequest();
        editReq.setSpuName("升级款茶杯");
        editReq.setCategoryId(10L);
        editReq.setSpecMode("MULTI");
        editReq.setSpecSchema(List.of(new MallSpecGroupDTO("颜色", List.of("白", "黑"))));
        editReq.setCoverUrl("public/0/mall/product/cup.png");
        MallSkuSaveItemDTO keepItem = new MallSkuSaveItemDTO();
        keepItem.setId(502L);
        keepItem.setSkuCode("SKU-KEEP");
        keepItem.setSpecValues(List.of(new MallSpecValueDTO("颜色", "白")));
        keepItem.setPrice(new BigDecimal("99.00"));
        keepItem.setStock(1); // 应被忽略，保留库内 88
        editReq.setSkus(List.of(keepItem));
        when(spuMapper.selectCount(any())).thenReturn(0L);

        service.updateProduct(500L, editReq);
        ArgumentCaptor<ExtMallSku> skuCaptor = ArgumentCaptor.forClass(ExtMallSku.class);
        verify(skuMapper, Mockito.atLeast(2)).updateById(skuCaptor.capture());
        assertThat(retainedSku.getStock()).isEqualTo(88);
        assertThat(retainedSku.getSoldCount()).isEqualTo(33);
        assertThat(removedSku.getStatus()).isEqualTo(1);

        // 下架但存在在途售后禁删（128011）
        ExtMallSpu offSaleSpu = new ExtMallSpu();
        offSaleSpu.setId(600L);
        offSaleSpu.setTenantId(0L);
        offSaleSpu.setSaleStatus("OFF_SALE");
        when(spuMapper.selectOne(any())).thenReturn(offSaleSpu);
        ExtMallOrderItem oi = new ExtMallOrderItem();
        oi.setOrderId(7001L);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(oi));
        when(orderMapper.selectCount(any())).thenReturn(0L);
        when(afterSaleMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.deleteProduct(600L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.PRODUCT_DELETE_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("多租户公开浏览应校验 member + mall 双套餐门禁并锁定已登录会员租户")
    void shouldEnforceDoublePackageGateAndMemberTenantLock() {
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        when(tenantService.isTenantAvailable(anyLong())).thenReturn(true);
        RemoteExtensionService extensionService = mock(RemoteExtensionService.class);
        when(extensionService.resolveTenantGrantedExtensions(Mockito.eq(2001L), anyList()))
                .thenReturn(List.of("member"));
        when(extensionService.resolveTenantGrantedExtensions(Mockito.eq(2002L), anyList()))
                .thenReturn(List.of("member", "mall"));

        MallTenantGuardSupport guard = new MallTenantGuardSupport(
                singleProvider(tenantProps),
                singleProvider(tenantService),
                singleProvider(extensionService)
        );

        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            helper.when(() -> LoginHelper.isLogin(SolidConstants.APP_LOGIN_TYPE)).thenReturn(false);
            assertThatThrownBy(() -> guard.resolvePublicTenantId("2001"))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", ExtMallResultCode.EXTENSION_NOT_GRANTED.getCode());
            assertThat(guard.resolvePublicTenantId("2002")).isEqualTo(2002L);

            // 已登录会员忽略伪造 X-Tenant-Id
            helper.when(() -> LoginHelper.isLogin(SolidConstants.APP_LOGIN_TYPE)).thenReturn(true);
            helper.when(() -> LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE)).thenReturn("2002");
            assertThat(guard.resolvePublicTenantId("2001")).isEqualTo(2002L);
        }
    }

    @Test
    @DisplayName("MockMvc 与注解守卫：公开 5 端点逐方法 @Anonymous 零 @OperateLog，后台 18 端点零 @Anonymous 且写操作全挂 @OperateLog")
    void shouldPassControllerAnnotationGuardsAndMockMvcRouting() throws Exception {
        // 1. 公开控制器注解断言
        assertThat(MallPublicController.class.isAnnotationPresent(Anonymous.class)).isFalse();
        int publicMethodCount = 0;
        for (Method m : MallPublicController.class.getDeclaredMethods()) {
            if (m.isAnnotationPresent(RequestMapping.class)
                    || m.isAnnotationPresent(org.springframework.web.bind.annotation.GetMapping.class)) {
                publicMethodCount++;
                assertThat(m.isAnnotationPresent(Anonymous.class)).isTrue();
                assertThat(m.isAnnotationPresent(OperateLog.class)).isFalse();
            }
        }
        assertThat(publicMethodCount).isEqualTo(5);

        // 2. 后台 4 控制器 18 端点注解断言
        List<Class<?>> adminControllers = List.of(
                MallMediaAdminController.class,
                MallBannerAdminController.class,
                MallCategoryAdminController.class,
                MallProductAdminController.class
        );
        int adminMethodCount = 0;
        for (Class<?> clazz : adminControllers) {
            assertThat(clazz.isAnnotationPresent(Anonymous.class)).isFalse();
            for (Method m : clazz.getDeclaredMethods()) {
                boolean isGet = m.isAnnotationPresent(org.springframework.web.bind.annotation.GetMapping.class);
                boolean isWrite = m.isAnnotationPresent(PostMapping.class)
                        || m.isAnnotationPresent(PutMapping.class)
                        || m.isAnnotationPresent(DeleteMapping.class);
                if (isGet || isWrite) {
                    adminMethodCount++;
                    assertThat(m.isAnnotationPresent(Anonymous.class)).isFalse();
                    assertThat(m.isAnnotationPresent(SaCheckPermission.class)).isTrue();
                    if (isWrite) {
                        assertThat(m.isAnnotationPresent(OperateLog.class)).isTrue();
                    }
                }
            }
        }
        assertThat(adminMethodCount).isEqualTo(18);

        // 3. standalone MockMvc 冒烟
        MallPublicBrowseService publicService = mock(MallPublicBrowseService.class);
        when(publicService.getHome("2002")).thenReturn(MallPublicHomeVO.builder()
                .banners(List.of())
                .featuredCategories(List.of())
                .recommendedProducts(List.of())
                .build());
        MallBannerAdminService bannerService = mock(MallBannerAdminService.class);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(
                new MallPublicController(publicService),
                new MallBannerAdminController(bannerService)
        ).build();

        mockMvc.perform(get("/app/mall/public/home").header(SolidConstants.TENANT_HEADER_NAME, "2002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/admin/ext/mall/banners")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"主图\",\"imageUrl\":\"public/0/mall/banner/a.png\",\"linkType\":\"NONE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private static MallProductSaveRequest buildSingleProductRequest(String coverKey, BigDecimal price) {
        MallProductSaveRequest req = new MallProductSaveRequest();
        req.setSpuName("示范商品");
        req.setCategoryId(10L);
        req.setSpecMode("SINGLE");
        req.setCoverUrl(coverKey);
        MallSkuSaveItemDTO sku = new MallSkuSaveItemDTO();
        sku.setPrice(price);
        sku.setStock(10);
        req.setSkus(List.of(sku));
        return req;
    }

    private static MallTenantGuardSupport singleTenantGuard() {
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(false);
        return new MallTenantGuardSupport(singleProvider(tenantProps), emptyProvider(), emptyProvider());
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> singleProvider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }
}
