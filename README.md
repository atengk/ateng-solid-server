# ateng-solid-server

**ateng-solid-server** 是 **ateng-solid** 全端开源上层框架的后端核心，基于独立通用的 [`ateng-boot`](https://github.com/atengk/ateng-boot) 与 [`ateng-cloud`](https://github.com/atengk/ateng-cloud) 基础设施底座构建，采用 **“5 模块共享业务与安全核 + `bootstrap` 单体壳 + `ateng-solid-cloud/*` 微服务三壳”同源双装配架构**（共 9 个源码模块 / 11 个 Maven Reactor 单元）。它既是验证并完善 `ateng-boot` / `ateng-cloud` 的实战工程，也为二开扩展行业业务模块（`biz-*`）提供纯净、零补丁的后端脚手架内核。

---

## 1. 工程定位与双态模块拓扑

- **架构形态**：Java 21 LTS（虚拟线程）+ Spring Boot + `ateng-boot` / `ateng-cloud` Maven 多模块（精确依赖版本见 [父 POM](./pom.xml)）。
- **Maven 模块划分**（`groupId: io.github.atengk`，基础包名 `io.github.atengk.solid.*`）：
  1. [`ateng-solid-common`](./ateng-solid-common/README.md)：全局常量（含跨壳共享 `101005`）、通用错误码（`100xxx`）、基础枚举与上下文辅助；
  2. [`ateng-solid-system-api`](./ateng-solid-system-api/README.md)：系统域纯 Java 契约接口（`Remote*Service` 共 17 方法）、10 个跨模块 DTO/Command 与错误码（`102xxx`）；
  3. [`ateng-solid-security`](./ateng-solid-security/README.md)：零持久层跨启动壳共享安全护栏模块（`Sa-Token` 权限装载、超管切租户、租户 `101005` 可用性守卫、操作审计跨壳桥接）；
  4. [`ateng-solid-system`](./ateng-solid-system/README.md)：系统管理域实现（`/admin/system/**`、租户与套餐、RBAC + `@DataScope`、组织、枚举/字典、参数、双审计幂等落库与 Flyway 域内迁移脚本）；
  5. [`ateng-solid-auth`](./ateng-solid-auth/README.md)：认证与会话中心（`/admin/auth/**`、`loginType="admin"`、验证码、防爆破、在线会话、`101xxx`）；
  6. [`ateng-solid-bootstrap`](./ateng-solid-bootstrap/README.md)：单体聚合启动入口、`application*.yml`、本地事件装配、可观测管理面与 17 条 ArchUnit 架构守卫；
  7. [`ateng-solid-cloud`](./ateng-solid-cloud/README.md)：基于 `gateway + nacos + dubbo` 极简三件套的微服务三壳聚合目录：
     - [`ateng-solid-cloud-gateway`](./ateng-solid-cloud/ateng-solid-cloud-gateway/README.md)（WebFlux 边缘网关 `28100/29100`）
     - [`ateng-solid-cloud-auth`](./ateng-solid-cloud/ateng-solid-cloud-auth/README.md)（无数据库认证壳 `28101/29101`）
     - [`ateng-solid-cloud-system`](./ateng-solid-cloud/ateng-solid-cloud-system/README.md)（系统数据壳 `28102/29102` + Triple `30102`）。

---

## 2. 首期 MVP 范围

1. **认证与会话**：管理端登录（`/admin/auth/**`、`satoken-admin`）、可开关图形验证码、防爆破、个人资料与 PBKDF2 改密、在线会话强退。
2. **多租户与套餐**：行级多租户（`tenant_id BIGINT`，平台默认租户 `0` / 编码 `000000`）、租户套餐（`sys_tenant_package`）能力上限控制、平台超管受控切换租户视角。
3. **组织与 RBAC**：用户（含头像上传与 Excel 导入导出）、角色（含 5 级 `@DataScope` 数据权限）、菜单权限树、部门树、岗位。
4. **枚举、字典与参数**：上层自建控制器接管静态枚举端点 `/admin/system/enums`（`@SaCheckLogin` 管控）、动态数据字典 `sys_dict` 与系统参数 `sys_config`。
5. **操作与登录审计**：登录日志、操作审计日志（`@OperateLog` SPI 异步落库）。
6. **RBAC 防提权与多租户安全加固**：`RbacPrivilegeGuard`、`TenantConfigConsistencyValidator`、确定性 `@FieldEncrypt`（手机号/邮箱）与 `@FieldSensitive` 列表脱敏、`X-Tenant-Id` 与跨租户越权防线。
7. **两级缓存与自适应 Redis 降级**：激活 Caffeine `TwoLevelCacheManager` 加速权限/字典/参数缓存，支持测试期无 Redis 自动内存降级、分布式导入信号量与 `@RateLimiter` 防刷。
8. **可观测管理面与双端口治理**：`ateng-solid-bootstrap` 独占接入 `ateng-boot-observability`，落地 `prod` 物理管理端口隔离（`--mgmt-port`）、Liveness/Readiness 分级探针、Prometheus 指标与受控 `/actuator/pre-stop` 优雅排空（详见 [`ADR-0007`](./docs/adr/0007-observability-and-actuator-governance.md)）。

---

## 3. 运行环境、启动脚本与测试

- **运行基线**：OpenJDK 21 LTS + Apache Maven 3.9+ + MySQL 8.4 LTS / PostgreSQL 15+ + Redis 8.x（Schema 演进采用 `ateng-boot-flyway` `{vendor}` 多方言目录分流）。
- **五档分层配置**：默认 `dev` 自动导入 `.gitignore` 忽略的 `application-local.yml`（模板见 `application-local.example.yml`）；`prod` 强制零默认值 `${SOLID_*}`（`SOLID_DB_URL`、`SOLID_DB_USERNAME`、`SOLID_DB_PASSWORD` 等）Fail-Fast 注入敏感凭据与分级连接池/文件日志；`test` 依托 H2（`MODE=MySQL` / `MODE=PostgreSQL`）与内存降级 100% 离线自洽并物理隔离本地配置。
- **服务启停与构建脚本（[`scripts/server.sh`](./scripts/server.sh)）**：支持源码仓内开发联调与独立 Fat JAR 生产部署两种形态（无子命令时默认输出 `--help`；所有带值选项兼容 `--opt=val` 写法，支持通过 `--jvm-opts`、`--app-args`、`SOLID_APP_ARGS` 及末尾 `--` 向 `SpringApplication` 透传参数）：

```bash
# 0. 查看完整参数说明（无参默认等同于 --help）
bash scripts/server.sh

# 1. 源码仓内：巡检、增量构建并后台启动（dev 默认加载 application-local.yml）
bash scripts/server.sh check
bash scripts/server.sh start --build
bash scripts/server.sh start --port=28105 --jvm-opts="-Xms512m -Xmx1g" -- --logging.level.root=DEBUG
bash scripts/server.sh status
bash scripts/server.sh logs -f

# 2. 独立部署态（将 ateng-solid-bootstrap-*.jar 与 scripts/server.sh 同置运行目录；prod 默认双端口 --mgmt-port=29100 并以 /actuator/health/readiness 探活）：
bash scripts/server.sh start --profile prod --mgmt-port=29100 --env-file .env.prod --app-args "--spring.main.lazy-initialization=true"
bash scripts/server.sh logs --error -n 200
bash scripts/server.sh stop
```
- **微服务三壳协同运维脚本（[`scripts/cloud.sh`](./scripts/cloud.sh)）**：支持按 `system ➔ auth ➔ gateway` 依赖序拉起、按逆序优雅停机（`< 20s`）及 `Nacos` 连通性前置巡检（共享配置文件见 [`ateng-solid-cloud/application-cloud-local.example.yml`](./ateng-solid-cloud/application-cloud-local.example.yml)）：

```bash
bash scripts/cloud.sh check
bash scripts/cloud.sh start all --build
bash scripts/cloud.sh status
bash scripts/cloud.sh stop
```
- **单仓白标脱壳定制（[`scripts/customize.sh`](./scripts/customize.sh)）**：若需连同前端与根仓整体重构（含 `monorepo` 合并），请返回根工作区执行根仓 `scripts/customize.sh`；若仅独立检出 `ateng-solid-server` 单仓做后端二开，可直接在当前仓内使用单仓模式：

```bash
# 1. 演练全量脱壳（改写 Maven 坐标、基础 5 个子模块、Java 根包、Solid* 类前缀、配置/环境变量前缀与初始口令）
bash scripts/customize.sh \
  --mode full --topology single \
  --slug acme-erp --package com.acme.erp \
  --brand "Acme ERP" --title "星辰 ERP 服务" \
  --dry-run --json

# 2. 执行全量脱壳并自动运行 mvn clean test -B -T 1C -nsu 验收（无 Node 22+ 主机可用下方容器替代）
bash scripts/customize.sh --mode full --topology single \
  --slug acme-erp --package com.acme.erp --brand "Acme ERP" --title "星辰 ERP 服务" --verify

# 3. 轻度换标（保留 Java 包名与模块名，仅更换应用名、DB/Redis 前缀与 V1.0.1 种子口令）
bash scripts/customize.sh --mode brand --topology single \
  --slug star-oa --brand "Star OA" --title "星耀协同办公服务" --init-password "YourInit@2026"

# 4. 纯 Java 主机未装 Node.js >= 22 时的容器零安装执行方式
docker run --rm -v "$PWD:/work" -w /work node:22-alpine \
  node scripts/customize/index.mjs --mode full --topology single --slug acme-erp --package com.acme.erp --brand "Acme ERP" --title "星辰 ERP 服务" --dry-run --json
```

> 门禁提示：脱壳脚本只改写上层 `ateng-solid` 自身标识，严格保护 `ateng-boot` / `ateng-cloud` 底座依赖及本机 `application-local.yml`；若当前处于 `dev` 联调期且 `pom.xml` 仍使用 `-SNAPSHOT` 底座版本，默认将被门禁拦截（正式开新项目请基于已锁版 `main` 分支，测试联调可传 `--allow-prerelease` 放行）。
- **核心规范入口**：
  - 独立开发行为准则：[`AGENTS.md`](./AGENTS.md)
  - 底层零补丁与跨仓联调门禁 SOP（同步副本）：[`docs/agents/foundation-first-gate.md`](./docs/agents/foundation-first-gate.md)
  - 跨端契约规范（同步副本）：[`docs/agents/contracts.md`](./docs/agents/contracts.md)
  - 编码、架构拆解与注释规范（同步副本）：[`docs/agents/coding-standards.md`](./docs/agents/coding-standards.md)
  - 文档 1:1 保真规范（同步副本）：[`docs/agents/documentation-specification.md`](./docs/agents/documentation-specification.md)
  - 同源双装配守则：[`docs/agents/cloud-readiness.md`](./docs/agents/cloud-readiness.md)
  - 后端 AI 全景索引：[`llms.txt`](./llms.txt)
  - 上下文地图：[`CONTEXT-MAP.md`](./CONTEXT-MAP.md)
  - 架构决策记录：[`docs/adr/README.md`](./docs/adr/README.md)
  - 详细工程规范：[`database-and-flyway-spec.md`](./docs/specs/database-and-flyway-spec.md) | [`auth-rbac-and-datascope-spec.md`](./docs/specs/auth-rbac-and-datascope-spec.md) | [`api-and-error-codes-spec.md`](./docs/specs/api-and-error-codes-spec.md) | [`configuration-and-archunit-spec.md`](./docs/specs/configuration-and-archunit-spec.md) | [`system-engines-and-testing-spec.md`](./docs/specs/system-engines-and-testing-spec.md)

---

## 4. 开发协作与开源协议

- 仓库采用 `main`（稳定只读）+ `dev`（活跃开发）双分支，提交流程详见 [贡献指南 (`CONTRIBUTING.md`)](./CONTRIBUTING.md)，安全漏洞披露详见 [安全策略 (`SECURITY.md`)](./SECURITY.md)。
- 基于 [Apache License 2.0](./LICENSE) 协议开源。
