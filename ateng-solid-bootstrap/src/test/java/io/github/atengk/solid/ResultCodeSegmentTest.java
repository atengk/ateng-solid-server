package io.github.atengk.solid;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.code.IResultCode;
import io.github.atengk.boot.core.code.ResultCodeUtil;
import io.github.atengk.boot.flyway.enums.FlywayResultCode;
import io.github.atengk.boot.storage.exception.StorageResultCode;
import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.system.api.result.SystemResultCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 业务错误码分段边界与全局防碰撞校验测试（验证 100xxx/101xxx/102xxx 号段无越界，且与底座既有错误码零重复）。
 *
 * @author Ateng
 * @since 2026-11-25
 */
class ResultCodeSegmentTest {

    @Test
    @DisplayName("common/auth/system 业务错误码均应落在各自规范千位号段内")
    void shouldStayWithinDesignatedSegments() {
        assertSegment(CommonBizResultCode.values(), 100_000, 100_999);
        assertSegment(AuthResultCode.values(), 101_000, 101_999);
        assertSegment(SystemResultCode.values(), 102_000, 102_999);

        assertThat(CommonBizResultCode.values()).hasSize(5);
        assertThat(AuthResultCode.values()).hasSize(7);
        assertThat(SystemResultCode.values()).hasSize(7);
    }

    @Test
    @DisplayName("ext-file 独占错误码段 110000~110999 严禁被其他任何模块占用且 ExtFileResultCode 精确覆盖 16 项")
    void shouldReserveExtFileResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int fileMin = 110_000;
        int fileMax = 110_999;
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtFile = "io.github.atengk.solid.ext.file".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.file.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtFile) {
                assertSegment(constants, fileMin, fileMax);
                if ("ExtFileResultCode".equals(clazz.getSimpleName())) {
                    assertThat(constants).hasSize(16);
                }
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithExtFile = code != null && code >= fileMin && code <= fileMax;
                    assertThat(conflictsWithExtFile)
                            .as("非 ext-file 枚举 %s.%s 不得占用文件中心独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, fileMin, fileMax, code)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("全应用业务错误码与底座全部 IResultCode 枚举应当绝对唯一零碰撞")
    void shouldHaveZeroCollisionAcrossSolidAndBoot() throws ClassNotFoundException {
        List<IResultCode> allCodes = new ArrayList<>();
        allCodes.addAll(Arrays.asList(CommonBizResultCode.values()));
        allCodes.addAll(Arrays.asList(AuthResultCode.values()));
        allCodes.addAll(Arrays.asList(SystemResultCode.values()));
        allCodes.addAll(Arrays.asList(CommonResultCode.values()));
        allCodes.addAll(Arrays.asList(StorageResultCode.values()));
        allCodes.addAll(Arrays.asList(FlywayResultCode.values()));

        // 动态扫描类路径中全部 io.github.atengk 下的 IResultCode 枚举以兜底覆盖未显式列举模块
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (clazz.isEnum()) {
                for (Object constant : clazz.getEnumConstants()) {
                    IResultCode code = (IResultCode) constant;
                    if (!allCodes.contains(code)) {
                        allCodes.add(code);
                    }
                }
            }
        }

        assertThatCode(() -> ResultCodeUtil.assertUnique(allCodes)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("ext-pay 独占错误码段 126000~126999 严禁被其他任何模块占用且包内枚举不得越界")
    void shouldReserveExtPayResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int payMin = 126_000;
        int payMax = 126_999;
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtPay = "io.github.atengk.solid.ext.pay".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.pay.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtPay) {
                assertSegment(constants, payMin, payMax);
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithPay = code != null && code >= payMin && code <= payMax;
                    assertThat(conflictsWithPay)
                            .as("非 ext-pay 枚举 %s.%s 不得占用支付独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, payMin, payMax, code)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("ext-document 独占错误码段 124000~124999 严禁被其他任何模块占用且包内枚举不得越界")
    void shouldReserveExtDocumentResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int docMin = 124_000;
        int docMax = 124_999;
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtDocument = "io.github.atengk.solid.ext.document".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.document.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtDocument) {
                assertSegment(constants, docMin, docMax);
                if ("ExtDocumentResultCode".equals(clazz.getSimpleName())) {
                    assertThat(constants).hasSize(25);
                }
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithDocument = code != null && code >= docMin && code <= docMax;
                    assertThat(conflictsWithDocument)
                            .as("非 ext-document 枚举 %s.%s 不得占用文档独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, docMin, docMax, code)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("ext-i18n 独占错误码段 125000~125999 与底座 i18n 错误码段 68001~68999 严禁跨模块占用且包内枚举不得越界")
    void shouldReserveExtI18nResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int i18nMin = 125_000;
        int i18nMax = 125_999;
        int bootI18nMin = 68_001;
        int bootI18nMax = 68_999;
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtI18n = "io.github.atengk.solid.ext.i18n".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.i18n.");
            boolean belongsToBootI18n = "io.github.atengk.boot.i18n".equals(pkg)
                    || pkg.startsWith("io.github.atengk.boot.i18n.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtI18n) {
                assertSegment(constants, i18nMin, i18nMax);
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithExtI18n = code != null && code >= i18nMin && code <= i18nMax;
                    assertThat(conflictsWithExtI18n)
                            .as("非 ext-i18n 枚举 %s.%s 不得占用多语言独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, i18nMin, i18nMax, code)
                            .isFalse();
                }
            }
            if (belongsToBootI18n) {
                assertSegment(constants, bootI18nMin, bootI18nMax);
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithBootI18n = code != null && code >= bootI18nMin && code <= bootI18nMax;
                    assertThat(conflictsWithBootI18n)
                            .as("非 ateng-boot-i18n 枚举 %s.%s 不得占用底座多语言错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, bootI18nMin, bootI18nMax, code)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("ext-ai 独占错误码段 123000~123999 严禁被其他任何模块占用且包内枚举不得越界")
    void shouldReserveExtAiResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int aiMin = 123_000;
        int aiMax = 123_999;
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtAi = "io.github.atengk.solid.ext.ai".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.ai.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtAi) {
                assertSegment(constants, aiMin, aiMax);
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithAi = code != null && code >= aiMin && code <= aiMax;
                    assertThat(conflictsWithAi)
                            .as("非 ext-ai 枚举 %s.%s 不得占用 AI 独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, aiMin, aiMax, code)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("ext-member 独占错误码段 127000~127999 与底座 wechat-mp 错误码段 70001~70999 严禁跨模块占用且枚举不得越界")
    void shouldReserveExtMemberResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int memberMin = 127_000;
        int memberMax = 127_999;
        int bootWechatMin = 70_001;
        int bootWechatMax = 70_999;

        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtMember = "io.github.atengk.solid.ext.member".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.member.");
            boolean belongsToBootWechat = "io.github.atengk.boot.wechat".equals(pkg)
                    || pkg.startsWith("io.github.atengk.boot.wechat.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtMember) {
                assertSegment(constants, memberMin, memberMax);
                if ("ExtMemberResultCode".equals(clazz.getSimpleName())) {
                    assertThat(constants).hasSize(34);
                }
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithExtMember = code != null && code >= memberMin && code <= memberMax;
                    assertThat(conflictsWithExtMember)
                            .as("非 ext-member 枚举 %s.%s 不得占用会员独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, memberMin, memberMax, code)
                            .isFalse();
                }
            }
            if (belongsToBootWechat) {
                assertSegment(constants, bootWechatMin, bootWechatMax);
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithBootWechat = code != null && code >= bootWechatMin && code <= bootWechatMax;
                    assertThat(conflictsWithBootWechat)
                            .as("非 ateng-boot-wechat-mp 枚举 %s.%s 不得占用底座微信错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, bootWechatMin, bootWechatMax, code)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("ext-mall 独占错误码段 128000~128999 严禁被其他任何模块占用且 ExtMallResultCode 精确覆盖 34 项")
    void shouldReserveExtMallResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int mallMin = 128_000;
        int mallMax = 128_999;
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtMall = "io.github.atengk.solid.ext.mall".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.mall.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtMall) {
                assertSegment(constants, mallMin, mallMax);
                if ("ExtMallResultCode".equals(clazz.getSimpleName())) {
                    assertThat(constants).hasSize(34);
                }
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithExtMall = code != null && code >= mallMin && code <= mallMax;
                    assertThat(conflictsWithExtMall)
                            .as("非 ext-mall 枚举 %s.%s 不得占用商城独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, mallMin, mallMax, code)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("ext-desktop 独占错误码段 129000~129999 严禁被其他任何模块占用且 ExtDesktopResultCode 精确覆盖 13 项")
    void shouldReserveExtDesktopResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int desktopMin = 129_000;
        int desktopMax = 129_999;
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtDesktop = "io.github.atengk.solid.ext.desktop".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.desktop.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtDesktop) {
                assertSegment(constants, desktopMin, desktopMax);
                if ("ExtDesktopResultCode".equals(clazz.getSimpleName())) {
                    assertThat(constants).hasSize(13);
                }
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithExtDesktop = code != null && code >= desktopMin && code <= desktopMax;
                    assertThat(conflictsWithExtDesktop)
                            .as("非 ext-desktop 枚举 %s.%s 不得占用桌面扩展独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, desktopMin, desktopMax, code)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("ext-workspace 独占错误码段 130000~130999 严禁被其他任何模块占用且 ExtWorkspaceResultCode 精确覆盖 8 项")
    void shouldReserveExtWorkspaceResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int workspaceMin = 130_000;
        int workspaceMax = 130_999;
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtWorkspace = "io.github.atengk.solid.ext.workspace".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.workspace.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtWorkspace) {
                assertSegment(constants, workspaceMin, workspaceMax);
                if ("ExtWorkspaceResultCode".equals(clazz.getSimpleName())) {
                    assertThat(constants).hasSize(8);
                }
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithExtWorkspace = code != null && code >= workspaceMin && code <= workspaceMax;
                    assertThat(conflictsWithExtWorkspace)
                            .as("非 ext-workspace 枚举 %s.%s 不得占用工作空间独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, workspaceMin, workspaceMax, code)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("ext-portal 独占错误码段 131000~131999 严禁被其他任何模块占用且 ExtPortalResultCode 精确覆盖 24 项")
    void shouldReserveExtPortalResultCodeSegmentWithoutConflict() throws ClassNotFoundException {
        int portalMin = 131_000;
        int portalMax = 131_999;
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IResultCode.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("io.github.atengk")) {
            Class<?> clazz = Class.forName(candidate.getBeanClassName());
            if (!clazz.isEnum()) {
                continue;
            }
            String pkg = clazz.getPackageName();
            boolean belongsToExtPortal = "io.github.atengk.solid.ext.portal".equals(pkg)
                    || pkg.startsWith("io.github.atengk.solid.ext.portal.");
            IResultCode[] constants = Arrays.stream(clazz.getEnumConstants())
                    .map(IResultCode.class::cast)
                    .toArray(IResultCode[]::new);
            if (belongsToExtPortal) {
                assertSegment(constants, portalMin, portalMax);
                if ("ExtPortalResultCode".equals(clazz.getSimpleName())) {
                    assertThat(constants).hasSize(24);
                }
            } else {
                for (IResultCode item : constants) {
                    Integer code = item.getCode();
                    boolean conflictsWithExtPortal = code != null && code >= portalMin && code <= portalMax;
                    assertThat(conflictsWithExtPortal)
                            .as("非 ext-portal 枚举 %s.%s 不得占用门户扩展独占错误码段 %d~%d（实际码：%s）",
                                    clazz.getName(), item, portalMin, portalMax, code)
                            .isFalse();
                }
            }
        }
    }

    private static void assertSegment(IResultCode[] codes, int minInclusive, int maxInclusive) {
        for (IResultCode item : codes) {
            assertThat(item.getCode())
                    .as("错误码 [%s] 须位于 %d~%d 号段内", item, minInclusive, maxInclusive)
                    .isNotNull()
                    .isBetween(minInclusive, maxInclusive);
            assertThat(item.getMsg())
                    .as("错误码 [%s] 的提示文案不能为空", item)
                    .isNotBlank();
        }
    }
}
