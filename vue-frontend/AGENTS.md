# AGENTS.md

## 项目定位

这是 `open-webui-main` 的 Vue 3 前端重写工程，用来替换原有的 Svelte 5 + SvelteKit 前端。后端是 Spring Boot，前端必须严格对齐既有 REST API、数据结构和交互语义。

`docs/` 目录是本项目的权威规范来源；如果实现与 `docs/` 冲突，以 `docs/` 为准。

## 开发前必读

开始编码前，至少先通读这些文档：

1. `docs/01-总体架构与约定.md`
2. `docs/02-TypeScript类型定义.md`
3. `docs/03-Pinia状态管理设计.md`
4. `docs/04-API客户端设计.md`
5. `docs/09-分阶段实施计划.md`

编码时按需参考：

- `docs/05-路由与页面设计.md`
- `docs/06-组件设计文档.md`
- `docs/07-组合式函数设计.md`
- `docs/08-样式与主题设计.md`

## 非协商约束

- 按 `docs/09-分阶段实施计划.md` 的阶段顺序推进，不要跳阶段。
- 所有 TypeScript 类型优先来自 `docs/02-TypeScript类型定义.md`，不要自行发明平行类型。
- 所有状态管理使用 Pinia，并遵循 `docs/03-Pinia状态管理设计.md` 中的 store 结构。
- 所有 API 调用、URL、参数格式、SSE 处理遵循 `docs/04-API客户端设计.md`。
- 组件和页面的 Props、Emits、布局、行为以 `docs/05` 和 `docs/06` 为准。
- 组合式函数优先复用 `docs/07-组合式函数设计.md` 中的设计。
- 主题、Tailwind、暗色模式和 Markdown 样式遵循 `docs/08-样式与主题设计.md`。
- 不要在组件里直接散落式操作 `localStorage`；鉴权、主题、语言等状态优先走 store 或既定封装。

## 技术栈

- Vue 3 + Vite + TypeScript
- Vue Router 4
- Pinia
- Tailwind CSS 4
- vue-i18n
- vue-sonner
- radix-vue
- @vueuse/core
- marked + highlight.js + katex + DOMPurify
- splitpanes
- socket.io-client
- 原生 `fetch`

Node 版本要求：`>=18`

## 目录与命名

- 页面组件放在 `src/views/`，文件名以 `View.vue` 结尾。
- 通用组件放在 `src/components/`，使用 PascalCase 命名。
- Store 放在 `src/stores/`，按领域命名，如 `auth.ts`、`chat.ts`。
- API 模块放在 `src/api/`，每个业务域一个文件。
- 类型定义放在 `src/types/`，统一从 `src/types/index.ts` 导出。
- 组合式函数放在 `src/composables/`。

代码风格：

- 统一使用 `<script setup lang="ts">`
- Composition API
- 2 空格缩进
- 单引号
- 无分号
- 不写 JSDoc，必要时只写简短单行注释

## 运行与接口约定

- 开发环境通过 Vite 代理访问后端，代码里优先使用相对路径：
  - `/api`
  - `/api/v1`
  - `/openai`
  - `/static`
- 鉴权头格式：`Authorization: Bearer <token>`
- 401 统一视为未登录，清理 token 并跳转 `/auth/signin`
- 错误响应优先读取 `detail`
- 流式聊天使用 SSE，格式与解析逻辑遵循 `useSSE` 设计

## 实施顺序

按以下顺序推进：

1. 阶段 0：项目骨架、类型、基础 store、基础 API client、router、全局样式
2. 阶段 1：登录与注册闭环
3. 阶段 2：基础布局（Layout / Navbar / Sidebar）
4. 阶段 3：模型加载与首页
5. 阶段 4：聊天核心与会话管理
6. 阶段 5：文件上传
7. 阶段 6：用户设置与用户管理
8. 阶段 7：工作区（模型、知识库、Prompt）
9. 阶段 8：管理后台

除非文档明确允许，后续阶段不要提前实现。

## 资产复用

优先复用现有工程资源，而不是重做一套：

- `../src/`：原 Svelte 前端，参考 UI 样式和交互逻辑
- `../static/`：静态资源，复制到 `public/static/`
- 原项目的主题脚本、splash、Tailwind 变量、i18n 文案

## 验证要求

- 每完成一个阶段，至少验证 `npm run dev` 可启动且无明显报错。
- 涉及类型修改时，额外运行 `npm run type-check`。
- 涉及构建链路或全局配置修改时，额外运行 `npm run build`。
- 对加载态、错误态、空态、数据态都要有处理，不要只覆盖 happy path。

## 实现偏好

- 优先小步提交、逐阶段收敛，不做大而全一次性重写。
- 优先让类型、store、API、路由先稳定，再补复杂交互。
- 聊天页是核心复杂区域，消息树、分支切换、SSE 增量更新、快照保存必须按文档实现。
- 第一批不要擅自加入 Pyodide、浏览器端 ML、复杂协作 WebSocket 等超范围能力。

## 给后续代理的工作方式

- 修改前先确认当前工作属于哪个阶段。
- 如果需要新增结构，先检查 `docs/` 是否已有明确设计。
- 如果文档给了完整接口或类型，直接按文档落地，不做“更优设计”替换。
- 如果发现文档之间存在冲突，先记录冲突点，再选择以 `01/04/09` 这些总纲文档为高优先级依据。
