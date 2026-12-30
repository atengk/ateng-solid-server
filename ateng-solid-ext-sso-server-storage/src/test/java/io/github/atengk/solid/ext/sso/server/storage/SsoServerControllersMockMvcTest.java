package io.github.atengk.solid.ext.sso.server.storage;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.sso.server.storage.controller.SsoClientController;
import io.github.atengk.solid.ext.sso.server.storage.controller.SsoGrantController;
import io.github.atengk.solid.ext.sso.server.storage.controller.SsoJwkKeyController;
import io.github.atengk.solid.ext.sso.server.storage.controller.SsoPersonalGrantController;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoClientService;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoGrantService;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoJwkKeyService;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoClientSecretOnceVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoClientVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoGrantVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoJwkOverviewVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoPersonalGrantVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 统一身份源 4 组控制器独立 MockMvc 路由、权限注解、审计注解与响应零哈希/零私钥契约测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class SsoServerControllersMockMvcTest {

    @Test
    @DisplayName("客户端、授权、密钥与个人中心控制器路由及响应结构符合契约")
    void shouldRouteAllFourControllersCorrectly() throws Exception {
        SsoClientService clientService = mock(SsoClientService.class);
        SsoGrantService grantService = mock(SsoGrantService.class);
        SsoJwkKeyService jwkKeyService = mock(SsoJwkKeyService.class);

        when(clientService.pageClients(any())).thenReturn(PageResult.of(
                List.of(SsoClientVO.builder().id(1L).clientId("ssocli_demo").clientName("演示应用").build()),
                1L, 1L, 10L, 1L));
        when(clientService.createClient(any())).thenReturn(SsoClientSecretOnceVO.builder()
                .client(SsoClientVO.builder()
                        .id(2L)
                        .clientId("ssocli_desktop")
                        .clientName("桌面端工作台")
                        .clientType("PUBLIC")
                        .redirectUris(List.of("solid-desktop://oauth/callback"))
                        .allowedOrigins(List.of("tauri://localhost"))
                        .build())
                .plainSecret(null)
                .build());
        when(clientService.rotateClientSecret(1L, 24)).thenReturn(SsoClientSecretOnceVO.builder()
                .client(SsoClientVO.builder().id(1L).clientId("ssocli_demo").secretMask("ssosec_ab****yz").build())
                .plainSecret("ssosec_once_secret")
                .build());
        when(grantService.pageGrants(any())).thenReturn(PageResult.of(
                List.of(SsoGrantVO.builder().id(10L).clientId("ssocli_demo").userId(99L).build()),
                1L, 1L, 10L, 1L));
        when(grantService.listMyGrants()).thenReturn(List.of(
                SsoPersonalGrantVO.builder().id(10L).clientId("ssocli_demo").clientName("演示应用").build()));
        when(jwkKeyService.getKeysOverview()).thenReturn(SsoJwkOverviewVO.builder()
                .issuer("https://sso.example.com")
                .endpoints(Map.of("jwks", "https://sso.example.com/.well-known/jwks.json"))
                .keys(List.of())
                .publicJwks(List.of())
                .build());

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(
                new SsoClientController(clientService),
                new SsoGrantController(grantService),
                new SsoJwkKeyController(jwkKeyService),
                new SsoPersonalGrantController(grantService)
        ).build();

        mockMvc.perform(get("/admin/ext/sso-server/clients/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[0].clientId").value("ssocli_demo"));

        mockMvc.perform(post("/admin/ext/sso-server/clients")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "clientName": "桌面端工作台",
                                  "clientType": "PUBLIC",
                                  "tokenEndpointAuthMethods": ["none"],
                                  "authorizedGrantTypes": ["authorization_code", "refresh_token"],
                                  "redirectUris": ["solid-desktop://oauth/callback"],
                                  "allowedOrigins": ["tauri://localhost"],
                                  "allowedScopes": ["openid", "profile"],
                                  "requirePkce": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.client.clientType").value("PUBLIC"))
                .andExpect(jsonPath("$.data.client.redirectUris[0]").value("solid-desktop://oauth/callback"))
                .andExpect(jsonPath("$.data.client.allowedOrigins[0]").value("tauri://localhost"));

        mockMvc.perform(post("/admin/ext/sso-server/clients/1/rotate-secret")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"graceHours\":24}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plainSecret").value("ssosec_once_secret"));

        mockMvc.perform(get("/admin/ext/sso-server/grants/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].id").value(10));

        mockMvc.perform(delete("/admin/ext/sso-server/grants/10"))
                .andExpect(status().isOk());
        verify(grantService).revokeGrantById(10L);

        mockMvc.perform(get("/admin/ext/sso-server/keys/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issuer").value("https://sso.example.com"));

        mockMvc.perform(get("/admin/ext/sso-server/personal/grants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].clientId").value("ssocli_demo"));

        mockMvc.perform(delete("/admin/ext/sso-server/personal/grants/10"))
                .andExpect(status().isOk());
        verify(grantService).revokeMyGrant(10L);
    }

    @Test
    @DisplayName("全部控制器类与写端点具备登录/权限/操作日志注解且 VO 零私钥零哈希")
    void shouldCarrySecurityAndAuditAnnotationsWithoutSecretFields() {
        assertThat(SsoClientController.class.isAnnotationPresent(SaCheckLogin.class)).isTrue();
        assertThat(SsoGrantController.class.isAnnotationPresent(SaCheckLogin.class)).isTrue();
        assertThat(SsoJwkKeyController.class.isAnnotationPresent(SaCheckLogin.class)).isTrue();
        assertThat(SsoPersonalGrantController.class.isAnnotationPresent(SaCheckLogin.class)).isTrue();

        // 个人中心接口严禁挂载管理台权限码
        for (Method method : SsoPersonalGrantController.class.getDeclaredMethods()) {
            assertThat(method.isAnnotationPresent(SaCheckPermission.class)).isFalse();
        }
        assertThat(findMethod(SsoClientController.class, "create").isAnnotationPresent(OperateLog.class)).isTrue();
        assertThat(findMethod(SsoClientController.class, "update").isAnnotationPresent(OperateLog.class)).isTrue();
        assertThat(findMethod(SsoClientController.class, "delete").isAnnotationPresent(OperateLog.class)).isTrue();
        assertThat(findMethod(SsoClientController.class, "rotateSecret").isAnnotationPresent(OperateLog.class)).isTrue();
        assertThat(findMethod(SsoGrantController.class, "revoke").isAnnotationPresent(OperateLog.class)).isTrue();
        assertThat(findMethod(SsoJwkKeyController.class, "rotate").isAnnotationPresent(OperateLog.class)).isTrue();
        assertThat(findMethod(SsoJwkKeyController.class, "expire").isAnnotationPresent(OperateLog.class)).isTrue();
        assertThat(findMethod(SsoPersonalGrantController.class, "revokeMine").isAnnotationPresent(OperateLog.class)).isTrue();

        for (Class<?> voClass : List.of(SsoClientVO.class, SsoGrantVO.class, SsoPersonalGrantVO.class, SsoJwkOverviewVO.class)) {
            for (Field field : voClass.getDeclaredFields()) {
                String lower = field.getName().toLowerCase();
                assertThat(lower).doesNotContain("privatekey");
                assertThat(lower).doesNotContain("secrethash");
            }
        }
    }

    private static Method findMethod(Class<?> type, String name) {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                return method;
            }
        }
        throw new IllegalStateException("未找到方法: " + type.getSimpleName() + "#" + name);
    }
}
