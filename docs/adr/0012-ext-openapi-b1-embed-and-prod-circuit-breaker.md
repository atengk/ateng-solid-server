# ADR-0012: 开发期接口文档开关（`ext-openapi`）同源内嵌方案 B1、零网关聚合与生产三重熔断决策

- **状态**：`Accepted`
- **日期**：`2026-12-06`
- **作者**：Ateng
- **关联模块**：`ateng-solid-ext-openapi`、`ateng-solid-bootstrap`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [`atengk/ateng-boot#1201` (`B37`)](https://github.com/atengk/ateng-boot/issues/1201) · [`phase2-pluggable-extensions-blueprint.md`](../../../docs/specs/phase2-pluggable-extensions-blueprint.md)

---

## 1. 背景与难以逆转的约束

作为第二阶段 Wave 1 的开发期可插拔扩展，`ateng-solid-ext-openapi` 须在“零数据库负担、零生产泄漏面、零网关侵入”的前提下为开发者提供免手工复制令牌的 Swagger UI 联调体验。核查 `ateng-boot-openapi`（`B37`）与 `ateng-cloud-gateway` 源码确认三类必须通过不可逆架构边界锁定的风险：

1. **底座默认激活与单开关漂移风险**：`ateng-boot-openapi` 的 `OpenApiProperties.enabled` Java 默认值为 `true`（仅在显式探测到 `ateng.boot.openapi.enabled=false` 时由底座 `OpenApiEnvironmentPostProcessor` 联动压低 `springdoc.*`）。若上层仅声明 `ateng.solid.ext.openapi.enabled=false` 而未前置联动，引入扩展依赖即会意外激活文档端点；且若 `prod` 配置留有环境变量占位符，运维误注入环境变量将击穿文档防线；
2. **Cloud 网关零聚合与同源凭证隔离矛盾**：`ateng-cloud-gateway v1.1.1` 仅包含 `OpenApiGuardFilter` 四模守卫而不具备 SpringDoc 微服务聚合能力；同时 `cloud-auth` 与 `cloud-system` 默认开启全站 `same-token.global-check`，若不加区分直接放行所有端口路径会破坏同源零信任边界，而在网关侧强行聚合又违背精简网关定位；
3. **B1 同源内嵌文档与生产反代安全边界**：管理端内嵌 Swagger UI 依赖同源 `/swagger-ui` 与 `/v3/api-docs` 加载及实时读取前端会话上下文，一旦将文档反代路径打入生产 Nginx 镜像或允许非 `super_admin` 访问，将扩大生产攻击面。

---

## 2. 核心架构决策

### 2.1 三壳共享装配、单开关联动与 `prod` Fail-Fast 物理熔断
- **决策**：
  1. **零侵入薄模块三壳共享**：`ateng-solid-ext-openapi` 仅向内依赖 `ateng-solid-common` 与 `ateng-boot-openapi`（零数据表、零 Flyway、零菜单种子、零错误码），同步挂载至 `bootstrap`、`cloud-auth` 与 `cloud-system` 以统一 `satoken-admin` 锁头与分组装配；其 `SolidExtensionDescriptor` 声明 `isMonolithOnlyForFrontend() == true` 与 `isTenantPackageGated() == false`，确保 `AdminProfileVO.enabledExtensions` 仅在单体非 `prod` 态返回 `"openapi"`，Cloud 统一网关前端不暴露 B1 入口；
  2. **前置 `ExtOpenApiEnvironmentPostProcessor` 单开关收敛与 `prod` 强阻断**：优先于底座 `OpenApiEnvironmentPostProcessor` 执行——当 `ateng.solid.ext.openapi.enabled` 缺省或非 `true` 时自动写入 `ateng.boot.openapi.enabled=false` 收口单开关语义；当激活 `prod*` Profile 且检测到 `ext.openapi`、`ateng.boot.openapi` 或 `springdoc.*` 任一开关为 `true` 时直接 Fail-Fast 抛异常阻断启动（叠加各 `application-prod.yml` 硬编码 `false` 与 `ProductionSanityChecker` 构成**生产三重熔断**）；
  3. **非空动态分组与白标联动**：按 `auth`、`system`、`ext` 控制器实际存在性动态注册非空分组（`01-auth` / `02-system` / `03-extensions`），消除 Cloud 单壳或 `ext=off` 下的空白分组。

### 2.2 零网关聚合、Cloud 直连静态白名单与 Vite-Only 代理边界
- **决策**：
  1. **Cloud 零网关聚合与有限直连放行**：严守 `cloud-gateway` 不聚合文档红线（网关维持 `openapi.enabled: false` 与 `DISABLED`）；仅在 `cloud-auth` 与 `cloud-system` 的 `application-dev.yml` 扩展围栏内将文档静态资源与 OpenAPI JSON 路径加入 `ateng.boot.satoken.same-token.excludes`，业务接口 `/admin/**` 保持 `global-check` 零信任不削弱；开启文档的 `dev`/`test` 环境启用 `B37` `auto-whitelist=true` 与 `PUBLIC`（`GuardMode.NONE`），保证 `<iframe src>` 零二次口令加载而接口执行仍严格受 `satoken-admin` 保护；
  2. **Nginx 零文档代理红线**：双轨管理端生产 Nginx 镜像模板严禁添加 `/swagger-ui`、`/v3/api-docs` 与 `/docs` 代理；仅在前端工程 Vite `server.proxy` 与 `preview.proxy` 中通过 `EXT:OPENAPI_PROXY` 围栏配置代理以支撑方案 B1；
  3. **同源注入与二级角色门禁**：前端 `/ext/openapi` 通过包装同源 `iframe.contentWindow.fetch`（限定同源 `/admin/` 前缀）实时读取 Pinia `satoken-admin` 与 `X-Tenant-Id`（开启“跟随当前登录态”时动态覆盖、关闭时完全退让给原生 `Authorize`）；入口与路由仅对 `super_admin` 开放，扩展未启用/Cloud/`prod` 下访问 `/ext/openapi` 落入 `/404`，单体启用态下非 `super_admin` 直输 URL 拦截跳转 `/403`，且超管切租户观察态时保持可见与页签不断开。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **Cloud 文档形态** | 在 `ateng-solid-cloud-gateway` 引入 `springdoc-webflux-ui` 做 Nacos 动态服务聚合 | 底座网关 `v1.1.1` 仅有守卫无聚合器，在网关引入文档渲染与跨服拉取增加网关体积、权限穿透面与运行时依赖 |
| **前端生产代理** | 在 Nginx 模板加环境变量条件分支按需代理 `/swagger-ui` | 违背“生产镜像物理无文档代理口”原则，一旦环境变量误配即直接暴露内部接口契约 |
| **`prod` 异常开启处置** | 检测到 `prod` 下开启文档开关时仅打印 `WARN` 并静默压回 `false` | 掩盖配置漂移与违规注入问题，Fail-Fast 阻断启动能确保安全错误配置在发布验证瞬间暴露 |
| **文档页鉴权方案** | 开启 `OpenApiGuardFilter` `BASIC` 或要求手工复制 `satoken-admin` | 破坏 B1 开箱即用及超管切换租户视角后即时调试的无缝体验；接口执行本身已受 `satoken-admin` 保护 |
| **B1 注入技术路线** | 仅依赖 `window.ui.getConfigs().requestInterceptor` 事后挂载 | Swagger UI 5 初始化 `window.ui` 存在异步加载时序竞态；包装同源 `contentWindow.fetch` 零竞态且支持开关即时切换 |

---

## 4. 关联后果与约束

1. **对 `customize.sh` 1.2 脚手架裁剪**：`extensions-manifest.mjs` 登记 `id: "openapi"` 并置 `skipProdFiles: true`（`--mode brand` 绝不修改 `application-prod.yml`）；`--mode full` 未选 `openapi` 时连同 `ateng-solid-ext-openapi`、宿主依赖与配置围栏、`application-dev.yml` 放行段、双端模块目录、Vite 代理围栏及 `.env.example` 开关一并物理净除。
2. **对现有契约测试**：`CloudAuthRuntimeAndAuditTest`、`CloudConfigTemplatesContractTest` 与 `ArchitectureGuardTest`（规则 13、16、18）继续作为刚性基线，任何 YAML/Nacos 围栏新增不得破坏既有 `prod`/`test`/网关零文档断言。
