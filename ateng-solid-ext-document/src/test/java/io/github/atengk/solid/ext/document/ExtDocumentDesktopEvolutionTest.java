package io.github.atengk.solid.ext.document;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import io.github.atengk.solid.ext.document.entity.ExtDocTemplate;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.mapper.ExtDocRecordMapper;
import io.github.atengk.solid.ext.document.mapper.ExtDocTemplateMapper;
import io.github.atengk.solid.ext.document.model.DocPrintPresetDTO;
import io.github.atengk.solid.ext.document.search.ExtDocumentGlobalSearchProvider;
import io.github.atengk.solid.ext.document.support.DocumentPrintPresetSupport;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code ext-document} 桌面端打印预设强类型校验与全局检索提供者单元测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class ExtDocumentDesktopEvolutionTest {

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExtDocTemplate.class);
        TableInfoHelper.initTableInfo(assistant, ExtDocRecord.class);
    }

    private final DocumentPrintPresetSupport presetSupport = new DocumentPrintPresetSupport(new ObjectMapper());

    @Test
    @DisplayName("应当按白名单与边界规范化模板打印预设，并拒绝非法纸张、方向、边距、默认份数与上限（124023）")
    void shouldValidateAndNormalizePrintPresetStrictly() {
        DocPrintPresetDTO normalized = presetSupport.parseAndNormalizeJson(
                "{\"paperSize\":\"thermal_80mm\",\"orientation\":\"landscape\",\"marginTopMm\":0,\"marginBottomMm\":100,\"defaultCopies\":3,\"maxPrintCount\":5}"
        );
        assertThat(normalized).isNotNull();
        assertThat(normalized.getPaperSize()).isEqualTo("THERMAL_80MM");
        assertThat(normalized.getOrientation()).isEqualTo("LANDSCAPE");
        assertThat(normalized.getMarginTopMm()).isZero();
        assertThat(normalized.getMarginRightMm()).isEqualTo(10);
        assertThat(normalized.getMarginBottomMm()).isEqualTo(100);
        assertThat(normalized.getMarginLeftMm()).isEqualTo(10);
        assertThat(normalized.getDefaultCopies()).isEqualTo(3);
        assertThat(normalized.getMaxPrintCount()).isEqualTo(5);

        assertThat(presetSupport.parseAndNormalizeJson("   ")).isNull();

        assertInvalidPreset("{\"paperSize\":\"B5\"}");
        assertInvalidPreset("{\"orientation\":\"DIAGONAL\"}");
        assertInvalidPreset("{\"marginLeftMm\":-1}");
        assertInvalidPreset("{\"marginRightMm\":101}");
        assertInvalidPreset("{\"defaultCopies\":0}");
        assertInvalidPreset("{\"defaultCopies\":100}");
        assertInvalidPreset("{\"maxPrintCount\":0}");
        assertInvalidPreset("{\"maxPrintCount\":10001}");
        assertInvalidPreset("{not-valid-json");
    }

    @Test
    @DisplayName("全局检索提供者应锁定 ownerTenantId、校验套餐门控与实时权限并合并返回合法命中项")
    @SuppressWarnings("unchecked")
    void shouldEnforceTenantPackageAndPermissionsInGlobalSearchProvider() {
        ExtDocRecordMapper recordMapper = mock(ExtDocRecordMapper.class);
        ExtDocTemplateMapper templateMapper = mock(ExtDocTemplateMapper.class);
        ObjectProvider<SolidTenantProperties> tenantPropsProvider = mock(ObjectProvider.class);
        ObjectProvider<RemoteExtensionService> remoteExtProvider = mock(ObjectProvider.class);
        RemoteExtensionService remoteExtService = mock(RemoteExtensionService.class);

        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        when(tenantPropsProvider.getIfAvailable()).thenReturn(tenantProps);
        when(remoteExtProvider.getIfAvailable()).thenReturn(remoteExtService);
        when(remoteExtService.resolveTenantGrantedExtensions(eq(200L), anyList())).thenReturn(List.of("document"));
        when(remoteExtService.resolveTenantGrantedExtensions(eq(300L), anyList())).thenReturn(List.of());

        ExtDocumentGlobalSearchProvider provider = new ExtDocumentGlobalSearchProvider(
                recordMapper, templateMapper, tenantPropsProvider, remoteExtProvider
        );

        assertThat(provider.getCategory()).isEqualTo(SolidGlobalSearchCategories.DOCUMENT);

        // 1. 无文档权限或未开通套餐的租户直接不可用
        assertThat(provider.isEnabledFor(new SolidGlobalSearchContext(
                200L, 200L, 10L, Set.of("sys:user:list"), Set.of("document")
        ))).isFalse();
        assertThat(provider.isEnabledFor(new SolidGlobalSearchContext(
                300L, 300L, 10L, Set.of("ext:document:record:query"), Set.of("document")
        ))).isFalse();
        assertThat(provider.isEnabledFor(new SolidGlobalSearchContext(
                200L, 200L, 10L, Set.of("ext:document:record:query"), Set.of("document")
        ))).isTrue();

        // 2. 仅持模板查询权时不查记录表，仅返回启用模板命中项
        ExtDocTemplate tpl = new ExtDocTemplate();
        tpl.setId(801L);
        tpl.setTenantId(0L);
        tpl.setTemplateCode("contract-tpl");
        tpl.setTemplateName("标准合同模板");
        tpl.setCategory("合同");
        tpl.setPlatformShared(1);
        tpl.setUpdateTime(LocalDateTime.of(2026, 12, 30, 9, 30));
        Page<ExtDocTemplate> tplPage = new Page<>(1L, 5L, false);
        tplPage.setRecords(List.of(tpl));
        when(templateMapper.selectPage(any(Page.class), any())).thenReturn(tplPage);

        List<SolidGlobalSearchHit> templateOnlyHits = provider.search(new SolidGlobalSearchQuery(
                200L, 999L, 10L, Set.of("ext:document:template:query"), "合同", 5
        ));
        assertThat(templateOnlyHits).hasSize(1);
        assertThat(templateOnlyHits.getFirst().id()).isEqualTo("template:801");
        assertThat(templateOnlyHits.getFirst().badge()).isEqualTo("平台共享模板");
        assertThat(templateOnlyHits.getFirst().bizUrl()).isEqualTo("/ext/document?tab=templates&templateId=801");
        verify(recordMapper, never()).selectPage(any(Page.class), any());

        // 3. 同时持有记录查询与模板查询权时合并按更新时间倒序返回
        ExtDocRecord rec = new ExtDocRecord();
        rec.setId(901L);
        rec.setTenantId(200L);
        rec.setRecordNo("DOC202612300001");
        rec.setTemplateName("标准合同模板");
        rec.setArtifactFilename("标准合同.pdf");
        rec.setPrintCount(2);
        rec.setArtifactCleaned(0);
        rec.setCreateTime(LocalDateTime.of(2026, 12, 30, 10, 0));
        Page<ExtDocRecord> recPage = new Page<>(1L, 5L, false);
        recPage.setRecords(List.of(rec));
        when(recordMapper.selectPage(any(Page.class), any())).thenReturn(recPage);

        List<SolidGlobalSearchHit> mergedHits = provider.search(new SolidGlobalSearchQuery(
                200L, 200L, 10L,
                Set.of("ext:document:record:query", "ext:document:template:query"),
                "合同", 5
        ));
        assertThat(mergedHits).hasSize(2);
        assertThat(mergedHits.getFirst().id()).isEqualTo("record:901");
        assertThat(mergedHits.getFirst().subtitle()).contains("已打印 2 份");
        assertThat(mergedHits.get(1).id()).isEqualTo("template:801");
    }

    private void assertInvalidPreset(String rawJson) {
        assertThatThrownBy(() -> presetSupport.parseAndNormalizeJson(rawJson))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtDocumentResultCode.DOC_PRINT_PRESET_INVALID.getCode());
    }
}
