# QYU AI

QYU AI is a full-stack AI chat platform with a Vue 3 frontend, a Spring Boot backend, and a Python AI gateway for OpenAI-compatible model calls, MCP tools, RAG, and long-running agent workflows.

## Project Structure

```text
qyu-ai/
  vue-frontend/       Vue 3 + Vite + TypeScript client
  java-backend/       Spring Boot backend and REST API
  python-ai-gateway/  FastAPI AI gateway for model, RAG, and MCP calls
  mysql/              MySQL initialization SQL
```

Development notes, local uploads, runtime logs, and real configuration files are intentionally excluded from the public repository.

## Requirements

- Node.js 18+
- Java 17+
- Maven 3.9+
- Python 3.11+
- Docker and Docker Compose, optional but recommended

## Configuration

Never commit real secrets. Use the template files as starting points:

```text
.env.docker.example
docker-compose.example.yml
python-ai-gateway/.env.template
python-ai-gateway/mcp_config.example.json
java-backend/src/main/resources/application.yml
```

For local backend development, `java-backend/src/main/resources/application.yml` imports an optional local file:

```text
java-backend/application-local.yml
```

Create that file locally for real database passwords, JWT secrets, model API keys, and gateway tokens. It is ignored by Git.

## Docker Quick Start

1. Copy the environment template:

```bash
cp .env.docker.example .env
```

2. Fill in every `CHANGE_ME_*` value in `.env`.

3. Start the stack:

```bash
docker compose -f docker-compose.example.yml --env-file .env up -d --build
```

The frontend listens on port `80`, the Java backend on `8080`, and the Python AI gateway on `8001`.

## Local Development

Frontend:

```bash
cd vue-frontend
npm install
npm run dev
```

Java backend:

```bash
cd java-backend
mvn spring-boot:run
```

Python AI gateway:

```bash
cd python-ai-gateway
cp .env.template .env
uv sync
uv run uvicorn app.main:app --host 0.0.0.0 --port 8001
```

## Default Admin Account

The MySQL initialization script seeds a default administrator when no matching account exists:

```text
Email: admin@example.com
Password: 123456
```

The password is stored as a BCrypt hash. Change this password immediately after first login.

## Security Notes

- Rotate any key that was ever committed or shared before publishing.
- Keep `.env`, `application-local.yml`, MCP tokens, uploads, and logs out of Git.
- Prefer environment variables or deployment secrets for production.
- Review `docker-compose.example.yml` and all template files before deploying.
