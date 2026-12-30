# ADR-0030: 桌面端发版与终端治理扩展 (`ext-desktop`) 签名更新协议、防伪远程擦除与单模块隔离架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-30`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-desktop`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-{gateway,system}`、`ateng-solid-admin-web`、`ateng-solid-admin-web-vben`、`scripts/customize`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [根仓 ADR-0015（跨平台桌面工作台架构）](../../../docs/adr/0015-cross-platform-desktop-and-companion-architecture.md) · [第五阶段总蓝图](../../../docs/specs/phase5-desktop-blueprint.md) · [`Spec 13A`（内核多设备接缝与 6 扩展联动）](../../../docs/specs/phase5-spec13a-kernel-and-extensions-sync.md) · [`Spec 13B`（新建双官方扩展详规）](../../../docs/specs/phase5-spec13b-ext-desktop-and-ext-workspace.md) · [`contracts.md`](../../../docs/agents/contracts.md)

---

## 1. 背景与难以逆转的约束

第五阶段官方跨平台桌面工作台（`ateng-solid-desktop`，Tauri v2 + React 19）面向企业内部员工（`sys_user`）承载常驻系统托盘、本地离线分库与静默签名热更新能力。在落地官方治理扩展 **`ateng-solid-ext-desktop`** 时，存在五项一旦落表或锁定跨端协议便难以低成本逆转的架构张力：

1. **Tauri v2 原生更新协议与框架 `Result<T>` 统一信封冲突**：`tauri-plugin-updater` 强制要求更新检查端点在无新版本时返回裸 HTTP `204 No Content`，在存在新版本时返回裸 JSON `{ version, notes, pub_date, url, signature }`（RFC 3339 时间戳），且内置更新器结构体不消费自定义强制最低版本策略字段；同时桌面端冷启动登录前与运行期均需可靠的强制最低版本拦截能力。
2. **多平台产物独立热修与表结构简洁性**：同一 SemVer 版本需覆盖 `windows`/`darwin`/`linux` × `x86_64`/`aarch64` 多平台构建产物，且实际运维中经常出现单一操作系统紧急热修或某平台构建暂未就绪的发布态；同时既要保持平台统一发版（`platform_only = 1`），又要兼容企业私有内网 CDN/OSS 下载地址。
3. **无登录态（`401`）远程擦除核验与防枚举/防伪造回执矛盾**：管理员或员工本人对遗失终端发起远程擦除后，服务端立即调用 `LoginHelper.kickoutByDeviceIdByLoginType` 强退该终端会话。当被擦除设备随后联网唤醒时，其 `satoken-admin` 令牌已失效（返回 `401`），必须经由匿名端点核验擦除指令并回执审计结果；若匿名端点仅凭 `deviceId` 即可访问，外部攻击者既能枚举终端状态，也能伪造擦除回执欺骗合规台账；更进一步，共享工位机存在多账号切换场景，仅凭物理设备指纹亦无法消歧具体账号记录。
4. **单模块归口 `cloud-system` 与被吊销终端防重登的权衡**：若将终端信任拦截前移至 `/admin/auth/login`，则必须将 `ext-desktop` 拆分为 `api`/`auth`/`storage` 三切片并引入跨服 Dubbo RPC 侵入 `cloud-auth` 登录主干；如何在坚守“含库扩展单模块直挂 `cloud-system`”精简拓扑的前提下，依然可靠封堵被吊销或待擦除终端的重新接入。
5. **离职与停租户后的离线数据销毁穿透边界**：当员工离职（`UserDeletedEvent`）或归属租户被停用/过期后，常规租户可用性守卫会阻断该员工的业务访问，但遗留在其笔记本电脑上的本地离线隔离库（`rusqlite`）恰恰最需要被可靠触发 `129010` 销毁并回收审计回执。

---

## 2. 核心架构决策

### 2.1 单行一平台产物发布表与双公开协议端点

- **决策**：
  1. **平台全局无租户单表、单行一平台产物**：`ext_desktop_release` 注册至 `TenantIgnoreTableProvider`（不设 `tenant_id` 列，继承 `BaseLogicEntity`），以 `(channel, target, arch, version, deleted)` 作为唯一约束，严格白名单校验 `channel ∈ {stable, beta}`、`target ∈ {windows, darwin, linux}`、`arch ∈ {x86_64, aarch64}` 与标准 SemVer 2.0 语义版本号（可选 `min_supported_version <= version`）。单行一产物既支持单操作系统紧急热修与索引直查，又严格守住蓝图双表模型。
  2. **外部 HTTPS 产物托管与私有内网兼容**：`ext_desktop_release` 仅登记经过协议校验的外部安装包下载链接与 Tauri Ed25519 minisign Base64 签名文本，不在 `ext-desktop` 内重复建设大文件分片上传设施；默认强锁 `https://`（不封杀内网私有 IP 以兼容企业私有部署），`allow-http-download-url` 默认 `false` 且在 `prod` 环境受启动期 Fail-Fast 熔断；已发布（`status = 0`）记录禁止直接删除，须先下线。
  3. **Tauri 裸协议与策略端点双轨分离**：
     - `GET /public/ext/desktop/updates/{channel}/{target}/{arch}/{currentVersion}`（`@Anonymous`）严格遵循 Tauri v2 Updater 原生协议，无更新返回裸 HTTP `204 No Content`，有更新返回裸 JSON `{ version, notes, pub_date, url, signature }`（不包裹 `Result<T>`）；
     - 增补轻量 `GET /public/ext/desktop/updates/{channel}/{target}/{arch}/{currentVersion}/policy`（`@Anonymous`，返回标准 `Result<DesktopUpdatePolicyVO>`，含 `UP_TO_DATE` / `OPTIONAL` / `FORCE` 三态裁决）并在已认证心跳回包中同步携带 `latestVersion` / `minSupportedVersion` / `forceUpdate`，冷启动与运行期双保险覆盖强制升级门禁。

### 2.2 终端唯一作用域、4 态生命周期与单模块心跳即时拦截

- **决策**：
  1. **单模块直挂 `cloud-system` 与非套餐门控**：`ateng-solid-ext-desktop` 保持单模块同源装配（`bootstrap` + `cloud-system`），不拆分认证切片、不侵入 `cloud-auth`；`SolidExtensionDescriptor#isTenantPackageGated()` 固定返回 `false`，确保所有正常可用租户的桌面客户端均可透明上报心跳与检查更新，而后台管理菜单按 `platform_only` 区分治理面（`68100` 版本发布 `platform_only = 1` 仅平台默认租户可见，`68200` 终端治理 `platform_only = 0` 按租户套餐与 RBAC 授权可见）。
  2. **按 `(tenant_id, user_id, device_id)` 隔离绑定与 4 态机**：`ext_desktop_device` 携带 `tenant_id BIGINT`（`TenantAware<Long>`，无软删审计表）并以 `(tenant_id, user_id, device_id)` 为全局唯一业务键，与客户端离线隔离库维度 1:1 对称，彻底隔离同机切换账号与二手设备流转；生命周期严格收口为 `ACTIVE`（正常信任）、`REVOKED`（仅吊销禁入，保留本地库可恢复信任）、`WIPE_PENDING`（吊销且待远程擦除）与 `WIPED`（客户端已回执销毁完成）四态。
  3. **单模块心跳即时拦截与末会话护栏**：已认证心跳 `POST /admin/ext/desktop/devices/heartbeat` 强制校验请求头 `X-Client-Device = DESKTOP` 与合规 `X-Device-Id` 且锁定 `ownerTenantId`；若对应终端处于 `REVOKED` 或 `WIPE_PENDING`，服务端立即调用 `LoginHelper.kickoutByDeviceIdByLoginType("admin", compositeLoginId, deviceId)` 执行精准强退，并遵循 `Spec 13A` 末会话护栏（仅当账号已无剩余活跃管理端会话时）触发 `AuthPostLogoutHook`，随后分别抛出 `129009`（已吊销）或 `129010`（强制擦除）；`WIPED` 终态设备禁止直接沿用旧记录，须经管理员显式“恢复信任”或客户端重初始化新 `deviceId` 方可重新接入。
  4. **员工自助应急擦除与离职自动转待擦除**：除管理员治理操作外，向内部员工暴露 `GET /admin/ext/desktop/devices/my` 与 `POST /admin/ext/desktop/devices/my/{id}/wipe`（强禁自擦当前发起请求的本机设备，防止误操作自毁）；同时监听 `UserDeletedEvent`，自动将离职员工名下全部 `ACTIVE` / `REVOKED` 桌面终端推进至 `WIPE_PENDING` 并执行会话强退。

### 2.3 `deviceRecordId` + 服务端签发 HMAC-SHA256 `deviceSecret` 防伪擦除闭环与离职穿透

- **决策**：
  1. **一次性下发对称防伪凭据与信任恢复强轮换**：终端首次在认证心跳建档时，服务端生成 32 字节高熵 Base64URL `deviceSecret`，通过 `StrictEncryptTypeHandler` 密文落库 `device_secret_enc`，响应体**仅本次一次性返回明文 `deviceSecret` 与雪花主键 `deviceRecordId`**（客户端随分库上下文存入 OS Keychain，后续心跳恒返 `null`）。管理员对 `REVOKED` / `WIPED` 设备执行“恢复信任”时，必须清空既有 `device_secret_enc` 并标记待重签，迫使设备下次心跳换领新密钥，彻底阻断旧泄露凭据复活。
  2. **动作前缀签名与防重放/防枚举**：匿名端点 `POST /public/ext/desktop/devices/wipe-check` 与 `POST /public/ext/desktop/devices/wipe-ack` 均须提交 `{ deviceRecordId, deviceId, timestamp, nonce, signature }`，通过 `deviceRecordId` 彻底消除同机多账号下的 `deviceId` 歧义；HMAC-SHA256 签名原文强制附带动作前缀（`WIPE_CHECK\n...` 与 `WIPE_ACK\n...`）杜绝跨端点重放；同时校验 `|now - timestamp| <= 300s` 并借助 Redis `SETNX`（TTL 10 分钟，无 Redis 离线单测退化为有界 Caffeine 缓存）确保单次 `nonce` 不可重放。记录不存在、设备标识不匹配或验签失败统一返回 `129012` 防存在性枚举。
  3. **离职与停租户穿透擦除不变量**：匿名 `wipe-check` 与 `wipe-ack` 严格以该终端记录的防伪凭据验签为唯一准入条件，**不因关联员工已软删除或归属租户已停用/过期而阻断 `129010` 下发或拒收 `wipe-ack` 回执**，确保离职人员或停服租户的离线终端联网后必定彻底销毁本机数据并完成合规闭环。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **更新接口响应形态** | 将 `/public/ext/desktop/updates/**` 统一包裹为 `Result<T>` 信封 | 破坏 Tauri v2 `tauri-plugin-updater` 原生协议（期待 `204` 与裸 JSON），迫使客户端自研下载与验签管道 |
| **版本表结构** | 按 `(channel, version)` 单行内嵌 `platforms_json` 映射全部平台 | 单平台紧急热修与分平台灰度发布难以独立状态管控，且查询需解析 JSON 无法直走 SQL 组合索引 |
| **匿名防伪凭据算法** | 客户端本地生成 Ed25519 公私钥并在心跳注册公钥 | 虽可避免服务端存对称密文，但在 Rust / Java / Node E2E 三端引入额外密钥序列化与格式校验摩擦；HMAC-SHA256 + `StrictEncryptTypeHandler` 与仓库既有的 `ext-open-platform` / `ext-pay` 签名范式完全一致且零外部依赖 |
| **被吊销终端拦截点** | 拆分为 `api`/`auth`/`storage` 三切片并在 `/admin/auth/login` 阶段跨服查询终端状态 | 为单一低频拦截引入三模块与跨服 Dubbo 同步调用，破坏 `ext-desktop` 单模块归口 `cloud-system` 的精简拓扑；心跳即时拦截 + 强退已足够闭环 |
| **离职/停租户后的擦除策略** | `wipe-check` 与 `wipe-ack` 同步复核租户可用性与用户在职态 | 会导致离职员工或已停用租户的遗失电脑在联网后拿不到 `129010` 指令，使本地加密隔离库永久滞留客户端，违背远程擦除安全初衷 |

---

## 4. 关联后果与约束

1. **模块与配额冻结**：新建单模块 `ateng-solid-ext-desktop`（双态同源挂 `bootstrap` 与 `cloud-system`），独占双库 Flyway `ext_desktop`（顺位 `280`，2 表：`ext_desktop_release`、`ext_desktop_device`）、确定性菜单权限种子 `68000 ~ 68204`（号段 `68000 ~ 68999`）与业务错误码段 `129000 ~ 129999`（实际 `129001 ~ 129013`，其中 `129010` 永久锁定 `DESKTOP_DEVICE_WIPE_REQUIRED`）。
2. **网关防线、脱敏与生产熔断**：Cloud 网关在 `# === EXT:DESKTOP_CFG:START/END ===` 围栏内同步三源路由 `solid-ext-desktop-public`（`/public/ext/desktop/**`，`order: -10`，`anonymous-only-paths` + `crypto/sign` 排除 + `ipKeyResolver` 限流）与 `solid-ext-desktop`（`/admin/ext/desktop/**`）；三壳 `operate-log.default-exclude-params` 追加 `deviceSecret`、`signature`；`prod` 启动 Fail-Fast 守卫强制阻断 `allow-http-download-url = true` 并校验加密密钥与 Redis 防重放就绪。
3. **架构守卫与双轨同步**：`ArchitectureGuardTest` 增补跨扩展独立、非 Web 核心包零 Servlet 及 `/public/ext/desktop/**` 强制 `@Anonymous`、`/admin/ext/desktop/**` 禁标 `@Anonymous` 规则；`admin-web` 与 `admin-web-vben` 1:1 交付「版本发布」与「终端治理」双管理页，并同步登记至 `scripts/customize/extensions-manifest.mjs`。
