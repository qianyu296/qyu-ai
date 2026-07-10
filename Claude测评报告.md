  QYU-AI 项目综合技术测评报告

  ▎ 测评方法：实际阅读三端源码（Java 255 文件 / Python 40 文件 / 前端 100+ 文件）+
  ▎ 直连生产 MySQL 库核验真实数据（27 张表、783 条消息、99 会话、14546
  ▎ 条倒排项）。所有结论均附代码或数据依据。

  总体评价摘要

  QYU-AI 是一个完成度远超普通个人项目的 ChatGPT 式三端应用，采用 Vue3 + Spring Boot +
  FastAPI 网关分层，核心链路（流式对话、断流续传、树状分支、RAG 检索、MCP
  工具调用、会员计费）真实跑通且有数据沉淀。工程纪律出色（全仓零
  TODO、日志脱敏、全局异常处理）。但它尚未达到生产可用门槛：上游 API Key
  明文入库、anyRequest().permitAll() 鉴权兜底放开、单行 15MB 会话快照、数据库零外键、关
  键模块缺测试。定位为优秀的求职/学习作品，距商用尚有一段安全与健壮性补课。

  综合评分：7.0 / 10（作品维度 8.5，商用维度 5.5）

---
  一、功能可用性测评

  评分：8.0 / 10

  核心结论

  功能设计直击 ChatGPT
  类产品痛点，主链路闭环且有超出预期的工程亮点（断流续传、检索评测工具）。扣分在于多处
  Tab 明确未实现、部分功能为运营/商用伪需求。

  优势

  - 对话链路工业级完整：useChat.ts(1955 行) 实现树状历史(parentId/childrenIds)、分支切
    换、重新生成、编辑、停止。最突出的是断流续传——streamId+lastSeq 持久化到
    localStorage，刷新页面可从断点用指数退避(500/1500/3000ms)恢复(useChat.ts:74-136)。这
    是多数同类产品都没做的。
  - RAG 闭环 + 自带 QA 工具：KnowledgeView.vue(2542 行) 不只有知识库
    CRUD/图谱/关系，还内置检索调试和批量召回率评测(debugQuery / 命中率+平均分计算)。把 QA
    工具直接交付到 UI，罕见。
  - 会员计费真实闭环：库中 membership_plan(2 套餐)、user_membership(4
    用户)、membership_activation_code、membership_audit_log(32
    条审计)、membership_usage_daily 配额表齐全，前端模型可用性按会员等级真实门控。

  问题与风险

  - 多处功能为占位 Tab：用户设置 3 个(settings/SettingsView.vue:35-39
    implemented:false：Connections/Webhooks/Data Controls)、管理端 6
    个(admin/SettingsView.vue:76-85：Evaluations/Code Execution/Audio/Images/Pipelines/DB
    )。后果：管理员点进去看到空白占位，体验断裂，且暴露"未完工"观感。
  - 实时推送是空壳：stores/socket.ts:11 // 第一批不实现，仅保留结构。当前全靠
    SSE，多端同步、协作场景无法支撑（影响有限，SSE 已覆盖流式）。
  - MCP 工具调用结果不持久化：McpView.vue 的 resultText 是局部 ref，导航即丢失。

  功能清单建议

  建议新增

  ┌──────────────────────────────┬─────────────────────────────────────────────────┐
  │             功能             │                      理由                       │
  ├──────────────────────────────┼─────────────────────────────────────────────────┤
  │ 上游 Key 连通性健康检查 +    │ 6 个 upstream                                   │
  │ 余额探测                     │ 全靠人工试，渠道失效只能等用户报错              │
  ├──────────────────────────────┼─────────────────────────────────────────────────┤
  │ 会话/消息全文搜索            │ 已有 99 会话 783                                │
  │                              │ 消息，无搜索入口，规模化后找不到历史            │
  ├──────────────────────────────┼─────────────────────────────────────────────────┤
  │ 导出会话(MD/PDF)             │ ChatGPT 类产品高频刚需，当前缺失                │
  └──────────────────────────────┴─────────────────────────────────────────────────┘

  建议优化
  - 把 9 个未实现 Tab 改为功能开关隐藏而非显示空白占位，避免"半成品"观感
  - RAG 检索评测工具应下沉到管理端而非每个用户可见（属开发/运营能力）

  建议删减/暂缓
  - socket.ts 实时层：在没有协作需求前，保留空壳反而是技术债，建议删除直到真有需求
  - 管理端 Audio/Images/Pipelines 等 6 个占位：聚焦核心，删掉占位代码

---
  二、真实可用度测评

  评分：5.5 / 10

  核心结论

  这是四个维度里分数最低、风险最集中的部分。 功能能跑，但安全与数据健壮性存在 P0
  级硬伤，当前状态直接上公网会出事。

  优势

  - 流式健壮性扎实：ChatStreamService.java SSE worker 全异常捕获、markError
    落库、断线重放(resumeStream)、订阅者断连不影响主 worker(:499-501)。
  - 网关韧性设计成熟：Python 端 upstream_failover.py 支持 Java
    下发多候选渠道顺序故障转移(401/429/5xx/超时切换)，并向前端发 stream_route_switch
    事件；Redis 缓存 0.5s 超时 + 全异常吞掉，永不阻塞主请求(redis_cache.py:78,110)。
  - 日志脱敏到位：LogPayloadSanitizer.java:87-97 屏蔽
    authorization/api-key/password/token；Python 端工具参数只记摘要、图片数据脱敏，全仓
    grep logger.*api_key 零命中。

  问题与风险（按严重度）

  - 🔴 P0 上游 API Key 明文入库：核验实库 openai_upstream.api_key ——
    sk-80***、sk-f8***、sk-64*** 全是明文 OpenAI 密钥（35-67
    字符裸串）。后果：一旦库被拖、备份泄露或运维误操作，6 个上游账号密钥直接失窃，可被盗
    刷产生真金白银损失。必须立刻字段级加密(AES-GCM)或迁移到密钥管理。
  - 🔴 P0 鉴权兜底放开：SecurityConfig.java:91 anyRequest().permitAll() + :90
    /openai/** permitAll。后果：任何不在 /api/v1/**、/api/chat/**
    白名单里的新增接口默认裸奔——这是"默认拒绝"原则的反面，极易随迭代漏掉鉴权。/openai/**(
    上游配置管理)当前完全无鉴权可访问。
  - 🟠 P1 内置弱口令管理员：init.sql:25-26 默认 admin@example.com / 123456，实库确有 3
    个 active admin。后果：忘改即被爆破。
  - 🟠 P1 异常信息外泄：GlobalExceptionHandler.java:177,205 把 DB/MyBatis
    根因消息返回给客户端，可能泄露表结构。
  - 🟠 P1 17+ 控制器方法缺 @Valid：McpController/OpenAiConfigController/ModelAdminContr
    oller/MembershipController 等入参未校验，非法/超长数据直入服务层。
  - 🟡 P2 JWT 无法服务端吊销：AuthService.signOut() 是空操作，登出后 token 仍有效至 24h
    过期；auth_token 表有 revoked 字段但 0 行数据，机制未启用。
  - 🟡 性能隐患（见维度四）：单条会话快照最大 15.6MB，会拖垮内存与序列化。

  改进建议

  按上面 P0→P2
  顺序处置；安全三件套（密钥加密、改默认拒绝、改弱口令）应作为上公网的硬性准入门槛。

---
  三、项目架构可用度测评

  评分：7.5 / 10

  核心结论

  三端分层清晰、职责边界明确、技术选型恰当；网关"无状态 +
  每请求下发凭证"是亮点。主要债务是几个 God Class 和测试覆盖结构性缺失。

  优势

  - 分层干净无越界：Java 端 controller→service→repository
    严格分层，控制器是薄委托(ChatController 181 行纯转发)，全程构造器注入，无 repository
    直连控制器。
  - 网关无状态设计正确：Python 端 upstream_routing.py:59-71 强制每请求从 body 取
    base_url/api_key，网关零存储上游凭证；双引擎(httpx/langchain)经 client_factory.py
    懒加载切换，验证属实。
  - MCP Agent 循环有终止保证：mcp_agent.py:1639 while round_index < _tool_round_limit
    每轮必自增，无死循环风险；默认 8 轮、异步任务 50 轮可配。
  - 工程纪律优秀：三端全仓零 TODO/FIXME，中文 Javadoc 解释设计意图（学习项目恰当），50+
    专用 DTO 无实体泄漏。

  问题与风险

  - God Class 集中：ChatContextService.java 2179
    行（上下文组装+摘要+检索+计数+网关委托混在一起）；mcp_agent.py 72KB/4246
    行（连接管理/工具解析/图片/搜索/SSE
    全在一个文件）。后果：改一处怕碰全身，新人上手成本高，单测难写。
  - 流式逻辑三份拷贝：Python 端非流式 complete_chat、流式
    stream_chat_completion、Responses API 三套近乎复制的工具循环（yield vs return
    差异）。后果：改 bug 要改三处，极易遗漏。
  - 测试结构性缺口：Java 17 个测试全是 Mockito 单测、零集成测试，且 AuthService/Knowled
    geService/MembershipService/JwtAuthenticationFilter/AuthorizationService
    全部无测试——恰恰是安全与计费最该测的模块裸奔。Python 测试丰富(100+)但无真实
    MCP/上游集成测试。
  - CJK Token 估算粗糙：context_orchestrator.py:500 (len+2)//3 对中文低估
    30-50%，可能预算溢出导致上下文截断或超限报错。
  - os.chdir 进程级竞态：mcp_agent.py:1587 在 async 路径调用进程全局 os.chdir，并发
    stdio 连接会抢工作目录。

  改进建议

  - 拆 ChatContextService：按"窗口装配 / 摘要压缩 / 知识检索 / Token 计量"四策略分离
  - 抽取 Python 三份流式循环的公共内核
  - 补 AuthService/AuthorizationService/MembershipService 单测 + 至少一组
    @SpringBootTest 鉴权链集成测试

---
  四、数据库架构可用度测评

  评分：6.0 / 10

  核心结论

  索引策略意外地比文档好（迁移器运行时补了复合索引），但零外键 + 重度反范式 + 单行 15MB
  + 死列四个问题叠加，长期承载能力存疑。

  优势

  - 索引覆盖实际不错：实库核验，SchemaMigrationRunner
    运行时补了文档没有的复合索引——idx_chat_session_list、idx_chat_session_all_list、idx_c
    hat_message_page、uk_chat_message。会话列表、消息分页等热路径有专门复合索引支撑。
  - 稀疏检索表设计合理：rag_sparse_term_posting(14546 行) + rag_sparse_document(397)
    实现 BM25 倒排，配 idx_rag_sparse_posting_knowledge_chunk 复合索引，dense+sparse
    混合检索落地。
  - 字符集统一：全表 utf8mb4，无乱码隐患（注释乱码仅终端显示问题）。
  - 逻辑删除 + BIGINT 毫秒时间戳统一规范。

  问题与风险

  - 🔴 单行 15.6MB 会话快照：实测 chat_session.chat_snapshot_json 最大 15,603,931
    字节，均值 176KB。整棵对话树既存进规范化的 chat_message 表，又整体冗余进会话行的 JSON
    列。后果：① 读会话列表若不小心 SELECT * 会拉爆内存/带宽；② 单行逼近
    max_allowed_packet，超大会话可能写失败；③ 与 chat_message
    表双写易不一致。这是数据层最大隐患。
  - 🔴 零外键约束：实库 FOREIGN KEY count =
    0。chat_message.chat_id、knowledge_file_rel.knowledge_id 等全靠应用层维护。后果：删知
    识库不级联清切片→孤儿数据；并发下引用完整性无兜底。（注：高并发场景去 FK
    是常见取舍，但需配套清理任务，当前未见。）
  - 🟠 死列 + Schema 漂移：实测 chat_message 783 行——content 和 raw_json 全有值，但文档
    init.sql 定义的 content_text 和 message_json 全为
    NULL/0。即代码写的列和初始化脚本定义的列不一致，留下两个死列。后果：新人照 init.sql
    理解必踩坑。
  - 🟠 上游凭证字段无加密：openai_upstream.api_key/base_url 为 TEXT 明文（同维度二
    P0）。
  - 🟡 无分库分表/归档策略：chat_stream_event 已 4091 行且随用量线性膨胀，chat_message
    无冷热分离或归档方案。
  - 🟡 备份/容灾缺失：docker-compose 仅单 MySQL 实例 + 本地
    volume，无主从、无备份脚本、无 binlog 策略说明。

  改进建议

  - 拆 15MB 快照：chat_snapshot_json 应只存轻量元数据，对话内容唯一真源放
    chat_message；或对快照单独建表 + 按需懒加载
  - 清理 content_text/message_json 死列，同步修正 init.sql
  - api_key 字段级加密
  - 给 chat_stream_event 加 TTL 清理任务（表已有 idx_chat_stream_status_expires

  - 拆 15MB 快照：chat_snapshot_json 应只存轻量元数据，对话内容唯一真源放 chat_message；或对快照单独建表 + 按需懒加载
  - 清理 content_text/message_json 死列，同步修正 init.sql
  - api_key 字段级加密

  - 拆 15MB 快照：chat_snapshot_json 应只存轻量元数据，对话内容唯一真源放 chat_message；或对快照单独建表 + 按需懒加载
  - 清理 content_text/message_json 死列，同步修正 init.sql
  - api_key 字段级加密
  - 给 chat_stream_event 加 TTL 清理任务（表已有 idx_chat_stream_status_expires 但未见定时清理）
  - 补主从 + 定时 mysqldump + binlog 容灾基线

---
  优先级改进清单

  🔴 P0（紧急 · 上公网前必须完成）

  1. 上游 API Key 明文落库 → 字段级加密（openai_upstream.api_key，实库已有 6 个真实 sk- 明文密钥）
  2. anyRequest().permitAll() → denyAll() 默认拒绝，并给 /openai/** 接管理员鉴权（SecurityConfig.java:90-91）
  3. 拆解 15.6MB 单行会话快照（chat_session.chat_snapshot_json，存在写失败与内存风险）
  4. 修改默认管理员弱口令 123456（实库 3 个 active admin）

  🟠 P1（重要 · 影响健壮性与可维护性）

  5. 给 17+ 控制器方法补 @Valid 入参校验
  6. GlobalExceptionHandler 屏蔽 DB/MyBatis 根因，对外返回通用文案
  7. 实现 JWT 服务端吊销（启用 auth_token.revoked，让 signOut 生效）
  8. 补 AuthService/AuthorizationService/MembershipService 单测 + 一组鉴权链集成测试
  9. 清理 chat_message 死列(content_text/message_json)并修正 init.sql 漂移
  10. 关键表补外键或配套孤儿数据清理任务

  🟡 P2（优化 · 长期质量）

  11. 拆 ChatContextService(2179 行) 与 mcp_agent.py(4246 行) God Class
  12. 抽取 Python 三份重复流式循环的公共内核
  13. 修正 CJK Token 估算（改用 tiktoken/模型专用分词）
  14. chat_stream_event 加 TTL 定时清理；规划归档策略
  15. 补数据库主从 + 备份容灾基线
  16. 把 9 个未实现 Tab 改为开关隐藏；完善管理端 i18n（多视图硬编码中文）
  17. 修复 os.chdir 进程级竞态