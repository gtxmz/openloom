<p align="center"><img src="image/logo.svg" alt="openloom logo" width="200"></p>

# [open-loom](https://github.com/gtxmz/openloom)

基于 `Solon` 与 `JDK 25` 的低代码平台，后端技术栈为 `Solon`（Web）+ `Easy-Query`（ORM）+ `Liquor`（Java 语法脚本引擎），支持插件式装配与冷/热加载。

当前版本：`0.0.1`（见根 `pom.xml` 的 `revision`）

## 代码结构

| 模块 | 说明 | 状态 |
| --- | --- | --- |
| `admin` | 启动与调试模块，聚合数据库驱动、Web 容器及运行模块 | 可用 |
| `core` | 核心框架：账号权限、多租户、日志、低代码建模、动态接口/数据源/页面、数据流、工作流、脚本、AI、MCP 等 | 可用 |
| `common` | 通用基础库：工具类、异常、JSON、SQL、缓存与锁注解等 | 可用 |
| `apt` | 编译期注解处理器：扫描 easy-query 实体生成实体索引，接入方式见 [apt/README.md](apt/README.md) | 可用 |
| `standalone` | 单机装配模块：RedisX、Caffeine 等单机依赖，与集群模块互斥 | 可用 |
| `cluster` | 集群装配模块：分布式锁、缓存、事件总线、限流、监控节点（Redis/Redisson） | 未完成，默认不装配、不发布 |

依赖关系：`core` → `common`、`apt`；`standalone` / `cluster` → `core`；`admin` → `standalone`。

> `cluster` 目前只有骨架实现，且与 `standalone` 互斥：`open-loom.cluster.enabled=false`（默认）加载单机模块，`true` 时必须加载集群模块。集群模块尚未完成，暂不应启用；其 `pom.xml` 已设置 `maven.deploy.skip=true`，执行 `deploy` 时不会上传到 Maven 仓库（本地 `install` 不受影响）。

## 技术栈

| 组件 | 版本 | 用途 |
| --- | --- | --- |
| JDK | 25 | 运行环境 |
| Solon | 4.2.0 | Web 框架 |
| Easy-Query | 3.3.4 | ORM |
| Liquor | 1.6.8 | 脚本引擎 |
| Jackson | 3.3.0 | JSON 序列化 |
| Logback | 1.6.8 | 日志 |
| HikariCP | 7.1.0 | 数据库连接池 |
| Redisson | 4.8.0 | 集群模式（模块未完成） |
| jvector | 4.0.2 | AI 向量检索 |

依赖版本以根 `pom.xml` 为准。

## 核心能力

### 账号与权限

1. 默认全部接口都需要登录后访问，可通过 `@AuthIgnore` 放开限制
2. `@AuthPerm` 限定权限按钮，`@AuthRole` 限定角色，`@Admin` / `@SuperAdmin` 限定管理员 / 超级管理员
3. `@IpLimit` 限定来源 IP（IP 或 IP 正则），同时支持配置 IP 黑白名单，规则可设置生效时间
4. `@RateLimit` 限流、`@RepeatRequest` 防重复提交
5. 登录安全：弱密码库校验、TOTP 双因子、登录风险识别；强制改密与受限待办会话只放行路径白名单内的接口

### 多公司 / 租户

框架默认支持多公司 / 租户，数据自动隔离。除系统配置等全公司通用的表外，其余数据表对应实体需继承 `CompEntity` 或其子类，ORM 访问时会自动附加公司 / 租户 ID 的筛选条件。

### 逻辑删除与实体基类

框架默认启用逻辑删除，实体继承 `Entity` 或其子类，删除操作会被转换为更新，查询时自动过滤已删除数据，无需手动添加条件。

实体基类按能力组合：`Entity`（主键与审计字段）、`CompEntity`（租户）、`TreeEntity`（树形）、`VerEntity`（乐观锁版本号）、`ResCompEntity`（租户 + 资源权限）及其树形组合等，业务实体按需选择。

### 数据资源权限

数据权限不与部门绑定（部门变动频繁），而是关联到相对稳定的树形“资源”（如物理区域）。字段标注 `@ResId` 后，查询、修改、删除时会自动按当前用户的资源权限过滤。特殊情况可通过 `ResUtils.setAllowAllResources()` 临时解除限制，操作完成后必须调用 `ResUtils.resetAllowAllResources()` 恢复，避免权限失控。

### 日志

1. 本地日志使用 Logback，`LogBackFilter` 支持运行期动态调整日志级别
2. 接口日志：全局接口日志可配置开关（数据量大，开启后可能影响性能）；重要接口通过 `@Log` 注解将日志写入数据库，可设置更长的保留时间
3. 外发调用日志：预定义接口（如 SAP 的 PP001）在系统中配置后通过 `HttpSupport.of(...)` 调用，自动记录日志、失败自动重推，成功判定支持 JsonPath 或自定义代码
4. 直接外发 HTTP（不预定义接口）：`HttpSupport.get/post/put/delete/request(url, method)` 不记录外发日志、不自动重推，默认按 2xx 判成功；需要状态码、响应头或原始字节时用 `executeResult()`，发送预编码字节体用 `rawBody(...)`，定制超时 / 重定向等用 `client(Consumer)`，SSE 流式用 `executeSse(...)`。模拟登录状态下直连外发会被拦截

### 统一返回格式

接口返回对象统一包装为 `ApiResult` 后以 JSON 返回。需要自定义格式时返回 `MapResult` 或 `StringResult`，这两个类型不会被包装；文件下载使用 `FileResult` 或 `DownloadedFile`。

### 低代码建模

- 业务、模块、数据模型与字段、业务查询（执行计划与运行监控）、计算字段、打印模板
- 动态接口：表绑定 / 手写 SQL / 脚本三种执行体，支持入参出参定义、发布与匿名访问
- 动态数据源：多库接入、连接池与加密配置
- 动态页面与在线组件：页面 schema 驱动渲染，支持只读分享访问
- 表结构同步、多环境配置同步

### 数据流与工作流

- 数据流引擎：数据库读写、SQL、API 读写、脚本、过滤、关联、聚合、去重、排序、分支、循环容器、透视 / 逆透视、延时、通知等节点，运行记录可查
- 工作流引擎：流程定义与发起、审批、退回、转办、加签、抄送、作废、超时处理，按数据 ID 关联业务表单；数据库客户端的写操作审批即复用该引擎

### 脚本引擎

基于 Liquor 的 Java 语法脚本，带沙箱类加载器、字节码校验与执行超时控制；超时按执行场景配置（业务脚本、API 连接器、动态 API、查询、数据流、定时任务、配置校验）。

### AI 与 MCP

- AI：模型接入、应用、会话与记录、知识库与文档切片、向量索引与检索（jvector）、运行 / 代理、场景化配置
- MCP：将动态接口配置化为 MCP 工具，支持 Streamable HTTP 与 HTTP+SSE 两种传输，密钥按工具授权，平台内 AI 可复用

### 平台管理

用户 / 管理员 / 角色 / 菜单 / 部门 / 岗位 / 公司、权限、字典、通知公告、文件、企业微信消息、定时任务（Quartz）、系统监控、访问限制、登录 / 操作 / 请求日志。

## 后端依赖环境

| 组件 | 版本 | 用途 |
| --- | --- | --- |
| JDK | 25 | 运行环境 |
| Maven | 最新版 | 构建与依赖管理 |
| Redis | 最新版 | 集群模式必需；单机模式可不配置，自动使用本地内存缓存 |
| MySQL | 8.0 / 5.7 | 主数据库 |
| Oracle | >= 11g | 主数据库 |
| SQL Server | >= 2017 | 主数据库 |
| H2 | 内置 | 默认日志库，也用于单元测试 |

业务数据的增删改查由 Easy-Query 生成 SQL；动态建表 / 改表的 DDL、系统目录查询、外部只读源取数、数据库视图生成、动态接口为自研 SQL，统一由内置方言层（`DynamicDatabase`）按目标数据库产出，标识符引用与字面量写法随方言切换，支持 MySQL、Oracle、PostgreSQL、SQL Server、H2、SQLite、ClickHouse、达梦、金仓、高斯、DB2、DuckDB、TDengine，并提供 SQL92 兜底。用户在动态接口中手写 SQL 属于透传通道，框架不做方言改写，需由编写者保证其在目标数据库上成立。

## 启动后端

1. IDEA 不支持 Solon 的自动识别，需手动指定启动类 `com.openloom.admin.App`（`admin` 模块）
2. `admin/src/main/resources/app.yml` 的 `solon.env` 决定加载哪个环境配置（`app-dev.yml` / `app-test.yml` / `app-prd.yml`）
3. 与 jar 包同目录放置 `config.yml` 可覆盖内置配置
4. 首次启动自动建表并导入种子数据（`core/src/main/resources/seed/manifest.json`）；`sys_admin.json` 中的管理员为占位示例，上线前必须替换账号与密码
5. 集群开关 `open-loom.cluster.enabled` 默认 `false`（单机模式）；集群模块尚未完成，请勿开启

## 修改框架功能

框架功能优先考虑通用性，不满足需求时可在不修改框架代码的前提下替换（目标功能必须是托管类）。以替换 `AuthService` 为例，在启动类中排除框架实现：

```java
void main(String[] args) {
    Solon.start(App.class, args, app -> {
        app.context().beanExclude(AuthService.class);
    });
}
```

然后在自己的模块中继承并实现：

```java
@Component // 必须同时继承 AuthService 并实现 IAuthService
public class AuthService2 extends AuthService implements IAuthService {
    @Init // 父类的 @Init 不会生效，需要重新声明并调用父类
    public void init() {
        super.init();
    }

    @Override
    public String login(@NotBlank(message = "用户名不能为空") String account,
                        @NotBlank(message = "密码不能为空") String password,
                        @NotNull(message = "公司ID不能为空") Long compId) {
        // do something
        return super.login(account, password, compId);
    }
}
```

框架中注入得到的 `IAuthService` 即为 `AuthService2`，重写对应方法即可修改行为。注意：

1. 子类调用父类会使父类方法上的注解失效（事务、锁、参数校验等），需要在子类同名方法上补上相同注解
2. 升级框架版本后需检查被替换逻辑是否有更新，避免行为不一致

## 许可证

本项目基于 [Apache License 2.0](LICENSE) 开源。
