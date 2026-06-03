# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

My Open GPT (qyu-ai) is a ChatGPT-like web application with a three-module architecture, progressively migrating from an Open WebUI fork to a custom stack.

## Architecture

```
Browser → vue-frontend (port 5173)
              |  /api/* and /openai/* proxied to
              v
         java-backend (port 8080)
              |  Auth, DB, model config, forwards chat to gateway
              v  (internal token auth, NOT user JWT)
         python-ai-gateway (port 8001)
              |  OpenAI-compatible completions, MCP tool calling, RAG, context orchestration
              v
         LLM APIs + MCP Servers
```

- **java-backend** is the system of record for all business data (MySQL). It handles auth, file storage, model registry, chat persistence.
- **python-ai-gateway** is stateless for business data. It receives `base_url` and `api_key` per-request from Java. Two engine modes: `httpx` (direct) and `langchain` (LangChain-based), switchable via `AI_GATEWAY_ENGINE`.
- **vue-frontend** communicates exclusively with java-backend. Never talks to the gateway directly.
- **python-ai-gateway** now directly owns the MCP agent loop in `python-ai-gateway/app/services/mcp_agent.py`; the earlier standalone prototype no longer exists in this repository.

## Module Commands

All commands run from the module directory.

### vue-frontend (Vue 3 + Vite + TypeScript)
```
cd vue-frontend
npm run dev          # Dev server on port 5173
npm run build        # vue-tsc --noEmit && vite build
npm run type-check   # Type checking only
npm run lint         # ESLint with --fix
```

### java-backend (Spring Boot + Maven)
```
cd java-backend
mvn -q -DskipTests compile    # Quick compile check
mvn spring-boot:run            # Start on port 8080
mvn test                       # JUnit 5 tests
mvn clean package -DskipTests  # Build JAR
```

### python-ai-gateway (FastAPI + uv)
```
cd python-ai-gateway
uv sync                                              # Install deps
uv run uvicorn app.main:app --host 0.0.0.0 --port 8001  # Start gateway
uv run pytest                                        # Run tests
```

## Coding Conventions

- **Frontend**: 2-space indent, single quotes, no semicolons. PascalCase components. `*View.vue` for pages. Domain-based Pinia stores in `src/stores/`, API clients in `src/api/`, composables in `src/composables/`.
- **Backend**: Java 17, 4-space indent, lowercase packages, PascalCase classes. Spring suffixes: `*Controller`, `*Service`, `*Repository`, `*Config`. API paths under `/api`. New code must include comments explaining intent (learning project). Lombok preferred for DTOs/entities.
- **Backend API alignment**: New/modified endpoints must match `java-backend/docs/API设计文档.md`. Deviations require documenting why and updating the doc.

## Key Files for Context

- `AGENTS.md` (root) — full build/test/style rules
- `java-backend/AGENTS.md` — Java module conventions
- `python-ai-gateway/README.md` — gateway config, env vars, endpoints
- `python-ai-gateway/app/services/mcp_agent.py` — MCP tool calling loop (72KB, the core AI orchestration)
- `python-ai-gateway/app/services/context_orchestrator.py` — context assembly and memory/budget management
- `vue-frontend/src/composables/useChat.ts` — main chat logic composable (48KB)
- `vue-frontend/docs/` — 9 frontend design documents
- `java-backend/docs/` — API spec, DB schema, migration plans, RAG/memory design docs
