package io.github.atengk.solid.ext.openapi.group;

import io.github.atengk.boot.openapi.group.DynamicGroupedOpenApiRegistrar;
import io.github.atengk.boot.openapi.properties.OpenApiProperties;
import io.github.atengk.solid.ext.openapi.properties.SolidExtOpenApiProperties;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Controller;
import org.springframework.util.CollectionUtils;

import java.util.List;

/**
 * 基于容器已装配控制器包归属的非空动态文档分组注册器。
 * <p>
 * 当未显式覆写 {@code ateng.boot.openapi.groups} 时，按认证中心（{@code 01-auth}）、
 * 系统管理（{@code 02-system}）与可插拔扩展（{@code 03-extensions}）自动探测非空分组并移除空白默认分组。
 *
 * @author Ateng
 * @since 2026-12-06
 */
public class ExtOpenApiGroupedOpenApiPostProcessor
        implements BeanDefinitionRegistryPostProcessor, EnvironmentAware, Ordered {

    private static final String DEFAULT_GROUPED_OPENAPI_BEAN = "defaultGroupedOpenApi";
    private static final String GROUP_SUFFIX = ".ext.openapi.group";

    private Environment environment;
    private BeanDefinitionRegistry registry;

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) throws BeansException {
        this.registry = registry;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
        if (environment == null || registry == null) {
            return;
        }
        SolidExtOpenApiProperties extProps = Binder.get(environment)
                .bind("ateng.solid.ext.openapi", SolidExtOpenApiProperties.class)
                .orElseGet(SolidExtOpenApiProperties::new);
        OpenApiProperties openApiProps = Binder.get(environment)
                .bind("ateng.boot.openapi", OpenApiProperties.class)
                .orElseGet(OpenApiProperties::new);

        if (!extProps.isEnabled() || !openApiProps.isEnabled()) {
            return;
        }
        // 用户显式声明自定义 groups 时完全让位
        if (!CollectionUtils.isEmpty(openApiProps.getGroups())) {
            return;
        }

        if (registry.containsBeanDefinition(DEFAULT_GROUPED_OPENAPI_BEAN)) {
            registry.removeBeanDefinition(DEFAULT_GROUPED_OPENAPI_BEAN);
        }

        String rootPackage = resolveRootPackage();
        String authPackage = rootPackage + ".auth";
        String systemPackage = rootPackage + ".system";
        String extPackage = rootPackage + ".ext";

        boolean hideEmpty = extProps.isHideEmptyGroups();
        boolean hasAuth = !hideEmpty;
        boolean hasSystem = !hideEmpty;
        boolean hasExt = !hideEmpty;

        if (hideEmpty) {
            for (String beanName : beanFactory.getBeanDefinitionNames()) {
                Class<?> beanType = resolveBeanTypeQuietly(beanFactory, beanName);
                if (beanType == null || !AnnotatedElementUtils.hasAnnotation(beanType, Controller.class)) {
                    continue;
                }
                String pkg = beanType.getPackageName();
                if (matchesPackage(pkg, authPackage)) {
                    hasAuth = true;
                } else if (matchesPackage(pkg, systemPackage)) {
                    hasSystem = true;
                } else if (matchesPackage(pkg, extPackage)) {
                    hasExt = true;
                }
            }
        }

        if (hasAuth) {
            registerGroup("extOpenApiAuthGroup", "01-auth", "01-认证中心", authPackage);
        }
        if (hasSystem) {
            registerGroup("extOpenApiSystemGroup", "02-system", "02-系统管理", systemPackage);
        }
        if (hasExt) {
            registerGroup("extOpenApiExtensionsGroup", "03-extensions", "03-可插拔扩展", extPackage);
        }
    }

    private void registerGroup(String beanName, String groupId, String displayName, String packageToScan) {
        if (registry.containsBeanDefinition(beanName)) {
            return;
        }
        OpenApiProperties.Group group = new OpenApiProperties.Group();
        group.setGroup(groupId);
        group.setDisplayName(displayName);
        group.setPackagesToScan(List.of(packageToScan));
        group.setPathsToMatch(List.of("/**"));

        BeanDefinitionBuilder builder = BeanDefinitionBuilder.genericBeanDefinition(
                GroupedOpenApi.class,
                () -> DynamicGroupedOpenApiRegistrar.buildGroupedOpenApi(group)
        );
        registry.registerBeanDefinition(beanName, builder.getBeanDefinition());
    }

    private static Class<?> resolveBeanTypeQuietly(ConfigurableListableBeanFactory beanFactory, String beanName) {
        try {
            return beanFactory.getType(beanName, false);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean matchesPackage(String candidatePkg, String targetPrefix) {
        return candidatePkg.equals(targetPrefix) || candidatePkg.startsWith(targetPrefix + ".");
    }

    private static String resolveRootPackage() {
        String current = ExtOpenApiGroupedOpenApiPostProcessor.class.getPackageName();
        if (current.endsWith(GROUP_SUFFIX)) {
            return current.substring(0, current.length() - GROUP_SUFFIX.length());
        }
        return "io.github.atengk.solid";
    }
}
