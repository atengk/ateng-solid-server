# ateng-solid-ext-desktop 跨平台桌面端发版与终端治理扩展模块

> 一句话定位：[`ateng-solid-ext-desktop`](./pom.xml)（详细领域词汇表见 [`CONTEXT.md`](./CONTEXT.md)，架构决策见 [`ADR-0030`](../docs/adr/0030-ext-desktop-update-and-remote-wipe-architecture.md)）承担企业内部员工跨平台桌面工作台（`ateng-solid-desktop`）的平台统一发版、Tauri v2 Ed25519 签名热更新清单、强制最低版本策略裁决与终端信任/离职穿透远程擦除治理闭环。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 / 接口组 | 对外路由与认证模式 | 关键约束与架构不变量 | 锚定入口文件 |
| :--- | :--- | :--- | :--- |
| Tauri v2 签名更新与强制策略 | `GET /public/ext/desktop/updates/{channel}/{target}/{arch}/{currentVersion}` · `.../policy`（`@Anonymous` + IP 限流 `120/60s`） | 清单端点严格兼容 Tauri v2 原生规范（无更新返回 HTTP `204` 空体，有更新返回裸 JSON，不包 `Result<T>`）；`/policy` 返回 `NONE`/`OPTIONAL`/`FORCE` 三态裁决 | [`DesktopUpdatePublicController`](./src/main/java/io/github/atengk/solid/ext/desktop/controller/DesktopUpdatePublicController.java) |
| 匿名防伪远程擦除核验与回执 | `POST /public/ext/desktop/devices/{wipe-check,wipe-ack}`（`@Anonymous` + IP 限流 `120/60s`） | 基于 `deviceRecordId` + 一次性颁发 `deviceSecret` 的动作前缀 HMAC-SHA256 验签（`±300s` 时钟窗 + 一次性 `nonce` 防重放）；离职或租户停用后仍穿透放行下发 `129010` 并回执 `WIPED` | [`DesktopDevicePublicController`](./src/main/java/io/github/atengk/solid/ext/desktop/controller/DesktopDevicePublicController.java) |
| 平台级桌面版本发布管理 | `/admin/ext/desktop/releases/**`（6 端点，`@SaCheckPermission`） | 仅平台默认租户（`tenantId = 0` 且非跨租户观察态）可操作（越权抛 `129013`）；按 `(channel, target, arch, version)` 单行一产物；SemVer 2.0、HTTPS 与 Ed25519 Base64 强校验；已发布禁删（`129004`） | [`DesktopReleaseAdminController`](./src/main/java/io/github/atengk/solid/ext/desktop/controller/DesktopReleaseAdminController.java) |
| 桌面终端心跳、自助与治理 | `/admin/ext/desktop/devices/**`（8 端点：3 项员工登录自用 + 5 项管理员治理） | `/heartbeat` 强校 `X-Client-Device=DESKTOP` + `X-Device-Id`，首次建档一次性下发明文 `deviceSecret`（库内随机 IV AES 密文存储），遇 `REVOKED`（`129009`）/`WIPE_PENDING`（`129010`）/`WIPED`（`129011`）即时阻断并按末会话护栏强退；`/my/{id}/wipe` 禁止自擦当前设备（`129008`）；`/trust` 恢复信任并强制清空旧密钥触发重签 | [`DesktopDeviceAdminController`](./src/main/java/io/github/atengk/solid/ext/desktop/controller/DesktopDeviceAdminController.java) |

---

## 1. 模块定位、表结构与权限种子

- **依赖拓扑与双态装配**：仅向内依赖 [`ateng-solid-common`](../ateng-solid-common/CONTEXT.md)、[`ateng-solid-system-api`](../ateng-solid-system-api/CONTEXT.md) 与 `ateng-boot-{web,mybatis-plus,satoken,flyway}`（可选消费 `StringRedisTemplate` 用于分布式防重放 `nonce` 缓存）；单体期装配于 `ateng-solid-bootstrap`，微服务期装配于 `ateng-solid-cloud-system`；默认关闭（`ateng.solid.ext.desktop.enabled=false`）实现单开关零装配；注册 `SolidExtensionDescriptor(id="desktop", isTenantPackageGated=false)`，保障全部可用业务租户桌面客户端可透明更新与上报心跳。
- **架构守卫红线**：受 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 41~43 硬约束——跨扩展零编译耦合、非 Web 核心包严禁依赖 `jakarta.servlet`、`/public/ext/desktop/**` 强制方法级 `@Anonymous`、`/admin/ext/desktop/**` 严禁标注 `@Anonymous`。

### 1.1 数据库 2 张物理表模型（Flyway `ext_desktop`，顺位 `280`）

双库同构维护于 [`mysql/`](./src/main/resources/db/migration/ext_desktop/mysql/V1.0.0__ext_desktop_init.sql) 与 [`postgresql/`](./src/main/resources/db/migration/ext_desktop/postgresql/V1.0.0__ext_desktop_init.sql)：

| 物理表名 | 核心主键 / 唯一约束 | 隔离策略与用途边界 | 实体与脚本载体 |
| :--- | :--- | :--- | :--- |
| `ext_desktop_release` | `PK(id)` · `UK uk_ext_dt_rel_tuple_deleted(channel, target, arch, version, deleted)` | 经 `TenantIgnoreTableProvider` 注册全局忽略多租户过滤（无 `tenant_id`）；单行对应单平台单架构产物，保留 `deleted` 逻辑删除列（删后回填主键 ID 支持同版本号重建） | [`ExtDesktopRelease`](./src/main/java/io/github/atengk/solid/ext/desktop/entity/ExtDesktopRelease.java) |
| `ext_desktop_device` | `PK(id)` · `UK uk_ext_dt_dev_owner_device(tenant_id, user_id, device_id)` | 行级多租户隔离（`tenant_id BIGINT`）且刻意**无 `deleted` 软删列**以持久保存安全与擦除审计台账；`device_secret_enc` 采用 `StrictEncryptTypeHandler` 随机 IV AES 加密；保留 `username` 冗余快照以便离职后审计回显 | [`ExtDesktopDevice`](./src/main/java/io/github/atengk/solid/ext/desktop/entity/ExtDesktopDevice.java) |

### 1.2 确定性菜单与权限种子（`68000 ~ 68204`，共 12 条）

| 菜单 ID | 类型 | 路由 / 组件路径 | 权限标识 (`perms`) | `platform_only` | 功能说明 |
| :--- | :---: | :--- | :--- | :---: | :--- |
| `68000` | `M` | `/ext/desktop`（重定向 `/ext/desktop/devices`） | — | `0` | 「桌面工作台」一级目录菜单 |
| `68100` | `C` | `/ext/desktop/releases` · `ext/desktop/releases/index` | `ext:desktop:release:list` | **`1`** | 「版本发布」平台独占管理页面 |
| `68101 ~ 68105` | `F` | — | `ext:desktop:release:{list,create,update,publish,delete}` | **`1`** | 平台版本查询、新增、编辑、发布/下线与删除按钮权限 |
| `68200` | `C` | `/ext/desktop/devices` · `ext/desktop/devices/index` | `ext:desktop:device:list` | `0` | 「终端治理」按工作租户隔离的终端安全台账页面 |
| `68201 ~ 68204` | `F` | — | `ext:desktop:device:{list,revoke,wipe,trust}` | `0` | 终端查询、吊销信任、发起远程擦除与恢复信任（含密钥轮换）按钮权限 |

---

## 2. 全量 18 个 HTTP 端点契约明细（4 控制器）

### 2.1 `DesktopUpdatePublicController`（2 端点，前缀 `/public/ext/desktop/updates`，`@Anonymous`）

| 方法与路径 | 限流与认证 | 响应契约与核心逻辑 |
| :--- | :--- | :--- |
| `GET /{channel}/{target}/{arch}/{currentVersion}` | `@Anonymous` · IP `120/60s` | 校验通道/目标系统/架构与 SemVer 2.0 合法性；按 SemVer 比较筛选最高已发布版本，若无更高版本返回 HTTP `204 No Content`，有更新返回裸 JSON [`TauriUpdaterManifestVO`](./src/main/java/io/github/atengk/solid/ext/desktop/vo/TauriUpdaterManifestVO.java)（`version`/`notes`/`pub_date`/`url`/`signature`） |
| `GET /{channel}/{target}/{arch}/{currentVersion}/policy` | `@Anonymous` · IP `120/60s` | 返回 `Result<DesktopUpdatePolicyVO>`，根据最新版本及 `minSupportedVersion` 裁决 `updatePolicy`（`NONE` / `OPTIONAL` / `FORCE`） |

### 2.2 `DesktopDevicePublicController`（2 端点，前缀 `/public/ext/desktop/devices`，`@Anonymous`）

| 方法与路径 | 限流与认证 | 响应契约与核心逻辑 |
| :--- | :--- | :--- |
| `POST /wipe-check` | `@Anonymous` · IP `120/60s` | 校验 [`DesktopDeviceProofRequest`](./src/main/java/io/github/atengk/solid/ext/desktop/request/DesktopDeviceProofRequest.java) 动作前缀 `WIPE_CHECK` 的 HMAC-SHA256 签名、`±300s` 时间窗与一次性 `nonce` 防重放；绕过租户/用户停用阻断，返回 `trustStatus`、`wipeRequired` 与 `revokeReason`（[`DesktopWipeCheckVO`](./src/main/java/io/github/atengk/solid/ext/desktop/vo/DesktopWipeCheckVO.java)） |
| `POST /wipe-ack` | `@Anonymous` · IP `120/60s` | 校验动作前缀 `WIPE_ACK` 的 HMAC-SHA256 签名与防重放；支持 `WIPE_PENDING ➔ WIPED` 幂等落库 `wiped_at` 并返回 [`DesktopWipeAckVO`](./src/main/java/io/github/atengk/solid/ext/desktop/vo/DesktopWipeAckVO.java) |

### 2.3 `DesktopReleaseAdminController`（6 端点，前缀 `/admin/ext/desktop/releases`）

| 方法与路径 | 所需权限 / 审计 | 核心校验与保护边界 |
| :--- | :--- | :--- |
| `GET /page` & `GET /{id}` | `ext:desktop:release:list` | 强校平台默认租户且非观察态（`129013`）；支持通道/系统/架构/状态/关键词筛选分页与单条详情 |
| `POST /` | `ext:desktop:release:create` · `@OperateLog` | 校验 SemVer 2.0、HTTPS 下载地址（默认拒 `http://` 抛 `129005`）、Ed25519 Base64 签名与 `(channel, target, arch, version)` 唯一性（`129003`），默认创建为草稿态（`status = 1`） |
| `PUT /{id}` | `ext:desktop:release:update` · `@OperateLog` | 全量复核平台守卫、SemVer/HTTPS/签名与唯一约束后更新发布记录 |
| `PUT /{id}/status` | `ext:desktop:release:publish` · `@OperateLog` | 切换发布状态（`0` 已发布 / `1` 下线），首次或再次发布刷新 `publish_time` |
| `DELETE /{id}` | `ext:desktop:release:delete` · `@OperateLog` | 处于已发布态（`status == 0`）严禁直接删除（`129004`），须先下线再执行逻辑删除 |

### 2.4 `DesktopDeviceAdminController`（8 端点，前缀 `/admin/ext/desktop/devices`）

| 方法与路径 | 所需权限 / 审计 | 核心校验与治理逻辑 |
| :--- | :--- | :--- |
| `POST /heartbeat` | 仅 `@SaCheckLogin`（不挂 `@OperateLog` 防日志膨胀） | 强校 `X-Client-Device=DESKTOP` 与 `X-Device-Id`（`129007`）；按 `(ownerTenantId, userId, deviceId)` 建档或续活，首次建档或恢复信任后一次性签发明文 `deviceSecret` + `deviceRecordId`（之后返回 `null`）；若终端为 `REVOKED`/`WIPE_PENDING`/`WIPED` 立即精准踢出桌面会话并抛出 `129009`/`129010`/`129011`；正常心跳同步回传三态更新策略（[`DesktopDeviceHeartbeatVO`](./src/main/java/io/github/atengk/solid/ext/desktop/vo/DesktopDeviceHeartbeatVO.java)） |
| `GET /my` | 仅 `@SaCheckLogin` | 强锁定员工本人 `ownerTenantId` 与 `userId`（免疫超管跨租户观察态），列出名下桌面终端清单并标记当前设备 |
| `POST /my/{id}/wipe` | 仅 `@SaCheckLogin` · `@OperateLog` | 员工自助发起遗失终端远程擦除（转 `WIPE_PENDING` 并精准强退）；禁止自擦当前正在操作的设备（`129008`） |
| `GET /page` & `GET /{id}` | `ext:desktop:device:list` | 按当前工作租户视角分页检索与查看审计详情（含心跳/吊销/擦除/回执轨迹，绝不回传 `deviceSecret`） |
| `POST /{id}/revoke` | `ext:desktop:device:revoke` · `@OperateLog` | 仅吊销终端信任（`ACTIVE ➔ REVOKED`）并精准踢出对应 `deviceId` 会话 |
| `POST /{id}/wipe` | `ext:desktop:device:wipe` · `@OperateLog` | 发起高危远程擦除（`ACTIVE`/`REVOKED ➔ WIPE_PENDING`），记录发起人与原因并立即强退对应设备会话 |
| `PUT /{id}/trust` | `ext:desktop:device:trust` · `@OperateLog` | 恢复终端信任（`REVOKED`/`WIPE_PENDING`/`WIPED ➔ ACTIVE`）并**强制置空 `device_secret_enc`** 令下次认证心跳重签新密钥，彻底废止旧泄露密钥 |

---

## 3. 核心架构、防伪擦除协议与 Cloud 网关集成

1. **防伪签名与防跨接口重放（[`DesktopDeviceProofSupport`](./src/main/java/io/github/atengk/solid/ext/desktop/support/DesktopDeviceProofSupport.java)）**：签名原文规范为 `"{action}\n{deviceRecordId}\n{deviceId}\n{timestamp}\n{nonce}"`（`action` 为 `WIPE_CHECK` 或 `WIPE_ACK`），使用 `deviceSecret` 计算 Base64 HMAC-SHA256 并经 `MessageDigest.isEqual` 常量时间比对；优先通过 Redis `SET NX EX`（无 Redis 退化为本地有界过期映射）校验一次性 `nonce` 防重放，拒绝超过 `proofMaxSkew`（默认 `±300s`）的过期请求。
2. **精准设备强退与末会话护栏（[`DesktopDeviceSessionSupport`](./src/main/java/io/github/atengk/solid/ext/desktop/support/DesktopDeviceSessionSupport.java)）**：仅剔除匹配 `deviceType = DESKTOP` 且 `deviceId` 吻合的终端会话，不误伤同一员工的 Web 或其他正常桌面终端；并在该账号全部会话清零时触发 `AuthPostLogoutHook` 联动撤销关联 SSO 令牌家族。
3. **员工离职联动（[`DesktopDeviceUserDeletedListener`](./src/main/java/io/github/atengk/solid/ext/desktop/listener/DesktopDeviceUserDeletedListener.java)）**：监听 `UserDeletedEvent` 自动将该员工名下处于 `ACTIVE`/`REVOKED` 态的桌面终端流转为 `WIPE_PENDING` 并踢出其桌面会话，确保离职后即使账号删除也能由客户端经匿名 `wipe-check` 触发本地隔离库销毁。
4. **操作日志敏感字段脱敏与 `prod` 守卫**：三壳（`bootstrap`/`cloud-auth`/`cloud-system`）与 Nacos 模板均已将 `deviceSecret`、`signature` 纳入 `ateng.boot.web.operate-log.default-exclude-params`；[`ExtDesktopProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/desktop/guard/ExtDesktopProdFailFastGuard.java) 在 `prod` Profile 下禁止开启 `allow-http-download-url=true` 并强制校验 `proof-max-skew` 处于合理正区间。
5. **Cloud 网关三源路由防线**：在 `cloud-gateway/application.yml`、`deploy/nacos/ateng-solid-cloud-gateway.yaml` 与 `deploy/nacos/gateway-routes.json` 的 `EXT:DESKTOP_CFG` 围栏中声明 `solid-ext-desktop-public`（`order: -10`、`15s` 超时、`RequestRateLimiter` 默认 `30/60`）与 `solid-ext-desktop`（`order: 0`、`30s` 超时），两者均转发至 `ateng-solid-cloud-system`；`/public/ext/desktop/**` 纳入 `anonymous-only-paths`、`crypto.exclude-paths` 与 `sign.exclude-paths`。

---

## 4. 配置项与专属业务错误码清单

### 4.1 强类型配置属性（[`SolidExtDesktopProperties`](./src/main/java/io/github/atengk/solid/ext/desktop/properties/SolidExtDesktopProperties.java)）

| 配置键 (`ateng.solid.ext.desktop.*`) | 环境变量 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- |
| `enabled` | `SOLID_EXT_DESKTOP_ENABLED` | `false` | 扩展总开关（默认关闭实现零装配） |
| `allow-http-download-url` | `SOLID_EXT_DESKTOP_ALLOW_HTTP_DOWNLOAD_URL` | `false` | 是否允许登记 `http://` 安装包地址（`prod` 守卫强制阻断为 `true`） |
| `proof-max-skew` | — | `300s` | 匿名远程擦除防伪签名最大允许时钟偏移窗 |
| `proof-nonce-ttl` | — | `10m` | 匿名防重放 `nonce` 缓存过期时间 |
| `public-rate-limit-per-minute` | — | `120` | 公开更新与擦除端点应用层 IP 限流基线（次/分钟） |

> Cloud 网关公开通道限流环境变量：`SOLID_EXT_DESKTOP_PUBLIC_GW_REPLENISH`（默认 `30`）、`SOLID_EXT_DESKTOP_PUBLIC_GW_BURST`（默认 `60`），托管于 `EXT:DESKTOP_COMPOSE` 围栏。

### 4.2 专属业务错误码（`129001 ~ 129013`，共 13 项）

| 错误码 | 枚举常量 ([`ExtDesktopResultCode`](./src/main/java/io/github/atengk/solid/ext/desktop/result/ExtDesktopResultCode.java)) | 语义与触发条件 |
| :--- | :--- | :--- |
| `129001` | `DESKTOP_RELEASE_NOT_FOUND` | 桌面版本发布记录不存在 |
| `129002` | `DESKTOP_RELEASE_INVALID` | 发布通道、目标系统、架构、SemVer 2.0 版本号或 Ed25519 Base64 签名不合法 |
| `129003` | `DESKTOP_RELEASE_DUPLICATE` | 相同 `(channel, target, arch, version)` 发布记录已存在 |
| `129004` | `DESKTOP_RELEASE_PUBLISHED_CANNOT_DELETE` | 已发布版本禁止直接删除，须先下线 |
| `129005` | `DESKTOP_RELEASE_DOWNLOAD_URL_INSECURE` | 下载地址非 `https://`（且未在非生产态显式开启 `allow-http-download-url`） |
| `129006` | `DESKTOP_DEVICE_NOT_FOUND` | 目标桌面终端信任记录不存在或不属于当前租户/用户 |
| `129007` | `DESKTOP_DEVICE_REQUEST_INVALID` | 心跳或设备接口缺少合规 `X-Client-Device=DESKTOP`、`X-Device-Id` 或请求参数非法 |
| `129008` | `DESKTOP_DEVICE_STATE_INVALID` | 终端当前状态不支持所请求的流转，或员工尝试自擦除当前正在操作的本机设备 |
| `129009` | `DESKTOP_DEVICE_REVOKED` | 桌面终端已被管理员吊销信任，禁止继续接入 |
| `129010` | `DESKTOP_DEVICE_WIPE_REQUIRED` | 锁定错码：终端已触发远程安全擦除，客户端须立即销毁 Keychain 与离线隔离库并回执 `wipe-ack` |
| `129011` | `DESKTOP_DEVICE_ALREADY_WIPED` | 终端已完成擦除，须经管理员恢复信任或重新初始化指纹后方可再次接入 |
| `129012` | `DESKTOP_DEVICE_PROOF_INVALID` | 匿名远程擦除防伪签名无效、动作前缀不匹配、时钟偏移超限或 `nonce` 重放 |
| `129013` | `DESKTOP_RELEASE_PLATFORM_ONLY` | 非平台默认租户管理员或跨租户观察态越权操作桌面版本发布 |

---

## 5. 自测验证锚点与运行指令

- **模块内单元测试（2 套件）**：[`DesktopSemVerSupportAndProdGuardTest`](./src/test/java/io/github/atengk/solid/ext/desktop/DesktopSemVerSupportAndProdGuardTest.java)、[`DesktopDeviceProofAndAccessUnitTest`](./src/test/java/io/github/atengk/solid/ext/desktop/DesktopDeviceProofAndAccessUnitTest.java)；
- **双库单体集成与架构守卫**：`ateng-solid-bootstrap` [`ExtDesktopLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtDesktopLifecycleAndApiIntegrationTest.java)、[`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java)（规则 41~43）与 [`ResultCodeSegmentTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ResultCodeSegmentTest.java)；
- **Cloud 系统壳与网关三源验证**：`ateng-solid-cloud-system` [`CloudSystemExtDesktopEnabledIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtDesktopEnabledIntegrationTest.java)、`ateng-solid-cloud-gateway` [`CloudGatewayExtDesktopContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtDesktopContractTest.java) & [`CloudGatewayExtDesktopRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtDesktopRouteIntegrationTest.java)。

```bash
# 运行本模块离线单元测试（在 ateng-solid-server 根目录执行）
mvn test -pl ateng-solid-ext-desktop -B -nsu

# 运行单体双库与 Cloud 网关/系统壳关联测试
mvn test -pl ateng-solid-bootstrap -Dtest=ExtDesktopLifecycleAndApiIntegrationTest,ArchitectureGuardTest,ResultCodeSegmentTest -B -nsu
mvn test -pl ateng-solid-cloud/ateng-solid-cloud-system -Dtest=CloudSystemExtDesktopEnabledIntegrationTest -B -nsu
mvn test -pl ateng-solid-cloud/ateng-solid-cloud-gateway -Dtest=CloudGatewayExtDesktopContractTest,CloudGatewayExtDesktopRouteIntegrationTest -B -nsu
```
