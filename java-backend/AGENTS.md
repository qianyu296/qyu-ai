# Repository Guidelines

## 项目结构与模块组织
该模块是位于 `java-backend/` 下的独立 Spring Boot 后端。Java 源码位于 `src/main/java/com/mygpt/javabackend`，其中 `controller/` 存放 HTTP 接口，`config/` 存放 Spring 配置，`JavaBackendApplication.java` 是启动入口。运行配置位于 `src/main/resources/application.yml`。测试代码位于 `src/test/java`，目录结构应与生产代码保持一致。设计与接口说明位于 `docs/`；`target/` 是构建产物目录，不应手动修改。

## 构建、测试与开发命令
本模块使用 Maven 和 Java 17。

- `mvn -q -DskipTests compile`：快速编译模块，适合作为最基础的验证命令。
- `mvn spring-boot:run`：本地启动服务，默认监听 `8080` 端口。
- `mvn test`：执行 JUnit 5 测试。
- `mvn clean package -DskipTests`：在跳过测试时生成可分发的 JAR 包。

## 代码风格与命名约定
统一使用 4 个空格缩进，包名保持全小写，如 `com.mygpt.javabackend...`。类名使用 PascalCase，Spring 组件建议使用明确后缀，如 `*Controller`、`*Config`。接口路径统一收敛在 `/api` 下。新增服务类、配置类或 MyBatis 相关代码时，优先保持职责单一、结构清晰。`application.yml` 的格式应与现有风格保持一致。

本项目以学习为主要目的，因此新增或修改代码时必须补充对应注释。注释应说明类、方法或关键逻辑的作用、输入输出与实现意图，避免只写“赋值”“调用方法”这类无信息量描述。复杂分支、配置项、数据库访问和安全相关逻辑应优先写明原因，便于后续阅读与学习。

项目已引入 Lombok 依赖。后续定义实体类、DTO 或纯数据承载对象时，可以优先使用 Lombok 注解（如 `@Data`、`@Getter`、`@Setter`、`@Builder`、`@NoArgsConstructor`、`@AllArgsConstructor`）减少样板代码；但在引入时仍应保持语义清晰，避免为了省代码而堆叠无必要注解。

开发后端接口时，必须优先对照 [API设计文档.md](docs/API设计文档.md) 进行编写，尽量保持路径、请求参数、响应字段、错误响应结构与文档一致。若实际实现因第一阶段落地、前端兼容或技术约束需要偏离文档，必须先说明偏离原因，并在实现完成后同步更新 `docs/` 中对应说明。

## 测试规范
项目当前使用 `spring-boot-starter-test`、JUnit 5 和 `spring-security-test`。测试类命名采用 `*Tests.java`，并与生产代码包路径对齐。提交 PR 前应执行 `mvn test`。需要注意的是，当前快照中默认上下文测试会失败，因为 MyBatis/JDBC 已启用但未配置可用的数据源驱动；新增持久化相关测试时，应补充测试数据源配置，或在测试中排除 JDBC 自动配置。

## 提交与合并请求规范
当前工作区是导出的快照，不包含本地 `.git` 历史，因此无法从仓库历史中总结出既有提交规范。建议使用简短的祈使句提交信息，并带上作用域，例如 `feat(java-backend): add health endpoint`。PR 应聚焦单一主题，说明接口或配置变更，关联对应 issue，并在接口行为变化时附上请求/响应示例。若涉及数据库、API 或集成行为调整，请同步更新 `docs/` 中的说明文档。
