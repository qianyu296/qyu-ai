# QYU.AI

QYU.AI 是一个面向个人和团队使用的全栈 AI 工作空间，提供类似 ChatGPT 的多轮对话体验，并集成模型管理、文件上传、知识库检索、MCP 工具调用、联网搜索和后台管理等能力。

项目采用前后端分离和多模块架构：Vue 负责页面交互，Java 负责用户、权限、业务数据和 REST API，Python 负责模型调用编排、上下文组装、RAG 运行时和 MCP Agent。模型服务使用 OpenAI-compatible 接口，可以接入不同的模型供应商或自建兼容服务。

## 主要功能

- 用户注册、登录、退出登录和 JWT 会话管理。
- 邮箱验证码注册，可在管理员设置中启用 SMTP 和验证码有效期。
- 多轮对话、会话搜索、归档、置顶、文件夹、标签和会话分享。
- 管理员配置模型上游、模型列表、参数和访问权限。
- 文件上传、内容解析、文件预览和文件与知识库关联。
- 知识库、文档分块、向量检索、混合检索、重排序和知识图谱相关能力。
- Python AI Gateway 统一处理聊天补全、流式 SSE、上下文预算、会话记忆和 RAG 上下文组装。
- MCP Server 管理、工具发现和 MCP Agent 工具循环。
- 会员计划、激活码、订单和使用权限管理。

部分能力需要额外配置模型供应商、Embedding 服务、Qdrant、SMTP 或 MCP Server。只启动前端和 Java 后端并不代表所有 AI 工具都会自动可用。

## 系统架构

~~~text
浏览器
  ├─ 开发环境：Vite :5173
  └─ Docker 环境：Nginx :80
        │ /api、/openai
        ▼
Java Backend :8080
  ├─ 用户、权限、JWT、管理员配置
  ├─ 聊天、会话、文件、知识库和会员业务
  ├─ MySQL：持久化业务数据
  └─ Python AI Gateway :8001
        ├─ OpenAI-compatible 模型调用
        ├─ LangChain Agent 和 MCP 工具循环
        ├─ LlamaIndex 上下文、RAG 和会话记忆
        ├─ Redis：会话记忆和上下文缓存
        └─ Qdrant：向量存储和检索
~~~

### 模块和端口

| 模块 | 目录或服务 | 默认端口 | 作用 |
| --- | --- | ---: | --- |
| Vue 前端 | vue-frontend/ | 5173 | 开发环境页面和 API 代理 |
| Nginx 前端 | Docker 服务 vue-frontend | 80 | 生产前端和 API 代理 |
| Java 后端 | java-backend/ | 8080 | REST API、认证、业务逻辑和数据权限 |
| Python AI Gateway | python-ai-gateway/ | 8001 | 模型调用、RAG、上下文和 MCP 编排 |
| MySQL | Docker 服务 mysql | 3306 | 业务数据持久化 |
| Redis | Docker 服务 redis | 6379 | 会话记忆和上下文缓存 |
| Qdrant | Docker 服务 qdrant | 6333、6334 | 向量存储和检索 |

## 目录结构

~~~text
qyu-ai/
├─ vue-frontend/       Vue 3 + Vite + TypeScript 前端
│  ├─ src/              页面、组件、Pinia Store、API 和类型
│  ├─ public/static/    静态资源
│  └─ nginx.conf        Docker 生产环境的 Nginx 配置
├─ java-backend/       Spring Boot 后端
│  ├─ src/main/java/    Controller、Service、Repository 和安全配置
│  ├─ src/main/resources/application.yml
│  ├─ docs/             API 和后端设计文档
│  └─ storage/          本地上传文件和运行时数据
├─ python-ai-gateway/  FastAPI AI 网关
│  ├─ app/              网关入口、服务和运行时逻辑
│  ├─ mcp_servers/      本地 MCP Server
│  ├─ tests/            Python 测试
│  └─ mcp_config.json   本地 MCP 配置
├─ mysql/init.sql       MySQL 初始化表结构和初始数据
├─ docs/                项目级文档
├─ docker-compose.example.yml
└─ .env.docker.example  Docker 环境变量模板
~~~

## 环境要求

本地开发需要：

- Node.js 18 或更高版本。
- Java 17 或更高版本。
- Maven 3.9 或更高版本。
- Python 3.11 或更高版本。
- uv，用于安装和运行 Python 网关。
- MySQL 8.0 或兼容版本。
- Docker 和 Docker Compose（推荐用于启动 MySQL、Redis、Qdrant 和完整服务）。

Windows 用户可以使用 PowerShell 命令；Linux/macOS 用户将 Copy-Item 替换为 cp 即可。

## Docker 一键启动

Docker 是最简单、最接近生产部署的启动方式。仓库中的 docker-compose.example.yml 是需要填写密钥的安全模板，推荐使用它，而不是直接使用带有开发默认值的 docker-compose.yml。

### 1. 创建环境变量文件

PowerShell：

~~~powershell
Copy-Item .env.docker.example .env
~~~

Linux/macOS：

~~~bash
cp .env.docker.example .env
~~~

编辑 .env，至少填写以下配置：

~~~dotenv
MYSQL_ROOT_PASSWORD=替换为MySQL密码
GATEWAY_INTERNAL_TOKEN=替换为Java与Python之间的内部令牌
LLM_BASE_URL=https://你的模型服务地址
LLM_API_KEY=替换为模型API密钥
JWT_SECRET=替换为高强度Base64密钥
~~~

不要把真实 API Key、JWT 密钥、数据库密码或 MCP Token 提交到 Git。

### 2. 构建并启动

~~~bash
docker compose -f docker-compose.example.yml --env-file .env up -d --build
~~~

启动完成后访问：

~~~text
前端：http://localhost
Java API：http://localhost:8080
Python 网关健康检查：http://localhost:8001/health
Swagger：http://localhost:8080/swagger-ui/index.html
~~~

### 3. 查看状态和日志

~~~bash
docker compose -f docker-compose.example.yml --env-file .env ps
docker compose -f docker-compose.example.yml --env-file .env logs -f java-backend
docker compose -f docker-compose.example.yml --env-file .env logs -f python-ai-gateway
~~~

### 4. 停止服务

~~~bash
docker compose -f docker-compose.example.yml --env-file .env down
~~~

上述命令只停止容器，不删除 MySQL、Redis、Qdrant 的数据卷。down -v 会删除数据卷，请确认不再需要本地数据后再使用。

## 本地开发启动

本地开发通常让 MySQL、Redis 和 Qdrant 运行在 Docker 中，让前端、Java 后端和 Python 网关直接运行在宿主机上。

### 1. 启动基础设施

先按照 Docker 一节创建 .env，然后启动基础设施服务：

~~~bash
docker compose -f docker-compose.example.yml --env-file .env up -d mysql redis qdrant
~~~

如果只开发登录、用户和普通业务接口，MySQL 是必需的；Redis 主要用于 Python 网关的会话记忆缓存，Qdrant 主要用于向量检索和知识库能力。

### 2. 配置并启动 Java 后端

进入后端目录：

~~~bash
cd java-backend
~~~

后端会自动读取 java-backend/src/main/resources/application.yml，并可选读取 java-backend/application-local.yml。推荐在本地文件中使用环境变量或本地占位值配置数据库、JWT、加密密钥和 Python 网关地址，例如：

~~~yaml
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/my_open_gpt?useSSL=false&serverTimezone=Asia/Shanghai&characterEncoding=utf8
    username: root
    password: <本地数据库密码>

security:
  jwt:
    secret: <本地JWT密钥>

app:
  security:
    encryption-key: <Base64编码的32字节密钥>
    admin:
      email: <初始管理员邮箱>
      password: <初始管理员密码>
  model-gateway:
    base-url: <OpenAI-compatible上游地址>
    api-key: <模型API密钥>
    python:
      base-url: http://localhost:8001
      api-key: <与Python网关相同的内部令牌>
      mcp-agent-enabled: false
~~~

启动后端：

~~~bash
mvn spring-boot:run
~~~

也可以先执行编译检查：

~~~bash
mvn -q -DskipTests compile
~~~

### 3. 配置并启动 Python AI Gateway

打开新的终端，进入网关目录：

~~~bash
cd python-ai-gateway
~~~

创建本地配置：

PowerShell：

~~~powershell
Copy-Item .env.template .env
~~~

Linux/macOS：

~~~bash
cp .env.template .env
~~~

至少确认以下配置与 Java 后端一致：

~~~dotenv
AI_GATEWAY_ENGINE=langchain
AI_GATEWAY_INTERNAL_TOKEN=与Java后端相同的内部令牌
AI_GATEWAY_MCP_AGENT_ENABLED=false
AI_GATEWAY_MCP_CONFIG_PATH=mcp_config.json
AI_GATEWAY_REDIS_URL=redis://localhost:6379/0
~~~

安装依赖并启动：

~~~bash
uv sync
uv run uvicorn app.main:app --host 0.0.0.0 --port 8001
~~~

启动后可检查：

~~~bash
curl http://localhost:8001/health
~~~

Python 网关不会长期保存模型供应商的主配置。正常聊天请求由 Java 后端在请求中传入经过管理后台配置的 base_url、api_key 和业务上下文。

### 4. 启动 Vue 前端

打开第三个终端：

~~~bash
cd vue-frontend
npm ci
npm run dev
~~~

访问：

~~~text
http://localhost:5173
~~~

Vite 已配置 /api 和 /openai 代理，默认转发到 http://localhost:8080。如果后端端口发生变化，需要同步修改 vue-frontend/vite.config.ts。

## 管理员初始化

当前后端包含管理员引导逻辑：

1. 如果数据库中已经存在有效管理员，启动时不会修改管理员账号或密码。
2. 如果不存在管理员，并且配置了 APP_SECURITY_ADMIN_PASSWORD，后端会使用配置的邮箱、姓名和密码创建管理员。
3. 如果不存在管理员且没有配置密码，后端会生成一次性强随机密码，并只在启动日志中打印一次。

需要注意，mysql/init.sql 为兼容已有开发环境，仍包含一个历史初始账号：

~~~text
邮箱：admin@example.com
密码：123456
~~~

该账号只适合本地演示。生产环境应删除或修改这段初始化数据，并通过环境变量设置强密码。首次登录后也应立即修改密码，不要直接使用弱口令部署公网服务。

## 邮箱验证码配置

管理员登录后，在后台设置中开启“邮箱验证码注册”，并配置 SMTP 主机、端口、发件邮箱、用户名和密码。

相关配置包括：

- EMAIL_VERIFICATION_ENABLED：是否启用邮箱验证码注册。
- EMAIL_VERIFICATION_EXPIRE_SECONDS：验证码有效期，默认 300 秒。
- SMTP_HOST、SMTP_PORT：SMTP 服务地址和端口。
- SMTP_USERNAME、SMTP_PASSWORD：SMTP 认证信息。
- SMTP_FROM_ADDRESS、SMTP_FROM_NAME：发件人信息。
- SMTP_SSL、SMTP_STARTTLS：SMTP 加密方式。

验证码重新发送目前由后端按邮箱限制，默认同一邮箱 60 秒内不能重复发送；这个限制不是按 IP 计算。验证码状态当前保存在 Java 进程内存中，后端重启后会清空，多个后端实例之间也不会共享。前端按钮的倒计时只是界面提示，后端限制才是最终限制。

## MCP 配置

Python 网关的 MCP 配置文件为 python-ai-gateway/mcp_config.json，可以参考 python-ai-gateway/mcp_config.example.json。

MCP Server 支持本地 stdio、远程 streamable_http 等传输方式。启用 Python MCP Agent 时，需要同时设置：

~~~dotenv
AI_GATEWAY_MCP_AGENT_ENABLED=true
AI_GATEWAY_MCP_CONFIG_PATH=mcp_config.json
~~~

远程 MCP 的 URL、Authorization Token 和本地服务凭据都属于敏感配置，不要提交真实值。配置完成后，可以通过受保护的接口查看运行中的 MCP 状态：

~~~text
GET http://localhost:8001/v1/mcp-agent/status
~~~

## 常用接口和文档

Java 后端主要接口前缀如下：

| 前缀 | 说明 |
| --- | --- |
| /api/v1/auths | 登录、注册、当前用户和管理员配置 |
| /api/v1/chats | 会话管理 |
| /api/chat | 聊天补全、流式响应和上下文状态 |
| /api/v1/files | 文件上传、解析和内容读取 |
| /api/v1/knowledge | 知识库、文件关联和知识图谱 |
| /api/v1/retrieval | 检索、Embedding 和重排序配置 |
| /api/v1/models | 模型管理 |
| /api/v1/mcp | MCP Server 和工具管理 |
| /api/v1/membership | 会员计划、激活码和使用权限 |
| /openai | 管理员使用的 OpenAI-compatible 上游配置接口 |

服务启动后，可以访问：

- Swagger UI：http://localhost:8080/swagger-ui/index.html
- OpenAPI JSON：http://localhost:8080/v3/api-docs
- Python 网关健康检查：http://localhost:8001/health
- Python 模型列表：http://localhost:8001/v1/models

更完整的说明位于：

- vue-frontend/docs/
- java-backend/docs/
- python-ai-gateway/README.md

## 构建、测试和代码检查

前端：

~~~bash
cd vue-frontend
npm run type-check
npm run build
npm run lint
~~~

Java 后端：

~~~bash
cd java-backend
mvn -q -DskipTests compile
mvn test
~~~

Python 网关：

~~~bash
cd python-ai-gateway
uv run pytest
~~~

其中，前端 build 会先执行 TypeScript/Vue 类型检查；后端测试可能需要可用的测试数据库配置，具体以 java-backend/AGENTS.md 和测试配置为准。

## 常见问题

### 页面能打开，但接口返回“未登录”

确认 Java 后端已在 8080 端口运行，并检查浏览器请求是否通过 /api 代理发送。Docker 环境下确认 Nginx 和 java-backend 容器都处于运行状态。

### 聊天没有模型回复

依次检查：

1. Java 后端能否访问 Python 网关 http://localhost:8001，或 Docker 中是否使用了 http://python-ai-gateway:8001。
2. Java 和 Python 的内部服务令牌是否完全一致。
3. 管理后台是否配置了可用的模型、上游 Base URL 和 API Key。
4. AI_GATEWAY_ENGINE、MCP 和模型上游是否使用了相互兼容的配置。
5. 查看 Java 和 Python 的运行日志，确认不是上游模型服务拒绝请求或超时。

### 注册时无法发送邮箱验证码

确认管理员后台已开启邮箱验证码，并检查 SMTP 主机、端口、发件地址、认证信息和加密方式。同一邮箱发送成功或尝试发送后，默认需要等待 60 秒才能再次请求；SMTP 发送失败时，当前实现也可能暂时保留这段冷却时间。

### 知识库检索没有结果

确认文件已经解析完成，Embedding 配置可用，并且 Qdrant 服务正常运行。Redis 主要是缓存层，不能替代 Qdrant 的向量存储。

### Docker 构建失败或依赖下载缓慢

首次构建需要下载 Node、Maven 和 Python 依赖。请检查网络、Docker 的 DNS 和镜像源配置。Java Dockerfile 默认使用阿里云 Maven Central 镜像；如果仍然失败，可以分别进入各模块执行本地依赖安装，确认具体失败模块。

## 安全注意事项

- 不要提交 .env、application-local.yml、真实 API Key、JWT Secret、SMTP 密码、MCP Token 和生产数据库密码。
- 生产环境必须使用高强度随机 JWT Secret 和独立的 AES-256 加密密钥。
- 不要使用 admin@example.com / 123456 作为公网环境的管理员账号密码。
- Redis 只保存可重建的缓存和派生记忆；MySQL 才是主要业务数据来源，仍需定期备份 MySQL 和文件存储。
- 生产环境应通过反向代理、网络策略和防火墙限制 Swagger、Python 网关内部接口及管理接口的访问范围。
- 如果某个密钥曾经提交到 Git、日志或聊天记录中，应立即吊销并重新生成，不能只修改本地配置文件。

## 许可证和项目状态

当前仓库是持续开发中的全栈 AI 应用工程。具体功能以当前代码、模块文档和实际配置为准；部分模型工具、MCP Server、RAG 和会员能力需要部署者自行配置对应的第三方服务。
