package io.github.atengk.solid.cloud.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * {@code ateng-solid-cloud-gateway} 边缘零信任网关启动壳主程序。
 *
 * <p>独占 WebFlux / Netty 响应式运行时，统一收敛入站路由、CORS 跨域托管、Sa-Token 集中鉴权、
 * Same-Token 注入、超级管理员租户切换收敛及响应式管理面防御；严禁在此启动壳编写业务逻辑、
 * 自定义过滤器或绕过下游权威校验的 {@code GatewayTenantSwitchValidator}。</p>
 *
 * @author Ateng
 * @since 2026-11-29
 */
@SpringBootApplication
public class SolidCloudGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(SolidCloudGatewayApplication.class, args);
    }
}
