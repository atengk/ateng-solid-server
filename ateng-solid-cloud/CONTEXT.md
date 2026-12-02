# ateng-solid-cloud

基于 `ateng-cloud` 极简三件套（`gateway`、`nacos`、`dubbo`）装配的微服务启动壳群上下文（`Spec 5` 已落地并通过离线及本地全链路验收，详见 [`README.md`](./README.md)），与 `ateng-solid-bootstrap` 单体壳同仓长期并存且不承载业务逻辑。

## Language

**微服务启动壳群 (Microservice Boot Shells)**:
同仓挂载的 `ateng-solid-cloud-gateway`、`ateng-solid-cloud-auth` 与 `ateng-solid-cloud-system` 三个独立可执行宿主，仅负责组件装配、RPC 胶水与分层外部配置。
_Avoid_: 在微服务启动壳内编写业务 Controller、Service 或持久层 Mapper

**薄 RPC 门面 (Thin RPC Facade)**:
位于 `cloud-system` 启动壳内标注 `@DubboService` 的轻量委托类，仅将 Triple RPC 调用转发至 `system` 原生 `Remote*Service` 实现，自身不持有业务规则或事务。
_Avoid_: 在业务模块 `system` / `system-api` 中直接贴附 `@DubboService` 或 `@DubboReference`

**边缘零信任网关 (Edge Zero-Trust Gateway)**:
独占 WebFlux 运行时的 `cloud-gateway` 入口壳，负责集中鉴权、入站敏感头剥离、CORS 统一托管及向内网注入共享 Redis 动态同步的 `SA-SAME-TOKEN`。
_Avoid_: 在网关引入 Servlet/ORM/业务依赖或耦合下游内部缓存结构

**跨服异步审计通道 (Cross-Service Async Audit Channel)**:
在 `cloud-auth` 壳中通过异步受管线程池调用 `RemoteAuditLogService` 并将认证日志与 `@OperateLog` 归集至 `system` 幂等落库的零 MQ 通路。
_Avoid_: 跨服审计异常向上冒泡阻断登录或个人中心主流程

**停机窗口预算 (Shutdown Window Budget)**:
统筹压缩 MVC 微服务壳中 Nacos 摘流、Web 请求排空与 Dubbo `shutwait` 的串行等待上限至 `20s` 内（严守 `K8s 30s` 默认宽限期）的时间分配基线。
_Avoid_: 保留默认 `35s` 串行叠加导致容器被强杀
