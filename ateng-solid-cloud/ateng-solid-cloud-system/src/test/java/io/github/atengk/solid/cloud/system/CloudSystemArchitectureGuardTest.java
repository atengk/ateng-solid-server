package io.github.atengk.solid.cloud.system;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import io.github.atengk.solid.cloud.system.facade.CloudSystemFacadeSampleViolations;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import jakarta.annotation.Resource;
import org.apache.dubbo.config.annotation.DubboService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-cloud-system} 微服务系统启动壳专属架构隔离守卫测试，
 * 校验零认证/响应式/网关依赖、零业务控制器或 Mapper、零字段注入与 {@code @Value}/{@code @RefreshScope}，
 * 并锁定 {@link DubboService} 仅限 {@code facade} 包中薄委托门面使用且与 {@code system-api} 远程接口 1:1 全覆盖。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class CloudSystemArchitectureGuardTest {

    private static final String SHELL_PACKAGE = "io.github.atengk.solid.cloud.system..";
    private static final String FACADE_PACKAGE = "io.github.atengk.solid.cloud.system.facade..";
    private static final String REMOTE_API_SERVICE_PACKAGE = "io.github.atengk.solid.system.api.service";
    private static final String EXT_BASE_PACKAGE = "io.github.atengk.solid.ext";
    private static final String REFRESH_SCOPE_ANNOTATION =
            "org.springframework.cloud.context.config.annotation.RefreshScope";

    private static final ArchRule NO_AUTH_OR_REACTIVE_OR_OTHER_CLOUD_RULE = noClasses()
            .that().resideInAPackage(SHELL_PACKAGE)
            .should().dependOnClassesThat(resideInAnyPackage(
                    "io.github.atengk.solid.auth..",
                    "reactor..",
                    "org.springframework.web.reactive..",
                    "io.github.atengk.cloud.gateway..",
                    "io.github.atengk.cloud.sentinel..",
                    "io.github.atengk.cloud.seata.."
            ))
            .allowEmptyShould(true);

    private static final ArchRule SHELL_PURITY_RULE = CompositeArchRule
            .of(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().beAnnotatedWith(RestController.class).allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().beAnnotatedWith(Controller.class).allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().haveSimpleNameEndingWith("Mapper").allowEmptyShould(true));

    private static final ArchRule NO_FIELD_INJECTION_RULE = CompositeArchRule
            .of(fields().that().areDeclaredInClassesThat().resideInAPackage(SHELL_PACKAGE)
                    .should().notBeAnnotatedWith(Autowired.class).allowEmptyShould(true))
            .and(fields().that().areDeclaredInClassesThat().resideInAPackage(SHELL_PACKAGE)
                    .should().notBeAnnotatedWith(Resource.class).allowEmptyShould(true));

    private static final ArchRule NO_VALUE_OR_REFRESH_SCOPE_RULE = CompositeArchRule
            .of(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().dependOnClassesThat().haveFullyQualifiedName(Value.class.getName())
                    .allowEmptyShould(true))
            .and(fields().that().areDeclaredInClassesThat().resideInAPackage(SHELL_PACKAGE)
                    .should().notBeAnnotatedWith(Value.class).allowEmptyShould(true))
            .and(methods().that().areDeclaredInClassesThat().resideInAPackage(SHELL_PACKAGE)
                    .should().notBeAnnotatedWith(Value.class).allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().dependOnClassesThat().haveFullyQualifiedName(REFRESH_SCOPE_ANNOTATION)
                    .allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().beAnnotatedWith(REFRESH_SCOPE_ANNOTATION).allowEmptyShould(true));

    private static final ArchRule DUBBO_SERVICE_FACADE_ONLY_RULE = dubboServiceRule(FACADE_PACKAGE);

    private static final ArchRule FACADES_THIN_DELEGATION_RULE = CompositeArchRule
            .of(noClasses().that().resideInAPackage(FACADE_PACKAGE)
                    .should().dependOnClassesThat().resideInAPackage("..mapper..")
                    .allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(FACADE_PACKAGE)
                    .should().beAnnotatedWith(Transactional.class).allowEmptyShould(true))
            .and(methods().that().areDeclaredInClassesThat().resideInAPackage(FACADE_PACKAGE)
                    .should().notBeAnnotatedWith(Transactional.class).allowEmptyShould(true));

    private static JavaClasses shellClasses;

    private static ArchRule dubboServiceRule(String allowedFacadePackage) {
        return classes()
                .that().areAnnotatedWith(DubboService.class)
                .should().resideInAPackage(allowedFacadePackage)
                .andShould().haveSimpleNameEndingWith("DubboFacade")
                .allowEmptyShould(true);
    }

    @BeforeAll
    static void setUp() {
        shellClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("io.github.atengk.solid.cloud.system");
    }

    @Test
    @DisplayName("1. cloud-system 壳严禁依赖 auth、WebFlux/Reactor 及网关/熔断/事务等无关云组件")
    void mustNotDependOnAuthReactiveOrOtherCloudModules() {
        NO_AUTH_OR_REACTIVE_OR_OTHER_CLOUD_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("2. cloud-system 壳严禁编写业务 @RestController/@Controller 或 *Mapper")
    void mustNotContainBusinessControllersOrMappers() {
        SHELL_PURITY_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("3. cloud-system 壳严禁使用 @Autowired/@Resource 字段注入与 @Value/@RefreshScope")
    void mustNotUseFieldInjectionOrValueOrRefreshScope() {
        NO_FIELD_INJECTION_RULE.check(shellClasses);
        NO_VALUE_OR_REFRESH_SCOPE_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("4. @DubboService 仅允许标注于 facade 包下以 DubboFacade 结尾的薄门面且 1:1 覆盖系统与可选扩展全部远程契约")
    void dubboServiceMustStayThinAndInsideFacadePackage() {
        JavaClasses apiServiceClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(REMOTE_API_SERVICE_PACKAGE, EXT_BASE_PACKAGE);
        Set<String> expectedContracts = apiServiceClasses.stream()
                .filter(JavaClass::isInterface)
                .filter(jc -> isRemoteServiceContractPackage(jc.getPackageName()))
                .filter(jc -> jc.getSimpleName().startsWith("Remote") && jc.getSimpleName().endsWith("Service"))
                .map(JavaClass::getName)
                .collect(Collectors.toSet());
        assertThat(expectedContracts).isNotEmpty();

        List<JavaClass> dubboFacades = shellClasses.stream()
                .filter(jc -> jc.isAnnotatedWith(DubboService.class))
                .toList();
        assertThat(dubboFacades).hasSameSizeAs(expectedContracts);

        Set<String> coveredContracts = new HashSet<>();
        for (JavaClass facade : dubboFacades) {
            List<String> implementedRemoteApis = facade.getAllRawInterfaces().stream()
                    .map(JavaClass::getName)
                    .filter(expectedContracts::contains)
                    .toList();
            assertThat(implementedRemoteApis)
                    .as("门面 %s 应当且仅实现 1 个 system-api 或 ext..api 远程服务接口", facade.getName())
                    .hasSize(1);
            assertThat(coveredContracts.add(implementedRemoteApis.getFirst()))
                    .as("远程服务接口 %s 存在重复的 Dubbo 门面", implementedRemoteApis.getFirst())
                    .isTrue();
        }
        assertThat(coveredContracts).containsExactlyInAnyOrderElementsOf(expectedContracts);

        DUBBO_SERVICE_FACADE_ONLY_RULE.check(shellClasses);
        FACADES_THIN_DELEGATION_RULE.check(shellClasses);
    }

    private static boolean isRemoteServiceContractPackage(String packageName) {
        if (REMOTE_API_SERVICE_PACKAGE.equals(packageName)) {
            return true;
        }
        return packageName != null
                && packageName.startsWith(EXT_BASE_PACKAGE + ".")
                && (packageName.contains(".api.") || packageName.endsWith(".api"));
    }

    @Test
    @DisplayName("守卫自检：壳隔离、@DubboService 位置命名与薄门面约束对正反样本精确生效")
    void shouldCatchViolationSamplesOnSelfCheck() {
        JavaClasses controllerSample = new ClassFileImporter()
                .importClasses(ForbiddenShellController.class);
        assertThatThrownBy(() -> SHELL_PURITY_RULE.check(controllerSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses fieldInjectionSample = new ClassFileImporter()
                .importClasses(ForbiddenFieldInjectionBean.class);
        assertThatThrownBy(() -> NO_FIELD_INJECTION_RULE.check(fieldInjectionSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses valueSample = new ClassFileImporter()
                .importClasses(ForbiddenValueBean.class);
        assertThatThrownBy(() -> NO_VALUE_OR_REFRESH_SCOPE_RULE.check(valueSample))
                .isInstanceOf(AssertionError.class);

        // 位于非 facade 包的 @DubboService 必须被主规则拦截
        JavaClasses misplacedDubboSample = new ClassFileImporter()
                .importClasses(MisplacedServiceOutsideFacade.class);
        assertThatThrownBy(() -> DUBBO_SERVICE_FACADE_ONLY_RULE.check(misplacedDubboSample))
                .isInstanceOf(AssertionError.class);

        // 命名不以 DubboFacade 结尾的 @DubboService 拦截与合规名称放行
        ArchRule sampleFacadeRule = dubboServiceRule("io.github.atengk.solid.cloud.system.guardcheck..");
        JavaClasses wrongNameSample = new ClassFileImporter()
                .importClasses(io.github.atengk.solid.cloud.system.guardcheck.WrongNamedDubboService.class);
        assertThatThrownBy(() -> sampleFacadeRule.check(wrongNameSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validFacadeSample = new ClassFileImporter()
                .importClasses(io.github.atengk.solid.cloud.system.guardcheck.ValidSampleDubboFacade.class);
        sampleFacadeRule.check(validFacadeSample);

        // facade 包内禁止 @Transactional 与直接依赖 *Mapper
        JavaClasses txFacadeSample = new ClassFileImporter()
                .importClasses(CloudSystemFacadeSampleViolations.TransactionalFacade.class);
        assertThatThrownBy(() -> FACADES_THIN_DELEGATION_RULE.check(txFacadeSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses mapperFacadeSample = new ClassFileImporter()
                .importClasses(CloudSystemFacadeSampleViolations.MapperUsingFacade.class, SysUserMapper.class);
        assertThatThrownBy(() -> FACADES_THIN_DELEGATION_RULE.check(mapperFacadeSample))
                .isInstanceOf(AssertionError.class);
    }

    @RestController
    private static final class ForbiddenShellController {
    }

    private static final class ForbiddenFieldInjectionBean {
        @Autowired
        @SuppressWarnings("unused")
        private String badField;
    }

    private static final class ForbiddenValueBean {
        @Value("${server.port:28102}")
        @SuppressWarnings("unused")
        private String port;
    }

    @DubboService
    private static final class MisplacedServiceOutsideFacade {
    }
}
