package io.github.atengk.solid.cloud.gateway;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import io.github.atengk.cloud.gateway.spi.GatewayTenantSwitchValidator;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-cloud-gateway} 边缘零信任网关启动壳专属架构隔离守卫测试，
 * 校验独占 WebFlux 运行时下的 Servlet/MVC、持久层、Dubbo 与共享业务/安全核物理隔离、
 * 零自定义 {@link GatewayTenantSwitchValidator}、零业务组件、零字段注入与零零散配置。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class GatewayArchitectureGuardTest {

    private static final String SHELL_PACKAGE = "io.github.atengk.solid.cloud.gateway..";
    private static final String RESOURCE_ANNOTATION = "jakarta.annotation.Resource";
    private static final String REFRESH_SCOPE_ANNOTATION =
            "org.springframework.cloud.context.config.annotation.RefreshScope";

    private static final ArchRule NO_SERVLET_PERSISTENCE_DUBBO_OR_CORE_RULE = CompositeArchRule
            .of(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().dependOnClassesThat(resideInAnyPackage(
                            "jakarta.servlet..",
                            "org.springframework.web.servlet..",
                            "com.baomidou..",
                            "javax.sql..",
                            "org.springframework.jdbc..",
                            "org.flywaydb..",
                            "jakarta.persistence..",
                            "io.github.atengk.boot.web..",
                            "io.github.atengk.boot.satoken..",
                            "io.github.atengk.boot.mybatisplus..",
                            "io.github.atengk.boot.flyway..",
                            "io.github.atengk.boot.storage..",
                            "io.github.atengk.cloud.sentinel..",
                            "io.github.atengk.cloud.seata..",
                            "io.github.atengk.cloud.dubbo..",
                            "org.apache.dubbo..",
                            "io.github.atengk.solid.common..",
                            "io.github.atengk.solid.system..",
                            "io.github.atengk.solid.auth..",
                            "io.github.atengk.solid.security.."
                    ))
                    .allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().beAssignableTo(GatewayTenantSwitchValidator.class)
                    .allowEmptyShould(true));

    private static final ArchRule SHELL_PURITY_RULE = CompositeArchRule
            .of(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().beAnnotatedWith(RestController.class).allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().beAnnotatedWith(Controller.class).allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().beAnnotatedWith(Service.class).allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().beAnnotatedWith(Repository.class).allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().haveSimpleNameEndingWith("Mapper").allowEmptyShould(true));

    private static final ArchRule NO_FIELD_INJECTION_RULE = CompositeArchRule
            .of(fields().that().areDeclaredInClassesThat().resideInAPackage(SHELL_PACKAGE)
                    .should().notBeAnnotatedWith(Autowired.class).allowEmptyShould(true))
            .and(fields().that().areDeclaredInClassesThat().resideInAPackage(SHELL_PACKAGE)
                    .should().notBeAnnotatedWith(RESOURCE_ANNOTATION).allowEmptyShould(true));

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

    private static JavaClasses shellClasses;

    @BeforeAll
    static void setUp() {
        shellClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("io.github.atengk.solid.cloud.gateway");
    }

    @Test
    @DisplayName("0. 网关主启动类必须存在且被 ArchUnit 扫描覆盖")
    void shouldContainMainApplicationClass() {
        assertThat(shellClasses).isNotEmpty();
        assertThat(shellClasses.contain(SolidCloudGatewayApplication.class)).isTrue();
    }

    @Test
    @DisplayName("1. 网关壳严禁依赖 Servlet/MVC、持久层、Dubbo、业务/安全核或实现 GatewayTenantSwitchValidator")
    void mustNotDependOnServletPersistenceDubboOrCoreOrCustomTenantValidator() {
        NO_SERVLET_PERSISTENCE_DUBBO_OR_CORE_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("2. 网关壳严禁编写业务 @RestController/@Controller/@Service/@Repository 或 *Mapper")
    void mustNotContainBusinessControllersServicesOrMappers() {
        SHELL_PURITY_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("3. 网关壳严禁使用 @Autowired/@Resource 字段注入")
    void mustNotUseFieldInjection() {
        NO_FIELD_INJECTION_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("4. 网关壳严禁使用 @Value 或 @RefreshScope")
    void mustNotUseValueOrRefreshScope() {
        NO_VALUE_OR_REFRESH_SCOPE_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("5. 物理 Classpath 隔离：网关类路径不得包含 Servlet、Dubbo、ORM、MVC 安全底座或 solid 共享核")
    void mustPhysicallyIsolateForbiddenClassesFromGatewayClasspath() {
        ClassLoader classLoader = GatewayArchitectureGuardTest.class.getClassLoader();
        List<String> forbiddenClasses = List.of(
                "org.springframework.web.servlet.DispatcherServlet",
                "org.apache.dubbo.config.annotation.DubboService",
                "com.baomidou.mybatisplus.core.mapper.BaseMapper",
                "io.github.atengk.boot.satoken.util.LoginHelper",
                "io.github.atengk.boot.web.autoconfigure.AtengWebAutoConfiguration",
                "io.github.atengk.solid.common.constant.SolidConstants",
                "io.github.atengk.solid.security.SolidSecurityAutoConfiguration"
        );
        for (String className : forbiddenClasses) {
            assertThatThrownBy(() -> Class.forName(className, false, classLoader))
                    .as("网关类路径不应包含隔离类: %s", className)
                    .isInstanceOf(ClassNotFoundException.class);
        }
    }

    @Test
    @DisplayName("守卫自检：持久层/租户 SPI、壳纯净性、字段注入、@Value 与 @RefreshScope 反样本必须精确命中")
    void shouldCatchViolationSamplesOnSelfCheck() {
        Map<Class<?>, ArchRule> samples = Map.of(
                ForbiddenSqlDependencyBean.class, NO_SERVLET_PERSISTENCE_DUBBO_OR_CORE_RULE,
                ForbiddenTenantValidator.class, NO_SERVLET_PERSISTENCE_DUBBO_OR_CORE_RULE,
                ForbiddenGatewayController.class, SHELL_PURITY_RULE,
                ForbiddenGatewayService.class, SHELL_PURITY_RULE,
                ForbiddenGatewayMapper.class, SHELL_PURITY_RULE,
                ForbiddenAutowiredFieldBean.class, NO_FIELD_INJECTION_RULE,
                ForbiddenResourceFieldBean.class, NO_FIELD_INJECTION_RULE,
                ForbiddenValueBean.class, NO_VALUE_OR_REFRESH_SCOPE_RULE,
                ForbiddenRefreshScopeBean.class, NO_VALUE_OR_REFRESH_SCOPE_RULE
        );
        ClassFileImporter importer = new ClassFileImporter();
        samples.forEach((sampleClass, rule) -> {
            JavaClasses imported = importer.importClasses(sampleClass);
            assertThatThrownBy(() -> rule.check(imported))
                    .as("反样本应触发规则拦截: %s", sampleClass.getSimpleName())
                    .isInstanceOf(AssertionError.class);
        });
    }

    private static final class ForbiddenSqlDependencyBean {
        @SuppressWarnings("unused")
        private javax.sql.DataSource badDataSource;
    }

    private static final class ForbiddenTenantValidator implements GatewayTenantSwitchValidator {
        @Override
        public Mono<Boolean> validate(
                ServerWebExchange exchange,
                String targetTenantId,
                String sessionTenantId,
                String userId) {
            return Mono.just(true);
        }
    }

    @RestController
    private static final class ForbiddenGatewayController {
    }

    @Service
    private static final class ForbiddenGatewayService {
    }

    private interface ForbiddenGatewayMapper {
    }

    private static final class ForbiddenAutowiredFieldBean {
        @Autowired
        @SuppressWarnings("unused")
        private String badAutowiredField;
    }

    private static final class ForbiddenResourceFieldBean {
        @Resource
        @SuppressWarnings("unused")
        private String badResourceField;
    }

    private static final class ForbiddenValueBean {
        @Value("${bad.key:default}")
        @SuppressWarnings("unused")
        private String badValue;
    }

    @RefreshScope
    private static final class ForbiddenRefreshScopeBean {
    }
}
