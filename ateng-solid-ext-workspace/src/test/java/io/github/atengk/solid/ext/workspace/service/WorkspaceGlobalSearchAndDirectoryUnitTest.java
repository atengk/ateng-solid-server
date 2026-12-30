package io.github.atengk.solid.ext.workspace.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.workspace.properties.SolidExtWorkspaceProperties;
import io.github.atengk.solid.ext.workspace.result.ExtWorkspaceResultCode;
import io.github.atengk.solid.ext.workspace.search.WorkspacePersonalGlobalSearchProvider;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceGlobalSearchVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 6 源虚拟线程并发聚合检索超时降级、异常隔离、关键词边界与安全 LIKE 转义纯单元测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class WorkspaceGlobalSearchAndDirectoryUnitTest {

    @Test
    @DisplayName("检索关键词为空、纯空白或超 100 字符应抛 130008；分类过滤应支持逗号拆解并大写去重")
    void shouldValidateKeywordAndNormalizeCategories() {
        assertThat(WorkspaceGlobalSearchService.validateAndNormalizeKeyword("  季度规划  "))
                .isEqualTo("季度规划");

        assertThatThrownBy(() -> WorkspaceGlobalSearchService.validateAndNormalizeKeyword("   "))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_SEARCH_KEYWORD_INVALID.getCode());

        assertThatThrownBy(() -> WorkspaceGlobalSearchService.validateAndNormalizeKeyword("a".repeat(101)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkspaceResultCode.WORKSPACE_SEARCH_KEYWORD_INVALID.getCode());

        assertThat(WorkspaceGlobalSearchService.normalizeCategories(List.of("colleague, workflow", " WORKSPACE ")))
                .containsExactly("COLLEAGUE", "WORKFLOW", "WORKSPACE");

        assertThat(WorkspacePersonalGlobalSearchProvider.buildEscapedLowerContainsPattern("100%_A!b"))
                .isEqualTo("%100!%!_a!!b%");
    }

    @Test
    @DisplayName("虚拟线程并发聚合应毫秒级隔离超时与异常提供者至 degradedCategories 且保留正常分组排序与限流")
    void shouldIsolateSlowAndFailingProvidersWithinHardTimeout() {
        SolidExtWorkspaceProperties props = new SolidExtWorkspaceProperties();
        props.setSearchProviderTimeout(Duration.ofMillis(150));
        WorkspaceGlobalSearchService service = new WorkspaceGlobalSearchService(
                null, null, null, null, props, null
        );

        SolidGlobalSearchProvider fastColleague = new SolidGlobalSearchProvider() {
            @Override
            public String getCategory() {
                return SolidGlobalSearchCategories.COLLEAGUE;
            }

            @Override
            public int getOrder() {
                return 5;
            }

            @Override
            public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
                return List.of(
                        new SolidGlobalSearchHit(
                                SolidGlobalSearchCategories.COLLEAGUE, "101", "张三", "研发部", "同事",
                                "/ext/workspace/directory?userId=101", null
                        ),
                        new SolidGlobalSearchHit(
                                SolidGlobalSearchCategories.COLLEAGUE, "102", "张四", "研发部", "同事",
                                "/ext/workspace/directory?userId=102", null
                        ),
                        new SolidGlobalSearchHit(
                                SolidGlobalSearchCategories.COLLEAGUE, "103", "张五", "研发部", "同事",
                                "/ext/workspace/directory?userId=103", null
                        )
                );
            }
        };

        SolidGlobalSearchProvider slowNotice = new SolidGlobalSearchProvider() {
            @Override
            public String getCategory() {
                return SolidGlobalSearchCategories.NOTICE;
            }

            @Override
            public int getOrder() {
                return 10;
            }

            @Override
            public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
                try {
                    Thread.sleep(2000L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return List.of();
            }
        };

        SolidGlobalSearchProvider failingWorkflow = new SolidGlobalSearchProvider() {
            @Override
            public String getCategory() {
                return SolidGlobalSearchCategories.WORKFLOW;
            }

            @Override
            public int getOrder() {
                return 20;
            }

            @Override
            public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
                throw new IllegalStateException("模拟审批源异常");
            }
        };

        SolidGlobalSearchProvider fastWorkspace = new SolidGlobalSearchProvider() {
            @Override
            public String getCategory() {
                return SolidGlobalSearchCategories.WORKSPACE;
            }

            @Override
            public int getOrder() {
                return 50;
            }

            @Override
            public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
                return List.of(new SolidGlobalSearchHit(
                        SolidGlobalSearchCategories.WORKSPACE, "note:1", "张三周报", "个人便签", "便签",
                        "/ext/workspace?tab=notes&id=1", LocalDateTime.now()
                ));
            }
        };

        SolidGlobalSearchContext ctx = new SolidGlobalSearchContext(
                10L, 10L, 1001L, Set.of(), Set.of("workspace", "notice", "workflow")
        );
        SolidGlobalSearchQuery query = new SolidGlobalSearchQuery(10L, 10L, 1001L, Set.of(), "张", 2);

        long startMs = System.currentTimeMillis();
        WorkspaceGlobalSearchVO result = service.executeAggregateSearch(
                List.of(fastColleague, slowNotice, failingWorkflow, fastWorkspace),
                ctx,
                query,
                Set.of()
        );
        long elapsedMs = System.currentTimeMillis() - startMs;

        assertThat(elapsedMs).isLessThan(1200L);
        assertThat(result.getKeyword()).isEqualTo("张");
        assertThat(result.getGroups()).hasSize(2);
        assertThat(result.getGroups().get(0).getCategory()).isEqualTo(SolidGlobalSearchCategories.COLLEAGUE);
        assertThat(result.getGroups().get(0).getHits()).hasSize(2);
        assertThat(result.getGroups().get(1).getCategory()).isEqualTo(SolidGlobalSearchCategories.WORKSPACE);
        assertThat(result.getGroups().get(1).getHits()).hasSize(1);
        assertThat(result.getTotalHits()).isEqualTo(3);
        assertThat(result.getDegradedCategories())
                .containsExactlyInAnyOrder(SolidGlobalSearchCategories.NOTICE, SolidGlobalSearchCategories.WORKFLOW);
    }
}
