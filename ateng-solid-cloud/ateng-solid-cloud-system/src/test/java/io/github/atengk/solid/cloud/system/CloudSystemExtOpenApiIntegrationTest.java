package io.github.atengk.solid.cloud.system;

import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ateng-solid-cloud-system} 对 {@code ext-openapi} 的直连非空分组（{@code 02-system} 与 {@code 03-extensions}）、
 * {@code dev} 静态文档有限白名单、{@code /admin/**} {@code Same-Token} 零信任防线及五档围栏配置验证测试。
 *
 * @author Ateng
 * @since 2026-12-06
 */
@SpringBootTest(
        classes = SolidCloudSystemApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.ext.openapi.enabled=true",
                "ateng.solid.ext.file.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "ateng.boot.satoken.same-token.excludes[0]=/actuator/**",
                "ateng.boot.satoken.same-token.excludes[1]=/error",
                "ateng.boot.satoken.same-token.excludes[2]=/favicon.ico",
                "ateng.boot.satoken.same-token.excludes[3]=/docs",
                "ateng.boot.satoken.same-token.excludes[4]=/doc",
                "ateng.boot.satoken.same-token.excludes[5]=/swagger-ui.html",
                "ateng.boot.satoken.same-token.excludes[6]=/swagger-ui/**",
                "ateng.boot.satoken.same-token.excludes[7]=/v3/api-docs/**",
                "ateng.boot.satoken.same-token.excludes[8]=/webjars/**",
                "ateng.boot.satoken.same-token.excludes[9]=/swagger-resources/**",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_ext_openapi_on;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemExtOpenApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("Cloud 系统壳启用 ext-openapi 与业务扩展时仅暴露 02-system/03-extensions 且 /admin/** 保持 Same-Token 强校验")
    void shouldExposeSystemAndExtensionGroupsWithSameTokenIsolation() throws Exception {
        RemoteExtensionDubboFacade extensionFacade = applicationContext.getBean(RemoteExtensionDubboFacade.class);
        List<ExtensionDescriptorDTO> systemExtensions = extensionFacade.listSystemExtensions();
        assertThat(systemExtensions)
                .anySatisfy(descriptor -> {
                    assertThat(descriptor.getExtensionId()).isEqualTo("openapi");
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isTrue();
                    assertThat(descriptor.isExposeBeforeLogin()).isFalse();
                });

        assertThat(applicationContext.getBeansOfType(GroupedOpenApi.class).values())
                .extracting(GroupedOpenApi::getGroup)
                .containsExactlyInAnyOrder("02-system", "03-extensions")
                .doesNotContain("01-auth", "default");

        // 1. 静态文档端点免 Same-Token 可匿名浏览分组与规范
        mockMvc.perform(get("/v3/api-docs/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.urls").isArray());
        mockMvc.perform(get("/v3/api-docs/02-system"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs/03-extensions"))
                .andExpect(status().isOk());

        // 2. /admin/** 无 SA-SAME-TOKEN 直连仍被拦截返回 403
        mockMvc.perform(get("/admin/system/user/page"))
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("Cloud 系统壳五档 YAML、共享样例与 Nacos 模板应当完整匹配 EXT:OPENAPI_CFG 围栏基线")
    void shouldMatchFiveTierOpenApiFencesInCloudSystemYamlAndTemplates() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadClassPathYaml(loader, "sys-base", "application.yml");
        PropertySource<?> dev = loadClassPathYaml(loader, "sys-dev", "application-dev.yml");
        PropertySource<?> testYaml = loadClassPathYaml(loader, "sys-test", "application-test.yml");
        PropertySource<?> prod = loadClassPathYaml(loader, "sys-prod", "application-prod.yml");
        PropertySource<?> example = loadClassPathYaml(loader, "sys-example", "application-local.example.yml");

        assertThat(base.getProperty("ateng.solid.ext.openapi.enabled"))
                .isEqualTo("${SOLID_EXT_OPENAPI_ENABLED:false}");
        assertThat(dev.getProperty("ateng.solid.ext.openapi.enabled"))
                .isEqualTo("${SOLID_EXT_OPENAPI_ENABLED:true}");
        assertThat(testYaml.getProperty("ateng.solid.ext.openapi.enabled")).isEqualTo(false);
        assertThat(prod.getProperty("ateng.boot.openapi.enabled")).isEqualTo(false);
        assertThat(prod.getProperty("ateng.solid.ext.openapi.enabled")).isEqualTo(false);
        assertThat(example.getProperty("ateng.solid.ext.openapi.enabled"))
                .isEqualTo("${SOLID_EXT_OPENAPI_ENABLED:false}");

        List<String> excludes = readList(dev, "ateng.boot.satoken.same-token.excludes");
        assertThat(excludes).containsExactly(
                "/actuator/**",
                "/error",
                "/favicon.ico",
                "/docs",
                "/doc",
                "/swagger-ui.html",
                "/swagger-ui/**",
                "/v3/api-docs/**",
                "/webjars/**",
                "/swagger-resources/**"
        );
        assertThat(excludes).noneMatch(path -> path.startsWith("/admin"));

        Path serverRoot = locateServerRoot();
        PropertySource<?> sharedExample = loader.load("cloud-shared",
                        new FileSystemResource(serverRoot.resolve("ateng-solid-cloud/application-cloud-local.example.yml")))
                .getFirst();
        assertThat(sharedExample.getProperty("ateng.solid.ext.openapi.enabled"))
                .isEqualTo("${SOLID_EXT_OPENAPI_ENABLED:false}");

        PropertySource<?> nacosSystem = loader.load("nacos-system",
                        new FileSystemResource(serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml")))
                .getFirst();
        assertThat(nacosSystem.getProperty("ateng.solid.ext.openapi.enabled"))
                .isEqualTo("${SOLID_EXT_OPENAPI_ENABLED:false}");
    }

    private static List<String> readList(PropertySource<?> source, String prefix) {
        List<String> items = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            Object val = source.getProperty(prefix + "[" + i + "]");
            if (val == null) {
                break;
            }
            items.add(String.valueOf(val));
        }
        return items;
    }

    private static PropertySource<?> loadClassPathYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static Path locateServerRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && current != null; i++) {
            if (Files.isRegularFile(current.resolve("pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-cloud/pom.xml"))) {
                return current;
            }
            if (Files.isRegularFile(current.resolve("ateng-solid-server/pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-server/ateng-solid-cloud/pom.xml"))) {
                return current.resolve("ateng-solid-server");
            }
            current = current.getParent();
        }
        throw new IllegalStateException("无法定位 ateng-solid-server 仓库根目录");
    }
}
