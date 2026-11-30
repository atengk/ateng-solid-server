# 数据库建模与 Flyway 迁移规范 (database-and-flyway-spec.md)

> **适用范围**：`ateng-solid-server` 全库 17 表 DDL 精确设计、持久层实体映射、确定性字段加密与 Flyway 迁移脚本编写。  
> **状态**：第一阶段（`Spec 1 ~ Spec 4`）工程终稿（Wayfinder 决策单定稿，严禁编码阶段擅自偏移列类型、默认值与索引命名）。

---

## 1. 全局命名、双库兼容与字段类型铁律

1. **多关系型数据库兼容架构（以 MySQL 8.4 LTS 与 PostgreSQL 15+/18 为双一等公民，开放支持 Oracle / SQL Server / MariaDB / 国产库，参见 [`ADR-0009`](../adr/0009-multi-database-and-flyway-vendor-architecture.md) 与本文 [`§6 多关系型数据库切换与专属方言登记清单`](#6-多关系型数据库切换与专属方言登记清单-database-dialect-inventory)）**：
   - 全库 17 张表按 Flyway `{vendor}` 单目录完全独立分流：`mysql/` 与 `postgresql/` 各自完整持有建表、种子与增量脚本（MySQL 侧 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci`；PostgreSQL 侧 `SMALLINT` 开关列、`TIMESTAMP` 时间列、独立 `CREATE [UNIQUE] INDEX` 及 `COMMENT ON TABLE/COLUMN`），不设伪通用 `common/` 目录，避免裸时间字面量、多行 `VALUES` 或索引语法在异构库产生隐性兼容陷阱。
   - **跨库实体布尔标志列约定**：6 个核心开关列（`sys_role.{menu_check_strictly,dept_check_strictly}`、`sys_menu.{keep_alive,is_external,platform_only}`、`sys_tenant_package.menu_check_strictly`）在 ORM Entity 侧统一映射为 `Integer`（`0` / `1`），消除 PostgreSQL `SMALLINT` 与 JDBC `Boolean` 类型严格校验冲突，对外 Request DTO 与 Response VO 仍保持 `Boolean`。
   - **优先标准 ANSI SQL，专属方言须登记**：内核默认规避 `FIND_IN_SET`、`ON UPDATE CURRENT_TIMESTAMP`、3 参 `CONCAT`、触发器与存储过程（时间审计统一由 `DefaultMetaObjectHandler` 填充）；后续业务（`biz_*` 等）若因性能或特性确需使用特定数据库方言 SQL，**允许使用**，但必须标注 `// @db-dialect(<vendor>)` 并登记至本文 `§6` 方言清单。
   - **Flyway 多方言依赖**：`ateng-boot-flyway` 将方言适配器声明为 `<optional>true</optional>`，因此 `ateng-solid-bootstrap/pom.xml` 与 `ateng-solid-cloud-system/pom.xml` 显式声明 `mysql-connector-j` + `org.flywaydb:flyway-mysql` 与 `org.postgresql:postgresql` + `org.flywaydb:flyway-database-postgresql`（`runtime`）；MySQL JDBC URL 模板携带 `allowPublicKeyRetrieval=true` 适配 `caching_sha2_password`，PostgreSQL JDBC URL 模板建议携带 `currentSchema=public&TimeZone=Asia/Shanghai`。
   - **零物理外键**：严禁使用 `FOREIGN KEY` 或级联外键约束，引用一致性由 Service 层与数据库事务保证。

2. **表与索引命名铁律（防 H2 Schema 全局索引重名）**：
   - 全小写蛇形命名：内核域 `sys_*`、扩展域 `ext_*`、二开行业域 `biz_*`；主键统一 `id BIGINT NOT NULL`（64 位雪花主键 `IdType.ASSIGN_ID`）。
   - **表简名前缀强制规则**：经实测 H2 `2.2.224`（即便开启 `MODE=MySQL`）中索引名为 **Schema 全局作用域**而非表内作用域，跨表重名索引会直接阻断迁移。全库唯一索引与普通索引必须携带表简名前缀：
     - 防软删联合唯一索引：`uk_<表简名>_<业务列>_deleted`（如 `uk_user_tenant_username_deleted`）
     - 无软删关联表唯一索引：`uk_<表简名>_pair`（如 `uk_user_role_pair`）
     - 普通检索索引：`idx_<表简名>_<列名>`（如 `idx_oper_log_tenant_trace`、`idx_login_log_tenant_trace`）

3. **实体基类与公共列硬规范（对齐 `ateng-boot#1134` 重构体系）**：
   - **`BaseLogicEntity`（第一阶段全部 10 张业务主表默认基类，不引入 `version` 乐观锁列）**：
     - `id BIGINT NOT NULL COMMENT '主键ID'`
     - `create_by VARCHAR(64) NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人'`
     - `create_time DATETIME NOT NULL COMMENT '创建时间'`
     - `update_by VARCHAR(64) NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人'`
     - `update_time DATETIME NOT NULL COMMENT '更新时间'`
     - `deleted BIGINT NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）'`（`@TableLogic(value = "0", delval = "id")`）
     - > **底座填充边界硬约束**：`DefaultMetaObjectHandler#insertFill` 仅自动填充审计四字段与 `tenantId`，**不会填充 `deleted` 与 `version`**；同时 `AtengSqlInjector` 的 `InsertBatchSomeColumn` 主动排除了 `@TableLogic` 字段。因此所有软删表 **必须** 在 DDL 显式声明 `deleted BIGINT NOT NULL DEFAULT 0`。
   - **`BaseFullEntity`（带 `@Version Integer version`）**：第一阶段 10 张内核主表均不启用乐观锁（避免僵尸列、避免前端无 409 重试协议及 `sys_user` 异步更新登录信息误触发 CAS 冲突）；留待二期或行业二开的高并发状态流转表按需继承。
   - **`BaseIdEntity`**：全部 5 张多对多关联表与 2 张只追加审计日志表继承，仅含 64 位雪花主键 `id`（无软删与多余审计列）。
   - **多租户隔离边界（`TenantAware<Long>` 与显式 `tenant_id` 纵深防御）**：11 张租户隔离表统一追加 `tenant_id BIGINT NOT NULL DEFAULT 0 COMMENT '租户ID（0为平台默认租户）'`，实体声明 `private Long tenantId;` 并实现 `TenantAware<Long>`；6 张平台共享表 + `flyway_schema_history` 列入 `ateng.boot.mybatis-plus.tenant.ignore-tables`。因默认单租户关闭态（`ateng.solid.tenant.enabled=false`）下不装配 `AtengTenantLineInnerInterceptor`，Service Wrapper 与 Mapper（含连表 `JOIN`）保留显式 `tenant_id` 条件作为纵深防御基线，多租户开启时 SQL 日志出现双重 `tenant_id` 等值属预期（详见 [`ADR-0002`](../adr/0002-error-code-and-persistence-baseline.md)）。
   - **枚举与字典列类型规范**：
     - 动态业务字典列（如 `sys_user.gender` 对应 `sys_user_gender`）统一使用 `VARCHAR(16) NOT NULL DEFAULT '...'`，与 `sys_dict_data.dict_value` 字符串值 1:1 对齐；
     - 静态整数枚举与布尔开关列统一 `TINYINT NOT NULL DEFAULT ...`（`sys_oper_log.operate_type` 为 `INT NOT NULL DEFAULT 0`，对齐 `OperateTypeEnum.code`）；
     - 静态单字符枚举（`sys_menu.menu_type`、`sys_config.config_type`）统一 `CHAR(1) NOT NULL`。

---

## 2. 17 张表实体分层总览与多租户归属矩阵

| 分类 | 表名 | 继承基类 | `TenantAware<Long>` | 特殊类级注解 | 说明 |
| :--- | :--- | :---: | :---: | :--- | :--- |
| **平台共享 (6)** | `sys_tenant` | `BaseLogicEntity` | 否（`ignore-tables`） | 无 | 平台租户主表；`id=0` 不可软删停用 |
| | `sys_tenant_package` | `BaseLogicEntity` | 否（`ignore-tables`） | 无 | 租户套餐定义表 |
| | `sys_tenant_package_menu` | `BaseIdEntity` | 否（`ignore-tables`） | 无 | 套餐-菜单关联表 |
| | `sys_menu` | `BaseLogicEntity` | 否（`ignore-tables`） | 无 | 统一承载 `M`/`C`/`F` 权限节点 |
| | `sys_dict_type` | `BaseLogicEntity` | 否（`ignore-tables`） | 无 | 动态字典类型主表（平台专属维护） |
| | `sys_dict_data` | `BaseLogicEntity` | 否（`ignore-tables`） | 无 | 动态字典明细表（全租户只读消费） |
| **租户核心 (5)** | `sys_dept` | `BaseLogicEntity` | **是** | **`autoResultMap = true`** | 组织部门树（含 `ancestors` 与加密联系字段） |
| | `sys_post` | `BaseLogicEntity` | **是** | 无 | 岗位主表 |
| | `sys_role` | `BaseLogicEntity` | **是** | 无 | 角色与 `@DataScope` 数据范围表 |
| | `sys_user` | `BaseLogicEntity` | **是** | **`autoResultMap = true`** | 管理端用户主表（含加密联系字段与对象键头像） |
| | `sys_config` | `BaseLogicEntity` | **是** | 无 | 租户隔离系统参数表 |
| **租户关联 (4)** | `sys_user_role` | `BaseIdEntity` | **是** | 无 | 用户-角色关联表 |
| | `sys_user_post` | `BaseIdEntity` | **是** | 无 | 用户-岗位关联表 |
| | `sys_role_menu` | `BaseIdEntity` | **是** | 无 | 角色-菜单关联表 |
| | `sys_role_dept` | `BaseIdEntity` | **是** | 无 | 角色-自定部门关联表（`CUSTOM` 数据权限） |
| **租户审计 (2)** | `sys_oper_log` | `BaseIdEntity` | **是** | 无 | 只追加操作审计日志表 |
| | `sys_login_log` | `BaseIdEntity` | **是** | 无 | 只追加登录审计日志表 |

---

## 3. 全库 17 表精确 DDL 字段与索引清单（`V1.0.0__system_init_schema.sql`）

> 约定：下方各 `BaseLogicEntity` 表均隐含统一 5 个尾部公共列：`create_by VARCHAR(64) NOT NULL DEFAULT 'SYSTEM'`、`create_time DATETIME NOT NULL`、`update_by VARCHAR(64) NOT NULL DEFAULT 'SYSTEM'`、`update_time DATETIME NOT NULL`、`deleted BIGINT NOT NULL DEFAULT 0`，下文表格不再重复罗列，编写 SQL 时逐表完整展开。

### 3.1 平台共享表（6 张）

#### 1. `sys_tenant`（租户信息表 · `BaseLogicEntity`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键（平台默认租户固定为 `0`，受 `102003` 保护永不软删；其余为雪花 ID） |
| `tenant_code` | `VARCHAR(32) NOT NULL` | 租户业务编码（平台默认租户固定 `'000000'`，编辑锁定只读） |
| `tenant_name` | `VARCHAR(50) NOT NULL` | 租户名称 |
| `package_id` | `BIGINT NULL` | 关联租户套餐 ID（平台默认租户 `0` 为 `NULL`） |
| `expire_time` | `DATETIME NULL` | 过期时间（`NULL` 表示永久有效） |
| `account_count` | `INT NOT NULL DEFAULT -1` | 账号配额上限（`-1` 不限；`>= 1` 限制有效用户总数） |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 状态（`0` 正常 / `1` 停用） |
| `remark` | `VARCHAR(500) NULL` | 备注 |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_tenant_code_deleted (tenant_code, deleted)`、`KEY idx_tenant_package_id (package_id)`、`KEY idx_tenant_status (status)`

#### 2. `sys_tenant_package`（租户套餐表 · `BaseLogicEntity`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键 |
| `package_name` | `VARCHAR(50) NOT NULL` | 套餐名称（全局未删唯一） |
| `menu_check_strictly` | `TINYINT NOT NULL DEFAULT 1` | 菜单树是否父子联动（`1` 联动 / `0` 独立） |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 状态（`0` 正常 / `1` 停用） |
| `remark` | `VARCHAR(500) NULL` | 备注 |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_tenant_pkg_name_deleted (package_name, deleted)`、`KEY idx_tenant_pkg_status (status)`

#### 3. `sys_tenant_package_menu`（租户套餐与菜单关联表 · `BaseIdEntity`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 雪花主键 |
| `package_id` | `BIGINT NOT NULL` | 租户套餐 ID |
| `menu_id` | `BIGINT NOT NULL` | 菜单 ID（严禁关联 `platform_only = 1` 节点） |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_pkg_menu_pair (package_id, menu_id)`、`KEY idx_pkg_menu_menu_id (menu_id)`

#### 4. `sys_menu`（菜单与按钮权限表 · `BaseLogicEntity`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键（初始种子使用 `1000 ~ 9999` 分段确定性 ID） |
| `parent_id` | `BIGINT NOT NULL DEFAULT 0` | 父菜单 ID（顶级目录为 `0`） |
| `menu_type` | `CHAR(1) NOT NULL` | 类型（`M` 目录 / `C` 菜单 / `F` 按钮） |
| `title` | `VARCHAR(50) NOT NULL` | 菜单/权限显示名称 |
| `name` | `VARCHAR(64) NULL` | 前端路由组件名（`C` 非外链必填 PascalCase，全局唯一，供 `<KeepAlive :include>`；其余 `NULL`） |
| `path` | `VARCHAR(255) NULL` | 路由路径或外链 URL（`F` 节点为 `NULL`） |
| `component` | `VARCHAR(255) NULL` | 前端视图路径（相对 `src/views/`；仅 `C` 非外链必填） |
| `redirect` | `VARCHAR(255) NULL` | 目录默认重定向路径（仅 `M` 节点使用） |
| `perms` | `VARCHAR(100) NULL` | 三段式权限标识（`F` 节点必填；初始种子 `M`/`C` 为 `NULL`） |
| `icon` | `VARCHAR(64) NULL` | 图标名称（`@element-plus/icons-vue`） |
| `sort` | `INT NOT NULL DEFAULT 0` | 显示排序（升序） |
| `visible` | `TINYINT NOT NULL DEFAULT 0` | 侧栏显隐（`0` 显示 / `1` 隐藏，对齐 `VisibleStatusEnum`） |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 状态（`0` 正常 / `1` 停用） |
| `keep_alive` | `TINYINT NOT NULL DEFAULT 1` | 页面是否缓存（`1` 缓存 / `0` 不缓存；`M`/`F`/外链/日志页为 `0`） |
| `is_external` | `TINYINT NOT NULL DEFAULT 0` | 是否外链（`0` 否 / `1` 是） |
| `platform_only` | `TINYINT NOT NULL DEFAULT 0` | 是否平台专属（`1` 仅平台租户 `0` 可见维护且禁止入选套餐） |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_menu_name_deleted (name, deleted)`、`KEY idx_menu_parent_sort (parent_id, sort)`、`KEY idx_menu_perms (perms)`、`KEY idx_menu_platform_status (platform_only, status)`

#### 5. `sys_dict_type`（动态字典类型表 · `BaseLogicEntity`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键 |
| `dict_name` | `VARCHAR(50) NOT NULL` | 字典名称 |
| `dict_type` | `VARCHAR(64) NOT NULL` | 字典类型编码（编辑锁定只读） |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 状态（`0` 正常 / `1` 停用） |
| `remark` | `VARCHAR(500) NULL` | 备注 |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_dict_type_code_deleted (dict_type, deleted)`、`KEY idx_dict_type_status (status)`

#### 6. `sys_dict_data`（动态字典数据表 · `BaseLogicEntity`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键 |
| `dict_type` | `VARCHAR(64) NOT NULL` | 所属字典类型编码 |
| `dict_label` | `VARCHAR(64) NOT NULL` | 字典展示标签 |
| `dict_value` | `VARCHAR(64) NOT NULL` | 字典键值（同 `dict_type` 内未删唯一） |
| `tag_type` | `VARCHAR(32) NOT NULL DEFAULT ''` | 回显标签样式（`''`/`primary`/`success`/`warning`/`danger`/`info`） |
| `css_class` | `VARCHAR(100) NULL` | 自定义扩展 CSS 类名 |
| `sort` | `INT NOT NULL DEFAULT 0` | 排序（升序） |
| `is_default` | `TINYINT NOT NULL DEFAULT 0` | 是否默认（`0` 否 / `1` 是，同 `dict_type` 事务内互斥唯一） |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 状态（`0` 正常 / `1` 停用） |
| `remark` | `VARCHAR(500) NULL` | 备注 |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_dict_data_type_value_deleted (dict_type, dict_value, deleted)`、`KEY idx_dict_data_type_sort (dict_type, sort)`

---

### 3.2 租户隔离核心表（5 张 · 均含 `tenant_id BIGINT NOT NULL DEFAULT 0`）

#### 7. `sys_dept`（部门表 · `BaseLogicEntity` + `TenantAware<Long>`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键（平台总部默认 `100`） |
| `tenant_id` | `BIGINT NOT NULL DEFAULT 0` | 租户 ID |
| `parent_id` | `BIGINT NOT NULL DEFAULT 0` | 上级部门 ID（顶级为 `0`） |
| `ancestors` | `VARCHAR(500) NOT NULL DEFAULT '0'` | 祖先路径链（如 `'0,100'`，支持前缀匹配 `LIKE '0,100,%'`，禁 `FIND_IN_SET`） |
| `dept_name` | `VARCHAR(50) NOT NULL` | 部门名称（同租户同上级下未删唯一） |
| `sort` | `INT NOT NULL DEFAULT 0` | 显示排序 |
| `leader_user_id` | `BIGINT NULL` | 部门负责人用户 ID |
| `phone` | `VARCHAR(128) NULL` | 联系电话（**确定性加密** `DeterministicEncryptTypeHandler`，空串归 `NULL`） |
| `email` | `VARCHAR(255) NULL` | 电子邮箱（**确定性加密** `DeterministicEncryptTypeHandler`，小写归一、空串归 `NULL`） |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 状态（`0` 正常 / `1` 停用） |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_dept_tenant_parent_name_deleted (tenant_id, parent_id, dept_name, deleted)`、`KEY idx_dept_tenant_parent_sort (tenant_id, parent_id, sort)`、`KEY idx_dept_tenant_ancestors (tenant_id, ancestors)`

#### 8. `sys_post`（岗位表 · `BaseLogicEntity` + `TenantAware<Long>`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键 |
| `tenant_id` | `BIGINT NOT NULL DEFAULT 0` | 租户 ID |
| `post_code` | `VARCHAR(64) NOT NULL` | 岗位编码（同租户未删唯一） |
| `post_name` | `VARCHAR(50) NOT NULL` | 岗位名称（同租户未删唯一） |
| `sort` | `INT NOT NULL DEFAULT 0` | 显示排序 |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 状态（`0` 正常 / `1` 停用） |
| `remark` | `VARCHAR(500) NULL` | 备注 |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_post_tenant_code_deleted (tenant_id, post_code, deleted)`、`UNIQUE KEY uk_post_tenant_name_deleted (tenant_id, post_name, deleted)`、`KEY idx_post_tenant_sort (tenant_id, sort)`

#### 9. `sys_role`（角色表 · `BaseLogicEntity` + `TenantAware<Long>`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键（平台内置 `super_admin` 固定为 `1`） |
| `tenant_id` | `BIGINT NOT NULL DEFAULT 0` | 租户 ID |
| `role_name` | `VARCHAR(50) NOT NULL` | 角色名称（表单校验 `2~30`；由 `uk_role_tenant_name_deleted` 与服务层联合约束同租户未删唯一） |
| `role_key` | `VARCHAR(64) NOT NULL` | 角色编码（同租户未删唯一；普通租户严禁使用 `super_admin`/`admin`） |
| `data_scope` | `TINYINT NOT NULL DEFAULT 1` | 数据范围（`1=ALL`, `2=CUSTOM`, `3=DEPT`, `4=DEPT_AND_CHILD`, `5=SELF`） |
| `menu_check_strictly` | `TINYINT NOT NULL DEFAULT 1` | 菜单权限树是否父子联动（`1` 联动 / `0` 独立） |
| `dept_check_strictly` | `TINYINT NOT NULL DEFAULT 0` | 自定部门树是否父子联动（`0` 独立勾选 / `1` 联动） |
| `sort` | `INT NOT NULL DEFAULT 0` | 显示排序 |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 状态（`0` 正常 / `1` 停用） |
| `remark` | `VARCHAR(500) NULL` | 备注 |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_role_tenant_key_deleted (tenant_id, role_key, deleted)`、`UNIQUE KEY uk_role_tenant_name_deleted (tenant_id, role_name, deleted)`、`KEY idx_role_tenant_sort (tenant_id, sort)`

#### 10. `sys_user`（用户表 · `BaseLogicEntity` + `TenantAware<Long>`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键 |
| `tenant_id` | `BIGINT NOT NULL DEFAULT 0` | 租户 ID |
| `dept_id` | `BIGINT NULL` | 归属部门 ID（允许为 `NULL`；无部门用户遇部门数据权限走 `1 = 0` 兜底） |
| `username` | `VARCHAR(64) NOT NULL` | 登录账号（同租户未删唯一，编辑锁定只读） |
| `nickname` | `VARCHAR(64) NOT NULL` | 用户昵称 |
| `password` | `VARCHAR(128) NOT NULL` | PBKDF2-HMAC-SHA256 慢哈希（默认 310,000 次迭代定长 88 字符） |
| `pwd_update_time` | `DATETIME NULL` | 最近自助改密时间（新建/重置/超管引导置 `NULL`，触发工作台改密提醒） |
| `email` | `VARCHAR(255) NULL` | 电子邮箱（**确定性加密** `DeterministicEncryptTypeHandler`，64 位明文加密长 131；小写归一、空串归 `NULL`） |
| `phone` | `VARCHAR(128) NULL` | 手机号码（**确定性加密** `DeterministicEncryptTypeHandler`，11 位明文加密长 47；空串归 `NULL`） |
| `gender` | `VARCHAR(16) NOT NULL DEFAULT '2'` | 性别（对齐动态字典 `sys_user_gender`：`0` 男 / `1` 女 / `2` 未知） |
| `avatar` | `VARCHAR(500) NULL` | 头像相对对象键（如 `avatar/0/1001/<uuid>.png`；**严禁存临时预签名 URL**） |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 状态（`0` 正常 / `1` 停用） |
| `login_ip` | `VARCHAR(64) NULL` | 最近登录 IP |
| `login_date` | `DATETIME NULL` | 最近登录时间 |
| `remark` | `VARCHAR(500) NULL` | 备注 |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_user_tenant_username_deleted (tenant_id, username, deleted)`、`UNIQUE KEY uk_user_tenant_phone_deleted (tenant_id, phone, deleted)`、`UNIQUE KEY uk_user_tenant_email_deleted (tenant_id, email, deleted)`、`KEY idx_user_tenant_dept (tenant_id, dept_id)`、`KEY idx_user_tenant_status (tenant_id, status)`、`KEY idx_user_tenant_create_time (tenant_id, create_time)`

#### 11. `sys_config`（系统参数表 · `BaseLogicEntity` + `TenantAware<Long>`）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 主键 |
| `tenant_id` | `BIGINT NOT NULL DEFAULT 0` | 租户 ID |
| `config_name` | `VARCHAR(100) NOT NULL` | 参数名称 |
| `config_key` | `VARCHAR(100) NOT NULL` | 参数键名（同租户未删唯一；内置项禁止修改键名与删除） |
| `config_value` | `VARCHAR(2000) NOT NULL` | 参数键值（UI 校验 `1~500`，库表留 4 倍余量） |
| `config_type` | `CHAR(1) NOT NULL DEFAULT 'N'` | 参数类型（`Y` 系统内置 / `N` 业务自建，对齐 `ConfigTypeEnum`） |
| `remark` | `VARCHAR(500) NULL` | 备注 |

- **索引**：`PRIMARY KEY (id)`、`UNIQUE KEY uk_config_tenant_key_deleted (tenant_id, config_key, deleted)`、`KEY idx_config_tenant_type (tenant_id, config_type)`

---

### 3.3 租户隔离多对多关联表（4 张 · `BaseIdEntity` + `TenantAware<Long>`）

| 表名 | 列清单（均 `NOT NULL`，`tenant_id DEFAULT 0`） | 索引清单（全局唯一表简名前缀） |
| :--- | :--- | :--- |
| `sys_user_role` | `id BIGINT`、`tenant_id BIGINT`、`user_id BIGINT`、`role_id BIGINT` | `PRIMARY KEY (id)`、`UNIQUE KEY uk_user_role_pair (tenant_id, user_id, role_id)`、`KEY idx_user_role_tenant_role (tenant_id, role_id)` |
| `sys_user_post` | `id BIGINT`、`tenant_id BIGINT`、`user_id BIGINT`、`post_id BIGINT` | `PRIMARY KEY (id)`、`UNIQUE KEY uk_user_post_pair (tenant_id, user_id, post_id)`、`KEY idx_user_post_tenant_post (tenant_id, post_id)` |
| `sys_role_menu` | `id BIGINT`、`tenant_id BIGINT`、`role_id BIGINT`、`menu_id BIGINT` | `PRIMARY KEY (id)`、`UNIQUE KEY uk_role_menu_pair (tenant_id, role_id, menu_id)`、`KEY idx_role_menu_menu_id (menu_id)`、`KEY idx_role_menu_tenant_menu (tenant_id, menu_id)` |
| `sys_role_dept` | `id BIGINT`、`tenant_id BIGINT`、`role_id BIGINT`、`dept_id BIGINT` | `PRIMARY KEY (id)`、`UNIQUE KEY uk_role_dept_pair (tenant_id, role_id, dept_id)`、`KEY idx_role_dept_tenant_dept (tenant_id, dept_id)` |

---

### 3.4 租户隔离只追加审计日志表（2 张 · `BaseIdEntity` + `TenantAware<Long>`）

#### 16. `sys_oper_log`（操作审计日志表）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 雪花主键 |
| `tenant_id` | `BIGINT NOT NULL DEFAULT 0` | 租户 ID |
| `trace_id` | `VARCHAR(64) NULL` | 全链路追踪 ID |
| `user_id` | `BIGINT NULL` | 操作人用户 ID |
| `user_name` | `VARCHAR(64) NULL` | 操作人真实账号/昵称（由 `OperateLogStorageProvider` 补全） |
| `module` | `VARCHAR(64) NOT NULL DEFAULT ''` | 操作模块名 |
| `operate_type` | `INT NOT NULL DEFAULT 0` | 操作类型（对齐 `OperateTypeEnum.code` `0~10`） |
| `description` | `VARCHAR(255) NULL` | 操作语义描述（承接 `@OperateLog(description = "...")`） |
| `request_method` | `VARCHAR(16) NULL` | HTTP 请求方法 |
| `request_url` | `VARCHAR(500) NULL` | HTTP 请求路径 |
| `client_ip` | `VARCHAR(64) NULL` | 客户端 IP |
| `operate_location` | `VARCHAR(128) NULL` | 操作归属地（首期可空，前端空值展示 `--`） |
| `browser` | `VARCHAR(64) NULL` | 浏览器（底座 `UserAgentUtil` 同步解析） |
| `os` | `VARCHAR(64) NULL` | 操作系统（底座 `UserAgentUtil` 同步解析） |
| `request_params` | `TEXT NULL` | 脱敏后请求参数 JSON |
| `response_result` | `TEXT NULL` | 响应摘要 JSON（失败置 `NULL`） |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 执行状态（`0` 成功 / `1` 失败） |
| `cost_time` | `BIGINT NOT NULL DEFAULT 0` | 执行耗时（毫秒） |
| `error_msg` | `TEXT NULL` | 脱敏后错误摘要（严禁落库原始堆栈/SQL） |
| `extra_json` | `TEXT NULL` | 扩展 JSON（RunAs 等附加信息） |
| `operate_time` | `DATETIME NOT NULL` | 操作时间 |

- **索引**：`PRIMARY KEY (id)`、`KEY idx_oper_log_tenant_time (tenant_id, operate_time)`、`KEY idx_oper_log_tenant_trace (tenant_id, trace_id)`、`KEY idx_oper_log_tenant_user_time (tenant_id, user_id, operate_time)`、`KEY idx_oper_log_tenant_module_type (tenant_id, module, operate_type)`

#### 17. `sys_login_log`（登录审计日志表）
| 列名 | 类型与约束 | 业务说明 |
| :--- | :--- | :--- |
| `id` | `BIGINT NOT NULL` | 雪花主键 |
| `tenant_id` | `BIGINT NOT NULL DEFAULT 0` | 租户 ID |
| `trace_id` | `VARCHAR(64) NULL` | 全链路追踪 ID |
| `username` | `VARCHAR(64) NOT NULL DEFAULT ''` | 登录尝试账号 |
| `login_type` | `VARCHAR(32) NOT NULL DEFAULT 'admin'` | 账号体系标识 |
| `client_ip` | `VARCHAR(64) NULL` | 客户端 IP |
| `login_location` | `VARCHAR(128) NULL` | 登录归属地（首期可空） |
| `browser` | `VARCHAR(64) NULL` | 浏览器（`UserAgentUtil.parse`） |
| `os` | `VARCHAR(64) NULL` | 操作系统（`UserAgentUtil.parse`） |
| `status` | `TINYINT NOT NULL DEFAULT 0` | 登录状态（`0` 成功 / `1` 失败） |
| `msg` | `VARCHAR(500) NULL` | 提示消息 |
| `login_time` | `DATETIME NOT NULL` | 登录时间 |

- **索引**：`PRIMARY KEY (id)`、`KEY idx_login_log_tenant_time (tenant_id, login_time)`、`KEY idx_login_log_tenant_trace (tenant_id, trace_id)`、`KEY idx_login_log_tenant_user_time (tenant_id, username, login_time)`

---

## 4. 确定性字段加密契约与 `ContactFieldCrypto` 深模块规范

> 完整架构权衡详见后端决策记录 [ADR-0004](../adr/0004-deterministic-field-encryption-and-search-boundary.md)。

1. **统一加密范围与实体注解**：
   - `SysUser` 与 `SysDept` 两个实体类必须同时声明 **`@TableName(value = "...", autoResultMap = true)`**；
   - `SysUser.{phone, email}` 与 `SysDept.{phone, email}` 4 个字段统一标注：
     ```java
     @FieldEncrypt(deterministic = true)
     @TableField(typeHandler = DeterministicEncryptTypeHandler.class)
     private String phone;
     ```
2. **收口深模块 `ContactFieldCrypto`（`io.github.atengk.solid.system.support`）**：
   - 严禁业务 Service 直接传未归一化明文或分散手写 `trim`/`toLowerCase`/`EncryptTypeHandler.encryptDeterministic(...)`；全部收口于无状态工具类 `ContactFieldCrypto` 的 6 个方法：
     - `String normalizePhone(String raw)`：`trim()` 后若为空白统一返回 `null`（防空串 `""` 触发 `uk_user_tenant_phone_deleted` 唯一键冲突）；
     - `String normalizeEmail(String raw)`：`trim().toLowerCase(Locale.ROOT)` 后若为空白统一返回 `null`（消除 HMAC-SHA256 大小写敏感导致的重复绕过）；
     - `String encryptPhoneForQuery(String raw)` / `String encryptEmailForQuery(String raw)`：先归一化，非空时调用 `EncryptTypeHandler.encryptDeterministic(...)` 返回确定性密文，空值返回 `null`；
     - `List<String> encryptPhonesForQuery(Collection<String> raws)` / `List<String> encryptEmailsForQuery(Collection<String> raws)`：批量去重归一化并加密，专供 500 行用户导入 `IN` 批量查重使用。
3. **写路径与查询红线（实测适配 MyBatis-Plus `3.5.17`）**：
   - **禁止 `LIKE` 与 `ORDER BY`**：`/system/user` 列表 `phone` 筛选仅支持完整手机号精确匹配——使用 `QueryWrapper` 字符串列名或原生 SQL/XML 时调用 `eq("phone", ContactFieldCrypto.encryptPhoneForQuery(query.getPhone()))`；使用 `LambdaQueryWrapper`（`3.5.17` `AbstractLambdaWrapper` 会通过 `ColumnCache.mapping` 自动挂载字段 `DeterministicEncryptTypeHandler`，若传密文会触发二次加密）时统一传 `eq(SysUser::getPhone, ContactFieldCrypto.normalizePhone(query.getPhone()))`；
   - **更新必须走 `updateById(entity)`**：3 参 `LambdaUpdateWrapper.set(SysUser::getPhone, val)` 不自动挂载 `TypeHandler`（直接传明文会写裸明文）；更新联系字段统一经 `updateById(entity)`（实体字段先经 `normalize*` 赋值），清空为 `NULL` 时显式 `.set(SysUser::getPhone, null)`；
   - **种子与密钥红线**：`V1.0.1__system_init_seed.sql` 严禁写入明文联系信息；`ateng.boot.mybatis-plus.crypto.secret-key` 必须在 `application-local.yml`/环境变量外部化固定配置（`application-test.yml` 配置离线测试桩密钥），上线后无离线重加密方案严禁更换密钥。

---

## 5. Flyway 迁移配置与 `V1.0.1__system_init_seed.sql` 确定性 ID 分段规范

### 5.1 脚本目录与安全治理
- 脚本归属：`ateng-solid-system/src/main/resources/db/migration/system/` 下按 `{mysql,postgresql}/` 双目录完全独立分流（单体 `bootstrap` 与 `cloud-system` 100% 共享，默认单 `locations` 为 `classpath:db/migration/system/{vendor}`）；
- 版本命名：`{vendor}/V1.0.0__system_init_schema.sql`（17 张表与方言索引/注释）、`{vendor}/V1.0.1__system_init_seed.sql`（`< 100,000` 确定性元数据种子）、`{vendor}/V1.0.2__add_role_name_unique_index.sql`（补齐 `sys_role` 租户内角色名称联合唯一索引 `uk_role_tenant_name_deleted`）；已合入 `dev`/`main` 的迁移文件严禁修改，后续变更仅允许追加新版本号脚本且须保持各支持方言目录文件名与版本号 `1:1` 对称；
- 安全开关：`validate-on-migrate: true`、`out-of-order: false`、`ateng-boot-flyway` 生产环境 `ProductionSafetyGuard` 自动拦截 `clean` 与未豁免 `DROP/TRUNCATE`；
- 超管账号初始化仍严格遵循“SQL 脱敏 + `SuperAdminBootstrapper` 动态 PBKDF2 落库”，**严禁在 SQL 中硬编码超管密码哈希**。

### 5.2 `< 100,000` 语义化确定性种子 ID 分段规范（零雪花碰撞）

> `ateng-boot-core` `Snowflake`（`DEFAULT_EPOCH = 2026-01-01`，时间戳左移 22 位）生成值恒定 `> 10^14`，因此 `< 100,000` 号段与运行期雪花 ID 数学上 **100% 零碰撞**，且大幅提升离线单测断言可读性。种子审计四字段统一使用确定性字面量 `create_by = 'SYSTEM'`、`update_by = 'SYSTEM'`、`create_time = '2026-01-01 00:00:00'`、`update_time = '2026-01-01 00:00:00'`（禁 `NOW()` 防跨时区漂移）。

| 表名 | 分配号段 | 确定性种子 ID 与核心记录 |
| :--- | :---: | :--- |
| **`sys_tenant`** | `0` | `0`：`tenant_code='000000'`、`tenant_name='平台默认租户'`、`package_id=NULL`、`expire_time=NULL`、`account_count=-1` |
| **`sys_role`** | `1 ~ 99` | `1`：`tenant_id=0`、`role_name='超级管理员'`、`role_key='super_admin'`、`data_scope=1`、`menu_check_strictly=1`、`dept_check_strictly=0`（**不为 `super_admin` 预插 `sys_role_menu`**，由超管免检与路由放行统一接管） |
| **`sys_dept`** | `100 ~ 999` | `100`：`tenant_id=0`、`parent_id=0`、`ancestors='0'`、`dept_name='平台总部'`、`sort=1`（`phone`/`email` 均为 `NULL`） |
| **`sys_menu`** | `1000 ~ 9999` | 共 **58 条**（4 `M` + 12 `C` + **42 `F`**，见 §5.3 完整明细表）；所有 `*:list` 统一作为 `F` 叶子节点，所有 `M`/`C` 节点 `perms = NULL` |
| **`sys_dict_type`** | `10001 ~ 10999` | `10001`：`sys_user_gender`（用户性别）；`10002`：`sys_yes_no`（系统是否） |
| **`sys_dict_data`** | `11001 ~ 19999` | `11001`：`sys_user_gender / 0=男 (primary, sort=1)`；`11002`：`1=女 (warning, sort=2)`；`11003`：`2=未知 (info, is_default=1, sort=3)`；`11101`：`sys_yes_no / Y=是 (primary, sort=1)`；`11102`：`N=否 (info, is_default=1, sort=2)` |
| **`sys_config`** | `20001 ~ 29999` | `20001`：`tenant_id=0`、`config_name='用户管理-初始默认密码'`、`config_key='sys.user.initPassword'`、`config_value='Ateng@2026'`、`config_type='Y'` |

### 5.3 `sys_menu` 全量 58 条确定性种子 ID 映射表（4 `M` + 12 `C` + 42 `F`）

> 规则：`M` 目录千位步进（`1000/2000/3000/4000`）；`C` 菜单百位步进（`+100`）；`F` 按钮个位顺序号（`+1..+99`）。`基础配置 (2000)` 的 `redirect` 设为 `'/system/config'`（因普通租户无 `数据字典`）。

| `id` | `parent_id` | 类型 | 标题 (`title`) | 路由名 / 路径 / 组件 / 重定向 | `perms` | `keep_alive` | `platform_only` |
| :---: | :---: | :---: | :--- | :--- | :--- | :---: | :---: |
| **`1000`** | `0` | `M` | 组织权限 | `path='/system'`, `redirect='/system/user'`, `icon='Setting'` | `NULL` | `0` | `0` |
| `1100` | `1000` | `C` | 用户管理 | `SysUser` · `/system/user` · `system/user/index` | `NULL` | `1` | `0` |
| `1101`–`1106` | `1100` | `F` | 查询/新增/修改/删除/导入/导出 | - | `system:user:{list,create,update,delete,import,export}` | `0` | `0` |
| `1200` | `1000` | `C` | 角色管理 | `SysRole` · `/system/role` · `system/role/index` | `NULL` | `1` | `0` |
| `1201`–`1204` | `1200` | `F` | 查询/新增/修改/删除 | - | `system:role:{list,create,update,delete}` | `0` | `0` |
| `1300` | `1000` | `C` | 菜单管理 | `SysMenu` · `/system/menu` · `system/menu/index` | `NULL` | `1` | **`1`** |
| `1301`–`1304` | `1300` | `F` | 查询/新增/修改/删除 | - | `system:menu:{list,create,update,delete}` | `0` | **`1`** |
| `1400` | `1000` | `C` | 部门管理 | `SysDept` · `/system/dept` · `system/dept/index` | `NULL` | `1` | `0` |
| `1401`–`1404` | `1400` | `F` | 查询/新增/修改/删除 | - | `system:dept:{list,create,update,delete}` | `0` | `0` |
| `1500` | `1000` | `C` | 岗位管理 | `SysPost` · `/system/post` · `system/post/index` | `NULL` | `1` | `0` |
| `1501`–`1504` | `1500` | `F` | 查询/新增/修改/删除 | - | `system:post:{list,create,update,delete}` | `0` | `0` |
| **`2000`** | `0` | `M` | 基础配置 | `path='/config'`, `redirect='/system/config'`, `icon='Tools'` | `NULL` | `0` | `0` |
| `2100` | `2000` | `C` | 数据字典 | `SysDict` · `/system/dict` · `system/dict/index` | `NULL` | `1` | **`1`** |
| `2101`–`2104` | `2100` | `F` | 查询/新增/修改/删除 | - | `system:dict:{list,create,update,delete}` | `0` | **`1`** |
| `2200` | `2000` | `C` | 系统参数 | `SysConfig` · `/system/config` · `system/config/index` | `NULL` | `1` | `0` |
| `2201`–`2204` | `2200` | `F` | 查询/新增/修改/删除 | - | `system:config:{list,create,update,delete}` | `0` | `0` |
| **`3000`** | `0` | `M` | 多租户治理 | `path='/tenant'`, `redirect='/system/tenant'`, `icon='Grid'` | `NULL` | `0` | **`1`** |
| `3100` | `3000` | `C` | 租户管理 | `SysTenant` · `/system/tenant` · `system/tenant/index` | `NULL` | `1` | **`1`** |
| `3101`–`3104` | `3100` | `F` | 查询/新增/修改/删除 | - | `system:tenant:{list,create,update,delete}` | `0` | **`1`** |
| `3200` | `3000` | `C` | 租户套餐 | `SysTenantPackage` · `/system/tenant-package` · `system/tenant-package/index` | `NULL` | `1` | **`1`** |
| `3201`–`3204` | `3200` | `F` | 查询/新增/修改/删除 | - | `system:tenant-package:{list,create,update,delete}` | `0` | **`1`** |
| **`4000`** | `0` | `M` | 审计安全 | `path='/audit'`, `redirect='/system/oper-log'`, `icon='Monitor'` | `NULL` | `0` | `0` |
| `4100` | `4000` | `C` | 操作日志 | `SysOperLog` · `/system/oper-log` · `system/oper-log/index` | `NULL` | `0` | `0` |
| `4101` | `4100` | `F` | 操作日志查询 | - | `system:oper-log:list` | `0` | `0` |
| `4200` | `4000` | `C` | 登录日志 | `SysLoginLog` · `/system/login-log` · `system/login-log/index` | `NULL` | `0` | `0` |
| `4201` | `4200` | `F` | 登录日志查询 | - | `system:login-log:list` | `0` | `0` |
| `4300` | `4000` | `C` | 在线会话 | `OnlineSession` · `/system/online` · `system/online/index` | `NULL` | `0` | `0` |
| `4301`–`4302` | `4300` | `F` | 在线会话查询/强退 | - | `auth:online:{list,kickout}` | `0` | `0` |

### 5.4 多数据源场景下的 Flyway 协同与避坑规范（L1 / L2 / L3）

1. **接入前提与当前基线**：
   - 第一阶段 `ateng-solid-server` 内核采用单数据源配置（`spring.datasource.*`），未默认引入 `ateng-boot-datasource`；
   - 业务二开若需扩展多数据源，必须通过 **`ateng-boot-datasource`**（`AtengDynamicRoutingDataSource` + `spring.datasource.dynamic.*`）激活底座 `DynamicDatasourceFlywayTargetResolver`。若绕过底座自行注册多个原生 `@Bean DataSource` 或裸引第三方 `dynamic-datasource`，底座将退回 `SingleDataSourceFlywayTargetResolver`——默认**仅迁移 `@Primary` 主库**，其余数据源须额外配置 `ateng.boot.flyway.datasources.<dsKey>.credential.url` 才会被纳管。

2. **三类多数据源场景行为矩阵**：

   | 场景分类 | 底座路由行为 | `{vendor}` 解析与目录隔离约定 | 关键注意事项 |
   | :--- | :--- | :--- | :--- |
   | **L1 主从读写分离**<br>（Master + Slave） | 自动拆包 `DynamicRoutingDataSource` / `ItemDataSource` 拿到底层**物理主库**执行迁移；永久跳过 `slave`、`*_slave`、`slave_*` 与只读 `GroupDataSource`（`skip-slave: true`、`skip-read-only-group: true`） | 主库沿用 `spring.flyway.locations`（`classpath:db/migration/system/{vendor}`） | 不会把 DDL 错发至只读从库；避免手动把从库名称加入 `ateng.boot.flyway.datasources.*`（底座亦会二次拦截跳过） |
   | **L2 静态多业务库**<br>（同构 / 异构 MySQL + PG 共存） | **默认白名单隔离**：未在 `ateng.boot.flyway.datasources.*` 声明的外部/只读辅库全部跳过；显式声明的辅库按目标独立迁移 | **每个目标库分别提取自身物理连接 JDBC URL 解析 `{vendor}`**（例如 `master` 命中 `system/mysql`，`biz_pg` 命中 `biz/postgresql`） | 辅库省略 `locations` 时会回退 `classpath:db/migration/<dsKey>`（不含 `{vendor}`），须显式配带 `{vendor}` 路径 |
   | **L3 SaaS 物理多租户**<br>（每租户一库） | `ateng.boot.flyway.tenant.*` 支持启动期有界并发（`concurrency`、`batch-timeout`、`FAIL_SAFE`）与运行期动态挂载自动建表（`FlywayTenantLifecycleListener`） | 默认 `tenant.locations` 为 `classpath:db/migration/tenant`；跨方言需显式改为 `classpath:db/migration/tenant/{vendor}` | **底座追踪 [`atengk/ateng-boot#1191`](https://github.com/atengk/ateng-boot/issues/1191)**（Checklist `B30`）：已于上游 `dev` 提交 `8867941c` 修复 `mergeMigrationConfig` 遗漏 `vendor` 字段并刷新本地 `1.2.1-SNAPSHOT`，合并 `main` 前待底座发布 `1.2.1` 正式版锁版 |

3. **多数据源落地 6 条核心避坑清单**：
   1. **辅库 `locations` 须显式声明 `{vendor}`**：非主库未配置 `ateng.boot.flyway.datasources.<dsKey>.locations` 时，底座回退为 `classpath:db/migration/<dsKey>`；多方言隔离场景务必显式配置（如 `classpath:db/migration/biz/{vendor}`）。
   2. **异构多库禁止设全局 `vendor.override`**：方言解析优先级为 `datasources.<dsKey>.vendor` > 全局 `ateng.boot.flyway.vendor.override` > 物理连接 URL 自动探测 + `aliases`。在 MySQL 与 PostgreSQL 共存实例中设置全局 `vendor.override` 会覆写所有未单配 `vendor` 的辅库方言。
   3. **同物理库/Schema 多数据源必须隔离历史表**：辅库未覆写参数时默认继承 `spring.flyway.*` 全局配置（含 `table`、`schemas`、`placeholders` 等）。若两个逻辑数据源最终连往同一物理库/Schema，必须为辅库指定独立 `ateng.boot.flyway.datasources.<dsKey>.table`（如 `flyway_schema_history_biz`），防止历史表校验冲突。
   4. **宿主须同时携带全部目标库驱动与 Flyway 适配器**：异构多库运行时，所有受管库对应的 JDBC 驱动与 `flyway-*` 适配器均须存在于启动宿主依赖中（当前 [`bootstrap/pom.xml`](../../ateng-solid-bootstrap/pom.xml) 与 [`cloud-system/pom.xml`](../../ateng-solid-cloud/ateng-solid-cloud-system/pom.xml) 已内置 MySQL 与 PostgreSQL，引入 Oracle/达梦等需按需追加）。
   5. **`JavaMigration` / `Callback` Spring Bean 会广播到所有受管目标**：容器中注册的 `JavaMigration` / `Callback` Bean 会被注入至每一个目标 `Flyway` 实例；多库场景编写此类扩展时，务必读取底座自动注入的 `${ateng_ds_key}` 占位符或探测目标表存在性以隔离执行范围。
   6. **非 Flyway 持久层运行态协同注意点**：
      - 切源严禁处于 `@Transactional` 事务内部（受底座 `DynamicDatasourceGuard` 校验阻断，防连接固定导致的串库写错）；
      - 异构多库并存时，确认 MyBatis-Plus 分页拦截器未锁死单一 `DbType`，悲观锁按库切换方言，并将非租户业务辅库表列入 `ateng.boot.mybatis-plus.tenant.ignore-tables` 或标注 `@IgnoreTenant`。

4. **异构多数据源推荐配置示例（脱敏占位符，仅供扩展参考）**：
   ```yaml
   spring:
     datasource:
       dynamic:
         primary: master
         datasource:
           master:
             url: ${SOLID_DB_URL}           # 例如 MySQL
             username: ${SOLID_DB_USERNAME}
             password: ${SOLID_DB_PASSWORD}
           slave_1:                         # Flyway 自动识别并永久跳过只读从库
             url: ${SOLID_SLAVE_DB_URL}
             username: ${SOLID_SLAVE_DB_USERNAME}
             password: ${SOLID_SLAVE_DB_PASSWORD}
           biz_pg:                          # 例如 PostgreSQL 业务辅库
             url: ${BIZ_PG_DB_URL}
             username: ${BIZ_PG_DB_USERNAME}
             password: ${BIZ_PG_DB_PASSWORD}
     flyway:
       # 主库 master 按自身物理连接自动解析为 classpath:db/migration/system/mysql
       locations: classpath:db/migration/system/{vendor}

   ateng:
     boot:
       flyway:
         # 异构多库严禁设置全局 vendor.override
         datasources:
           biz_pg:
             enabled: true
             # 辅库 biz_pg 按自身物理连接自动解析为 classpath:db/migration/biz/postgresql
             locations:
               - classpath:db/migration/biz/{vendor}
             # 若 biz_pg 与主库共用同一物理库/Schema，须开启独立历史表隔离：
             # table: flyway_schema_history_biz
   ```

---

## 6. 多关系型数据库切换与专属方言登记清单 (Database Dialect Inventory)

> **设计原则**：不强制所有业务 SQL 牺牲性能与特性迁就最低公分母，而是坚持 **“常规查询优先标准 ANSI SQL，确需数据库专属方言必须登记”**。切换至任意关系型数据库（MySQL、PostgreSQL、Oracle、SQL Server、MariaDB、达梦、人大金仓、OpenGauss 等）时，按本节两张清单与代码标记即可一键定位全部改造点。

### 6.1 登记与代码检索约定

1. **代码侧检索标记**：在 Java（Mapper / Service / Wrapper）、XML 或脚本中编写依赖特定数据库方言的 SQL 时，必须在紧邻上方标注统一注释：
   ```java
   // @db-dialect(mysql): 使用了 JSON_EXTRACT，切其他库须同步改造
   ```
   多库切换时直接执行 `rg "@db-dialect"`，即可秒级扫描全仓全部方言代码锚点。
2. **文档侧登记表**：凡新增 `// @db-dialect(<vendor>)` 标记或引入新的数据库运行态敏感点，须同步追加至下方 `§6.3` 清单，注明原因与替代方案。

### 6.2 切换任意关系型数据库固定改点速查表

| 改点类别 | 涉及文件 / 配置位置 | 切换动作与注意事项 |
| :--- | :--- | :--- |
| **1. 驱动与 Flyway 依赖** | [`bootstrap/pom.xml`](../../ateng-solid-bootstrap/pom.xml) · [`cloud-system/pom.xml`](../../ateng-solid-cloud/ateng-solid-cloud-system/pom.xml) | 默认已同时内置 `mysql` + `postgresql` 双驱动；切 Oracle、SQL Server、MariaDB、达梦、人大金仓等目标库时，按需增配对应 JDBC 驱动与 `flyway-*` 适配器依赖 |
| **2. 数据源与 `{vendor}` 解析** | [`application-prod.yml`](../../ateng-solid-bootstrap/src/main/resources/application-prod.yml) · [`application-cloud-local.example.yml`](../../ateng-solid-cloud/application-cloud-local.example.yml) · [`nacos/cloud-system.yaml`](../../deploy/nacos/ateng-solid-cloud-system.yaml) | 设置目标库 `${SOLID_DB_URL}`（默认留空 `${SOLID_DB_DRIVER:}` 由 URL 自动推导，小众驱动显式传参）；如需自定义目录别名或国产库识别，配置 `ateng.boot.flyway.vendor.override` / `aliases`（**若为异构多数据源，切勿配置全局 `vendor.override`**，协同细则参见 [§5.4](#54-多数据源场景下的-flyway-协同与避坑规范l1--l2--l3)）。**注意**：非 MySQL 驱动普遍不支持 `createDatabaseIfNotExist=true`，启动前须先手工 `CREATE DATABASE` |
| **3. Flyway 迁移目录** | `ateng-solid-system/src/main/resources/db/migration/system/{vendor}/` | 已有 `mysql/` 与 `postgresql/` 各自完整自洽的 `V1.0.0 ~ V1.0.2`；切换其他数据库时须新增 `<vendor>/` 目录并编写该库全套迁移脚本（如 Oracle 改用 `TIMESTAMP '...'` 字面量与单行 `INSERT`，SQL Server 对含可空列索引改用过滤唯一索引） |
| **4. 离线守卫与存量迁库边界** | [`FlywayMigrationContractTest`](../../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/FlywayMigrationContractTest.java) · [`application-test.yml`](../../ateng-solid-bootstrap/src/main/resources/application-test.yml) | 新增 `{vendor}` 目录时同步更新静态对称校验（按需）；**存量异构库数据迁移**交由外部 ETL（如 `pgloader` / DataX / SeaTunnel）：建议先对空目标库执行 Flyway 建表再仅迁移数据（防 `0/1` 开关错转为 `BOOLEAN`）、保持 `v1:` 加密密文与 `SOLID_CRYPTO_SECRET_KEY` 一致并对齐 `flyway_schema_history` |

### 6.3 代码级专属方言与跨库敏感点登记表

#### A. 业务 SQL 专属方言登记（动态维护 · 当前内核为 `0` 项）

> 经逐行审计全仓 17 个 Mapper、0 个 XML、全部 Wrapper 与拦截器，当前手写业务 SQL（24 条 `@Select`、2 处 `LIKE ... ESCAPE '!'` 与 [`SolidDataPermissionHandler`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/security/SolidDataPermissionHandler.java) AST 改写）均符合标准 ANSI SQL（已清理 `FIND_IN_SET`、3 参 `CONCAT` 与未引号驼峰别名），**业务 SQL 专属方言为 `0` 项**；框架/运行态及迁移脚本跨库敏感点见下方 `B` 表。后续开发若写入专属方言 SQL，请按下方格式追加行：

| 编号 | 代码位置（文件 / 类 / 方法） | 依赖方言（`@db-dialect`） | 业务意图 | 换库改造方式 |
| :---: | :--- | :--- | :--- | :--- |
| - | *当前内核业务 SQL 暂无专属方言（`0` 项）* | - | - | 新增 `// @db-dialect(<vendor>)` 时按行补充 |

#### B. 已知运行态与基础组件跨库敏感点（已预先登记 · 共 9 项）

| 锚点 | 代码位置 | 敏感行为与差异说明 | 换库改造建议 |
| :--- | :--- | :--- | :--- |
| **1. 悲观行锁** | `PessimisticLockUtil.forUpdate(...)`（14 处调用：`Sys*Service`、`TenantQuotaGuard` 等） | 底座在查询尾部注入 `.last("FOR UPDATE")`（非 ANSI `SELECT` 标准；兼容 MySQL、PostgreSQL、Oracle、MariaDB、达梦、人大金仓，**SQL Server 不支持且底座黑名单暂未拦截 `SQL_SERVER`**） | 切换至 **SQL Server** 等不支持尾部 `FOR UPDATE` 的数据库时，须扩展锁适配走 `WITH (UPDLOCK, ROWLOCK)` |
| **2. 多值批量插入与 Upsert** | `BatchUtil.insertBatch(...)`（9 处调用：[`UserBatchPersistHelper`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/service/UserBatchPersistHelper.java)、[`SysRoleService`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/service/SysRoleService.java)、[`SysTenantPackageService`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/service/SysTenantPackageService.java)、[`TenantInitializationSupport`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/support/TenantInitializationSupport.java)、[`UserRelationSupport`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/support/UserRelationSupport.java)） | 底座 `InsertBatchSomeColumn` 生成多行 `INSERT INTO t (...) VALUES (...), (...)`：**Oracle 19c/21c（`< 23ai`）不支持**报语法错；**SQL Server 单条 SQL 参数上限 `2100`**（`sys_user` 约 20 列，批量超约 100 行会超限，默认切片 1000）。另底座 `AtengBaseMapper.upsertBatchSomeColumn` 仅内置 MySQL/PG 双方言（当前内核 0 处调用） | 切 Oracle（`< 23ai`）须改写 JDBC Batch 或逐批执行策略；切 SQL Server 须调小 `ateng.boot.mybatis-plus.batch.default-size`（如 `50~80`）；非 MySQL/PG 库严禁直接调用 `upsertBatchSomeColumn` |
| **3. 空串 `''` 写 `NOT NULL` 列** | `sys_dict_data.tag_type`（[`DictValidationSupport`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/support/DictValidationSupport.java)）· `sys_oper_log.module`、`sys_login_log.username`（[`RemoteAuditLogServiceImpl`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/service/remote/RemoteAuditLogServiceImpl.java)） | 这 3 列在 DDL 为 `NOT NULL DEFAULT ''` 且 Java 写路径允许写空串 `""`；**Oracle（及 Oracle 兼容模式达梦）将 `''` 视为 `NULL`**，直接触发非空约束异常（`ORA-01400`） | 切换至 **Oracle** 或 Oracle 兼容模式国产库时，须在对应 `{vendor}/V1.0.0` DDL 中将此 3 列放开可空（或改为应用层非空占位值） |
| **4. 含可空列复合唯一索引** | `uk_menu_name_deleted (name, deleted)` · `uk_user_tenant_phone_deleted (tenant_id, phone, deleted)` · `uk_user_tenant_email_deleted (tenant_id, email, deleted)` | 允许业务列为 `NULL`：MySQL / PostgreSQL / Oracle 均放行多行 `(..., NULL, 0)`，但 **SQL Server 标准唯一索引仅允许 1 条 `NULL`**（执行种子 `sys_menu` 第 2 行即冲突） | 切换至 **SQL Server** 时，须在 `sqlserver/V1.0.0` 将上述唯一索引改写为过滤唯一索引（`WHERE <col> IS NOT NULL`） |
| **5. `IN` 列表 1000 项边界** | [`SolidDataPermissionHandler`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/security/SolidDataPermissionHandler.java)（`DEFAULT_MAX_DEPT_IN_SIZE = 1000`）· 各批量 `<foreach> IN (...)` | 当前默认值 `1000` 与导入/删除上限 `500`/`100` 均落在 **Oracle 19c 单 `IN` 列表 1000 项硬上限（`ORA-01795`）** 以内 | 部署 **Oracle 19c 及以下**时，严禁将 `ateng.solid.data-scope.max-dept-in-size` 调大超过 `1000` |
| **6. 大小写敏感与模糊检索** | [`SystemContextSupport`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/support/SystemContextSupport.java)（`applyContainsLike`/`applyPrefixLike`）· `SysUserMapper` · 各表唯一索引 | 除 `email` 应用层小写归一与保留角色校验外，唯一索引与 `LIKE #{...} ESCAPE '!'` 均遵循目标库原生排序规则（MySQL 默认不敏感，PG/Oracle 默认敏感） | 若目标业务强依赖不区分大小写检索，需结合目标库特性（如 PG `citext`/函数索引或应用层归一化字段）显式适配 |
| **7. 0/1 开关列映射** | `SysRole`、`SysMenu`、`SysTenantPackage` 等 6 个开关字段 | Entity 统一用 `Integer`（`0`/`1`），避开 `TINYINT`/`SMALLINT`/`NUMBER(1)` 与 JDBC `Boolean` 冲突 | 新建数据库 DDL 时将对应列映射为目标库小整型（如 `SMALLINT` / `NUMBER(1)`），不可擅改 Entity 为原生 `Boolean` |
| **8. 审计异常脱敏前缀** | [`SystemContextSupport`](../../ateng-solid-system/src/main/java/io/github/atengk/solid/system/support/SystemContextSupport.java)（`STACK_OR_TECH_EXCEPTION_PATTERN`） | 当前已拦截 `org.h2.`、`com.mysql.`、`org.postgresql.` 驱动类前缀 | 切换至 Oracle（`oracle.jdbc.`）、SQL Server（`com.microsoft.sqlserver.`）、达梦（`dm.jdbc.`）等驱动时在此正则追加对应包前缀 |
| **9. 离线 H2 双模与实机验证** | [`application-test.yml`](../../ateng-solid-bootstrap/src/main/resources/application-test.yml) · [`PostgresCompatibilityIntegrationTest`](../../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/PostgresCompatibilityIntegrationTest.java) | 默认全量测试跑 H2 `MODE=MySQL`，外加 `MODE=PostgreSQL` 专项集成测试 | 扩展至其他数据库（尤其是 Oracle / SQL Server / 国产库）时，H2 模拟无法覆盖全部语义差异，须执行真实目标库冷启动与核心链路实测 |
