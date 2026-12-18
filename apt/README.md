# openloom-apt：实体索引注解处理器接入说明

`openloom-apt` 在编译期扫描模块内的 easy-query 实体，生成**实体名清单**与**平台加密列描述**，运行期由
`com.openloom.common.index.EntityIndexRegistry` 经 `ServiceLoader` 聚合。它解决的是**全集正确性**
（业务模块的加密列不丢），不是运行期性能——消费方按需读取常量，无反射扫描。

处理器只生成字符串/记录常量，**不会**加载或引用实体类；未接入处理器的模块行为完全不变。

## 1. 产物

模块接入后，编译输出新增：

| 产物 | 说明 |
|---|---|
| 生成的索引类 | 实现 `com.openloom.common.index.EntityIndexProvider`，含 `ENTITY_NAMES`、`ENCRYPTED_COLUMNS`、`ENCRYPTED_COLUMNS_COMPLETE`、`ENCRYPTED_COLUMN_SPECS` 与接口方法 |
| `META-INF/services/com.openloom.common.index.EntityIndexProvider` | ServiceLoader 注册文件，内容为生成的类全限定名 |
| `META-INF/openloom/entity-index.dat` | 增量编译快照（仅供处理器合并旧结果，运行期不读取） |

索引类名可配置。**每个接入模块必须使用唯一类名与唯一模块 id**，否则多模块同包部署时会互相遮蔽。

## 2. 处理器选项

| 选项 | 必填 | 说明 |
|---|---|---|
| `-Aopenloom.index.class` | 建议必填 | 生成类全限定名；未配置时使用 `com.openloom.apt.generated.OpenloomEntityIndex` 并告警（多模块会撞名） |
| `-Aopenloom.index.module` | 建议必填 | 模块标识（通常为 artifactId），用于日志、冲突诊断与幂等去重；未配置时退化为生成类名 |

`openloom-core` 沿用历史类名 `com.openloom.core.service.impl.PlatformEntityIndex`，以保持既有引用不变；业务模块
**禁止**复用该名字。

## 3. Maven 接入

```xml
<dependencies>
    <!-- 仅用于保证 reactor 构建顺序；处理器经 annotationProcessorPaths 消费，不打包、不传递 -->
    <dependency>
        <groupId>com.open-loom</groupId>
        <artifactId>openloom-apt</artifactId>
        <version>${revision}</version>
        <scope>provided</scope>
    </dependency>
</dependencies>

<build>
    <plugins>
        <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-compiler-plugin</artifactId>
            <configuration>
                <!-- 覆盖父级/全局配置时必须显式列全 lombok、easy-query、openloom-apt 三类处理器 -->
                <annotationProcessorPaths combine.self="override">
                    <path>
                        <groupId>org.projectlombok</groupId>
                        <artifactId>lombok</artifactId>
                        <version>${lombok.version}</version>
                    </path>
                    <path>
                        <groupId>com.easy-query</groupId>
                        <artifactId>sql-processor</artifactId>
                        <version>${easy-query.version}</version>
                    </path>
                    <path>
                        <groupId>com.open-loom</groupId>
                        <artifactId>openloom-apt</artifactId>
                        <version>${revision}</version>
                    </path>
                </annotationProcessorPaths>
                <compilerArgs>
                    <!-- JDK 23+ 必须显式开启注解处理 -->
                    <arg>-proc:full</arg>
                    <arg>-Aopenloom.index.module=${project.artifactId}</arg>
                    <arg>-Aopenloom.index.class=com.example.index.XxxEntityIndex</arg>
                </compilerArgs>
            </configuration>
        </plugin>
    </plugins>
</build>
```

`annotationProcessorPaths`（而非依赖本身）决定实际加载哪些处理器；漏掉 lombok / sql-processor 会导致实体类
缺少生成方法或 Proxy 相关诊断。已有全局处理器配置的工程，模块级配置必须带 `combine.self="override"`。

## 4. Gradle 接入

```kotlin
dependencies {
    compileOnly("com.openloom:openloom-apt:$revision")
    annotationProcessor("org.projectlombok:lombok:$lombokVersion")
    annotationProcessor("com.easy-query:sql-processor:$easyQueryVersion")
    annotationProcessor("com.openloom:openloom-apt:$revision")
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf(
        "-proc:full",
        "-Aopenloom.index.module=${project.name}",
        "-Aopenloom.index.class=com.example.index.XxxEntityIndex"
    ))
}
```

## 5. 运行期聚合

- `EntityIndexRegistry.reload()` 经当前线程上下文类加载器发现全部 provider；协议版本不匹配、模块 id 重复的
  provider 被忽略并告警，单个 provider 加载失败不影响其它模块。
- `EntityIndexRegistry.entityNames()` / `encryptedColumns()` / `encryptedColumnsComplete()` 返回并集快照。
- 全部 provider 均声明 `encryptedColumnsComplete() == true` 时，`openloom-core` 的平台加密列白名单直接采用
  编译期描述并跳过实体类存在性校验；任一不完整则按实体名并集反射加载兜底（建议 clean 构建刷新索引）。
- **没有任何 provider**（单测或全部模块未接入）时，`PlatformEncryptedColumnRegistry` 回退
  `PlatformEntityIndex` 旧常量，行为与接入前一致。
- 业务插件在运行期晚加载时，可调用 `EntityIndexRegistry.register(provider)` 后注册；消费方按
  `EntityIndexRegistry.revision()` 感知版本变化并懒刷新派生缓存。

## 6. 增量编译语义

- 处理器在首个处理轮次生成索引，并把本轮扫描结果与输出目录中的快照（或既有生成源码）合并；
  IDE 清理生成源码不会导致实体清单缩水。
- 本轮重新编译的类若不再是 `@Table` 实体，其旧条目被移除；源码文件整体删除的实体按 `SOURCE_PATH`
  实际存在性清理，`sourcepath` 不可用的增量场景保留旧条目（运行期按实体类可加载性兜底）。
- `ENCRYPTED_COLUMNS_COMPLETE` 为 `false` 表示本次产物未覆盖全部实体，运行期触发全量反射兜底；
  删除实体或大幅改动实体后建议执行一次 clean 构建。
- 接入模块即使当前没有实体也会生成空索引类与注册文件，保证模块被运行期发现。

## 7. 版本与协议

`EntityIndexProvider.PROTOCOL_VERSION` 为索引协议版本。生成类在运行期返回 `protocolVersion()`；
运行期与生成物版本不一致的 provider 会被忽略并告警。升级 `openloom-apt` 后应重新编译全部接入模块。

## 8. 编译期扫描口径

| 内容 | 来源 |
|---|---|
| 实体名 | 标注 `com.easy.query.core.annotation.Table` 的类（含继承链上的实体类名） |
| 加密列 | 字段或其继承链上的字段标注 `com.easy.query.core.annotation.Encryption`，策略映射为 `AES` / `TOKEN` |
| 物理列名 | `@TableColumn.name` / `@Column.value` 优先，未显式声明时运行期按 easy-query `NameConversion` 解析 |
| 声明明文长 | `@TableColumn.length`（仅加密列携带，供密文列自动放大）；未声明为 `null` |

生成类在编译期依赖 `openloom-common`（索引契约）与 `openloom-core`（`EncryptType`，历史常量口径）。业务模块
依赖 `openloom-standalone` / `openloom-cluster` 时二者均已在编译类路径上，无需额外声明。
