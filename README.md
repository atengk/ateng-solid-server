# ateng-solid-server

> **ateng-solid 全端企业级上层应用框架的后端核心服务** —— 基于独立通用的 [`ateng-boot`](https://github.com/atengk/ateng-boot) 与 [`ateng-cloud`](https://github.com/atengk/ateng-cloud) 基础设施底座构建，采用 **“5 模块共享业务与安全核 + 24 项官方可插拔扩展（含 `ext-job`、`ext-portal`、`ext-desktop`、`ext-workspace` 等，全量模块索引见 [`CONTEXT-MAP.md`](./CONTEXT-MAP.md) 与 [`llms.txt`](./llms.txt)） + `bootstrap` 单体壳 + `ateng-solid-cloud/*` 微服务三壳”同源双装配架构**（共 43 个源码模块 / 45 个 Maven Reactor 单元），对外提供完全对称的 `/admin/**`、`/app/**` 与纯公开匿名 `/portal/**` 强类型契约及双模容器化交付。

[![Java CI](https://github.com/atengk/ateng-solid-server/actions/workflows/ci.yml/badge.svg)](https://github.com/atengk/ateng-solid-server/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/atengk/ateng-solid-server?style=flat-square&color=blue)](https://github.com/atengk/ateng-solid-server/releases)
[![GHCR](https://img.shields.io/badge/GHCR-ateng--solid--server-0ea5e9?style=flat-square)](https://github.com/atengk/ateng-solid-server/pkgs/container/ateng-solid-server)
[![JDK](https://img.shields.io/badge/JDK-21%20LTS-orange.svg?style=flat-square)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3-brightgreen.svg?style=flat-square)](https://spring.io/projects/spring-boot)
[![AI-Ready](https://img.shields.io/badge/AI--Ready-llms.txt-00b4d8.svg?style=flat-square)](./llms.txt)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg?style=flat-square)](./LICENSE)

---

## 1. 工程架构与双态模块拓扑

- **技术形态**：Java 21 LTS（虚拟线程）+ Spring Boot + `ateng-boot` / `ateng-cloud` Maven 多模块（精确依赖版本见 [父 POM](./pom.xml)）。
- **核心设计**：5 个共享核心模块零改动同时装配单体与微服务启动壳；共享业务核严禁引入 Cloud、Dubbo、Reactive 与具体启动壳依赖（由 20 条共享核守卫 + 3 套 Cloud 壳 ArchUnit 规则硬保障）。

```mermaid
flowchart TD
    CLIENT["管理端 /admin/** 统一请求入口 (:28100)"] --> CHOICE{"同源双装配启动形态"}

    CHOICE -->|"单体壳"| BOOT["ateng-solid-bootstrap<br/>业务 :28100 · prod 管理 :29100"]
    CHOICE -->|"Cloud 微服务三壳"| GW["ateng-solid-cloud-gateway<br/>WebFlux 网关 :28100 · prod :29100"]

    GW -->|"/admin/auth/** + SA-SAME-TOKEN"| CAUTH["ateng-solid-cloud-auth<br/>无库认证壳 :28101 · prod :29101"]
    GW -->|"/admin/system/** + /admin/ext/** + /app/** + /portal/** + /open/** + /storage/local/download"| CSYS["ateng-solid-cloud-system<br/>系统数据壳 :28102 · prod :29102 · Triple :30102"]
    CAUTH <-->|"Dubbo 3 Triple + 异步审计 RPC"| CSYS

    BOOT --> CORE
    CAUTH --> AUTH & SEC
    CSYS --> SYS & SEC

    subgraph CORE["5 模块共享业务与安全核"]
        direction LR
        COMMON["ateng-solid-common<br/>常量 · 100xxx · 事件端口 · UA格式化"]
        API["ateng-solid-system-api<br/>纯 Java 契约 · 17 远程方法 · 102xxx"]
        SEC["ateng-solid-security<br/>权限装载 · 切租户 · 101005 · 审计桥"]
        SYS["ateng-solid-system<br/>RBAC · DataScope · 多租户 · Flyway"]
        AUTH["ateng-solid-auth<br/>登录 · 防爆破 · 不透明会话 · 101xxx"]
    end
```

### Maven 模块划分（`groupId: io.github.atengk`，基础包名 `io.github.atengk.solid.*`）

| 模块名称 | 定位与职责 | 核心产出 / 端口 | 详细文档 |
| :--- | :--- | :--- | :--- |
| `ateng-solid-common` | 共享原语与事件端口 | 全局常量（含 `101005`）、`100xxx` 错误码、强口令校验、`ClientAgentFormatUtil`、领域事件端口 | [README](./ateng-solid-common/README.md) · [CONTEXT](./ateng-solid-common/CONTEXT.md) |
| `ateng-solid-system-api` | 纯 Java 系统域契约 | 6 个 `Remote*Service`（29 方法）、跨模块 DTO/Command 与 `102xxx` 错误码 | [README](./ateng-solid-system-api/README.md) · [CONTEXT](./ateng-solid-system-api/CONTEXT.md) |
| `ateng-solid-security` | 跨壳共享安全护栏 | 零持久层 MVC 装配：权限加载、`100002` 切租户、`101005` 运行时拦截、`@OperateLog` 跨壳桥接 | [README](./ateng-solid-security/README.md) · [CONTEXT](./ateng-solid-security/CONTEXT.md) |
| `ateng-solid-system` | 系统管理域实现 | `/admin/system/**`、组织与 RBAC + 5 级 `@DataScope`、可开关多租户/套餐、500 行 Fesod 导入导出、MySQL/PostgreSQL 双方言 Flyway | [README](./ateng-solid-system/README.md) · [CONTEXT](./ateng-solid-system/CONTEXT.md) |
| `ateng-solid-auth` | 认证与会话中心 | `/admin/auth/**`、`satoken-admin`、可开关验证码、防爆破 `101004`、个人中心、不透明句柄强退 | [README](./ateng-solid-auth/README.md) · [CONTEXT](./ateng-solid-auth/CONTEXT.md) |
| `ateng-solid-ext-file` | Wave 1 文件与附件扩展 | `/admin/ext/file/**`、不可变台账、三态自适应上传、8KB 魔数闸、公开直链降级、独立 Flyway `ext_file`、`110xxx` | [README](./ateng-solid-ext-file/README.md) · [CONTEXT](./ateng-solid-ext-file/CONTEXT.md) |
| `ateng-solid-ext-notice` | Wave 1 通知与站内信扩展 | `/admin/ext/notice/**`、全员零扇出、惰性回执、双视角隔离、`NoticeSendService`、受控 SSE、独立 Flyway `ext_notice`、`111xxx` | [README](./ateng-solid-ext-notice/README.md) · [CONTEXT](./ateng-solid-ext-notice/CONTEXT.md) |
| `ateng-solid-ext-openapi` | Wave 1 开发期接口文档扩展 | 零库零表、`ateng.solid.ext.openapi.enabled` 单开关联动、`prod` 三重物理熔断、非空三分组、`satoken-admin` 对齐 | [README](./ateng-solid-ext-openapi/README.md) · [CONTEXT](./ateng-solid-ext-openapi/CONTEXT.md) |
| `ateng-solid-ext-auth-otp` | Wave 2 双通道验证码登录扩展 | 零库零表、`/admin/ext/auth-otp/send` + `sms`/`email` 登录、三维存储（Redis Lua / 有界内存）、`prod` 6 项熔断、`112xxx` | [README](./ateng-solid-ext-auth-otp/README.md) · [CONTEXT](./ateng-solid-ext-auth-otp/CONTEXT.md) |
| `ateng-solid-ext-auth-social-api` | Wave 2 社交登录纯契约边界层 | 零 Web/ORM/Dubbo 依赖、`RemoteSocialBindingService` 3 方法、零令牌 DTO/Command、`113xxx` 错误码 | [README](./ateng-solid-ext-auth-social-api/README.md) · [CONTEXT](./ateng-solid-ext-auth-social-api/CONTEXT.md) |
| `ateng-solid-ext-auth-social-auth` | Wave 2 社交登录协议切片 | 零库表、`/authorize` & `/callback`、7 平台归一、`B50` 动态回调、`SocialTicketStore`、`grantType="social"`、`SocialBindPostAuthenticateHook`、`prod` 6 项熔断 | [README](./ateng-solid-ext-auth-social-auth/README.md) · [CONTEXT](./ateng-solid-ext-auth-social-auth/CONTEXT.md) |
| `ateng-solid-ext-auth-social-storage` | Wave 2 社交绑定存储与管理切片 | `/admin/ext/auth-social/bindings/**`（锁定 `ownerTenantId`）、独立双库 Flyway `ext_auth_social`、`ext_user_social` 19 列与 `UserDeletedEvent` 同库联删 | [README](./ateng-solid-ext-auth-social-storage/README.md) · [CONTEXT](./ateng-solid-ext-auth-social-storage/CONTEXT.md) |
| `ateng-solid-ext-auth-mfa-api` | Wave 3 P0 MFA 纯契约边界层 | 零 Web/ORM/Dubbo 依赖、`RemoteMfaCredentialService` 4 方法、单开关联动 `ExtAuthMfaEnvironmentPostProcessor`、三档 `MfaEnforcePolicy`、`115xxx` 错误码 | [README](./ateng-solid-ext-auth-mfa-api/README.md) · [CONTEXT](./ateng-solid-ext-auth-mfa-api/CONTEXT.md) |
| `ateng-solid-ext-auth-mfa-auth` | Wave 3 P0 MFA 无库认证协议切片 | 零库表、`/setup/init`（`@Anonymous` 幂等）、`MfaAuthChallengeEvaluator`（双轨 `mfa:<userId>` `101004`）、`grantType="mfa"`（`isPrimaryLoginGrant=false`）、`prod` 6 项熔断 | [README](./ateng-solid-ext-auth-mfa-auth/README.md) · [CONTEXT](./ateng-solid-ext-auth-mfa-auth/CONTEXT.md) |
| `ateng-solid-ext-auth-mfa-storage` | Wave 3 P0 MFA 持久化与治理切片 | `/personal/**`（锁定 `ownerTenantId` 保活）& `/admin/**`（`54000~54002` 重置强退）、`ext_user_mfa` 加密 + 恢复码 PBKDF2 慢哈希 CAS、独立 Flyway `ext_auth_mfa`、`prod` 5 项熔断 | [README](./ateng-solid-ext-auth-mfa-storage/README.md) · [CONTEXT](./ateng-solid-ext-auth-mfa-storage/CONTEXT.md) |
| `ateng-solid-ext-job-local` | Wave 2 平台轻量定时任务与执行日志扩展 | `/admin/ext/job-local/**`、白名单受控动态任务、有界微批日志与单调快照、ANSI 两步清理、独立 Flyway `ext_job_local`、平台专属 `53000~53006`、`114xxx` | [README](./ateng-solid-ext-job-local/README.md) · [CONTEXT](./ateng-solid-ext-job-local/CONTEXT.md) |
| `ateng-solid-ext-open-platform` | Wave 3 P0 对外开放平台与出站 Webhook 扩展 | `/admin/ext/open-platform/**` & `/open/v1/ping`、HMAC-SHA256 + Nonce Fail-Closed、24h 双密钥轮换、`@OpenPlatformScope`、SSRF/3xx 防护、CAS 租约重试 + `CIRCUIT_OPEN` + 不可变重放、独立 Flyway `ext_open_platform`、`55000~55007`、`116xxx` | [README](./ateng-solid-ext-open-platform/README.md) · [CONTEXT](./ateng-solid-ext-open-platform/CONTEXT.md) |
| `ateng-solid-ext-desktop` | 第五阶段跨平台桌面端发版与终端治理扩展 | `/public/ext/desktop/**`（Tauri `204`/裸 JSON 更新清单 + 防伪 HMAC 离职穿透擦除）& `/admin/ext/desktop/**`、双库 Flyway `ext_desktop`（顺位 `280`）、`68000~68204` 种子、`129001~129013` 错误码 | [README](./ateng-solid-ext-desktop/README.md) · [CONTEXT](./ateng-solid-ext-desktop/CONTEXT.md) |
| `ateng-solid-ext-workspace` | 第五阶段个人效率工作空间与全局检索扩展 | `/admin/ext/workspace/{sync,directory,search}/**`（Local-First 3+1 表双向增量同步、脱敏同事通讯录、6 源虚拟线程 `1500ms` 降级全局检索）、双库 Flyway `ext_workspace`（顺位 `290`）、零菜单预留 `69000~69999`、`130001~130008` 错误码 | [README](./ateng-solid-ext-workspace/README.md) · [CONTEXT](./ateng-solid-ext-workspace/CONTEXT.md) |
| `ateng-solid-ext-job` | 分布式任务调度中心扩展（`ateng-job v1.0.0` 双模式） | 原生支持 `mode=embedded`（默认内嵌复用宿主库 + `ExtJobEmbeddedSecurityBridge` 直挂单 Jar 控制台零反代）与 `mode=remote`（外接独立 `ateng-job-server` + 零库远程 Pull 执行器 + 同源受权 BFF 反代含零缓冲 SSE），共用 `/admin/ext/job/meta` + `/admin/ext/job/console/ateng-job/**`、双库 Flyway `ext_job`（顺位 `310` 仅写 `71000~71006` 种子）、`132001~132010` 错误码，与 `ext-job-local` 长期并存 | [README](./ateng-solid-ext-job/README.md) · [CONTEXT](./ateng-solid-ext-job/CONTEXT.md) |
| `ateng-solid-bootstrap` | 单体聚合启动宿主 | 业务 `:28100` / 管理 `:29100`、五档分层配置、`ateng-boot-observability` 与 48 条 ArchUnit 守卫 | [README](./ateng-solid-bootstrap/README.md) · [CONTEXT](./ateng-solid-bootstrap/CONTEXT.md) |
| `ateng-solid-cloud` | 微服务三壳聚合目录 | `gateway + nacos + dubbo` 标准装配、Nacos 配置模板与多协议注册隔离 | [README](./ateng-solid-cloud/README.md) · [CONTEXT](./ateng-solid-cloud/CONTEXT.md) |
| ├─ `ateng-solid-cloud-gateway` | 边缘零信任网关壳 | WebFlux `:28100` / `:29100`、`SaTokenGatewayFilter`、`SA-SAME-TOKEN`、单值 `X-Trace-Id` | [README](./ateng-solid-cloud/ateng-solid-cloud-gateway/README.md) |
| ├─ `ateng-solid-cloud-auth` | 无数据库认证壳 | MVC `:28101` / `:29101`、5 个 `@DubboReference`、零 MQ Dubbo 异步审计桥、`B27` 零信任防穿透 | [README](./ateng-solid-cloud/ateng-solid-cloud-auth/README.md) |
| └─ `ateng-solid-cloud-system` | 系统数据宿主壳 | MVC `:28102` / `:29102` + Triple `:30102`、7 个 `@DubboService` 门面、Flyway 与存储 | [README](./ateng-solid-cloud/ateng-solid-cloud-system/README.md) |

---

## 2. 核心能力矩阵

1. **认证与会话**：管理端独立账号体系（`/admin/auth/**`、`satoken-admin`）、环境变量可开关图形验证码（`SOLID_AUTH_CAPTCHA_ENABLED`）、IP/账号防爆破 `101004`、个人资料与 PBKDF2 改密、在线会话不透明句柄强退与当前会话置顶。
2. **多租户与套餐**：环境变量可开关行级多租户（`SOLID_TENANT_ENABLED`，`tenant_id BIGINT`，平台默认租户 `0` / 编码 `000000`）、租户套餐（`sys_tenant_package`）配额与 `shrink-preview` 裁剪、平台超管受控切换租户视角。
3. **组织与 RBAC**：用户（含头像 S3/Local 上传与 Fesod 500 行原子并发导入及标红批注下载）、角色（含 5 级 `@DataScope` 数据权限）、菜单权限树、部门树、岗位。
4. **枚举、字典与参数**：上层自建控制器接管静态枚举端点 `/admin/system/enums`（`@SaCheckLogin` 管控）、动态数据字典 `sys_dict` 与分级鉴权系统参数 `sys_config`。
5. **双审计与零 MQ 微服务桥接**：登录与操作审计统一经 `ClientAgentFormatUtil` 格式化 `browser`/`os`；单体走本地事件，Cloud 三壳走 `Dubbo` Triple 异步 RPC 幂等落库。
6. **RBAC 防提权与字段安全**：`RbacPrivilegeGuard`、`TenantConfigConsistencyValidator`、确定性 `@FieldEncrypt`（手机号/邮箱盲索引）与 `@FieldSensitive` 列表脱敏 + 编辑详情真明文分离、`X-Tenant-Id` 防越权防线。
7. **两级缓存与自适应 Redis 降级**：Caffeine + Redis `TwoLevelCacheManager` 加速权限/字典/参数缓存；支持测试期无 Redis 自动内存降级、分布式导入信号量与 `@RateLimiter` 防刷。
8. **双数据库方言与双端口可观测**：MySQL 8.4 LTS / PostgreSQL 15+ 双一等公民各自完整 Flyway 迁移（`{vendor}` 目录分流）；`prod` 物理管理端口隔离（`29100~29102`）、Liveness/Readiness 分级探针、Prometheus 指标与受控 `/actuator/pre-stop` 优雅排空（[`ADR-0007`](./docs/adr/0007-observability-and-actuator-governance.md)）。

---

## 3. 极速上手 (Quick Start)

### 环境基线与五档配置

- **运行环境**：OpenJDK 21 LTS（虚拟线程）+ Apache Maven 3.9+ + MySQL 8.4 LTS / PostgreSQL 15+ + Redis 8.x（Cloud 模式另需 Nacos）。
- **五档分层配置**：默认 `dev` 自动导入 `.gitignore` 忽略的 `application-local.yml`（模板见 `application-local.example.yml`）；`prod` 强制零默认值 `${SOLID_*}` Fail-Fast 注入敏感凭据与分级连接池/文件日志（`SOLID_INIT_SUPER_ADMIN_PASSWORD` 留空时首次启动自动生成 16 位强随机口令）；`test` 依托 H2（`MODE=MySQL` / `MODE=PostgreSQL`）与内存降级 100% 离线自洽。

### 方式一：Docker Compose 容器启动与双仓镜像发版

容器构建与编排文件统一收口在 `deploy/` 下（遵循单应用交付边界，不捆绑数据库、Redis 或 Nacos 容器；外部依赖通过 `.env` 注入，默认激活 `prod` Profile 并以 `ADR-0009` 端口暴露）：

- **镜像构建文件**：[`deploy/docker/Dockerfile`](./deploy/docker/Dockerfile)（通过 `MODULE_PATH` 参数同源覆盖单体与 Cloud 三壳；运行阶段复用 `ghcr.io/atengk/openjdk21-jre:21-bookworm`）。
- **Docker Compose 编排**：
  - 单体壳（`bootstrap`，端口 `28100`）：[`deploy/compose/compose.yaml`](./deploy/compose/compose.yaml)
  - Cloud 三壳（`system` / `auth` / `gateway`，端口 `28102`/`30102`、`28101`、`28100`）：[`deploy/compose/compose.cloud.yaml`](./deploy/compose/compose.cloud.yaml)
  - 环境变量模板：[`deploy/compose/.env.example`](./deploy/compose/.env.example)

```bash
# 1. 准备环境变量（填写数据库、Redis、S3 与加密密钥；Cloud 模式额外填写 SOLID_NACOS_SERVER）
cp deploy/compose/.env.example deploy/compose/.env

# 2. 启动单体服务（加 --build 可本地源码编译；未加则默认拉取官方镜像）
docker compose -f deploy/compose/compose.yaml up -d --build

# 3. 或启动 Cloud 微服务三壳（与单体共用 28100 入口，二者择一启动）
docker compose -f deploy/compose/compose.cloud.yaml up -d --build

# 4. 直接按壳构建单镜像（示例：构建网关壳并切换国内 Maven / 基础镜像源）
docker build -f deploy/docker/Dockerfile \
  --build-arg MODULE_PATH=ateng-solid-cloud/ateng-solid-cloud-gateway \
  --build-arg APP_PORT=28100 --build-arg MANAGEMENT_PORT=29100 \
  --build-arg BASE_JRE_IMAGE=registry.cn-chengdu.aliyuncs.com/atengk/openjdk21-jre:21-bookworm \
  --build-arg MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public \
  -t ateng-solid-cloud-gateway:local .
```

> 提示：开发联调期若 `pom.xml` 引用了本地 `-SNAPSHOT` 底座，容器内源码编译无法访问宿主机 `.m2` 仓库；本地容器源码构建请基于已锁版 `main` 分支，或直接使用已发布的 GHCR / 阿里云 ACR 镜像。GitHub 发版流水线（[`.github/workflows/release.yml`](./.github/workflows/release.yml)）在打 `v*` 标签后会自动推送 `ateng-solid-server`、`ateng-solid-cloud-gateway`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system` 四枚双架构镜像至 GHCR；配置仓库 Variables（`ACR_REGISTRY`、`ACR_NAMESPACE`）与 Secrets（`ACR_USERNAME`、`ACR_PASSWORD`）后将非阻断同步至阿里云 ACR，并可选触发服务器 SSH 自动更新。

#### 对象存储（S3 / RustFS）浏览器直传与 `CORS` 最小运维基线

- **内外网端点分离（`B40`）**：当服务端在容器内网通过 `SOLID_S3_ENDPOINT`（如 `http://rustfs:9000` 或 `http://host.docker.internal:9000`）访问对象存储时，必须填写公网/浏览器可达的 `SOLID_S3_PRESIGN_ENDPOINT`（保留在通用对象存储环境变量段，裁剪扩展后仍服务内核头像预签名），使预签名 URL 直接按浏览器入口地址完成 SigV4 计算；若仅内网隔离或采用 `local` 存储，请设置 `ateng.solid.ext.file.upload-mode=SERVER_PROXY`。
- **S3 / RustFS 桶最小 CORS 规则基线**（仅放行浏览器直传与预览所需最小集合）：
  - `AllowedOrigins`：精确枚举管理端来源域名（如 `https://admin.example.com` 或本地 `http://localhost:28000`），**严禁使用 `*` 通配来源**。
  - `AllowedMethods`：仅允许 `GET`、`PUT`、`HEAD`（预检响应允许 `OPTIONS`）。
  - `AllowedHeaders`：`Content-Type`（浏览器直传仅携带预签名 URL 与极简 `Content-Type`，不附加管理端 `satoken-admin` / `X-Tenant-Id` 等请求头；如对象存储网关要求，可按需追加 `x-amz-*`）。
  - `ExposeHeaders`：**无需强行暴露 `ETag`**（`ext-file` 分片直传在 `/confirm` 阶段由服务端主动调用 `listParts` + `completeChunkedUpload` 完成合并，免除兼容对象存储 CORS 暴露 `ETag` 依赖）。
  - `MaxAgeSeconds`：建议设为 `3600`。

### 方式二：本地源码启动与脚本运维

- **单体启停与构建脚本（[`scripts/server.sh`](./scripts/server.sh)）**：支持源码仓内开发联调与独立 Fat JAR 生产部署两种形态（无子命令时默认输出 `--help`；所有带值选项兼容 `--opt=val` 写法，支持通过 `--jvm-opts`、`--app-args`、`SOLID_APP_ARGS` 及末尾 `--` 向 `SpringApplication` 透传参数）：

```bash
# 0. 查看完整参数说明（无参默认等同于 --help）
bash scripts/server.sh

# 1. 源码仓内：巡检、增量构建并后台启动（dev 默认加载 application-local.yml）
bash scripts/server.sh check
bash scripts/server.sh start --build
bash scripts/server.sh start --port=28105 --jvm-opts="-Xms512m -Xmx1g" -- --logging.level.root=DEBUG
bash scripts/server.sh status
bash scripts/server.sh logs -f

# 2. 独立部署态（将 ateng-solid-bootstrap-*.jar 与 scripts/server.sh 同置运行目录；prod 默认双端口 --mgmt-port=29100 并以 /actuator/health/readiness 探活）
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

### 首次启动初始化：默认租户与超级管理员账号

启动服务端（`:28100`）并搭配任意管理端（自研版 `:28000` / VBen 生态版 `:28001`）首次访问时，空库由 `SuperAdminBootstrapper` 自动引导创建平台超级管理员（遵循零内置弱口令基线）：

| 登录项 | 默认值 / 行为说明 | 配置项 / 环境变量 |
| :--- | :--- | :--- |
| **默认租户** | 租户编码 `000000`（租户 ID `0`，名称 `平台默认租户`）；默认单租户态自动归属 `0`，开启多租户后登录页默认预填 `000000` | `SOLID_TENANT_ENABLED`（默认 `false`，联动 `ateng.solid.tenant.enabled` 与 `ateng.boot.mybatis-plus.tenant.enabled`） |
| **默认超管账号** | `superadmin`（角色编码 `super_admin`，默认昵称 `超级管理员`，归属根部门 `平台总部`） | `ateng.solid.init.super-admin-username` |
| **超管初始密码** | **零硬编码口令**：留空时首次启动自动生成 **16 位无歧义强随机口令**并在启动日志 `WARN` 框打印一次（容器看 `docker logs ateng-solid-server`，本地看 `logs/server.log`）；亦可在首次建号前显式注入强口令（`8~20` 位无空白，含大小写字母/数字/特殊字符至少 3 类） | `SOLID_INIT_SUPER_ADMIN_PASSWORD` / `ateng.solid.init.super-admin-password` |
| **图形验证码** | 默认开启，登录前拉取 `/admin/auth/captcha`；本地联调或自动化测试可临时关闭 | `SOLID_AUTH_CAPTCHA_ENABLED`（默认 `true`） |
| **新建用户初始密码** | 由内置系统参数 `sys.user.initPassword` 托管，首次登录后可在「基础配置 ➔ 系统参数」查看与修改（受内置保护禁止删除） | `sys_config`（键名 `sys.user.initPassword`） |

> 安全提示：使用自动生成或预设的初始口令首次登录后，建议尽快修改密码；改密成功后系统将强制注销当前及同账号全部活跃会话并要求重新登录。

---

## 4. 单仓白标脱壳定制（[`scripts/customize.sh`](./scripts/customize.sh)）

若需连同前端与根仓整体重构（含 `monorepo` 合并），请返回根工作区执行根仓 `scripts/customize.sh`；若仅独立检出 `ateng-solid-server` 单仓做后端二开，可直接在当前仓内使用单仓模式：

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

> 门禁提示：脱壳脚本只改写上层 `ateng-solid` 自身标识，严格保护 `ateng-boot` / `ateng-cloud` 底座依赖及本机 `application-local.yml`；若当前 `pom.xml` 仍使用 `-SNAPSHOT` 底座版本，默认将被门禁拦截（建议基于已锁版 `main` 分支脱壳，测试联调可传 `--allow-prerelease` 放行）。

---

## 5. 核心规范与设计索引

- **开发与架构红线**：[`AGENTS.md`](./AGENTS.md) · [`CONTEXT-MAP.md`](./CONTEXT-MAP.md) · [`llms.txt`](./llms.txt) · [`cloud-readiness.md`](./docs/agents/cloud-readiness.md)
- **工作区同步规约副本**：[`contracts.md`](./docs/agents/contracts.md) · [`foundation-first-gate.md`](./docs/agents/foundation-first-gate.md) · [`coding-standards.md`](./docs/agents/coding-standards.md) · [`documentation-specification.md`](./docs/agents/documentation-specification.md)
- **架构决策记录**：[`docs/adr/README.md`](./docs/adr/README.md)
- **详细工程规范**：[`database-and-flyway-spec.md`](./docs/specs/database-and-flyway-spec.md) | [`auth-rbac-and-datascope-spec.md`](./docs/specs/auth-rbac-and-datascope-spec.md) | [`api-and-error-codes-spec.md`](./docs/specs/api-and-error-codes-spec.md) | [`configuration-and-archunit-spec.md`](./docs/specs/configuration-and-archunit-spec.md) | [`system-engines-and-testing-spec.md`](./docs/specs/system-engines-and-testing-spec.md) | [`spec5-cloud-coexistence-spec.md`](./docs/specs/spec5-cloud-coexistence-spec.md)

---

## 6. 开发协作与开源协议

- 仓库采用 `main`（稳定只读）+ `dev`（活跃开发）双分支，提交流程详见 [贡献指南 (`CONTRIBUTING.md`)](./CONTRIBUTING.md)，安全漏洞披露详见 [安全策略 (`SECURITY.md`)](./SECURITY.md)。
- 基于 [Apache License 2.0](./LICENSE) 协议开源。
