# ADR-0009: 多数据库架构适配、Flyway `{vendor}` 分层迁移与配置解耦决策

- **状态**：`Accepted`
- **日期**：`2026-11-29`
- **作者**：Ateng
- **关联模块**：`ateng-solid-system`、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`scripts`、`scripts/customize`
- **关联前置依赖**：[`atengk/ateng-boot#1190`](https://github.com/atengk/ateng-boot/issues/1190)（`B29`，`ateng-boot-flyway` `{vendor}` 方言解析增强）

---

## 1. 背景与不可逆决策约束

`ateng-solid-server` 首期基于 MySQL 8.4 LTS 与测试期 H2（`MODE=MySQL`）落地了 17 张系统表及全链路测试，但在用户尝试切换至 PostgreSQL 18.6 等非 MySQL 关系型数据库时，暴露出四个层面的结构性耦合：

1. **驱动与迁移路径硬绑定 MySQL**：`bootstrap` 与 `cloud-system` 仅引入 `mysql-connector-j` 与 `flyway-mysql`；`spring.flyway.locations` 固定为单目录 `classpath:db/migration/system`，且 `V1.0.0__system_init_schema.sql` 大量使用 `TINYINT`、`DATETIME`、列级 `COMMENT`、`KEY`、`ENGINE=InnoDB` 等 MySQL 专有 DDL；
2. **实体强类型布尔字段与整数列冲突**：`SysRole.{menuCheckStrictly, deptCheckStrictly}`、`SysMenu.{keepAlive, isExternal, platformOnly}` 与 `SysTenantPackage.menuCheckStrictly` 在 Java 实体层采用 `Boolean`，而数据库列为小整型且种子 SQL 插入 `0`/`1`，在 PostgreSQL 等强类型 JDBC 驱动下触发写入与绑定类型冲突；
3. **跨库 SQL 方言细节隐患**：`SysDictDataMapper` 使用未加引号驼峰别名 `AS dictType`（PostgreSQL 会折叠为全小写 `dicttype` 导致 `DictTypeDataCount.dictType` 映射为 `null`），`SysUserMapper` 使用 3 参数 `CONCAT(...)`（Oracle 等数据库仅支持 2 参数 `CONCAT`）；
4. **环境配置硬编码 MySQL URL 拼装**：`application-prod.yml`、`application-local.example.yml`、`deploy/nacos/` 与运维/脱壳脚本硬编码 `com.mysql.cj.jdbc.Driver` 及 `jdbc:mysql://${SOLID_DB_HOST}:${SOLID_DB_PORT}/${SOLID_DB_NAME}`。

同时，底层 `ateng-boot-flyway` 目前直接采用 Spring Boot `DatabaseDriver.fromJdbcUrl(url).getId()` 替换 `{vendor}`，对 H2 `MODE=MySQL` / `MODE=PostgreSQL` 仍恒返回 `h2`，对达梦/人大金仓/OpenGauss/OceanBase 等国产库返回 `UNKNOWN`，且缺乏显式覆盖与别名映射能力。由于建表结构、历史版本目录布局与生产环境变量规范一旦外放均属高成本或难以逆转的契约，故在此收敛记录。

---

## 2. 核心决策

### 2.1 多数据库一等公民定位（双主库实测 + 开放扩展）
- **决策**：正式确立 **MySQL 8.x** 与 **PostgreSQL（15+/18）** 为双一等公民，均纳入双模测试与实机验收基线；架构与目录机制保持对 MariaDB、Oracle、SQL Server 及国产数据库（达梦、人大金仓、OpenGauss、OceanBase）的开放扩展能力，**不预先维护未经实测验证的僵尸 DDL 脚本**。

### 2.2 Flyway 单目录按方言完全独立迁移与存量零破坏平移
- **决策**：
  1. **各 `{vendor}` 目录完全独立自洽（取消伪通用 `common/`）**：将 `spring.flyway.locations` 收敛为单路径组合：
     ```yaml
     spring:
       flyway:
         locations:
           - classpath:db/migration/system/{vendor}
     ```
     - `db/migration/system/{vendor}/`（首期落地 `mysql/`、`postgresql/`）：每个方言目录独立持有完整全套迁移脚本（`V1.0.0` 建表与方言索引/注释、`V1.0.1` 确定性元数据种子、`V1.0.2` 补充唯一索引及后续增量脚本）。
     - **取消 `common/` 公共目录的依据**：经严格 ANSI SQL 复核，`V1.0.1` 中的裸日期字符串 `'2026-01-01 00:00:00'`、多行 `INSERT ... VALUES (...), (...)` 与 `CREATE UNIQUE INDEX` 对含可空列的约束行为在 Oracle（`< 23ai`）及 SQL Server 上并不通用；与其维护“仅对 MySQL+PG 通用的伪 `common/`”，不如各 `{vendor}` 目录各自写全写清，按库自由选用原生语法且职责边界零歧义。
  2. **存量 MySQL 库零破坏迁移**：原 `V1.0.0` 平移至 `mysql/`，原 `V1.0.1` 与 `V1.0.2` 字节级无损复制至 `mysql/` 与 `postgresql/`（Flyway `flyway_schema_history.script` 仅记录脚本文件名而非目录路径），确保已建库 Checksum 100% 不变、零清库重建；新增 `postgresql/V1.0.0__system_init_schema.sql`；
  3. **静态对称守卫**：离线契约单测强制校验 `mysql/` 与 `postgresql/` 文件名及版本号集合 `1:1` 完全对称、至少包含 `V1.0.0 ~ V1.0.2`、禁止存在/回流 `common` 目录脚本，且各方言目录均严禁混入他库专属 DDL 关键字。

### 2.3 底座零补丁前置增强（`atengk/ateng-boot#1190` / `B29`）
- **决策**：严格遵循根仓 [ADR-0004](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) “底层零补丁”红线，不在 `ateng-solid-server` 编写自定义 `FlywayConfigurationCustomizer` 覆写方言；先由 `ateng-boot-flyway` 通用增强 `{vendor}` 解析（支持显式 `ateng.boot.flyway.vendor.override` 与目标级 `vendor`、H2 `MODE=` 兼容模式推导、大小写不敏感 `aliases` 映射及常见国产库 URL 前缀识别），上层直接配置纯净的 `{vendor}` 占位符即可同时在真实数据库与 H2 双模测试下透明工作。

### 2.4 双驱动默认内置开箱即用
- **决策**：`ateng-solid-bootstrap/pom.xml` 与 `ateng-solid-cloud-system/pom.xml` 默认以 `runtime` 作用域同时引入：
  - `com.mysql:mysql-connector-j` + `org.flywaydb:flyway-mysql`
  - `org.postgresql:postgresql` + `org.flywaydb:flyway-database-postgresql`
  切换 MySQL 与 PostgreSQL 仅需修改配置或环境变量，无需更改 `pom.xml` 或重新编译打包；其他商用或小众驱动通过文档按需增配。

### 2.5 持久层布尔开关列统一收敛为小整型 `Integer`（`0`/`1`）
- **决策**：将 `SysRole.{menuCheckStrictly, deptCheckStrictly}`、`SysMenu.{keepAlive, isExternal, platformOnly}` 与 `SysTenantPackage.menuCheckStrictly` 共 6 个持久层实体字段由 `Boolean` 统一收敛为 `Integer`（`0` / `1`，与既有 `SysDictData.isDefault`、`status`、`visible` 保持 100% 一致）；数据库列统一使用小整型（MySQL `TINYINT` / PostgreSQL `SMALLINT`）；对外 API `Request`/`VO`/`RouteMenuDTO` 保持 `Boolean` 契约不变，在 Service/Mapper 边界显式完成 `Integer` 与 `Boolean` 的无损转换（严防遗漏 `BeanUtil.copyProperties` 隐式行为）。
- **核心收益**：彻底消除 PostgreSQL JDBC 对 `Boolean -> SMALLINT` 的强类型冲突，并使 `V1.0.1` 种子 SQL 在 MySQL 与 PostgreSQL 中保持一致的整型 `0`/`1` 语义。

### 2.6 跨库 SQL 洁净度与大小写语义边界
- **跨库 SQL 收敛**：
  1. `SysDictDataMapper` 中 `SELECT dict_type AS dictType` 统一修正为 `SELECT dict_type AS dict_type`（依靠 MyBatis `map-underscore-to-camel-case: true` 跨全库稳定映射至 `dictType`）；
  2. `SysUserMapper` 中 3 参数 `CONCAT('%', #{...}, '%')` 统一改为在 Java 层先做 `LIKE` 通配符转义并拼接 `%...%` 后按单参数传递，兼容仅支持 2 参数 `CONCAT` 的数据库（如 Oracle）。
- **大小写语义边界**：不强迫在 PostgreSQL 安装 `citext` 扩展，也不在 SQL 层硬编码 `ILIKE` 或 `LOWER(col)` 导致普通 B-Tree 索引失效；应用层保留 `email` 小写归一与保留角色（`super_admin` / `admin`）大小写无关校验，其余业务编码唯一约束与模糊检索遵循目标数据库原生排序规则（MySQL 默认大小写不敏感，PostgreSQL 默认大小写敏感）。

### 2.7 数据源配置净切 `SOLID_DB_URL`
- **决策**：趁 `0.1.0-SNAPSHOT` 尚未发正式版，全仓数据源配置统一净切为 URL 真源：
  - 移除硬编码 `driver-class-name: com.mysql.cj.jdbc.Driver`（Spring Boot 按 JDBC URL 自动推导驱动，并开放可选 `${SOLID_DB_DRIVER:}` 应对特殊驱动）；
  - `application-prod.yml`（含单体与微服务壳）改为零默认值 Fail-Fast 的 `url: ${SOLID_DB_URL}`；`application-local.example.yml`、`application-cloud-local.example.yml` 与 `deploy/nacos/ateng-solid-cloud-system.yaml` 同步更新为 `SOLID_DB_URL`（附 MySQL 默认示例与 PostgreSQL 注释示例）；
  - 同步更新 `scripts/server.sh`、`scripts/cloud.sh`、`scripts/customize/` 脱壳模板、配置契约测试及操作文档。

### 2.8 三层验证矩阵
- **决策**：建立常态化跨库防回归防线：
  1. **离线常态回归（`mvn test` 必跑）**：保留全部 H2 `MODE=MySQL` 集成测试，新增 **H2 `MODE=PostgreSQL`** 专项全链路集成测试（覆盖 PG 单目录迁移、种子、超管引导、6 个小整型开关读写、CRUD、分页、`@DataScope`、`PessimisticLockUtil`、`SysDictDataMapper` 聚合与 `LIKE ESCAPE`）；
  2. **迁移脚本静态守卫**：校验 `mysql/` 与 `postgresql/` 文件名与版本号对称、禁留 `common/` 目录及各方言脚本不混入他库专属 DDL 关键字；
  3. **实机验收**：在真实 PostgreSQL 18.6 独立测试库上跑通完整 Flyway 迁移与核心链路实测。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **驱动清单** | 全家族（Oracle/SQLServer/国产库）一步到位出脚本 | 缺乏真机验证易产出带隐性语法坑的僵尸 DDL；先夯实 MySQL + PG 双一等公民并开放 `{vendor}` 扩展口更稳健 |
| **迁移脚本** | 抽取 `common/` 存放种子与索引，仅 DDL 按 `{vendor}` 分流 | `V1.0.1` 的 `'2026-01-01 00:00:00'` 与多行 `VALUES` 及含可空列唯一索引并非严格 ANSI SQL，切往 Oracle/SQL Server 仍需改动；不如按 `{vendor}/` 各自独立写全并由契约单测保障对称性 |
| **依赖打包** | 通过 Maven Profile（`-Pmysql` / `-Ppostgresql`）互斥裁剪驱动 | 增量仅约 2MB，Profile 互斥会迫使用户切换数据库时必须重编译并改造配套启停脚本 |
| **布尔映射** | PostgreSQL DDL 改用原生 `BOOLEAN` 或引入自定义全局 `TypeHandler` | 原生 `BOOLEAN` 会撕裂双方言种子中统一 `0/1` 整数表示；自定义 `TypeHandler` 易在 Wrapper 与原生 SQL 中埋入隐式转换坑 |
| **配置变量** | 保留 `SOLID_DB_HOST/PORT/NAME` 拆段拼 URL 与嵌套兼容 | 各数据库 URL 参数格式（MySQL SSL/时区、PG `currentSchema`、Oracle ServiceName）差异巨大，强行拆段无法真正通用 |
| **大小写** | 强推 PG `citext` 插件或全查询改写 `LOWER(col) LIKE LOWER(?)` | `citext` 提高 DBA 部署门槛；`LOWER(col)` 破坏默认索引命中且更改既有大小写保留契约 |

---

## 4. 后果与演进边界

- **正面收益**：用户仅需更换 JDBC URL（及凭据）即可在 MySQL 与 PostgreSQL 之间零改包切换；存量 MySQL 库迁移历史 100% 兼容不破损；后续扩充 MariaDB / Oracle / SQL Server / 达梦 / 人大金仓仅需新增对应 `{vendor}/` 全套迁移目录或配置 `aliases`；`0.1.0` 发版前完成 `SOLID_DB_URL` 净切，不留历史双轨债务。
- **代价与约束**：未来所有 DDL 与种子变更须同步维护 `mysql/` 与 `postgresql/` 两份脚本（由静态守卫单测机械保障版本与文件名对称）；生产环境由旧 `SOLID_DB_HOST/PORT/NAME` 迁往新版时需调整部署环境变量为 `SOLID_DB_URL`。
- **演进补充约定（`2026-11-29`）**：不强制所有业务 SQL 100% 通用；允许业务层在确有必要时编写特定数据库方言 SQL，但须在代码侧标注 `// @db-dialect(<vendor>)` 并同步登记至 [`database-and-flyway-spec.md §6`](../specs/database-and-flyway-spec.md#6-多关系型数据库切换与专属方言登记清单-database-dialect-inventory)，保障未来切换任意关系型数据库时可一键定位改造；同时已在该清单完整登记基础组件批插、空串 `NOT NULL`、可空列唯一索引与 `IN` 上限等跨库敏感点。
