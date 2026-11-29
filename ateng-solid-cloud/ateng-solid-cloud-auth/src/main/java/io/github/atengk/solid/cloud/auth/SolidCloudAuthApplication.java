package io.github.atengk.solid.cloud.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * ateng-solid 微服务认证启动壳主类：同源装配 {@code auth}、{@code security} 与 {@code common}，
 * 严禁包含任何持久层或系统域实现，通过 Dubbo 消费端与跨服异步审计桥协同工作。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@SpringBootApplication(scanBasePackages = "io.github.atengk.solid")
@ConfigurationPropertiesScan("io.github.atengk.solid")
public class SolidCloudAuthApplication {

    /**
     * 微服务认证启动壳主入口。
     *
     * @param args 启动命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(SolidCloudAuthApplication.class, args);
    }
}
