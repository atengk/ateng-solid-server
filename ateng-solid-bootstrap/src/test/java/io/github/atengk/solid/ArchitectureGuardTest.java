package io.github.atengk.solid;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.solid.common.spi.open.OpenPlatformScope;
import io.github.atengk.solid.cloud.ArchGuardCloudShellStub;
import io.github.atengk.solid.common.ArchGuardForbiddenCommonToBootstrapSample;
import io.github.atengk.solid.common.ArchGuardForbiddenCommonToCloudSample;
import io.github.atengk.solid.common.ArchGuardValidCommonSample;
import io.github.atengk.solid.ext.sample.ArchGuardExtForbiddenToBootstrapSample;
import io.github.atengk.solid.ext.sample.ArchGuardExtForbiddenToCloudSample;
import io.github.atengk.solid.ext.sample.ArchGuardExtForbiddenUnannotatedController;
import io.github.atengk.solid.ext.sample.ArchGuardExtViolationSamples;
import io.github.atengk.solid.ext.sample.ArchGuardValidExtSample;
import io.github.atengk.solid.ext.taskcenter.ArchGuardValidTaskCenterSample;
import io.github.atengk.solid.security.ArchGuardSecurityViolationSamples;
import io.github.atengk.solid.security.ArchGuardValidSecuritySample;
import io.github.atengk.solid.security.TenantAvailabilityInterceptor;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleNameEndingWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 后端同源双装配架构红线自动化守卫测试，验证模块物理隔离、零字段注入、零 Entity/Result 泄漏、
 * 强类型配置边界、Controller 鉴权全覆盖、DTO/Command 可序列化与非 Web 边界包 Servlet 零依赖。
 *
 * @author Ateng
 * @since 2026-11-19
 */
class ArchitectureGuardTest {

    private static final String RESULT_CLASS_NAME = "io.github.atengk.boot.core.model.Result";
    private static final String REFRESH_SCOPE_ANNOTATION =
            "org.springframework.cloud.context.config.annotation.RefreshScope";
    private static final String SA_CHECK_ANNOTATION_PACKAGE = "cn.dev33.satoken.annotation";
    private static final String SERVLET_PACKAGE_PREFIX = "jakarta.servlet..";
    private static final String TENANT_CONTEXT_HOLDER_CLASS =
            "io.github.atengk.boot.core.context.TenantContextHolder";

    private static final Set<String> HTTP_MAPPING_ANNOTATIONS = Set.of(
            GetMapping.class.getName(),
            PostMapping.class.getName(),
            PutMapping.class.getName(),
            DeleteMapping.class.getName(),
            PatchMapping.class.getName(),
            RequestMapping.class.getName()
    );

    private static final DescribedPredicate<JavaClass> CONTROLLER_TYPE = DescribedPredicate.describe(
            "annotated with @RestController or @Controller",
            javaClass -> javaClass.isAnnotatedWith(RestController.class) || javaClass.isAnnotatedWith(Controller.class)
    );

    private static final DescribedPredicate<JavaClass> MAPPER_TYPE =
            resideInAPackage("io.github.atengk.solid..mapper..")
                    .or(resideInAPackage("io.github.atengk.solid..").and(simpleNameEndingWith("Mapper")));

    private static final DescribedPredicate<JavaClass> BOOTSTRAP_SCOPE =
            resideInAPackage("io.github.atengk.solid")
                    .or(resideInAPackage("io.github.atengk.solid.bootstrap.."))
                    .or(DescribedPredicate.describe("residing in ateng-solid-bootstrap artifact",
                            javaClass -> javaClass.getSource()
                                    .map(source -> source.getUri().toString().replace('\\', '/')
                                            .contains("/ateng-solid-bootstrap/"))
                                    .orElse(false)));

    private static final DescribedPredicate<JavaClass> CONCRETE_DTO_OR_COMMAND = DescribedPredicate.describe(
            "concrete DTO or Command class excluding interfaces, anonymous, synthetic and Lombok Builder classes",
            javaClass -> !javaClass.isInterface()
                    && !javaClass.isAnonymousClass()
                    && !javaClass.getModifiers().contains(JavaModifier.SYNTHETIC)
                    && !javaClass.getSimpleName().endsWith("Builder")
    );

    private static final DescribedPredicate<JavaClass> API_CONTRACT_PACKAGE =
            resideInAnyPackage("io.github.atengk.solid.system.api..", "io.github.atengk.solid.ext..api..");

    private static final DescribedPredicate<JavaClass> SYSTEM_API_DTO_OR_COMMAND_SCOPE =
            resideInAnyPackage(
                    "io.github.atengk.solid.system.api.dto..",
                    "io.github.atengk.solid.system.api.command..",
                    "io.github.atengk.solid.ext..api.dto..",
                    "io.github.atengk.solid.ext..api.command.."
            ).or(API_CONTRACT_PACKAGE
                    .and(simpleNameEndingWith("DTO").or(simpleNameEndingWith("Command"))));

    private static final DescribedPredicate<JavaClass> ALLOWED_SECURITY_INTERCEPTOR =
            resideInAPackage("io.github.atengk.solid..security..")
                    .and(assignableTo(HandlerInterceptor.class));

    private static final DescribedPredicate<JavaClass> NON_WEB_BOUNDARY_PACKAGES =
            resideInAnyPackage(
                    "io.github.atengk.solid..service..",
                    "io.github.atengk.solid..support..",
                    "io.github.atengk.solid..grant..",
                    "io.github.atengk.solid..security.."
            );

    private static final DescribedPredicate<JavaMethod> HTTP_MAPPING_METHOD = DescribedPredicate.describe(
            "annotated with a Spring MVC HTTP mapping annotation",
            method -> hasHttpMappingAnnotation(method.getAnnotations())
    );

    private static final ArchRule BOOTSTRAP_PURITY_RULE = CompositeArchRule
            .of(noClasses().that(BOOTSTRAP_SCOPE).should().beAnnotatedWith(RestController.class).allowEmptyShould(true))
            .and(noClasses().that(BOOTSTRAP_SCOPE).should().beAnnotatedWith(Controller.class).allowEmptyShould(true))
            .and(noClasses().that(BOOTSTRAP_SCOPE).should().haveSimpleNameEndingWith("Mapper").allowEmptyShould(true));

    private static final ArchRule SYSTEM_API_RESULT_RULE = CompositeArchRule
            .of(methods()
                    .that().areDeclaredInClassesThat(API_CONTRACT_PACKAGE)
                    .and().arePublic()
                    .should(forbidTypeInSignature(
                            "不在方法签名或泛型中暴露 Result<T>",
                            involved -> RESULT_CLASS_NAME.equals(involved.getName()),
                            "违反裸契约规范，使用了包装类型"
                    ))
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that(API_CONTRACT_PACKAGE)
                    .should().dependOnClassesThat().haveFullyQualifiedName(RESULT_CLASS_NAME)
                    .allowEmptyShould(true));

    private static final ArchRule NO_VALUE_OR_REFRESH_SCOPE_RULE = CompositeArchRule
            .of(noClasses().should().dependOnClassesThat().haveFullyQualifiedName(Value.class.getName()).allowEmptyShould(true))
            .and(fields().should().notBeAnnotatedWith(Value.class).allowEmptyShould(true))
            .and(methods().should().notBeAnnotatedWith(Value.class).allowEmptyShould(true))
            .and(noClasses().should().dependOnClassesThat().haveFullyQualifiedName(REFRESH_SCOPE_ANNOTATION).allowEmptyShould(true))
            .and(noClasses().should().beAnnotatedWith(REFRESH_SCOPE_ANNOTATION).allowEmptyShould(true));

    private static final ArchRule CONTROLLERS_NO_MAPPER_RULE = noClasses()
            .that(CONTROLLER_TYPE)
            .should().dependOnClassesThat(MAPPER_TYPE)
            .allowEmptyShould(true);

    private static final ArchRule CONTROLLER_HTTP_MAPPINGS_AUTH_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(requireAuthOrAnonymousAnnotation())
            .allowEmptyShould(true);

    private static final ArchRule SYSTEM_API_SERIALIZABLE_RULE = classes()
            .that(SYSTEM_API_DTO_OR_COMMAND_SCOPE.and(CONCRETE_DTO_OR_COMMAND))
            .should().implement(Serializable.class)
            .allowEmptyShould(true);

    private static final ArchRule NON_WEB_BOUNDARIES_NO_SERVLET_RULE = noClasses()
            .that(NON_WEB_BOUNDARY_PACKAGES.and(DescribedPredicate.not(ALLOWED_SECURITY_INTERCEPTOR)))
            .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
            .allowEmptyShould(true);

    private static final ArchRule SHARED_CORE_ISOLATION_RULE = noClasses()
            .that().resideInAnyPackage(
                    "io.github.atengk.solid.common..",
                    "io.github.atengk.solid.system.api..",
                    "io.github.atengk.solid.security..",
                    "io.github.atengk.solid.system..",
                    "io.github.atengk.solid.auth..",
                    "io.github.atengk.solid.ext.."
            )
            .should().dependOnClassesThat(
                    resideInAnyPackage(
                            "org.springframework.cloud..",
                            "org.apache.dubbo..",
                            "io.github.atengk.cloud..",
                            "reactor..",
                            "org.springframework.web.reactive..",
                            "io.github.atengk.solid.cloud.."
                    ).or(BOOTSTRAP_SCOPE)
            )
            .allowEmptyShould(true);

    private static final ArchRule SECURITY_MODULE_ISOLATION_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.security..")
            .should().dependOnClassesThat(
                    (resideInAPackage("io.github.atengk.solid.system..")
                            .and(resideOutsideOfPackage("io.github.atengk.solid.system.api..")))
                            .or(resideInAnyPackage(
                                    "io.github.atengk.solid.auth..",
                                    "com.baomidou..",
                                    "javax.sql..",
                                    "org.springframework.jdbc..",
                                    "jakarta.persistence..",
                                    "org.springframework.data.redis..",
                                    "org.redisson..",
                                    "io.github.atengk.boot.redis.."
                            ))
            )
            .allowEmptyShould(true);

    private static final ArchRule EXTENSION_MODULE_ISOLATION_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.ext..")
            .should().dependOnClassesThat(
                    (resideInAPackage("io.github.atengk.solid.system..")
                            .and(resideOutsideOfPackage("io.github.atengk.solid.system.api..")))
                            .or(resideInAnyPackage(
                                    "io.github.atengk.solid.auth..",
                                    "io.github.atengk.solid.security.."
                            ))
            )
            .allowEmptyShould(true);

    private static final ArchRule OPEN_PLATFORM_PATH_SCOPE_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(requireOpenPlatformScopeOnOpenPaths())
            .allowEmptyShould(true);

    private static final ArchRule PUBLIC_SCREEN_PATH_ANONYMOUS_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(requireAnonymousOnPublicScreenPaths())
            .allowEmptyShould(true);

    private static final ArchRule PUBLIC_PAY_NOTIFY_PATH_ANONYMOUS_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(requireAnonymousOnPublicPayNotifyPaths())
            .allowEmptyShould(true);

    private static final ArchRule PUBLIC_I18N_PATH_ANONYMOUS_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(requireAnonymousOnPublicI18nPaths())
            .allowEmptyShould(true);

    private static final ArchRule PUBLIC_FILE_SHARE_PATH_ANONYMOUS_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(requireAnonymousOnPublicFileSharePaths())
            .allowEmptyShould(true);

    private static final ArchRule COMMON_PAY_SPI_PURE_JAVA_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.common.spi.pay..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.github.atengk.boot.pay..",
                    "org.springframework.web..",
                    "com.baomidou..",
                    "org.apache.dubbo..",
                    SERVLET_PACKAGE_PREFIX
            )
            .allowEmptyShould(true);

    private static final ArchRule COMMON_DOCUMENT_SPI_PURE_JAVA_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.common.spi.document..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.github.atengk.boot.document..",
                    "org.springframework.web..",
                    "com.baomidou..",
                    "org.apache.dubbo..",
                    SERVLET_PACKAGE_PREFIX
            )
            .allowEmptyShould(true);

    private static final ArchRule EXT_DOCUMENT_ISOLATION_AND_SECURITY_RULE = CompositeArchRule
            .of(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.document..")
                    .should().dependOnClassesThat(otherExtensionPackageExcluding("io.github.atengk.solid.ext.document"))
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAnyPackage(
                            "io.github.atengk.solid.ext.document.service..",
                            "io.github.atengk.solid.ext.document.support..",
                            "io.github.atengk.solid.ext.document.engine..",
                            "io.github.atengk.solid.ext.document.scheduler..",
                            "io.github.atengk.solid.ext.document.search..",
                            "io.github.atengk.solid.ext.document.listener..",
                            "io.github.atengk.solid.ext.document.autoconfigure..",
                            "io.github.atengk.solid.ext.document.env..",
                            "io.github.atengk.solid.ext.document.guard.."
                    )
                    .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.document..")
                    .should().dependOnClassesThat().resideInAPackage("org.springframework.expression..")
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.document..")
                    .should().callCodeUnitWhere(JavaCall.Predicates.target(HasName.Predicates.name("useSpringEL")))
                    .allowEmptyShould(true));

    private static final ArchRule COMMON_I18N_SPI_PURE_JAVA_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.common.spi.i18n..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.github.atengk.boot.i18n..",
                    "org.springframework.web..",
                    "com.baomidou..",
                    "org.apache.dubbo..",
                    SERVLET_PACKAGE_PREFIX
            )
            .allowEmptyShould(true);

    private static final ArchRule EXT_I18N_ISOLATION_AND_RUNTIME_PURITY_RULE = CompositeArchRule
            .of(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.i18n..")
                    .should().dependOnClassesThat(otherExtensionPackageExcluding("io.github.atengk.solid.ext.i18n"))
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.i18n.runtime..")
                    .should().dependOnClassesThat(
                            (resideInAPackage("io.github.atengk.solid.system..")
                                    .and(resideOutsideOfPackage("io.github.atengk.solid.system.api..")))
                                    .or(resideInAnyPackage(
                                            "io.github.atengk.solid.auth..",
                                            "io.github.atengk.solid.security..",
                                            "io.github.atengk.solid.cloud..",
                                            "com.baomidou..",
                                            "org.flywaydb..",
                                            "javax.sql..",
                                            "org.springframework.jdbc..",
                                            "jakarta.persistence..",
                                            "org.apache.dubbo.."
                                    ))
                                    .or(BOOTSTRAP_SCOPE)
                    )
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAnyPackage(
                            "io.github.atengk.solid.ext.i18n.service..",
                            "io.github.atengk.solid.ext.i18n.support..",
                            "io.github.atengk.solid.ext.i18n.loader..",
                            "io.github.atengk.solid.ext.i18n.codec..",
                            "io.github.atengk.solid.ext.i18n.autoconfigure..",
                            "io.github.atengk.solid.ext.i18n.env..",
                            "io.github.atengk.solid.ext.i18n.guard.."
                    )
                    .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
                    .allowEmptyShould(true));

    private static final ArchRule COMMON_AI_SPI_PURE_JAVA_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.common.spi.ai..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.github.atengk.boot.ai..",
                    "io.github.atengk.boot.milvus..",
                    "org.springframework.web..",
                    "com.baomidou..",
                    "org.apache.dubbo..",
                    SERVLET_PACKAGE_PREFIX
            )
            .allowEmptyShould(true);

    private static final ArchRule EXT_AI_NO_ANONYMOUS_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(forbidAnonymousOnExtAiPaths())
            .allowEmptyShould(true);

    private static final ArchRule EXT_AI_ISOLATION_AND_SECURITY_RULE = CompositeArchRule
            .of(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.ai..")
                    .should().dependOnClassesThat(otherExtensionPackageExcluding("io.github.atengk.solid.ext.ai"))
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAnyPackage(
                            "io.github.atengk.solid.ext.ai.service..",
                            "io.github.atengk.solid.ext.ai.support..",
                            "io.github.atengk.solid.ext.ai.engine..",
                            "io.github.atengk.solid.ext.ai.rag..",
                            "io.github.atengk.solid.ext.ai.quota..",
                            "io.github.atengk.solid.ext.ai.audit..",
                            "io.github.atengk.solid.ext.ai.scheduler..",
                            "io.github.atengk.solid.ext.ai.listener..",
                            "io.github.atengk.solid.ext.ai.autoconfigure..",
                            "io.github.atengk.solid.ext.ai.env..",
                            "io.github.atengk.solid.ext.ai.guard.."
                    )
                    .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAnyPackage(
                            "io.github.atengk.solid.ext.ai.service..",
                            "io.github.atengk.solid.ext.ai.support..",
                            "io.github.atengk.solid.ext.ai.engine..",
                            "io.github.atengk.solid.ext.ai.rag..",
                            "io.github.atengk.solid.ext.ai.quota..",
                            "io.github.atengk.solid.ext.ai.audit..",
                            "io.github.atengk.solid.ext.ai.scheduler..",
                            "io.github.atengk.solid.ext.ai.listener..",
                            "io.github.atengk.solid.ext.ai.autoconfigure..",
                            "io.github.atengk.solid.ext.ai.env..",
                            "io.github.atengk.solid.ext.ai.guard.."
                    )
                    .should().dependOnClassesThat()
                    .haveNameMatching("cn\\.dev33\\.satoken\\.stp\\.StpUtil|io\\.github\\.atengk\\.boot\\.satoken\\.util\\.LoginHelper")
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.ai..")
                    .should().beAnnotatedWith(Anonymous.class)
                    .allowEmptyShould(true))
            .and(methods()
                    .that().areDeclaredInClassesThat().resideInAPackage("io.github.atengk.solid.ext.ai..")
                    .should().notBeAnnotatedWith(Anonymous.class)
                    .allowEmptyShould(true));

    private static final ArchRule COMMON_MEMBER_SPI_PURE_JAVA_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.common.spi.member..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.github.atengk.boot.wechat..",
                    "io.github.atengk.boot.social..",
                    "org.springframework.web..",
                    "com.baomidou..",
                    "org.apache.dubbo..",
                    SERVLET_PACKAGE_PREFIX
            )
            .allowEmptyShould(true);

    private static final ArchRule COMMON_SEARCH_SPI_PURE_JAVA_RULE = CompositeArchRule
            .of(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.common.spi.search..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "org.springframework.web..",
                            "com.baomidou..",
                            "org.apache.dubbo..",
                            SERVLET_PACKAGE_PREFIX,
                            "io.github.atengk.solid.ext..",
                            "io.github.atengk.solid.system..",
                            "io.github.atengk.solid.auth..",
                            "io.github.atengk.solid.security.."
                    )
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.common.spi.search..")
                    .should().implement(io.github.atengk.boot.core.enums.IBaseEnum.class)
                    .allowEmptyShould(true));

    private static final ArchRule EXT_MEMBER_API_PURE_JAVA_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.ext.member.api..")
            .should().dependOnClassesThat(
                    resideInAnyPackage(
                            "org.springframework.web..",
                            "com.baomidou..",
                            "org.springframework.data.redis..",
                            "org.flywaydb..",
                            "javax.sql..",
                            "org.springframework.jdbc..",
                            "jakarta.persistence..",
                            "org.apache.dubbo..",
                            SERVLET_PACKAGE_PREFIX,
                            "io.github.atengk.boot.wechat..",
                            "io.github.atengk.boot.social.."
                    ).or(otherExtensionPackageExcluding("io.github.atengk.solid.ext.member"))
            )
            .allowEmptyShould(true);

    private static final ArchRule EXT_MEMBER_ISOLATION_AND_SLICE_RULE = CompositeArchRule
            .of(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.member..")
                    .should().dependOnClassesThat(otherExtensionPackageExcluding("io.github.atengk.solid.ext.member"))
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.member.auth..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.baomidou..",
                            "org.flywaydb..",
                            "javax.sql..",
                            "org.springframework.jdbc..",
                            "jakarta.persistence..",
                            "io.github.atengk.boot.wechat..",
                            "io.github.atengk.boot.social..",
                            "io.github.atengk.solid.ext.member.storage.."
                    )
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAnyPackage(
                            "io.github.atengk.solid.ext.member.storage.service..",
                            "io.github.atengk.solid.ext.member.storage.support..",
                            "io.github.atengk.solid.ext.member.storage.guard..",
                            "io.github.atengk.solid.ext.member.storage.provider..",
                            "io.github.atengk.solid.ext.member.storage.autoconfigure..",
                            "io.github.atengk.solid.ext.member.storage.env.."
                    )
                    .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
                    .allowEmptyShould(true));

    private static final ArchRule EXT_MEMBER_PATH_AUTH_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(enforceExtMemberPathAuth())
            .allowEmptyShould(true);

    private static final ArchRule EXT_MALL_CROSS_EXTENSION_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.ext.mall..")
            .should().dependOnClassesThat(otherExtensionPackageExcluding(
                    "io.github.atengk.solid.ext.mall",
                    "io.github.atengk.solid.ext.member.api"
            ))
            .allowEmptyShould(true);

    private static final ArchRule EXT_MALL_NO_SERVLET_RULE = noClasses()
            .that().resideInAnyPackage(
                    "io.github.atengk.solid.ext.mall.service..",
                    "io.github.atengk.solid.ext.mall.support..",
                    "io.github.atengk.solid.ext.mall.scheduler..",
                    "io.github.atengk.solid.ext.mall.listener..",
                    "io.github.atengk.solid.ext.mall.guard..",
                    "io.github.atengk.solid.ext.mall.autoconfigure..",
                    "io.github.atengk.solid.ext.mall.env.."
            )
            .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
            .allowEmptyShould(true);

    private static final ArchRule EXT_MALL_PATH_AUTH_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(enforceExtMallPathAuth())
            .allowEmptyShould(true);

    private static final ArchRule EXT_DESKTOP_AND_WORKSPACE_ISOLATION_RULE = CompositeArchRule
            .of(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.desktop..")
                    .should().dependOnClassesThat(otherExtensionPackageExcluding("io.github.atengk.solid.ext.desktop"))
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAPackage("io.github.atengk.solid.ext.workspace..")
                    .should().dependOnClassesThat(otherExtensionPackageExcluding("io.github.atengk.solid.ext.workspace"))
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that().resideInAnyPackage(
                            "io.github.atengk.solid.ext.desktop.autoconfigure..",
                            "io.github.atengk.solid.ext.desktop.entity..",
                            "io.github.atengk.solid.ext.desktop.enums..",
                            "io.github.atengk.solid.ext.desktop.guard..",
                            "io.github.atengk.solid.ext.desktop.listener..",
                            "io.github.atengk.solid.ext.desktop.mapper..",
                            "io.github.atengk.solid.ext.desktop.properties..",
                            "io.github.atengk.solid.ext.desktop.request..",
                            "io.github.atengk.solid.ext.desktop.result..",
                            "io.github.atengk.solid.ext.desktop.service..",
                            "io.github.atengk.solid.ext.desktop.support..",
                            "io.github.atengk.solid.ext.desktop.vo..",
                            "io.github.atengk.solid.ext.workspace.autoconfigure..",
                            "io.github.atengk.solid.ext.workspace.entity..",
                            "io.github.atengk.solid.ext.workspace.enums..",
                            "io.github.atengk.solid.ext.workspace.listener..",
                            "io.github.atengk.solid.ext.workspace.mapper..",
                            "io.github.atengk.solid.ext.workspace.properties..",
                            "io.github.atengk.solid.ext.workspace.request..",
                            "io.github.atengk.solid.ext.workspace.result..",
                            "io.github.atengk.solid.ext.workspace.search..",
                            "io.github.atengk.solid.ext.workspace.service..",
                            "io.github.atengk.solid.ext.workspace.support..",
                            "io.github.atengk.solid.ext.workspace.vo.."
                    )
                    .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
                    .allowEmptyShould(true));

    private static final ArchRule PUBLIC_DESKTOP_PATH_ANONYMOUS_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(requireMethodAnonymousOnPublicDesktopPaths())
            .allowEmptyShould(true);

    private static final ArchRule ADMIN_DESKTOP_AND_WORKSPACE_NO_ANONYMOUS_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(forbidAnonymousOnAdminDesktopAndWorkspacePaths())
            .allowEmptyShould(true);

    private static final ArchRule EXT_PORTAL_CROSS_EXTENSION_ISOLATION_RULE = noClasses()
            .that().resideInAPackage("io.github.atengk.solid.ext.portal..")
            .should().dependOnClassesThat(otherExtensionPackageExcluding("io.github.atengk.solid.ext.portal"))
            .allowEmptyShould(true);

    private static final ArchRule EXT_PORTAL_CORE_NO_SERVLET_RULE = noClasses()
            .that().resideInAnyPackage(
                    "io.github.atengk.solid.ext.portal.autoconfigure..",
                    "io.github.atengk.solid.ext.portal.cache..",
                    "io.github.atengk.solid.ext.portal.entity..",
                    "io.github.atengk.solid.ext.portal.enums..",
                    "io.github.atengk.solid.ext.portal.excel..",
                    "io.github.atengk.solid.ext.portal.guard..",
                    "io.github.atengk.solid.ext.portal.job..",
                    "io.github.atengk.solid.ext.portal.mapper..",
                    "io.github.atengk.solid.ext.portal.properties..",
                    "io.github.atengk.solid.ext.portal.request..",
                    "io.github.atengk.solid.ext.portal.search..",
                    "io.github.atengk.solid.ext.portal.service..",
                    "io.github.atengk.solid.ext.portal.support..",
                    "io.github.atengk.solid.ext.portal.vo.."
            )
            .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
            .allowEmptyShould(true);

    private static final ArchRule EXT_PORTAL_PATH_AUTH_RULE = methods()
            .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
            .and(HTTP_MAPPING_METHOD)
            .should(enforceExtPortalPathAuth())
            .allowEmptyShould(true);

    private static final ArchRule EXT_PORTAL_PUBLIC_SERVICE_NO_DIRECT_TENANT_READ_RULE = classes()
            .that().resideInAPackage("io.github.atengk.solid.ext.portal.service..")
            .and(DescribedPredicate.describe(
                    "PortalPublic* 公开读取或留资服务类",
                    javaClass -> javaClass.getSimpleName().startsWith("PortalPublic")
                            || javaClass.getName().contains(".PortalPublic")
            ))
            .should(forbidDirectInboundTenantContextRead())
            .allowEmptyShould(true);

    private static final DescribedPredicate<JavaClass> EXT_JOB_SCOPE =
            resideInAPackage("io.github.atengk.solid.ext.job..")
                    .and(resideOutsideOfPackage("io.github.atengk.solid.ext.job.local.."));

    private static final ArchRule EXT_JOB_ISOLATION_AND_ZERO_DB_RULE = CompositeArchRule
            .of(noClasses()
                    .that(EXT_JOB_SCOPE)
                    .should().dependOnClassesThat(
                            otherExtensionPackageExcluding("io.github.atengk.solid.ext.job")
                                    .or(resideInAPackage("io.github.atengk.solid.ext.job.local.."))
                    )
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that(EXT_JOB_SCOPE)
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.baomidou..",
                            "javax.sql..",
                            "org.springframework.jdbc..",
                            "jakarta.persistence..",
                            "io.github.atengk.boot.mybatisplus..",
                            "io.github.atengk.job.storage..",
                            "io.github.atengk.job.server.."
                    )
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that(EXT_JOB_SCOPE.and(resideOutsideOfPackage("io.github.atengk.solid.ext.job.controller..")))
                    .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
                    .allowEmptyShould(true));

    private static JavaClasses importedClasses;

    @BeforeAll
    static void setUp() {
        importedClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("io.github.atengk.solid");
    }

    @Test
    @DisplayName("1. auth 模块禁止依赖 system 除 system.api 外的全部实现包与 security 护栏模块")
    void authMustNotDependOnSystemImplementation() {
        noClasses()
                .that().resideInAPackage("io.github.atengk.solid.auth..")
                .should().dependOnClassesThat(
                        (resideInAPackage("io.github.atengk.solid.system..")
                                .and(resideOutsideOfPackage("io.github.atengk.solid.system.api..")))
                                .or(resideInAPackage("io.github.atengk.solid.security.."))
                )
                .allowEmptyShould(true)
                .check(importedClasses);
    }

    @Test
    @DisplayName("2. system-api 与 ext..api 纯契约层禁止引入 Web、ORM、Redis、Feign 或 Dubbo 框架依赖")
    void systemApiMustRemainFrameworkPure() {
        noClasses()
                .that(API_CONTRACT_PACKAGE)
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework.web..",
                        "com.baomidou..",
                        "org.springframework.data.redis..",
                        "org.springframework.cloud.openfeign..",
                        "org.apache.dubbo..",
                        SERVLET_PACKAGE_PREFIX
                )
                .allowEmptyShould(true)
                .check(importedClasses);
    }

    @Test
    @DisplayName("3. 全局业务源码禁止使用 @Autowired / @Resource 字段注入（强制构造器注入）")
    void noFieldInjectionAllowed() {
        CompositeArchRule
                .of(fields().should().notBeAnnotatedWith(Autowired.class).allowEmptyShould(true))
                .and(fields().should().notBeAnnotatedWith(Resource.class).allowEmptyShould(true))
                .check(importedClasses);
    }

    @Test
    @DisplayName("4. Controller 公开方法禁止返回或接收持久层 Entity（含泛型嵌套参数与返回值）")
    void controllersMustNotLeakEntities() {
        methods()
                .that().areDeclaredInClassesThat(CONTROLLER_TYPE)
                .and().arePublic()
                .should(forbidTypeInSignature(
                        "不在参数或返回值（含泛型）中暴露 entity 包类",
                        involved -> involved.getPackageName().contains(".entity"),
                        "泄漏了持久层实体"
                ))
                .allowEmptyShould(true)
                .check(importedClasses);
    }

    @Test
    @DisplayName("5. bootstrap 启动装配包禁止承载业务 Controller 或持久层 Mapper")
    void bootstrapMustNotContainBusinessControllersOrMappers() {
        BOOTSTRAP_PURITY_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("6. Service 层禁止依赖 jakarta.servlet HTTP 容器类型")
    void serviceMustNotDependOnServlet() {
        noClasses()
                .that().resideInAPackage("io.github.atengk.solid..service..")
                .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
                .allowEmptyShould(true)
                .check(importedClasses);
    }

    @Test
    @DisplayName("7. Mapper 持久层禁止反向依赖 Controller 或 Service 层")
    void mapperMustNotDependOnControllerOrService() {
        noClasses()
                .that(MAPPER_TYPE)
                .should().dependOnClassesThat().resideInAnyPackage(
                        "io.github.atengk.solid..controller..",
                        "io.github.atengk.solid..service.."
                )
                .allowEmptyShould(true)
                .check(importedClasses);
    }

    @Test
    @DisplayName("8. system-api 与 ext..api 契约接口及 DTO 严禁使用或返回 Result<T> 包装类型")
    void systemApiMustNotExposeResultWrapper() {
        SYSTEM_API_RESULT_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("9. 全局业务源码禁止使用 @Value 与 @RefreshScope（统一收口为 @ConfigurationProperties）")
    void noValueOrRefreshScopeAllowed() {
        NO_VALUE_OR_REFRESH_SCOPE_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("10. system 模块严禁反向依赖 auth 与 security 模块")
    void systemMustNotDependOnAuth() {
        noClasses()
                .that().resideInAPackage("io.github.atengk.solid.system..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "io.github.atengk.solid.auth..",
                        "io.github.atengk.solid.security.."
                )
                .allowEmptyShould(true)
                .check(importedClasses);
    }

    @Test
    @DisplayName("11. common 模块严禁反向依赖 system、auth、security、bootstrap 或 cloud 上层模块")
    void commonMustNotDependOnUpstreamModules() {
        noClasses()
                .that().resideInAPackage("io.github.atengk.solid.common..")
                .should().dependOnClassesThat(
                        resideInAnyPackage(
                                "io.github.atengk.solid.system..",
                                "io.github.atengk.solid.auth..",
                                "io.github.atengk.solid.security..",
                                "io.github.atengk.solid.cloud.."
                        ).or(BOOTSTRAP_SCOPE)
                )
                .allowEmptyShould(true)
                .check(importedClasses);
    }

    @Test
    @DisplayName("12. Controller 严禁越级注入或直接调用持久层 *Mapper")
    void controllersMustNotDependOnMappers() {
        CONTROLLERS_NO_MAPPER_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("13. Controller 对外 HTTP 映射方法必须在类或方法上显式标注 @SaCheck* 或 @Anonymous")
    void controllerHttpMappingsMustDeclareExplicitAuthOrAnonymous() {
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("14. system-api 与 ext..api 全部 DTO 与 Command 类必须实现 Serializable（排除 Lombok Builder）")
    void systemApiDtosAndCommandsMustImplementSerializable() {
        assertThat(importedClasses.stream().filter(SYSTEM_API_DTO_OR_COMMAND_SCOPE.and(CONCRETE_DTO_OR_COMMAND)))
                .hasSizeGreaterThanOrEqualTo(10);
        SYSTEM_API_SERIALIZABLE_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("15. service / support / grant 与非 HandlerInterceptor 的 security 类严禁依赖 jakarta.servlet")
    void nonWebBoundaryPackagesMustNotDependOnServlet() {
        NON_WEB_BOUNDARIES_NO_SERVLET_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("16. 共享业务与安全核严禁引入 Cloud、Dubbo、Reactive 或任何启动壳依赖")
    void sharedCoreMustRemainCloudAndShellAgnostic() {
        SHARED_CORE_ISOLATION_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("17. security 共享护栏模块严禁依赖 system 实现、auth、持久层或 Redis")
    void securityModuleMustRemainStatelessAndPersistenceFree() {
        SECURITY_MODULE_ISOLATION_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("18. ext 扩展包严禁反向依赖 system 实现、auth 与 security 模块")
    void extensionModulesMustRemainIsolatedFromCoreImplementations() {
        EXTENSION_MODULE_ISOLATION_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("19. 所有映射到 /open/** 路径的控制器方法必须在类或方法上显式标注 @OpenPlatformScope")
    void openPlatformControllersMustDeclareExplicitScope() {
        OPEN_PLATFORM_PATH_SCOPE_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("20. 所有映射到 /public/ext/screen/** 路径的控制器方法必须在类或方法上显式标注 @Anonymous")
    void publicScreenControllersMustDeclareAnonymous() {
        PUBLIC_SCREEN_PATH_ANONYMOUS_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("23. 所有映射到 /public/ext/pay/notify/** 路径的控制器方法必须在类或方法上显式标注 @Anonymous")
    void publicPayNotifyControllersMustDeclareAnonymous() {
        PUBLIC_PAY_NOTIFY_PATH_ANONYMOUS_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("24. common 支付网关口 SPI 必须保持纯 Java（严禁依赖 ateng-boot-pay、Web、ORM、Dubbo 或 Servlet）")
    void commonPaySpiMustRemainPureJava() {
        COMMON_PAY_SPI_PURE_JAVA_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("25. common 文档服务口 SPI 必须保持纯 Java（严禁依赖 ateng-boot-document、Web、ORM、Dubbo 或 Servlet）")
    void commonDocumentSpiMustRemainPureJava() {
        COMMON_DOCUMENT_SPI_PURE_JAVA_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("26. ext-document 扩展必须保持跨扩展独立、核心包零 Servlet 且严禁使用 SpringEL")
    void extDocumentMustRemainIndependentNoServletInCoreAndForbidSpringEl() {
        EXT_DOCUMENT_ISOLATION_AND_SECURITY_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("27. 所有映射到 /public/ext/i18n/** 路径的控制器方法必须在类或方法上显式标注 @Anonymous")
    void publicI18nControllersMustDeclareAnonymous() {
        PUBLIC_I18N_PATH_ANONYMOUS_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("28. common 动态翻译口 SPI 必须保持纯 Java（严禁依赖 ateng-boot-i18n、Web、ORM、Dubbo 或 Servlet）")
    void commonI18nSpiMustRemainPureJava() {
        COMMON_I18N_SPI_PURE_JAVA_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("29. ext-i18n 必须跨扩展独立、核心包零 Servlet 且 ext-i18n-runtime 严禁依赖内核实现、壳模块与持久层")
    void extI18nMustRemainIsolatedAndRuntimePure() {
        EXT_I18N_ISOLATION_AND_RUNTIME_PURITY_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("30. common AI 服务口 SPI 必须保持纯 Java（严禁依赖 ateng-boot-ai/milvus、Web、ORM、Dubbo 或 Servlet）")
    void commonAiSpiMustRemainPureJava() {
        COMMON_AI_SPI_PURE_JAVA_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("31. 全部映射到 /admin/ext/ai/** 路径的控制器严禁标注 @Anonymous")
    void extAiControllersMustForbidAnonymous() {
        EXT_AI_NO_ANONYMOUS_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("32. ext-ai 扩展必须保持跨扩展独立、核心包零 Servlet 与零 StpUtil/LoginHelper 且严禁使用 @Anonymous")
    void extAiMustRemainIsolatedAndCoreNoServletOrSession() {
        EXT_AI_ISOLATION_AND_SECURITY_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("33. common 会员注销 SPI 与 ext-member-api 必须保持纯 Java（零 Web/ORM/Redis/Flyway/JDBC/Dubbo/Servlet/wechat-mp/social 及其他扩展依赖）")
    void extMemberApiMustRemainPureJava() {
        COMMON_MEMBER_SPI_PURE_JAVA_RULE.check(importedClasses);
        EXT_MEMBER_API_PURE_JAVA_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("34. ext-member 必须跨扩展独立、auth 切片零 DB/wechat-mp/storage 且 storage 核心包零 Servlet")
    void extMemberMustRespectSliceIsolationBoundaries() {
        EXT_MEMBER_ISOLATION_AND_SLICE_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("35. /app/member/** 与 /admin/ext/member/** 严禁标注 @Anonymous，/app/auth/** 须显式标注 @Anonymous 或 @SaCheckLogin")
    void extMemberControllersMustEnforcePathAuthAnnotations() {
        EXT_MEMBER_PATH_AUTH_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("36. ext-mall 跨扩展严禁耦合其他扩展（唯一白名单放行 ext.member.api）")
    void extMallMustRespectCrossExtensionWhitelist() {
        EXT_MALL_CROSS_EXTENSION_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("37. ext-mall 非 Web 核心包严禁依赖 jakarta.servlet")
    void extMallCorePackagesMustNotDependOnServlet() {
        EXT_MALL_NO_SERVLET_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("38. /app/mall/public/** 须方法级 @Anonymous，/app/mall/** 须 @SaCheckLogin(app) 且禁标 @Anonymous，/admin/ext/mall/** 须 @SaCheckPermission 且禁标 @Anonymous")
    void extMallControllersMustEnforcePathAuthAnnotations() {
        EXT_MALL_PATH_AUTH_RULE.check(importedClasses);

        JavaClasses forbiddenPublicClassAnon = new ClassFileImporter()
                .importClasses(ForbiddenMallPublicClassLevelAnonymousController.class);
        assertThatThrownBy(() -> EXT_MALL_PATH_AUTH_RULE.check(forbiddenPublicClassAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenAppAnon = new ClassFileImporter()
                .importClasses(ForbiddenMallAppAnonymousController.class);
        assertThatThrownBy(() -> EXT_MALL_PATH_AUTH_RULE.check(forbiddenAppAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses validPublicMethodAnon = new ClassFileImporter()
                .importClasses(ValidMallPublicMethodAnonymousController.class);
        EXT_MALL_PATH_AUTH_RULE.check(validPublicMethodAnon);

        JavaClasses validAppLogin = new ClassFileImporter()
                .importClasses(ValidMallAppProtectedController.class);
        EXT_MALL_PATH_AUTH_RULE.check(validAppLogin);

        JavaClasses validAdminPerm = new ClassFileImporter()
                .importClasses(ValidMallAdminController.class);
        EXT_MALL_PATH_AUTH_RULE.check(validAdminPerm);
    }

    @Test
    @DisplayName("39. common 全局聚合检索 SPI 必须保持纯 Java（零 Web/ORM/Dubbo/Servlet/业务模块依赖且不实现 IBaseEnum）")
    void commonSearchSpiMustRemainPureJava() {
        COMMON_SEARCH_SPI_PURE_JAVA_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("40. 所有映射到 /public/ext/file/share/** 路径的公开文件外链控制器方法必须在类或方法上显式标注 @Anonymous")
    void publicFileShareControllersMustDeclareAnonymous() {
        PUBLIC_FILE_SHARE_PATH_ANONYMOUS_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("41. ext-desktop 与 ext-workspace 必须跨扩展零编译耦合且非 Web 核心包严禁依赖 jakarta.servlet")
    void extDesktopAndWorkspaceMustStayIsolatedAndCoreNoServlet() {
        EXT_DESKTOP_AND_WORKSPACE_ISOLATION_RULE.check(importedClasses);

        // 正负单点样本自检：防止跨扩展谓词与 Servlet 谓词逻辑空洞
        ArchRule desktopCrossExtFixtureRule = noClasses()
                .should().dependOnClassesThat(otherExtensionPackageExcluding("io.github.atengk.solid.ext.desktop"));
        JavaClasses crossExtLeakSample = new ClassFileImporter().importClasses(ForbiddenCrossExtensionCaller.class);
        assertThatThrownBy(() -> desktopCrossExtFixtureRule.check(crossExtLeakSample))
                .isInstanceOf(AssertionError.class);

        ArchRule coreNoServletFixtureRule = noClasses()
                .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX);
        JavaClasses servletLeakSample = new ClassFileImporter().importClasses(ForbiddenNonInterceptorServletUser.class);
        assertThatThrownBy(() -> coreNoServletFixtureRule.check(servletLeakSample))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    @DisplayName("42. 所有映射到 /public/ext/desktop/** 路径的控制器方法必须显式标注方法级 @Anonymous")
    void publicDesktopControllersMustDeclareMethodAnonymous() {
        PUBLIC_DESKTOP_PATH_ANONYMOUS_RULE.check(importedClasses);

        JavaClasses forbiddenNoMethodAnon = new ClassFileImporter()
                .importClasses(ForbiddenPublicDesktopWithoutMethodAnonymousController.class);
        assertThatThrownBy(() -> PUBLIC_DESKTOP_PATH_ANONYMOUS_RULE.check(forbiddenNoMethodAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses validMethodAnon = new ClassFileImporter()
                .importClasses(ValidPublicDesktopMethodAnonymousController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validMethodAnon);
        PUBLIC_DESKTOP_PATH_ANONYMOUS_RULE.check(validMethodAnon);
    }

    @Test
    @DisplayName("43. 所有映射到 /admin/ext/desktop/** 与 /admin/ext/workspace/** 路径的控制器严禁标注 @Anonymous")
    void adminDesktopAndWorkspaceControllersMustForbidAnonymous() {
        ADMIN_DESKTOP_AND_WORKSPACE_NO_ANONYMOUS_RULE.check(importedClasses);

        JavaClasses forbiddenDesktopAnon = new ClassFileImporter()
                .importClasses(ForbiddenAdminDesktopAnonymousController.class);
        assertThatThrownBy(() -> ADMIN_DESKTOP_AND_WORKSPACE_NO_ANONYMOUS_RULE.check(forbiddenDesktopAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenWorkspaceAnon = new ClassFileImporter()
                .importClasses(ForbiddenAdminWorkspaceAnonymousController.class);
        assertThatThrownBy(() -> ADMIN_DESKTOP_AND_WORKSPACE_NO_ANONYMOUS_RULE.check(forbiddenWorkspaceAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses validAdminSamples = new ClassFileImporter()
                .importClasses(ValidAdminDesktopController.class, ValidAdminWorkspaceController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validAdminSamples);
        ADMIN_DESKTOP_AND_WORKSPACE_NO_ANONYMOUS_RULE.check(validAdminSamples);
    }

    @Test
    @DisplayName("44. ext-portal 扩展包必须与其他官方 ext-* 扩展模块物理零依赖")
    void extPortalMustNotDependOnOtherExtensions() {
        EXT_PORTAL_CROSS_EXTENSION_ISOLATION_RULE.check(importedClasses);

        ArchRule portalCrossExtFixtureRule = noClasses()
                .should().dependOnClassesThat(otherExtensionPackageExcluding("io.github.atengk.solid.ext.portal"));
        JavaClasses forbiddenSample = new ClassFileImporter().importClasses(ForbiddenCrossExtensionCaller.class);
        assertThatThrownBy(() -> portalCrossExtFixtureRule.check(forbiddenSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validSample = new ClassFileImporter().importClasses(ValidExtPortalInternalHelper.class);
        portalCrossExtFixtureRule.check(validSample);
    }

    @Test
    @DisplayName("45. ext-portal 非 Web 边界核心包严禁依赖 jakarta.servlet")
    void extPortalCorePackagesMustNotDependOnServlet() {
        EXT_PORTAL_CORE_NO_SERVLET_RULE.check(importedClasses);

        ArchRule coreNoServletFixtureRule = noClasses()
                .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX);
        JavaClasses forbiddenSample = new ClassFileImporter().importClasses(ForbiddenNonInterceptorServletUser.class);
        assertThatThrownBy(() -> coreNoServletFixtureRule.check(forbiddenSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validSample = new ClassFileImporter().importClasses(ValidExtPortalInternalHelper.class);
        coreNoServletFixtureRule.check(validSample);
    }

    @Test
    @DisplayName("46. 所有映射到 /portal/** 的控制器方法必须显式方法级 @Anonymous，且 /admin/ext/portal/** 类与方法严禁 @Anonymous")
    void extPortalControllersMustEnforcePublicMethodAnonymousAndAdminNoAnonymous() {
        EXT_PORTAL_PATH_AUTH_RULE.check(importedClasses);

        JavaClasses forbiddenPublicClassOnlyAnon = new ClassFileImporter()
                .importClasses(ForbiddenPortalPublicWithoutMethodAnonymousController.class);
        assertThatThrownBy(() -> EXT_PORTAL_PATH_AUTH_RULE.check(forbiddenPublicClassOnlyAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenAdminMethodAnon = new ClassFileImporter()
                .importClasses(ForbiddenPortalAdminMethodAnonymousController.class);
        assertThatThrownBy(() -> EXT_PORTAL_PATH_AUTH_RULE.check(forbiddenAdminMethodAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenAdminClassAnon = new ClassFileImporter()
                .importClasses(ForbiddenPortalAdminClassAnonymousController.class);
        assertThatThrownBy(() -> EXT_PORTAL_PATH_AUTH_RULE.check(forbiddenAdminClassAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses validSamples = new ClassFileImporter()
                .importClasses(ValidPortalPublicMethodAnonymousController.class, ValidPortalAdminController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validSamples);
        EXT_PORTAL_PATH_AUTH_RULE.check(validSamples);
    }

    @Test
    @DisplayName("47. ext-portal 公开读取与留资服务严禁直接裸调用入站 TenantContextHolder 读取方法")
    void extPortalPublicServicesMustNotDirectlyReadInboundTenantContext() {
        EXT_PORTAL_PUBLIC_SERVICE_NO_DIRECT_TENANT_READ_RULE.check(importedClasses);

        ArchRule directTenantReadFixtureRule = classes()
                .should(forbidDirectInboundTenantContextRead());
        JavaClasses forbiddenSample = new ClassFileImporter()
                .importClasses(ForbiddenPortalPublicDirectTenantReadService.class);
        assertThatThrownBy(() -> directTenantReadFixtureRule.check(forbiddenSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validSample = new ClassFileImporter()
                .importClasses(ValidPortalPublicRunWithTenantService.class);
        directTenantReadFixtureRule.check(validSample);
    }

    @Test
    @DisplayName("48. ext-job 扩展必须零业务表/零 ORM/零横向扩展耦合，且非 controller 包零 jakarta.servlet 依赖")
    void extJobMustRemainZeroDbAndIsolated() {
        EXT_JOB_ISOLATION_AND_ZERO_DB_RULE.check(importedClasses);
    }

    @Test
    @DisplayName("守卫自检：规则 5、9、12~18 对正负单点样本必须精确触发或放行（防逻辑空洞与假阳性）")
    void shouldCatchSingleViolationSamplesOnSelfCheck() {
        JavaClasses bootstrapControllerSample = new ClassFileImporter().importClasses(ForbiddenBootstrapController.class);
        assertThatThrownBy(() -> BOOTSTRAP_PURITY_RULE.check(bootstrapControllerSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses bootstrapMapperSample = new ClassFileImporter().importClasses(ForbiddenBootstrapMapper.class);
        assertThatThrownBy(() -> BOOTSTRAP_PURITY_RULE.check(bootstrapMapperSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses valueFieldSample = new ClassFileImporter().importClasses(ForbiddenValueFieldBean.class);
        assertThatThrownBy(() -> NO_VALUE_OR_REFRESH_SCOPE_RULE.check(valueFieldSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses controllerWithMapperSample = new ClassFileImporter()
                .importClasses(ForbiddenControllerWithMapper.class, ForbiddenBootstrapMapper.class);
        assertThatThrownBy(() -> CONTROLLERS_NO_MAPPER_RULE.check(controllerWithMapperSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses unannotatedMappingSample = new ClassFileImporter()
                .importClasses(ForbiddenUnannotatedMappingController.class);
        assertThatThrownBy(() -> CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(unannotatedMappingSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validAuthMappingSamples = new ClassFileImporter()
                .importClasses(ValidClassAnnotatedController.class, ValidMethodAnnotatedController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validAuthMappingSamples);

        ArchRule dtoSerializableSelfCheckRule = classes()
                .that(CONCRETE_DTO_OR_COMMAND)
                .should().implement(Serializable.class)
                .allowEmptyShould(true);
        JavaClasses unserializableDtoSample = new ClassFileImporter().importClasses(ForbiddenUnserializableDTO.class);
        assertThatThrownBy(() -> dtoSerializableSelfCheckRule.check(unserializableDtoSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validSerializableAndBuilderSample = new ClassFileImporter()
                .importClasses(ValidSerializableRecordDTO.class, IgnoredNonSerializableDTOBuilder.class);
        dtoSerializableSelfCheckRule.check(validSerializableAndBuilderSample);

        assertThat(ALLOWED_SECURITY_INTERCEPTOR.test(
                importedClasses.get(TenantAvailabilityInterceptor.class)
        )).isTrue();

        ArchRule servletInterceptorSelfCheckRule = noClasses()
                .that(DescribedPredicate.not(assignableTo(HandlerInterceptor.class)))
                .should().dependOnClassesThat().resideInAPackage(SERVLET_PACKAGE_PREFIX)
                .allowEmptyShould(true);
        JavaClasses forbiddenNonInterceptorServletSample = new ClassFileImporter()
                .importClasses(ForbiddenNonInterceptorServletUser.class);
        assertThatThrownBy(() -> servletInterceptorSelfCheckRule.check(forbiddenNonInterceptorServletSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validInterceptorServletSample = new ClassFileImporter()
                .importClasses(ValidHandlerInterceptorServletUser.class);
        servletInterceptorSelfCheckRule.check(validInterceptorServletSample);

        // 规则 16 正反单点样本（独立顶层类，避免 NestHost 引起 BOOTSTRAP_SCOPE 假阳性）
        JavaClasses validCommonSample = new ClassFileImporter()
                .importClasses(ArchGuardValidCommonSample.class, io.github.atengk.solid.common.constant.SolidConstants.class);
        SHARED_CORE_ISOLATION_RULE.check(validCommonSample);

        JavaClasses forbiddenCommonToCloudSample = new ClassFileImporter()
                .importClasses(ArchGuardForbiddenCommonToCloudSample.class, ArchGuardCloudShellStub.class);
        assertThatThrownBy(() -> SHARED_CORE_ISOLATION_RULE.check(forbiddenCommonToCloudSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenCommonToBootstrapSample = new ClassFileImporter()
                .importClasses(ArchGuardForbiddenCommonToBootstrapSample.class, SolidApplication.class);
        assertThatThrownBy(() -> SHARED_CORE_ISOLATION_RULE.check(forbiddenCommonToBootstrapSample))
                .isInstanceOf(AssertionError.class);

        // 规则 16 & 17 security 模块正反单点样本
        JavaClasses validSecuritySample = new ClassFileImporter()
                .importClasses(
                        ArchGuardValidSecuritySample.class,
                        io.github.atengk.solid.common.constant.SolidConstants.class,
                        io.github.atengk.solid.system.api.service.RemoteAuditLogService.class
                );
        SHARED_CORE_ISOLATION_RULE.check(validSecuritySample);
        SECURITY_MODULE_ISOLATION_RULE.check(validSecuritySample);

        JavaClasses forbiddenSecurityToSystemSample = new ClassFileImporter()
                .importClasses(ArchGuardSecurityViolationSamples.ToSystemImpl.class,
                        io.github.atengk.solid.system.entity.SysUser.class);
        assertThatThrownBy(() -> SECURITY_MODULE_ISOLATION_RULE.check(forbiddenSecurityToSystemSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenSecurityToAuthSample = new ClassFileImporter()
                .importClasses(ArchGuardSecurityViolationSamples.ToAuth.class,
                        io.github.atengk.solid.auth.result.AuthResultCode.class);
        assertThatThrownBy(() -> SECURITY_MODULE_ISOLATION_RULE.check(forbiddenSecurityToAuthSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenSecurityToJdbcSample = new ClassFileImporter()
                .importClasses(ArchGuardSecurityViolationSamples.ToJdbc.class, javax.sql.DataSource.class);
        assertThatThrownBy(() -> SECURITY_MODULE_ISOLATION_RULE.check(forbiddenSecurityToJdbcSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenSecurityToRedisSample = new ClassFileImporter()
                .importClasses(ArchGuardSecurityViolationSamples.ToRedis.class,
                        org.springframework.data.redis.core.StringRedisTemplate.class);
        assertThatThrownBy(() -> SECURITY_MODULE_ISOLATION_RULE.check(forbiddenSecurityToRedisSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validExtSample = new ClassFileImporter()
                .importClasses(
                        ArchGuardValidExtSample.class,
                        io.github.atengk.solid.common.constant.SolidConstants.class,
                        io.github.atengk.solid.system.api.dto.TenantAuthDTO.class
                );
        SHARED_CORE_ISOLATION_RULE.check(validExtSample);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validExtSample);
        EXTENSION_MODULE_ISOLATION_RULE.check(validExtSample);

        JavaClasses forbiddenExtToSystemImplSample = new ClassFileImporter()
                .importClasses(ArchGuardExtViolationSamples.ToSystemImpl.class,
                        io.github.atengk.solid.system.entity.SysUser.class);
        assertThatThrownBy(() -> EXTENSION_MODULE_ISOLATION_RULE.check(forbiddenExtToSystemImplSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenExtToAuthSample = new ClassFileImporter()
                .importClasses(ArchGuardExtViolationSamples.ToAuth.class,
                        io.github.atengk.solid.auth.result.AuthResultCode.class);
        assertThatThrownBy(() -> EXTENSION_MODULE_ISOLATION_RULE.check(forbiddenExtToAuthSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenExtToSecuritySample = new ClassFileImporter()
                .importClasses(ArchGuardExtViolationSamples.ToSecurity.class,
                        TenantAvailabilityInterceptor.class);
        assertThatThrownBy(() -> EXTENSION_MODULE_ISOLATION_RULE.check(forbiddenExtToSecuritySample))
                .isInstanceOf(AssertionError.class);

        JavaClasses extUnannotatedSample = new ClassFileImporter()
                .importClasses(ArchGuardExtForbiddenUnannotatedController.class);
        assertThatThrownBy(() -> CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(extUnannotatedSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenExtToCloudSample = new ClassFileImporter()
                .importClasses(ArchGuardExtForbiddenToCloudSample.class, ArchGuardCloudShellStub.class);
        assertThatThrownBy(() -> SHARED_CORE_ISOLATION_RULE.check(forbiddenExtToCloudSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenExtToBootstrapSample = new ClassFileImporter()
                .importClasses(ArchGuardExtForbiddenToBootstrapSample.class, SolidApplication.class);
        assertThatThrownBy(() -> SHARED_CORE_ISOLATION_RULE.check(forbiddenExtToBootstrapSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenOpenPathSample = new ClassFileImporter()
                .importClasses(ForbiddenOpenPathWithoutScopeController.class);
        assertThatThrownBy(() -> OPEN_PLATFORM_PATH_SCOPE_RULE.check(forbiddenOpenPathSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validOpenPathSample = new ClassFileImporter()
                .importClasses(ValidOpenPathWithScopeController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validOpenPathSample);
        OPEN_PLATFORM_PATH_SCOPE_RULE.check(validOpenPathSample);

        JavaClasses forbiddenPublicScreenSample = new ClassFileImporter()
                .importClasses(ForbiddenPublicScreenWithoutAnonymousController.class);
        assertThatThrownBy(() -> PUBLIC_SCREEN_PATH_ANONYMOUS_RULE.check(forbiddenPublicScreenSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validPublicScreenSample = new ClassFileImporter()
                .importClasses(ValidPublicScreenWithAnonymousController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validPublicScreenSample);
        PUBLIC_SCREEN_PATH_ANONYMOUS_RULE.check(validPublicScreenSample);

        JavaClasses forbiddenPublicPayNotifySample = new ClassFileImporter()
                .importClasses(ForbiddenPublicPayNotifyWithoutAnonymousController.class);
        assertThatThrownBy(() -> PUBLIC_PAY_NOTIFY_PATH_ANONYMOUS_RULE.check(forbiddenPublicPayNotifySample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validPublicPayNotifySample = new ClassFileImporter()
                .importClasses(ValidPublicPayNotifyWithAnonymousController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validPublicPayNotifySample);
        PUBLIC_PAY_NOTIFY_PATH_ANONYMOUS_RULE.check(validPublicPayNotifySample);

        JavaClasses forbiddenPublicI18nSample = new ClassFileImporter()
                .importClasses(ForbiddenPublicI18nWithoutAnonymousController.class);
        assertThatThrownBy(() -> PUBLIC_I18N_PATH_ANONYMOUS_RULE.check(forbiddenPublicI18nSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validPublicI18nSample = new ClassFileImporter()
                .importClasses(ValidPublicI18nWithAnonymousController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validPublicI18nSample);
        PUBLIC_I18N_PATH_ANONYMOUS_RULE.check(validPublicI18nSample);

        JavaClasses forbiddenPublicFileShareSample = new ClassFileImporter()
                .importClasses(ForbiddenPublicFileShareWithoutAnonymousController.class);
        assertThatThrownBy(() -> PUBLIC_FILE_SHARE_PATH_ANONYMOUS_RULE.check(forbiddenPublicFileShareSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validPublicFileShareSample = new ClassFileImporter()
                .importClasses(ValidPublicFileShareWithAnonymousController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validPublicFileShareSample);
        PUBLIC_FILE_SHARE_PATH_ANONYMOUS_RULE.check(validPublicFileShareSample);

        JavaClasses forbiddenExtAiSample = new ClassFileImporter()
                .importClasses(ForbiddenExtAiAnonymousController.class);
        assertThatThrownBy(() -> EXT_AI_NO_ANONYMOUS_RULE.check(forbiddenExtAiSample))
                .isInstanceOf(AssertionError.class);

        JavaClasses validExtAiSample = new ClassFileImporter()
                .importClasses(ValidExtAiAuthController.class);
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validExtAiSample);
        EXT_AI_NO_ANONYMOUS_RULE.check(validExtAiSample);

        JavaClasses forbiddenExtMemberProtectedAnon = new ClassFileImporter()
                .importClasses(ForbiddenExtMemberProtectedAnonymousController.class);
        assertThatThrownBy(() -> EXT_MEMBER_PATH_AUTH_RULE.check(forbiddenExtMemberProtectedAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenExtMemberAdminAnon = new ClassFileImporter()
                .importClasses(ForbiddenExtMemberAdminAnonymousController.class);
        assertThatThrownBy(() -> EXT_MEMBER_PATH_AUTH_RULE.check(forbiddenExtMemberAdminAnon))
                .isInstanceOf(AssertionError.class);

        JavaClasses forbiddenExtMemberAuthPerm = new ClassFileImporter()
                .importClasses(ForbiddenExtMemberAuthInvalidAnnotationController.class);
        assertThatThrownBy(() -> EXT_MEMBER_PATH_AUTH_RULE.check(forbiddenExtMemberAuthPerm))
                .isInstanceOf(AssertionError.class);

        JavaClasses validExtMemberControllers = new ClassFileImporter()
                .importClasses(
                        ValidExtMemberAuthAnonymousController.class,
                        ValidExtMemberAuthLoginController.class,
                        ValidExtMemberProtectedController.class
                );
        CONTROLLER_HTTP_MAPPINGS_AUTH_RULE.check(validExtMemberControllers);
        EXT_MEMBER_PATH_AUTH_RULE.check(validExtMemberControllers);
    }

    private static boolean hasHttpMappingAnnotation(Collection<? extends JavaAnnotation<?>> annotations) {
        for (JavaAnnotation<?> annotation : annotations) {
            if (HTTP_MAPPING_ANNOTATIONS.contains(annotation.getRawType().getName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnonymousAnnotation(Collection<? extends JavaAnnotation<?>> annotations) {
        for (JavaAnnotation<?> annotation : annotations) {
            if (Anonymous.class.getName().equals(annotation.getRawType().getName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAuthOrAnonymousAnnotation(Collection<? extends JavaAnnotation<?>> annotations) {
        for (JavaAnnotation<?> annotation : annotations) {
            JavaClass rawType = annotation.getRawType();
            if (Anonymous.class.getName().equals(rawType.getName())) {
                return true;
            }
            if (SA_CHECK_ANNOTATION_PACKAGE.equals(rawType.getPackageName())
                    && rawType.getSimpleName().startsWith("SaCheck")) {
                return true;
            }
        }
        return false;
    }

    private static ArchCondition<JavaMethod> requireAuthOrAnonymousAnnotation() {
        return new ArchCondition<>("在类或方法上显式标注 @SaCheck* 或 @Anonymous 鉴权注解") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                boolean hasExplicitAuth = hasAuthOrAnonymousAnnotation(method.getAnnotations())
                        || hasAuthOrAnonymousAnnotation(method.getOwner().getAnnotations());
                if (!hasExplicitAuth) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("Controller 映射方法 %s 未在类或方法上显式标注 @SaCheck* 或 @Anonymous", method.getFullName())
                    ));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> requireOpenPlatformScopeOnOpenPaths() {
        return new ArchCondition<>("在映射到 /open/** 的开放接口类或方法上显式标注 @OpenPlatformScope") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsOpenPath = fullPaths.stream()
                        .anyMatch(path -> "/open".equals(path) || path.startsWith("/open/"));
                if (!targetsOpenPath) {
                    return;
                }
                boolean hasScope = hasOpenPlatformScopeAnnotation(method.getAnnotations())
                        || hasOpenPlatformScopeAnnotation(method.getOwner().getAnnotations());
                if (!hasScope) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("开放平台映射方法 %s（路径 %s）必须在类或方法上显式标注 @OpenPlatformScope",
                                    method.getFullName(), fullPaths)
                    ));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> requireAnonymousOnPublicScreenPaths() {
        return new ArchCondition<>("在映射到 /public/ext/screen/** 的公开投屏类或方法上显式标注 @Anonymous") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsPublicScreen = fullPaths.stream()
                        .anyMatch(path -> "/public/ext/screen".equals(path) || path.startsWith("/public/ext/screen/"));
                if (!targetsPublicScreen) {
                    return;
                }
                boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                        || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                if (!hasAnonymous) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("公开大屏映射方法 %s（路径 %s）必须在类或方法上显式标注 @Anonymous",
                                    method.getFullName(), fullPaths)
                    ));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> requireAnonymousOnPublicPayNotifyPaths() {
        return new ArchCondition<>("在映射到 /public/ext/pay/notify/** 的公开支付回调类或方法上显式标注 @Anonymous") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsPublicPayNotify = fullPaths.stream()
                        .anyMatch(path -> "/public/ext/pay/notify".equals(path)
                                || path.startsWith("/public/ext/pay/notify/"));
                if (!targetsPublicPayNotify) {
                    return;
                }
                boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                        || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                if (!hasAnonymous) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("公开支付回调映射方法 %s（路径 %s）必须在类或方法上显式标注 @Anonymous",
                                    method.getFullName(), fullPaths)
                    ));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> requireAnonymousOnPublicI18nPaths() {
        return new ArchCondition<>("在映射到 /public/ext/i18n/** 的公开多语言接口类或方法上显式标注 @Anonymous") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsPublicI18n = fullPaths.stream()
                        .anyMatch(path -> "/public/ext/i18n".equals(path)
                                || path.startsWith("/public/ext/i18n/"));
                if (!targetsPublicI18n) {
                    return;
                }
                boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                        || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                if (!hasAnonymous) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("公开多语言映射方法 %s（路径 %s）必须在类或方法上显式标注 @Anonymous",
                                    method.getFullName(), fullPaths)
                    ));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> requireAnonymousOnPublicFileSharePaths() {
        return new ArchCondition<>("在映射到 /public/ext/file/share/** 的公开文件外链类或方法上显式标注 @Anonymous") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsPublicFileShare = fullPaths.stream()
                        .anyMatch(path -> "/public/ext/file/share".equals(path)
                                || path.startsWith("/public/ext/file/share/"));
                if (!targetsPublicFileShare) {
                    return;
                }
                boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                        || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                if (!hasAnonymous) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("公开文件外链映射方法 %s（路径 %s）必须在类或方法上显式标注 @Anonymous",
                                    method.getFullName(), fullPaths)
                    ));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> forbidAnonymousOnExtAiPaths() {
        return new ArchCondition<>("禁止映射到 /admin/ext/ai/** 的控制器类或方法标注 @Anonymous") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsExtAi = fullPaths.stream()
                        .anyMatch(path -> "/admin/ext/ai".equals(path)
                                || path.startsWith("/admin/ext/ai/"));
                if (!targetsExtAi) {
                    return;
                }
                boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                        || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                if (hasAnonymous) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("AI 中心映射方法 %s（路径 %s）严禁标注 @Anonymous，必须显式鉴权",
                                    method.getFullName(), fullPaths)
                    ));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> enforceExtMemberPathAuth() {
        return new ArchCondition<>("强制约束 /app/member/** 与 /admin/ext/member/** 禁标 @Anonymous，/app/auth/** 仅允许显式 @Anonymous 或 @SaCheckLogin") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsProtected = fullPaths.stream()
                        .anyMatch(path -> "/app/member".equals(path) || path.startsWith("/app/member/")
                                || "/admin/ext/member".equals(path) || path.startsWith("/admin/ext/member/"));
                boolean targetsAppAuth = fullPaths.stream()
                        .anyMatch(path -> "/app/auth".equals(path) || path.startsWith("/app/auth/"));
                if (targetsProtected) {
                    boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                            || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                    if (hasAnonymous) {
                        events.add(SimpleConditionEvent.violated(
                                method,
                                String.format("会员受保护映射方法 %s（路径 %s）严禁标注 @Anonymous",
                                        method.getFullName(), fullPaths)
                        ));
                    }
                }
                if (targetsAppAuth) {
                    boolean hasExplicit = hasAnonymousAnnotation(method.getAnnotations())
                            || hasAnonymousAnnotation(method.getOwner().getAnnotations())
                            || hasAnnotationByName(method.getAnnotations(), SaCheckLogin.class.getName())
                            || hasAnnotationByName(method.getOwner().getAnnotations(), SaCheckLogin.class.getName());
                    if (!hasExplicit) {
                        events.add(SimpleConditionEvent.violated(
                                method,
                                String.format("C 端认证映射方法 %s（路径 %s）必须在类或方法上显式标注 @Anonymous 或 @SaCheckLogin",
                                        method.getFullName(), fullPaths)
                        ));
                    }
                }
            }
        };
    }

    private static boolean hasAnnotationByName(
            Collection<? extends JavaAnnotation<?>> annotations,
            String annotationClassName
    ) {
        for (JavaAnnotation<?> annotation : annotations) {
            if (annotationClassName.equals(annotation.getRawType().getName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasOpenPlatformScopeAnnotation(Collection<? extends JavaAnnotation<?>> annotations) {
        for (JavaAnnotation<?> annotation : annotations) {
            if (OpenPlatformScope.class.getName().equals(annotation.getRawType().getName())) {
                Object value = annotation.getProperties().get("value");
                if (value instanceof String[] arr) {
                    return arr.length > 0;
                }
                return true;
            }
        }
        return false;
    }

    private static List<String> resolveMethodMappingPaths(JavaMethod method) {
        List<String> classPrefixes = extractAnnotationPaths(method.getOwner().getAnnotations(), RequestMapping.class.getName());
        if (classPrefixes.isEmpty()) {
            classPrefixes = List.of("");
        }
        List<String> methodPaths = new ArrayList<>();
        for (JavaAnnotation<?> annotation : method.getAnnotations()) {
            if (HTTP_MAPPING_ANNOTATIONS.contains(annotation.getRawType().getName())) {
                methodPaths.addAll(extractPathsFromSingleAnnotation(annotation));
            }
        }
        if (methodPaths.isEmpty()) {
            methodPaths.add("");
        }
        List<String> resolved = new ArrayList<>();
        for (String prefix : classPrefixes) {
            for (String sub : methodPaths) {
                resolved.add(joinPaths(prefix, sub));
            }
        }
        return resolved;
    }

    private static List<String> extractAnnotationPaths(
            Collection<? extends JavaAnnotation<?>> annotations,
            String annotationTypeName
    ) {
        List<String> paths = new ArrayList<>();
        for (JavaAnnotation<?> annotation : annotations) {
            if (annotationTypeName.equals(annotation.getRawType().getName())) {
                paths.addAll(extractPathsFromSingleAnnotation(annotation));
            }
        }
        return paths;
    }

    private static List<String> extractPathsFromSingleAnnotation(JavaAnnotation<?> annotation) {
        List<String> paths = new ArrayList<>();
        Object valueProp = annotation.getProperties().get("value");
        Object pathProp = annotation.getProperties().get("path");
        if (valueProp instanceof String[] arr && arr.length > 0) {
            for (String item : arr) {
                if (item != null) {
                    paths.add(item);
                }
            }
        }
        if (paths.isEmpty() && pathProp instanceof String[] arr && arr.length > 0) {
            for (String item : arr) {
                if (item != null) {
                    paths.add(item);
                }
            }
        }
        return paths;
    }

    private static String joinPaths(String prefix, String sub) {
        String raw = (prefix == null ? "" : prefix.trim()) + "/" + (sub == null ? "" : sub.trim());
        String normalized = raw.replaceAll("/+", "/");
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        if (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static ArchCondition<JavaMethod> forbidTypeInSignature(
            String description,
            Predicate<JavaClass> forbiddenTypePredicate,
            String violationSummary
    ) {
        return new ArchCondition<>(description) {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                checkPosition(method, "返回值", method.getReturnType(), events);
                for (JavaType paramType : method.getParameterTypes()) {
                    checkPosition(method, "参数", paramType, events);
                }
            }

            private void checkPosition(JavaMethod method, String position, JavaType type, ConditionEvents events) {
                for (JavaClass involved : type.getAllInvolvedRawTypes()) {
                    if (forbiddenTypePredicate.test(involved)) {
                        String message = String.format(
                                "方法 %s 的 %s %s %s",
                                method.getFullName(), position, violationSummary, involved.getName()
                        );
                        events.add(SimpleConditionEvent.violated(method, message));
                    }
                }
            }
        };
    }

    @Test
    @DisplayName("Rule 21: ext-task-center 非控制器边界及一切 SolidAsyncTaskHandler 实现严禁直接耦合 Web 会话与 Servlet")
    void shouldEnforceTaskCenterNonControllerAndHandlerBoundaries() {
        com.tngtech.archunit.core.domain.JavaClasses imported =
                new com.tngtech.archunit.core.importer.ClassFileImporter()
                        .withImportOption(com.tngtech.archunit.core.importer.ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("io.github.atengk.solid");

        taskCenterNonControllerNoSessionRule().check(imported);
        taskCenterEngineNoServletRule().check(imported);
        taskCenterHandlersIsolatedRule().check(imported);

        com.tngtech.archunit.core.domain.JavaClasses sampleFixtures =
                new com.tngtech.archunit.core.importer.ClassFileImporter().importClasses(
                        ForbiddenAsyncTaskHandlerWithSession.class,
                        ValidStatelessAsyncTaskHandler.class
                );
        org.assertj.core.api.Assertions.assertThatCode(() ->
                taskCenterHandlersIsolatedRule().check(
                        sampleFixtures.that(com.tngtech.archunit.base.DescribedPredicate.describe(
                                "valid handler sample",
                                c -> c.isEquivalentTo(ValidStatelessAsyncTaskHandler.class)
                        ))
                )
        ).doesNotThrowAnyException();
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                taskCenterHandlersIsolatedRule().check(
                        sampleFixtures.that(com.tngtech.archunit.base.DescribedPredicate.describe(
                                "forbidden handler sample",
                                c -> c.isEquivalentTo(ForbiddenAsyncTaskHandlerWithSession.class)
                        ))
                )
        ).isInstanceOf(AssertionError.class);
    }

    @Test
    @DisplayName("Rule 22: ext-task-center 扩展包严禁依赖其他任何 ext-* 扩展模块")
    void shouldEnforceTaskCenterIndependenceFromOtherExtensions() {
        com.tngtech.archunit.core.domain.JavaClasses imported =
                new com.tngtech.archunit.core.importer.ClassFileImporter()
                        .withImportOption(com.tngtech.archunit.core.importer.ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("io.github.atengk.solid");

        ArchRule rule = noClasses()
                .that()
                .resideInAPackage("io.github.atengk.solid.ext.taskcenter..")
                .should()
                .dependOnClassesThat(otherExtensionPackagePredicate())
                .allowEmptyShould(true);
        rule.check(imported);

        com.tngtech.archunit.core.domain.JavaClasses fixtureClasses =
                new com.tngtech.archunit.core.importer.ClassFileImporter().importClasses(
                        ForbiddenCrossExtensionCaller.class,
                        ValidTaskCenterInternalHelper.class
                );
        ArchRule fixtureRule = noClasses()
                .should()
                .dependOnClassesThat(otherExtensionPackagePredicate());
        org.assertj.core.api.Assertions.assertThatCode(() ->
                fixtureRule.check(
                        fixtureClasses.that(com.tngtech.archunit.base.DescribedPredicate.describe(
                                "valid task center helper",
                                c -> c.isEquivalentTo(ValidTaskCenterInternalHelper.class)
                        ))
                )
        ).doesNotThrowAnyException();
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                fixtureRule.check(
                        fixtureClasses.that(com.tngtech.archunit.base.DescribedPredicate.describe(
                                "forbidden cross ext caller",
                                c -> c.isEquivalentTo(ForbiddenCrossExtensionCaller.class)
                        ))
                )
        ).isInstanceOf(AssertionError.class);
    }

    private static ArchRule taskCenterNonControllerNoSessionRule() {
        return noClasses()
                .that()
                .resideInAnyPackage(
                        "io.github.atengk.solid.ext.taskcenter.autoconfigure..",
                        "io.github.atengk.solid.ext.taskcenter.engine..",
                        "io.github.atengk.solid.ext.taskcenter.entity..",
                        "io.github.atengk.solid.ext.taskcenter.enums..",
                        "io.github.atengk.solid.ext.taskcenter.guard..",
                        "io.github.atengk.solid.ext.taskcenter.listener..",
                        "io.github.atengk.solid.ext.taskcenter.mapper..",
                        "io.github.atengk.solid.ext.taskcenter.properties..",
                        "io.github.atengk.solid.ext.taskcenter.scheduler..",
                        "io.github.atengk.solid.ext.taskcenter.service..",
                        "io.github.atengk.solid.ext.taskcenter.session..",
                        "io.github.atengk.solid.ext.taskcenter.support.."
                )
                .should()
                .dependOnClassesThat()
                .haveNameMatching("cn\\.dev33\\.satoken\\.stp\\.StpUtil|io\\.github\\.atengk\\.boot\\.satoken\\.util\\.LoginHelper")
                .allowEmptyShould(true);
    }

    private static ArchRule taskCenterEngineNoServletRule() {
        return noClasses()
                .that()
                .resideInAnyPackage(
                        "io.github.atengk.solid.ext.taskcenter.engine..",
                        "io.github.atengk.solid.ext.taskcenter.scheduler..",
                        "io.github.atengk.solid.ext.taskcenter.listener..",
                        "io.github.atengk.solid.ext.taskcenter.service.."
                )
                .should()
                .dependOnClassesThat()
                .resideInAPackage("jakarta.servlet..")
                .allowEmptyShould(true);
    }

    private static ArchRule taskCenterHandlersIsolatedRule() {
        return noClasses()
                .that()
                .implement(io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler.class)
                .should()
                .dependOnClassesThat()
                .haveNameMatching(
                        "cn\\.dev33\\.satoken\\.stp\\.StpUtil"
                                + "|io\\.github\\.atengk\\.boot\\.satoken\\.util\\.LoginHelper"
                                + "|jakarta\\.servlet\\..*"
                )
                .allowEmptyShould(true);
    }

    private static ArchCondition<JavaMethod> enforceExtMallPathAuth() {
        return new ArchCondition<>("强制约束 /app/mall/public/** 方法级 @Anonymous、/app/mall/** @SaCheckLogin(type=\"app\") 且禁 @Anonymous、/admin/ext/mall/** @SaCheckPermission 且禁 @Anonymous") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsPublic = fullPaths.stream()
                        .anyMatch(path -> "/app/mall/public".equals(path) || path.startsWith("/app/mall/public/"));
                boolean targetsProtectedApp = fullPaths.stream()
                        .anyMatch(path -> ("/app/mall".equals(path) || path.startsWith("/app/mall/"))
                                && !"/app/mall/public".equals(path)
                                && !path.startsWith("/app/mall/public/"));
                boolean targetsAdmin = fullPaths.stream()
                        .anyMatch(path -> "/admin/ext/mall".equals(path) || path.startsWith("/admin/ext/mall/"));

                if (targetsPublic && !hasAnonymousAnnotation(method.getAnnotations())) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("商城公开映射方法 %s（路径 %s）必须在方法上显式标注 @Anonymous",
                                    method.getFullName(), fullPaths)
                    ));
                }
                if (targetsProtectedApp) {
                    boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                            || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                    boolean hasAppLogin = hasSaCheckLoginApp(method.getAnnotations())
                            || hasSaCheckLoginApp(method.getOwner().getAnnotations());
                    if (hasAnonymous || !hasAppLogin) {
                        events.add(SimpleConditionEvent.violated(
                                method,
                                String.format("商城 C 端受保护方法 %s（路径 %s）必须标注 @SaCheckLogin(type=\"app\") 且严禁标注 @Anonymous",
                                        method.getFullName(), fullPaths)
                        ));
                    }
                }
                if (targetsAdmin) {
                    boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                            || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                    boolean hasPerm = hasAnnotationByName(method.getAnnotations(), SaCheckPermission.class.getName())
                            || hasAnnotationByName(method.getOwner().getAnnotations(), SaCheckPermission.class.getName());
                    if (hasAnonymous || !hasPerm) {
                        events.add(SimpleConditionEvent.violated(
                                method,
                                String.format("商城后台管理方法 %s（路径 %s）必须标注 @SaCheckPermission 且严禁标注 @Anonymous",
                                        method.getFullName(), fullPaths)
                        ));
                    }
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> requireMethodAnonymousOnPublicDesktopPaths() {
        return new ArchCondition<>("映射到 /public/ext/desktop/** 的公开桌面端点方法必须显式标注方法级 @Anonymous") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsPublicDesktop = fullPaths.stream()
                        .anyMatch(path -> "/public/ext/desktop".equals(path)
                                || path.startsWith("/public/ext/desktop/"));
                if (!targetsPublicDesktop) {
                    return;
                }
                if (!hasAnonymousAnnotation(method.getAnnotations())) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("桌面公开映射方法 %s（路径 %s）必须在方法上显式标注 @Anonymous",
                                    method.getFullName(), fullPaths)
                    ));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> forbidAnonymousOnAdminDesktopAndWorkspacePaths() {
        return new ArchCondition<>("禁止映射到 /admin/ext/desktop/** 与 /admin/ext/workspace/** 的控制器类或方法标注 @Anonymous") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsProtectedExt = fullPaths.stream()
                        .anyMatch(path -> "/admin/ext/desktop".equals(path)
                                || path.startsWith("/admin/ext/desktop/")
                                || "/admin/ext/workspace".equals(path)
                                || path.startsWith("/admin/ext/workspace/"));
                if (!targetsProtectedExt) {
                    return;
                }
                boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                        || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                if (hasAnonymous) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("受保护扩展映射方法 %s（路径 %s）严禁标注 @Anonymous，必须显式鉴权",
                                    method.getFullName(), fullPaths)
                    ));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> enforceExtPortalPathAuth() {
        return new ArchCondition<>("映射到 /portal/** 的方法必须显式标注方法级 @Anonymous，且 /admin/ext/portal/** 类与方法严禁标注 @Anonymous") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<String> fullPaths = resolveMethodMappingPaths(method);
                boolean targetsPublicPortal = fullPaths.stream()
                        .anyMatch(path -> "/portal".equals(path) || path.startsWith("/portal/"));
                boolean targetsAdminPortal = fullPaths.stream()
                        .anyMatch(path -> "/admin/ext/portal".equals(path) || path.startsWith("/admin/ext/portal/"));

                if (targetsPublicPortal && !hasAnonymousAnnotation(method.getAnnotations())) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format("门户公开映射方法 %s（路径 %s）必须在方法上显式标注 @Anonymous",
                                    method.getFullName(), fullPaths)
                    ));
                }
                if (targetsAdminPortal) {
                    boolean hasAnonymous = hasAnonymousAnnotation(method.getAnnotations())
                            || hasAnonymousAnnotation(method.getOwner().getAnnotations());
                    if (hasAnonymous) {
                        events.add(SimpleConditionEvent.violated(
                                method,
                                String.format("门户管理端映射方法 %s（路径 %s）的类与方法均严禁标注 @Anonymous",
                                        method.getFullName(), fullPaths)
                        ));
                    }
                }
            }
        };
    }

    private static ArchCondition<JavaClass> forbidDirectInboundTenantContextRead() {
        return new ArchCondition<>("禁止门户公开读取与留资服务直接调用 TenantContextHolder 读取入站租户上下文") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaCall<?> call : javaClass.getMethodCallsFromSelf()) {
                    if (!TENANT_CONTEXT_HOLDER_CLASS.equals(call.getTargetOwner().getName())) {
                        continue;
                    }
                    String targetMethod = call.getTarget().getName();
                    if (isDirectTenantReadMethod(targetMethod)) {
                        events.add(SimpleConditionEvent.violated(
                                javaClass,
                                String.format(
                                        "门户公开服务 %s 严禁直接调用 %s#%s() 读取入站租户上下文，必须经 PortalSiteResolver 解析站点后通过 runWithTenant 切租户",
                                        javaClass.getName(), TENANT_CONTEXT_HOLDER_CLASS, targetMethod
                                )
                        ));
                    }
                }
            }
        };
    }

    private static boolean isDirectTenantReadMethod(String methodName) {
        return methodName.startsWith("get")
                || methodName.startsWith("require")
                || methodName.startsWith("peek")
                || methodName.startsWith("current");
    }

    private static boolean hasSaCheckLoginApp(Collection<? extends JavaAnnotation<?>> annotations) {
        for (JavaAnnotation<?> annotation : annotations) {
            if (SaCheckLogin.class.getName().equals(annotation.getRawType().getName())) {
                Object typeProp = annotation.getProperties().get("type");
                if (typeProp instanceof String type && "app".equals(type)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static DescribedPredicate<JavaClass> otherExtensionPackageExcluding(String selfPackagePrefix) {
        return otherExtensionPackageExcluding(selfPackagePrefix, null);
    }

    private static DescribedPredicate<JavaClass> otherExtensionPackageExcluding(
            String selfPackagePrefix,
            String allowedExternalApiPrefix
    ) {
        return DescribedPredicate.describe(
                "other ext-* extension packages excluding " + selfPackagePrefix
                        + (allowedExternalApiPrefix != null ? " and whitelist " + allowedExternalApiPrefix : ""),
                javaClass -> {
                    String pkg = javaClass.getPackageName();
                    if (pkg == null || !pkg.startsWith("io.github.atengk.solid.ext.")) {
                        return false;
                    }
                    if (pkg.equals(selfPackagePrefix) || pkg.startsWith(selfPackagePrefix + ".")) {
                        return false;
                    }
                    if (allowedExternalApiPrefix != null
                            && (pkg.equals(allowedExternalApiPrefix) || pkg.startsWith(allowedExternalApiPrefix + "."))) {
                        return false;
                    }
                    return true;
                }
        );
    }

    private static com.tngtech.archunit.base.DescribedPredicate<com.tngtech.archunit.core.domain.JavaClass> otherExtensionPackagePredicate() {
        return otherExtensionPackageExcluding("io.github.atengk.solid.ext.taskcenter");
    }

    @RestController
    private static final class ForbiddenBootstrapController {
    }

    private interface ForbiddenBootstrapMapper {
    }

    private static final class ForbiddenValueFieldBean {
        @Value("${server.port:28100}")
        private String port;
    }

    @RestController
    private static final class ForbiddenControllerWithMapper {
        private final ForbiddenBootstrapMapper mapper;

        private ForbiddenControllerWithMapper(ForbiddenBootstrapMapper mapper) {
            this.mapper = mapper;
        }
    }

    @RestController
    private static final class ForbiddenUnannotatedMappingController {
        @GetMapping("/open-without-guard")
        public String open() {
            return "bad";
        }
    }

    @SaCheckLogin
    @RestController
    private static final class ValidClassAnnotatedController {
        @GetMapping("/class-guarded")
        public String guarded() {
            return "ok";
        }

        public static String helperWithoutMapping() {
            return "helper";
        }
    }

    @RestController
    private static final class ValidMethodAnnotatedController {
        @Anonymous
        @PostMapping("/method-anonymous")
        public String open() {
            return "ok";
        }
    }

    private static final class ForbiddenUnserializableDTO {
    }

    private record ValidSerializableRecordDTO(String code) implements Serializable {
    }

    private static final class IgnoredNonSerializableDTOBuilder {
    }

    private static final class ForbiddenNonInterceptorServletUser {
        @SuppressWarnings("unused")
        private HttpServletRequest request;
    }

    private static final class ValidHandlerInterceptorServletUser implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            return true;
        }
    }

    @RestController
    @RequestMapping("/open")
    private static final class ForbiddenOpenPathWithoutScopeController {
        @Anonymous
        @GetMapping("/v1/leak")
        public String leak() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/open")
    private static final class ValidOpenPathWithScopeController {
        @Anonymous
        @OpenPlatformScope("open:ping:read")
        @GetMapping("/v1/ok")
        public String ok() {
            return "ok";
        }
    }

    @RestController
    @RequestMapping("/public/ext/screen")
    private static final class ForbiddenPublicScreenWithoutAnonymousController {
        @SaCheckLogin
        @GetMapping("/shares/leak")
        public String leak() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/public/ext/screen")
    private static final class ValidPublicScreenWithAnonymousController {
        @Anonymous
        @GetMapping("/shares/{shareToken}/meta")
        public String meta() {
            return "ok";
        }
    }

    @RestController
    @RequestMapping("/public/ext/pay/notify")
    private static final class ForbiddenPublicPayNotifyWithoutAnonymousController {
        @SaCheckLogin
        @PostMapping("/{channel}/{notifyToken}")
        public String leak() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/public/ext/pay/notify")
    private static final class ValidPublicPayNotifyWithAnonymousController {
        @Anonymous
        @PostMapping("/{channel}/{notifyToken}")
        public String ok() {
            return "ok";
        }
    }

    @RestController
    @RequestMapping("/public/ext/i18n")
    private static final class ForbiddenPublicI18nWithoutAnonymousController {
        @SaCheckLogin
        @GetMapping("/messages/{locale}")
        public String leak() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/public/ext/i18n")
    private static final class ValidPublicI18nWithAnonymousController {
        @Anonymous
        @GetMapping("/messages/{locale}")
        public String ok() {
            return "ok";
        }
    }

    @RestController
    @RequestMapping("/admin/ext/ai/models")
    private static final class ForbiddenExtAiAnonymousController {
        @Anonymous
        @GetMapping("/list")
        public String leak() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/admin/ext/ai/models")
    private static final class ValidExtAiAuthController {
        @SaCheckPermission("ext:ai:model:list")
        @GetMapping("/list")
        public String ok() {
            return "ok";
        }
    }

    private static final class ForbiddenAsyncTaskHandlerWithSession
            implements io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler {
        @Override
        public String getTaskCode() {
            return "forbidden_task";
        }

        @Override
        public String getDisplayName() {
            return "Forbidden";
        }

        @Override
        public io.github.atengk.solid.common.spi.task.AsyncTaskType getTaskType() {
            return io.github.atengk.solid.common.spi.task.AsyncTaskType.EXPORT;
        }

        @Override
        public io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode getCommitMode() {
            return io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode.READ_ONLY;
        }

        @Override
        public String getRequiredPermission() {
            return "system:user:list";
        }

        @Override
        public void execute(io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext context) {
            io.github.atengk.boot.satoken.util.LoginHelper.isLogin();
        }
    }

    private static final class ValidStatelessAsyncTaskHandler
            implements io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler {
        @Override
        public String getTaskCode() {
            return "valid_task";
        }

        @Override
        public String getDisplayName() {
            return "Valid";
        }

        @Override
        public io.github.atengk.solid.common.spi.task.AsyncTaskType getTaskType() {
            return io.github.atengk.solid.common.spi.task.AsyncTaskType.EXPORT;
        }

        @Override
        public io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode getCommitMode() {
            return io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode.READ_ONLY;
        }

        @Override
        public String getRequiredPermission() {
            return "system:user:list";
        }

        @Override
        public void execute(io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext context) {
            context.reportTotal(0L);
        }
    }

    private static final class ForbiddenCrossExtensionCaller {
        @SuppressWarnings("unused")
        private Class<?> leakedOtherExtension() {
            return ArchGuardValidExtSample.class;
        }
    }

    private static final class ValidTaskCenterInternalHelper {
        @SuppressWarnings("unused")
        private Class<?> ownTaskCenterType() {
            return ArchGuardValidTaskCenterSample.class;
        }
    }

    @RestController
    @RequestMapping("/app/member")
    private static final class ForbiddenExtMemberProtectedAnonymousController {
        @Anonymous
        @GetMapping("/profile")
        public String leak() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/admin/ext/member/users")
    private static final class ForbiddenExtMemberAdminAnonymousController {
        @Anonymous
        @GetMapping("/page")
        public String leak() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/app/auth")
    private static final class ForbiddenExtMemberAuthInvalidAnnotationController {
        @SaCheckPermission("ext:member:auth")
        @PostMapping("/logout")
        public String invalid() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/app/auth")
    private static final class ValidExtMemberAuthAnonymousController {
        @Anonymous
        @GetMapping("/boot-config")
        public String ok() {
            return "ok";
        }
    }

    @RestController
    @RequestMapping("/app/auth")
    private static final class ValidExtMemberAuthLoginController {
        @SaCheckLogin(type = "app")
        @PostMapping("/logout")
        public String ok() {
            return "ok";
        }
    }

    @RestController
    @RequestMapping("/app/member")
    private static final class ValidExtMemberProtectedController {
        @SaCheckLogin(type = "app")
        @GetMapping("/profile")
        public String ok() {
            return "ok";
        }
    }

    @Anonymous
    @RestController
    @RequestMapping("/app/mall/public")
    private static final class ForbiddenMallPublicClassLevelAnonymousController {
        @GetMapping("/home")
        public String leak() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/app/mall/cart")
    private static final class ForbiddenMallAppAnonymousController {
        @Anonymous
        @GetMapping
        public String leak() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/app/mall/public")
    private static final class ValidMallPublicMethodAnonymousController {
        @Anonymous
        @GetMapping("/home")
        public String ok() {
            return "ok";
        }
    }

    @SaCheckLogin(type = "app")
    @RestController
    @RequestMapping("/app/mall/cart")
    private static final class ValidMallAppProtectedController {
        @GetMapping
        public String ok() {
            return "ok";
        }
    }

    @SaCheckLogin
    @RestController
    @RequestMapping("/admin/ext/mall/orders")
    private static final class ValidMallAdminController {
        @SaCheckPermission("ext:mall:order:list")
        @GetMapping("/page")
        public String ok() {
            return "ok";
        }
    }

    @RestController
    @RequestMapping("/public/ext/file/share")
    private static final class ForbiddenPublicFileShareWithoutAnonymousController {
        @SaCheckPermission("ext:file:list")
        @GetMapping("/{shareCode}")
        public String bad() {
            return "bad";
        }
    }

    @Anonymous
    @RestController
    @RequestMapping("/public/ext/file/share")
    private static final class ValidPublicFileShareWithAnonymousController {
        @Anonymous
        @GetMapping("/{shareCode}")
        public String ok() {
            return "ok";
        }
    }

    @Anonymous
    @RestController
    @RequestMapping("/public/ext/desktop/updates")
    private static final class ForbiddenPublicDesktopWithoutMethodAnonymousController {
        @GetMapping("/stable/windows/x86_64/1.0.0")
        public String bad() {
            return "bad";
        }
    }

    @Anonymous
    @RestController
    @RequestMapping("/public/ext/desktop/updates")
    private static final class ValidPublicDesktopMethodAnonymousController {
        @Anonymous
        @GetMapping("/stable/windows/x86_64/1.0.0")
        public String ok() {
            return "ok";
        }
    }

    @RestController
    @RequestMapping("/admin/ext/desktop/devices")
    private static final class ForbiddenAdminDesktopAnonymousController {
        @Anonymous
        @PostMapping("/heartbeat")
        public String bad() {
            return "bad";
        }
    }

    @Anonymous
    @RestController
    @RequestMapping("/admin/ext/workspace/sync")
    private static final class ForbiddenAdminWorkspaceAnonymousController {
        @PostMapping("/pull")
        public String bad() {
            return "bad";
        }
    }

    @SaCheckLogin
    @RestController
    @RequestMapping("/admin/ext/desktop/devices")
    private static final class ValidAdminDesktopController {
        @PostMapping("/heartbeat")
        public String ok() {
            return "ok";
        }
    }

    @SaCheckLogin
    @RestController
    @RequestMapping("/admin/ext/workspace/sync")
    private static final class ValidAdminWorkspaceController {
        @PostMapping("/pull")
        public String ok() {
            return "ok";
        }
    }

    private static final class ValidExtPortalInternalHelper {
        public String ping() {
            return "portal-ok";
        }
    }

    @Anonymous
    @RestController
    @RequestMapping("/portal")
    private static final class ForbiddenPortalPublicWithoutMethodAnonymousController {
        @GetMapping("/bootstrap")
        public String bad() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/admin/ext/portal")
    private static final class ForbiddenPortalAdminMethodAnonymousController {
        @Anonymous
        @GetMapping("/site")
        public String bad() {
            return "bad";
        }
    }

    @Anonymous
    @RestController
    @RequestMapping("/admin/ext/portal")
    private static final class ForbiddenPortalAdminClassAnonymousController {
        @GetMapping("/site")
        public String bad() {
            return "bad";
        }
    }

    @RestController
    @RequestMapping("/portal")
    private static final class ValidPortalPublicMethodAnonymousController {
        @Anonymous
        @GetMapping("/bootstrap")
        public String ok() {
            return "ok";
        }
    }

    @SaCheckLogin
    @RestController
    @RequestMapping("/admin/ext/portal")
    private static final class ValidPortalAdminController {
        @SaCheckPermission("ext:portal:site:view")
        @GetMapping("/site")
        public String ok() {
            return "ok";
        }
    }

    private static final class ForbiddenPortalPublicDirectTenantReadService {
        public Long leak() {
            Long a = TenantContextHolder.getTenantIdAsLong();
            Long b = TenantContextHolder.getAsLong();
            return a != null ? a : b;
        }
    }

    private static final class ValidPortalPublicRunWithTenantService {
        public String safeRead() {
            return TenantContextHolder.runWithTenant("0", () -> "ok");
        }
    }
}
