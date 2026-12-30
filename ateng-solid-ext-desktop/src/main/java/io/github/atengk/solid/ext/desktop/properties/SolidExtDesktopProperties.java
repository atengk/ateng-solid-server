package io.github.atengk.solid.ext.desktop.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 跨平台桌面端发版与终端治理扩展强类型配置属性（前缀 {@code ateng.solid.ext.desktop}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.desktop")
public class SolidExtDesktopProperties {

    /**
     * 扩展总开关（默认关闭，遵守双层可选零装配约定）
     */
    private boolean enabled = false;

    /**
     * 是否允许登记明文 {@code http://} 安装包下载地址（默认关闭；生产环境启动守卫强制阻断开启）
     */
    private boolean allowHttpDownloadUrl = false;

    /**
     * 匿名远程擦除防伪签名允许的最大时钟偏移窗（默认 300 秒）
     */
    private Duration proofMaxSkew = Duration.ofSeconds(300);

    /**
     * 匿名远程擦除一次性防重放 {@code nonce} 缓存 TTL（默认 10 分钟）
     */
    private Duration proofNonceTtl = Duration.ofMinutes(10);

    /**
     * 公开更新与擦除端点应用层辅助限流基线（次/分钟，默认 120）
     */
    private int publicRateLimitPerMinute = 120;
}
