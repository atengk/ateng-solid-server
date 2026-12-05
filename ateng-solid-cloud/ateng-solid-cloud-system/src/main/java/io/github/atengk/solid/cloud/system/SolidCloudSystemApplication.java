package io.github.atengk.solid.cloud.system;

import org.apache.dubbo.config.spring.context.annotation.EnableDubbo;
import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * ateng-solid 微服务系统启动壳主类：同源装配 {@code system} 与 {@code security}，
 * 并通过 Dubbo 3 Triple 暴露 {@code facade} 包中的薄 RPC 门面。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@SpringBootApplication(scanBasePackages = "io.github.atengk.solid")
@AutoConfigurationPackage(basePackages = "io.github.atengk.solid")
@MapperScan(basePackages = "io.github.atengk.solid", annotationClass = Mapper.class)
@ConfigurationPropertiesScan("io.github.atengk.solid")
@EnableDubbo(scanBasePackages = "io.github.atengk.solid.cloud.system.facade")
public class SolidCloudSystemApplication {

    private static final String FACADE_PACKAGE_PREFIX = "io.github.atengk.solid.cloud.system.facade.";

    /**
     * 微服务系统启动壳主入口。
     *
     * @param args 启动命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(SolidCloudSystemApplication.class, args);
    }

    /**
     * 将 {@code facade} 包内 {@code @DubboService} 门面从按类型自动注入候选集中排除，
     * 避免与 {@code system} 原生 {@code Remote*ServiceImpl} 触发 {@code NoUniqueBeanDefinitionException} 或自注入，
     * 同时不影响 Dubbo {@code ServiceBean} 按 Bean 名称引用并导出服务。
     *
     * @return 容器后置处理器
     */
    @Bean
    static BeanFactoryPostProcessor dubboFacadeAutowireIsolationPostProcessor() {
        return beanFactory -> {
            for (String beanName : beanFactory.getBeanDefinitionNames()) {
                BeanDefinition bd = beanFactory.getBeanDefinition(beanName);
                String className = bd.getBeanClassName();
                if (className != null && className.startsWith(FACADE_PACKAGE_PREFIX)) {
                    bd.setAutowireCandidate(false);
                }
            }
        };
    }
}
