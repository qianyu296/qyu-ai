import asyncio

import pytest
from fastapi.testclient import TestClient

from app.core.config import get_settings
from app.main import app


@pytest.fixture(autouse=True)
def isolated_gateway_env(monkeypatch: pytest.MonkeyPatch):
    """Keep local .env credentials from changing deterministic gateway tests."""

    for key in (
        "AI_GATEWAY_ENGINE",
        "AI_GATEWAY_INTERNAL_TOKEN",
        "AI_GATEWAY_TOOL_LOOP_ENABLED",
        "AI_GATEWAY_MCP_AGENT_ENABLED",
        "AI_GATEWAY_MCP_CONFIG_PATH",
        "AI_GATEWAY_JAVA_INTERNAL_BASE_URL",
        "AI_GATEWAY_JAVA_INTERNAL_TOKEN",
        "AI_GATEWAY_MAX_TOOL_ROUNDS",
    ):
        monkeypatch.delenv(key, raising=False)
    get_settings.cache_clear()
    yield
    get_settings.cache_clear()


def test_health_probe() -> None:
    client = TestClient(app)

    response = client.get("/health")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "service": "python-ai-gateway"}


def test_chat_completion_requires_java_supplied_upstream() -> None:
    client = TestClient(app)

    response = client.post(
        "/v1/chat/completions",
        json={
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "你好"}],
            "stream": False,
        },
    )

    payload = response.json()
    assert response.status_code == 400
    assert payload["error"]["code"] == "request_upstream_base_url_missing"


def test_langchain_mcp_agent_calls_mcp_tool(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.services import mcp_agent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": "Echo input",
                    "parameters": {"type": "object", "properties": {"text": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            return f"echo:{arguments['text']}"

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        def __init__(self):
            self.calls = 0

        async def ainvoke(self, messages):
            self.calls += 1
            if self.calls == 1:
                return AIMessage(
                    content="",
                    tool_calls=[{"name": "test_echo", "args": {"text": "hello"}, "id": "call_1"}],
                )
            assert any(getattr(message, "content", "") == "echo:hello" for message in messages)
            return AIMessage(content="done")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            assert tools[0]["function"]["name"] == "test_echo"
            return FakeBoundModel()

    monkeypatch.setenv("AI_GATEWAY_ENGINE", "langchain")
    monkeypatch.setenv("AI_GATEWAY_MCP_AGENT_ENABLED", "true")
    monkeypatch.setenv("AI_GATEWAY_MCP_CONFIG_PATH", str(config_path))
    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)
    get_settings.cache_clear()

    client = TestClient(app)
    response = client.post(
        "/v1/chat/completions",
        json={
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "call tool"}],
            "stream": False,
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["choices"][0]["message"]["content"] == "done"
    assert payload["choices"][0]["message"]["role"] == "assistant"


def test_langchain_mcp_agent_streams_model_chunks_before_completion(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": "Echo input",
                    "parameters": {"type": "object", "properties": {"text": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            return f"echo:{arguments['text']}"

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def astream(self, messages):
            yield AIMessageChunk(content="first ")
            yield AIMessageChunk(content="chunk")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    settings = Settings(
        engine="langchain",
        mcp_agent_enabled=True,
        mcp_config_path=str(config_path),
    )
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "stream"}],
            "stream": True,
        }
    )

    async def read_first_chunks() -> tuple[str, str]:
        stream = LangChainMcpAgent(settings).stream_chat_completion(request)
        first = await stream.__anext__()
        second = await stream.__anext__()
        return first, second

    first, second = asyncio.run(read_first_chunks())

    assert '"content": "first "' in first
    assert '"content": "chunk"' in second


def test_langchain_mcp_agent_stream_executes_tool_calls(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"
        mcp_name = "echo"
        description = "[test] Echo input"
        input_schema = {"type": "object", "properties": {"text": {"type": "string"}}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": "Echo input",
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return f"echo:{arguments['text']}"

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        def __init__(self):
            self.calls = 0

        async def astream(self, messages):
            self.calls += 1
            if self.calls == 1:
                yield AIMessageChunk(content="", tool_call_chunks=[
                    {"name": "test_echo", "args": '{"text":"hello"}', "id": "call_1", "index": 0}
                ])
                return
            assert any(getattr(message, "content", "") == "echo:hello" for message in messages)
            yield AIMessageChunk(content="done")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs
            self.bound = FakeBoundModel()

        def bind_tools(self, tools):
            return self.bound

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    settings = Settings(
        engine="langchain",
        mcp_agent_enabled=True,
        mcp_config_path=str(config_path),
    )
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "call tool"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(settings).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert '"content": "done"' in body
    assert "data: [DONE]" in body


def test_mcp_content_prefers_structured_content() -> None:
    from app.services.mcp_agent import _content_to_text

    class FakeResult:
        content = []
        structuredContent = {"items": [{"id": "task-1", "status": "success", "data": [{"url": "https://example.com/a.png"}]}]}
        isError = False

    content = _content_to_text(FakeResult())

    assert content.count('"items"') == 1
    assert "https://example.com/a.png" in content


def test_python_gateway_uses_request_level_upstream_for_mcp_agent() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    settings = Settings(engine="langchain")
    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_model_id": "real-model",
            "base_url": "https://vendor.example.com/chat/completions",
            "api_key": "sk-vendor",
            "messages": [{"role": "user", "content": "hello"}],
        }
    )

    kwargs = LangChainMcpAgent(settings)._model_kwargs(request)

    assert kwargs["model"] == "real-model"
    assert kwargs["base_url"] == "https://vendor.example.com/v1"
    assert kwargs["api_key"] == "sk-vendor"


def test_python_gateway_requires_java_supplied_upstream_for_mcp_agent() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.errors import GatewayError
    from app.services.mcp_agent import LangChainMcpAgent

    settings = Settings(engine="langchain")
    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "messages": [{"role": "user", "content": "hello"}],
        }
    )

    with pytest.raises(GatewayError) as error:
        LangChainMcpAgent(settings)._model_kwargs(request)

    assert error.value.code == "request_upstream_api_key_missing"


def test_openai_compatible_client_uses_request_upstream_without_leaking_transport_params() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    settings = Settings()
    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "base_url": "https://vendor.example.com/v1/models",
            "api_key": "sk-vendor",
            "upstream_id": "vendor-a",
            "messages": [{"role": "user", "content": "hello"}],
        }
    )
    client = OpenAiCompatibleClient(settings)

    payload = client._payload(request, stream=True)

    assert client._v1_url(request, "/chat/completions") == "https://vendor.example.com/v1/chat/completions"
    assert client._headers(request, accept="application/json")["Authorization"] == "Bearer sk-vendor"
    assert "base_url" not in payload
    assert "api_key" not in payload
    assert "upstream_id" not in payload


def test_openai_compatible_client_requires_java_supplied_upstream() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.errors import GatewayError
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    settings = Settings()
    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "messages": [{"role": "user", "content": "hello"}],
        }
    )

    with pytest.raises(GatewayError) as error:
        OpenAiCompatibleClient(settings)._v1_url(request, "/chat/completions")

    assert error.value.code == "request_upstream_base_url_missing"


def test_mcp_agent_status_reports_loaded_tools(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.services import mcp_agent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"
        mcp_name = "echo"
        description = "[test] Echo input"

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    monkeypatch.setenv("AI_GATEWAY_ENGINE", "langchain")
    monkeypatch.setenv("AI_GATEWAY_MCP_AGENT_ENABLED", "true")
    monkeypatch.setenv("AI_GATEWAY_MCP_CONFIG_PATH", str(config_path))
    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    get_settings.cache_clear()

    client = TestClient(app)
    response = client.get("/v1/mcp-agent/status")

    payload = response.json()
    assert response.status_code == 200
    assert payload["mcp_agent_enabled"] is True
    assert payload["config_exists"] is True
    assert payload["tools"][0]["name"] == "test_echo"


def test_streaming_chat_requires_java_supplied_upstream() -> None:
    client = TestClient(app)

    with client.stream(
        "POST",
        "/v1/chat/completions",
        json={
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "你好"}],
            "stream": True,
        },
    ) as response:
        response.read()
        body = response.text

    assert response.status_code == 200
    assert "request_upstream_base_url_missing" in body
    assert "data: [DONE]" in body


def test_chat_with_function_tools_requires_java_supplied_upstream() -> None:
    client = TestClient(app)

    response = client.post(
        "/v1/chat/completions",
        json={
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "查询天气"}],
            "tools": [
                {
                    "type": "function",
                    "function": {
                        "name": "get_weather",
                        "description": "Return weather by city.",
                        "parameters": {
                            "type": "object",
                            "properties": {"city": {"type": "string"}},
                            "required": ["city"],
                        },
                    },
                }
            ],
            "tool_choice": "auto",
            "stream": False,
        },
    )

    payload = response.json()
    assert response.status_code == 400
    assert payload["error"]["code"] == "request_upstream_base_url_missing"
