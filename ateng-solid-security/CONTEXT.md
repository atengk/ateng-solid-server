# ateng-solid-security

后端跨启动壳共享的零持久层 MVC 运行时安全护栏上下文（`Spec 5` 已落地，详见 [`README.md`](./README.md)），统一收口并装配由 `bootstrap` 与非网关微服务启动壳复用的权限加载、租户安全拦截与跨壳操作审计桥接 SPI。

## Language

**共享安全护栏 (Shared Security Guardrail)**:
仅依赖 `common`、`system-api` 与 `ateng-boot-web` / `ateng-boot-satoken` 的零持久层运行时安全装配模块，由单体与各个 MVC 微服务启动壳直接引入。
_Avoid_: 在每个微服务启动壳复制粘贴权限/租户拦截代码，或让业务域实现模块反向依赖安全壳

**运行时租户可用性守卫 (Runtime Tenant Availability Guard)**:
挂载于认证校验之后的 MVC 请求前置拦截器，实时校验已登录普通租户会话的所属租户是否启用且未过期，失效时立即注销会话并抛出 `101005`。
_Avoid_: 仅在 `auth` 服务检查租户可用性而放任停用租户会话直连 `system` 或扩展域接口

**跨壳权限回源加载器 (Cross-Shell Permission Loader)**:
按登录体系与归属租户维度调用 `RemotePermissionService` 为二级权限缓存回源加载角色与直接权限码的 SPI 实现。
_Avoid_: 直接注入持久层 Mapper 绕过契约层查询权限

**超管切租户权威校验器 (Super-Admin Tenant Switch Validator)**:
在下游 MVC 服务对平台超级管理员传入的 `X-Tenant-Id` 执行最终一致性与可用性复核的校验组件，失败返回 `100002` 且保持原会话不断线。
_Avoid_: 将高信任的业务状态复核下放或耦合至边缘网关内部缓存结构
