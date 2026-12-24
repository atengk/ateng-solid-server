package io.github.atengk.solid.cloud.auth;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import jakarta.annotation.Resource;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.config.annotation.DubboService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-cloud-auth} 微服务认证启动壳专属架构隔离守卫测试，
 * 校验绝对零持久层/零系统实现/零网关依赖、零 {@code @DubboService}、零字段注入与零零散配置，
 * 保障认证壳纯粹承担 Dubbo 消费端装配与跨服异步审计桥职责。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class CloudAuthArchitectureGuardTest {

    private static final String SHELL_PACKAGE = "io.github.atengk.solid.cloud.auth..";
    private static final String REFRESH_SCOPE_ANNOTATION =
            "org.springframework.cloud.context.config.annotation.RefreshScope";

    private static final ArchRule NO_SYSTEM_IMPL_PERSISTENCE_OR_GATEWAY_RULE = CompositeArchRule
            .of(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().dependOnClassesThat(
                            resideInAnyPackage("io.github.atengk.solid.system..")
                                    .and(resideOutsideOfPackage("io.github.atengk.solid.system.api.."))
                    )
                    .allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().dependOnClassesThat(resideInAnyPackage(
                            "com.baomidou..",
                            "org.flywaydb..",
                            "javax.sql..",
                            "org.springframework.jdbc..",
                            "jakarta.persistence..",
                            "io.github.atengk.boot.storage..",
                            "software.amazon.awssdk..",
                            "reactor..",
                            "org.springframework.web.reactive..",
                            "io.github.atengk.cloud.gateway..",
                            "io.github.atengk.cloud.sentinel..",
                            "io.github.atengk.cloud.seata..",
                            "io.github.atengk.boot.wechat..",
                            "io.github.atengk.solid.ext.member.storage.."
                    ))
                    .allowEmptyShould(true))
            .and(noClasses().that().resideInAPackage(SHELL_PACKAGE)
                    .should().beAnnotatedWith(DubboService.class)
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

    private static final ArchRule NO_FIELD_INJECTION_OR_FIELD_DUBBO_REF_RULE = CompositeArchRule
            .of(fields().that().areDeclaredInClassesThat().resideInAPackage(SHELL_PACKAGE)
                    .should().notBeAnnotatedWith(Autowired.class).allowEmptyShould(true))
            .and(fields().that().areDeclaredInClassesThat().resideInAPackage(SHELL_PACKAGE)
                    .should().notBeAnnotatedWith(Resource.class).allowEmptyShould(true))
            .and(fields().that().areDeclaredInClassesThat().resideInAPackage(SHELL_PACKAGE)
                    .should().notBeAnnotatedWith(DubboReference.class).allowEmptyShould(true));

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
                .importPackages("io.github.atengk.solid.cloud.auth");
    }

    @Test
    @DisplayName("1. cloud-auth 壳严禁依赖系统实现、持久层/数据源/迁移库、响应式网关组件或暴露 @DubboService")
    void mustNotDependOnSystemImplPersistenceOrGatewayOrExposeDubboService() {
        NO_SYSTEM_IMPL_PERSISTENCE_OR_GATEWAY_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("2. cloud-auth 壳严禁编写业务 @RestController/@Controller/@Service/@Repository 或 *Mapper")
    void mustNotContainBusinessControllersServicesOrMappers() {
        SHELL_PURITY_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("3. cloud-auth 壳严禁使用 @Autowired/@Resource/@DubboReference 字段注入")
    void mustNotUseFieldInjectionOrFieldDubboReference() {
        NO_FIELD_INJECTION_OR_FIELD_DUBBO_REF_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("4. cloud-auth 壳严禁使用 @Value 或 @RefreshScope")
    void mustNotUseValueOrRefreshScope() {
        NO_VALUE_OR_REFRESH_SCOPE_RULE.check(shellClasses);
    }

    @Test
    @DisplayName("守卫自检：系统依赖/持久层/@DubboService、壳纯净性、字段注入与 @Value 反样本必须精确命中")
    void shouldCatchViolationSamplesOnSelfCheck() {
        JavaClasses sqlDepSample = new ClassFileImporter()
                .importClasses(ForbiddenJdbcDependencyBean.class);
        assertThatThrownBy(() -> NO_SYSTEM_IMPL_PERSISTENCE_OR_GATEWAY_RULE.check(sqlDepSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses dubboServiceSample = new ClassFileImporter()
                .importClasses(ForbiddenDubboServiceBean.class);
        assertThatThrownBy(() -> NO_SYSTEM_IMPL_PERSISTENCE_OR_GATEWAY_RULE.check(dubboServiceSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses serviceSample = new ClassFileImporter()
                .importClasses(ForbiddenShellService.class);
        assertThatThrownBy(() -> SHELL_PURITY_RULE.check(serviceSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses mapperSample = new ClassFileImporter()
                .importClasses(ForbiddenShellMapper.class);
        assertThatThrownBy(() -> SHELL_PURITY_RULE.check(mapperSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses fieldDubboRefSample = new ClassFileImporter()
                .importClasses(ForbiddenFieldDubboRefBean.class);
        assertThatThrownBy(() -> NO_FIELD_INJECTION_OR_FIELD_DUBBO_REF_RULE.check(fieldDubboRefSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses fieldAutowiredSample = new ClassFileImporter()
                .importClasses(ForbiddenAutowiredFieldBean.class);
        assertThatThrownBy(() -> NO_FIELD_INJECTION_OR_FIELD_DUBBO_REF_RULE.check(fieldAutowiredSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses fieldResourceSample = new ClassFileImporter()
                .importClasses(ForbiddenResourceFieldBean.class);
        assertThatThrownBy(() -> NO_FIELD_INJECTION_OR_FIELD_DUBBO_REF_RULE.check(fieldResourceSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses valueSample = new ClassFileImporter()
                .importClasses(ForbiddenValueBean.class);
        assertThatThrownBy(() -> NO_VALUE_OR_REFRESH_SCOPE_RULE.check(valueSample))
                .isInstanceOf(AssertionError.class);
    }

    private static final class ForbiddenJdbcDependencyBean {
        @SuppressWarnings("unused")
        private javax.sql.DataSource badDataSource;
    }

    @DubboService
    private static final class ForbiddenDubboServiceBean {
    }

    @Service
    private static final class ForbiddenShellService {
    }

    private interface ForbiddenShellMapper {
    }

    private static final class ForbiddenFieldDubboRefBean {
        @DubboReference
        @SuppressWarnings("unused")
        private String badRef;
    }

    private static final class ForbiddenAutowiredFieldBean {
        @Autowired
        @SuppressWarnings("unused")
        private String badField;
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
}
