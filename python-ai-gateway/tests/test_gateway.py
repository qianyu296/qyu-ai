import asyncio
import json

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
        "AI_GATEWAY_MCP_AGENT_ENABLED",
        "AI_GATEWAY_MCP_CONFIG_PATH",
        "AI_GATEWAY_MAX_TOOL_ROUNDS",
        "AI_GATEWAY_ASYNC_TASK_MAX_TOOL_ROUNDS",
        "AI_GATEWAY_ASYNC_TASK_POLL_INTERVAL_SECONDS",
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


def test_settings_load_async_task_polling_options(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_GATEWAY_ASYNC_TASK_MAX_TOOL_ROUNDS", "50")
    monkeypatch.setenv("AI_GATEWAY_ASYNC_TASK_POLL_INTERVAL_SECONDS", "5")
    get_settings.cache_clear()

    settings = get_settings()

    assert settings.async_task_max_tool_rounds == 50
    assert settings.async_task_poll_interval_seconds == 5


def test_langchain_mcp_agent_includes_java_forwarded_files_in_message_context() -> None:
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    agent = LangChainMcpAgent(get_settings())
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "把这张图改成真人风"}],
            "files": [
                {
                    "id": "file-1",
                    "filename": "input.png",
                    "content_type": "image/png",
                    "url": "https://aiimage.example.com/uploads/input.png",
                    "data_url": "data:image/png;base64,abc",
                }
            ],
        }
    )

    messages = agent._messages(request, [])
    context = "\n".join(str(getattr(message, "content", "")) for message in messages[:-1])

    assert "Java 已随本次请求转发附件" in context
    assert "input.png" in context
    assert "已内联图片数据" in context
    assert "https://aiimage.example.com/uploads/input.png" not in context
    assert "data:image/png;base64,abc" not in context

    human_message = messages[-1]
    assert getattr(human_message, "content") == [
        {"type": "text", "text": "把这张图改成真人风"},
        {"type": "image_url", "image_url": {"url": "data:image/png;base64,abc"}},
    ]


def test_mcp_agent_rewrites_attachment_image_urls_to_inline_images() -> None:
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    class FakeTool:
        name = "remote_mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] 编辑图片"

    agent = LangChainMcpAgent(get_settings())
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "把这张图改成动漫风"}],
            "files": [
                {
                    "id": "file-1",
                    "filename": "input.png",
                    "content_type": "image/png",
                    "url": "https://aiimage-1326440585.cos.accelerate.myqcloud.com/uploads/input.png",
                    "data_url": "data:image/png;base64,abc",
                }
            ],
        }
    )

    arguments = agent._tool_arguments(
        request,
        FakeTool(),
        "remote_mcp_edit_image",
        {
            "prompt": "动漫风",
            "image_urls": ["https://aiimage-1326440585.cos.accelerate.myqcloud.com/uploads/input.png"],
        },
    )

    assert "image_urls" not in arguments
    assert arguments["images"] == [
        {
            "data": "abc",
            "filename": "input.png",
            "mime_type": "image/png",
        }
    ]


def test_openai_compatible_client_adds_image_files_to_last_user_message() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "识别这张图"}],
            "files": [{"id": "file-1", "data_url": "data:image/png;base64,abc"}],
        }
    )

    payload = OpenAiCompatibleClient(Settings())._payload(request, stream=False)

    content = payload["messages"][-1]["content"]
    assert content == [
        {"type": "text", "text": "识别这张图"},
        {"type": "image_url", "image_url": {"url": "data:image/png;base64,abc"}},
    ]
    assert "files" not in payload


def test_openai_compatible_client_adds_image_files_to_responses_input() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "endpoint": "responses",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "识别这张图"}],
            "files": [{"id": "file-1", "data_url": "data:image/png;base64,abc"}],
        }
    )

    payload = OpenAiCompatibleClient(Settings())._payload(request, stream=False)

    assert payload["input"][-1]["content"] == [
        {"type": "input_text", "text": "识别这张图"},
        {"type": "input_image", "image_url": "data:image/png;base64,abc"},
    ]


def test_mcp_image_start_event_redacts_inline_images() -> None:
    from app.services.mcp_agent import LangChainMcpAgent

    event = LangChainMcpAgent(get_settings())._mcp_image_start_event(
        "remote_mcp_edit_image",
        {
            "prompt": "动漫风",
            "images": [{"data": "a" * 2048, "filename": "input.png", "mime_type": "image/png"}],
        },
    )

    assert event["arguments"]["images"] == [
        {
            "type": "inline_image",
            "filename": "input.png",
            "mime_type": "image/png",
        }
    ]
    assert "a" * 128 not in json.dumps(event)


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


def test_langchain_mcp_agent_gives_model_tool_context(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.services import mcp_agent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"
        mcp_name = "echo"
        description = "[test] Echo input"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {}},
                },
            }

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def ainvoke(self, messages):
            context = "\n".join(str(getattr(message, "content", "")) for message in messages)
            assert "当前已加载的 MCP 工具清单" in context
            assert "test_echo" in context
            assert "[test] Echo input" in context
            return AIMessage(content="当前可用工具包括 test_echo。")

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
            "messages": [{"role": "user", "content": "列出当前 MCP 工具列表"}],
            "stream": False,
        },
    )

    payload = response.json()
    content = payload["choices"][0]["message"]["content"]
    assert response.status_code == 200
    assert "当前可用工具包括 test_echo" in content
    assert "test_echo" in content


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


def test_langchain_mcp_agent_stream_gives_model_tool_context(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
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

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {}},
                },
            }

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
            context = "\n".join(str(getattr(message, "content", "")) for message in messages)
            assert "当前已加载的 MCP 工具清单" in context
            assert "test_echo" in context
            yield AIMessageChunk(content="当前可用工具包括 test_echo。")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            assert tools[0]["function"]["name"] == "test_echo"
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
            "messages": [{"role": "user", "content": "有哪些可用工具"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(settings).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert "当前可用工具包括 test_echo" in body
    assert "test_echo" in body
    assert "data: [DONE]" in body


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


def test_langchain_mcp_agent_preserves_task_id_when_tool_rounds_exhaust(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_image"
        mcp_name = "image"
        description = "[test] Generate image"
        input_schema = {"type": "object", "properties": {}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return '{"id":"task-123","status":"running"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def ainvoke(self, messages):
            return AIMessage(
                content="",
                tool_calls=[{"name": "test_image", "args": {}, "id": "call_1"}],
            )

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=1,
            )
        ).complete_chat(request)
    )

    content = response["choices"][0]["message"]["content"]
    assert "工具调用轮次过多" in content
    assert "task-123" in content
    assert "running" in content


def test_langchain_mcp_agent_uses_async_task_round_budget(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_image"
        mcp_name = "image"
        description = "[test] Generate image"
        input_schema = {"type": "object", "properties": {}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return '{"id":"task-extended","status":"running"}'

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
            if self.calls < 3:
                return AIMessage(
                    content="",
                    tool_calls=[{"name": "test_image", "args": {}, "id": f"call_{self.calls}"}],
                )
            return AIMessage(content="done after async polling")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)
    sleep_calls = []

    async def fake_sleep(interval):
        sleep_calls.append(interval)

    monkeypatch.setattr(mcp_agent.asyncio, "sleep", fake_sleep)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=3,
                async_task_poll_interval_seconds=5,
            )
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "done after async polling"
    assert sleep_calls == [5.0, 5.0]


def test_langchain_mcp_agent_stream_preserves_task_id_when_tool_rounds_exhaust(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_image"
        mcp_name = "image"
        description = "[test] Generate image"
        input_schema = {"type": "object", "properties": {}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return '{"id":"task-789","status":"running"}'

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
            yield AIMessageChunk(
                content="",
                tool_call_chunks=[{"name": "test_image", "args": "{}", "id": "call_1", "index": 0}],
            )

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
                Settings(
                    engine="langchain",
                    mcp_agent_enabled=True,
                    mcp_config_path=str(config_path),
                    max_tool_rounds=1,
                    async_task_max_tool_rounds=1,
                )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert "工具调用轮次过多" in body
    assert "task-789" in body
    assert "running" in body
    assert "data: [DONE]" in body


def test_langchain_mcp_agent_stream_emits_mcp_image_events(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] 提交文生图任务"
        input_schema = {"type": "object", "properties": {"prompt": {"type": "string"}}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return '{"id":"task-image-1","status":"running"}'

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
            yield AIMessageChunk(
                content="",
                tool_call_chunks=[
                    {"name": "remote_mcp_generate_image", "args": '{"prompt":"test"}', "id": "call_1", "index": 0}
                ],
            )

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=1,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert '"type": "mcp_tool_start"' in body
    assert '"type": "mcp_tool_result"' in body
    assert '"category": "image"' in body
    assert '"status": "pending"' in body
    assert '"poll_count": 0' in body
    assert "task-image-1" in body


def test_langchain_mcp_agent_stream_stops_after_plain_response(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = []

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        def __init__(self):
            self.calls = 0

        async def astream(self, messages):
            self.calls += 1
            yield AIMessageChunk(content="你好！有什么我可以帮你的吗？")

    fake_model = FakeBoundModel()

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return fake_model

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "你好"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=8,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert fake_model.calls == 1
    assert body.count("你好！有什么我可以帮你的吗？") == 1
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


def test_mcp_image_result_without_image_reference_stays_pending() -> None:
    from app.core.config import Settings
    from app.services.mcp_agent import LangChainMcpAgent

    event = LangChainMcpAgent(Settings())._mcp_image_result_event(
        "remote_mcp_edit_image",
        '{"job":{"uuid":"edit-123"},"message":"submitted"}',
        0,
    )

    assert event["status"] == "pending"
    assert event["completed"] is False
    assert event["poll_count"] == 0


def test_mcp_image_result_marks_tool_error_as_failed() -> None:
    from app.core.config import Settings
    from app.services.mcp_agent import LangChainMcpAgent

    event = LangChainMcpAgent(Settings())._mcp_image_result_event(
        "remote_mcp_edit_image",
        'MCP tool returned an error:\n{"error": "image asset url is not allowed"}',
        0,
    )

    assert event["status"] == "error"
    assert event["completed"] is False
    assert event["failed"] is True
    assert event["clear_card"] is True
    assert event["error_message"] == "image asset url is not allowed"
    assert event["message"] == "image asset url is not allowed"


def test_completed_image_task_message_omits_thumbnail_urls() -> None:
    from app.core.config import Settings
    from app.services.mcp_agent import LangChainMcpAgent

    state_payload = """
    {
      "items": [
        {
          "id": "mcp-generate-1",
          "status": "success",
          "data": [
            {
              "url": "http://43.131.240.216:1456/images/2026/05/30/original.png",
              "thumbnail_url": "http://43.131.240.216:1456/image-thumbnails/2026/05/30/thumb.png"
            }
          ]
        }
      ]
    }
    """

    agent = LangChainMcpAgent(Settings())
    states = []
    agent._remember_tool_result_state(states, "remote_mcp_get_image_tasks", state_payload)

    message = agent._completed_async_task_message(states)

    assert "http://43.131.240.216:1456/images/2026/05/30/original.png" in message
    assert "image-thumbnails" not in message
    assert "thumb.png" not in message


def test_mcp_connection_close_taskgroup_error_is_suppressed(tmp_path) -> None:
    from app.services.mcp_agent import McpConnectionManager

    class FakeExitStack:
        async def aclose(self):
            raise ExceptionGroup("unhandled errors in a TaskGroup", [RuntimeError("transport closed")])

    manager = McpConnectionManager(tmp_path / "mcp_config.json")
    manager.exit_stack = FakeExitStack()

    asyncio.run(manager.__aexit__(None, None, None))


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


def test_openai_compatible_client_strips_java_internal_metadata() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "messages": [{"role": "user", "content": "把图片转成动漫风"}],
            "files": [{"id": "file-1", "data_url": "data:image/png;base64," + ("a" * 2048)}],
            "user_message": {"id": "message-1", "content": "把图片转成动漫风"},
            "model_item": {"id": "real-model"},
            "background_tasks": {"title_generation": True},
        }
    )

    payload = OpenAiCompatibleClient(Settings())._payload(request, stream=True)

    assert payload["messages"] == [
        {
            "role": "user",
            "content": [
                {"type": "text", "text": "把图片转成动漫风"},
                {"type": "image_url", "image_url": {"url": "data:image/png;base64," + ("a" * 2048)}},
            ],
        }
    ]
    assert "files" not in payload
    assert "user_message" not in payload
    assert "model_item" not in payload
    assert "background_tasks" not in payload
    assert "data:image/png;base64" in json.dumps(payload)


def test_langchain_chat_client_strips_message_extra_fields() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.langchain_chat_client import LangChainChatClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "messages": [
                {
                    "role": "user",
                    "content": "你好",
                    "files": [{"id": "file-1", "data_url": "data:image/png;base64,abc"}],
                    "timestamp": 123,
                }
            ],
        }
    )

    messages = LangChainChatClient(Settings())._messages(request)

    assert messages == [{"role": "user", "content": "你好"}]


def test_langchain_chat_client_adds_image_files_to_last_user_message() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.langchain_chat_client import LangChainChatClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "messages": [{"role": "user", "content": "识别图片"}],
            "files": [{"id": "file-1", "data_url": "data:image/png;base64,abc"}],
        }
    )

    messages = LangChainChatClient(Settings())._messages(request)

    assert messages[-1]["content"] == [
        {"type": "text", "text": "识别图片"},
        {"type": "image_url", "image_url": {"url": "data:image/png;base64,abc"}},
    ]


def test_openai_compatible_client_uses_responses_endpoint() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    settings = Settings()
    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "hello"}],
            "max_tokens": 64,
        }
    )
    client = OpenAiCompatibleClient(settings)

    payload = client._payload(request, stream=False)

    assert client._v1_url(request, "/responses") == "https://vendor.example.com/v1/responses"
    assert payload["input"] == [{"role": "user", "content": "hello"}]
    assert payload["max_output_tokens"] == 64
    assert "messages" not in payload
    assert "endpoint" not in payload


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


def test_openai_compatible_stream_uses_configured_timeout(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import openai_compatible_client
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    captured = {}

    class FakeAsyncClient:
        def __init__(self, timeout):
            captured["timeout"] = timeout

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

        def stream(self, *args, **kwargs):
            raise openai_compatible_client.httpx.ReadTimeout("read timed out")

    monkeypatch.setattr(openai_compatible_client.httpx, "AsyncClient", FakeAsyncClient)
    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "messages": [{"role": "user", "content": "hello"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in OpenAiCompatibleClient(Settings(request_timeout_seconds=3.5)).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert captured["timeout"] == 3.5
    assert "model_gateway_timeout" in body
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


def test_responses_mcp_agent_calls_mcp_tool(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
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

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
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

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        if len(calls) == 1:
            return {
                "id": "resp_1",
                "model": "real-model",
                "output": [
                    {
                        "type": "function_call",
                        "call_id": "call_1",
                        "name": "test_echo",
                        "arguments": '{"text":"hello"}',
                    }
                ],
            }
        assert any(item.get("type") == "function_call_output" and item.get("output") == "echo:hello" for item in input_items)
        return {
            "id": "resp_2",
            "model": "real-model",
            "output_text": "done",
            "output": [{"type": "message", "content": [{"type": "output_text", "text": "done"}]}],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "call tool"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(Settings(engine="langchain", mcp_agent_enabled=True, mcp_config_path=str(config_path))).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "done"
    assert len(calls) == 2


def test_responses_mcp_agent_gives_model_tool_context(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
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

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": {"type": "object", "properties": {}},
            }

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        context = "\n".join(str(item.get("content", "")) for item in input_items if isinstance(item, dict))
        assert "当前已加载的 MCP 工具清单" in context
        assert "test_echo" in context
        return {
            "id": "resp_1",
            "model": "real-model",
            "output_text": "当前可用工具包括 test_echo。",
            "output": [{"type": "message", "content": [{"type": "output_text", "text": "当前可用工具包括 test_echo。"}]}],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "查询 MCP 工具列表"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(Settings(engine="langchain", mcp_agent_enabled=True, mcp_config_path=str(config_path))).complete_chat(request)
    )

    content = response["choices"][0]["message"]["content"]
    assert "当前可用工具包括 test_echo" in content
    assert "test_echo" in content
    assert len(calls) == 1


def test_responses_mcp_agent_preserves_task_id_when_tool_rounds_exhaust(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_image"
        mcp_name = "image"
        description = "[test] Generate image"
        input_schema = {"type": "object", "properties": {}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            return '{"task_id":"task-456","status":"pending"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    async def fake_post_responses(self, request, input_items, tools):
        return {
            "id": "resp_1",
            "model": "real-model",
            "output": [
                {
                    "type": "function_call",
                    "call_id": "call_1",
                    "name": "test_image",
                    "arguments": "{}",
                }
            ],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "生成图片"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=1,
            )
        ).complete_chat(request)
    )

    content = response["choices"][0]["message"]["content"]
    assert "工具调用轮次过多" in content
    assert "task-456" in content
    assert "pending" in content


def test_responses_mcp_agent_stream_emits_mcp_image_events(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    class FakeTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] 提交文生图任务"
        input_schema = {"type": "object", "properties": {"prompt": {"type": "string"}}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            return '{"id":"mcp-generate-test","status":"running","model":"gpt-image-2"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    async def fake_post_responses(self, request, input_items, tools):
        return {
            "id": "resp_1",
            "model": "real-model",
            "output": [
                {
                    "type": "function_call",
                    "call_id": "call_1",
                    "name": "remote_mcp_generate_image",
                    "arguments": '{"prompt":"test image"}',
                }
            ],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "生成图片"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=1,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert '"type": "mcp_tool_start"' in body
    assert '"type": "mcp_tool_result"' in body
    assert '"category": "image"' in body
    assert '"status": "pending"' in body
    assert '"poll_count": 0' in body
    assert "mcp-generate-test" in body
    assert "data: [DONE]" in body


def test_responses_mcp_agent_stream_continues_polling_when_model_asks_user(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    class GenerateTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] 提交文生图任务"
        input_schema = {"type": "object", "properties": {"prompt": {"type": "string"}}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            return '{"id":"mcp-generate-auto","status":"running"}'

    class QueryTool:
        name = "remote_mcp_query_image_task"
        mcp_name = "query_image_task"
        description = "[remote_mcp] 查询图像任务状态"
        input_schema = {"type": "object", "properties": {"task_id": {"type": "string"}}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            assert arguments["task_id"] == "mcp-generate-auto"
            return '{"id":"mcp-generate-auto","status":"succeeded","url":"https://example.com/image.png"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [GenerateTool(), QueryTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        if len(calls) == 1:
            return {
                "id": "resp_1",
                "model": "real-model",
                "output": [
                    {
                        "type": "function_call",
                        "call_id": "call_1",
                        "name": "remote_mcp_generate_image",
                        "arguments": '{"prompt":"test image"}',
                    }
                ],
            }
        if len(calls) == 2:
            return {
                "id": "resp_2",
                "model": "real-model",
                "output_text": "图片生成任务已提交。需要我帮您查询任务状态吗？",
                "output": [
                    {
                        "type": "message",
                        "content": [
                            {
                                "type": "output_text",
                                "text": "图片生成任务已提交。需要我帮您查询任务状态吗？",
                            }
                        ],
                    }
                ],
            }
        if len(calls) == 3:
            context = "\n".join(str(item.get("content", "")) for item in input_items if isinstance(item, dict))
            assert "不要询问用户是否查询状态" in context
            return {
                "id": "resp_3",
                "model": "real-model",
                "output": [
                    {
                        "type": "function_call",
                        "call_id": "call_2",
                        "name": "remote_mcp_query_image_task",
                        "arguments": '{"task_id":"mcp-generate-auto"}',
                    }
                ],
            }
        return {
            "id": "resp_4",
            "model": "real-model",
            "output_text": "图片已生成：https://example.com/image.png",
            "output": [{"type": "message", "content": [{"type": "output_text", "text": "图片已生成：https://example.com/image.png"}]}],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)
    sleep_calls = []

    async def fake_sleep(interval):
        sleep_calls.append(interval)

    monkeypatch.setattr(mcp_agent.asyncio, "sleep", fake_sleep)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "生成图片"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=4,
                async_task_poll_interval_seconds=5,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert "需要我帮您查询任务状态吗" not in body
    assert "remote_mcp_query_image_task" in body
    assert "https://example.com/image.png" in body
    assert sleep_calls == [5.0, 5.0]


def test_responses_mcp_agent_stream_stops_after_completed_image_result(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    class QueryTool:
        name = "remote_mcp_query_image_task"
        mcp_name = "query_image_task"
        description = "[remote_mcp] 查询图像任务状态"
        input_schema = {"type": "object", "properties": {"task_id": {"type": "string"}}}
        call_count = 0

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            self.call_count += 1
            return '{"id":"mcp-generate-done","status":"succeeded","url":"https://example.com/done.png"}'

    query_tool = QueryTool()

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [query_tool]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        return {
            "id": f"resp_{len(calls)}",
            "model": "real-model",
            "output": [
                {
                    "type": "function_call",
                    "call_id": f"call_{len(calls)}",
                    "name": "remote_mcp_query_image_task",
                    "arguments": '{"task_id":"mcp-generate-done"}',
                }
            ],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "查询图片任务"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=4,
                async_task_max_tool_rounds=4,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert query_tool.call_count == 1
    assert len(calls) == 1
    assert body.count("https://example.com/done.png") == 2
    assert "data: [DONE]" in body
