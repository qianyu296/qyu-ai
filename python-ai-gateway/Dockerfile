# ---- Build Stage ----
FROM python:3.11-slim AS build
WORKDIR /app
RUN pip install --no-cache-dir uv
COPY pyproject.toml uv.lock ./
RUN uv sync --frozen --no-dev
COPY . .

# ---- Production Stage ----
FROM python:3.11-slim
WORKDIR /app

RUN groupadd -r app && useradd -r -g app app

COPY --from=build /app/.venv /app/.venv
COPY --from=build /app/app /app/app
COPY --from=build /app/mcp_config.json /app/mcp_config.json
COPY --from=build /app/mcp_servers /app/mcp_servers

ENV PATH="/app/.venv/bin:$PATH"
ENV PYTHONUNBUFFERED=1

USER app
EXPOSE 8001

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8001"]
