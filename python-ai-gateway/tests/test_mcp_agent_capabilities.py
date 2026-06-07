import asyncio
from types import SimpleNamespace

from app.core.config import Settings
from app.services.mcp_agent import (
    MCP_IMAGE_EDIT_SUBMIT,
    MCP_IMAGE_GENERATION_QUERY,
    MCP_IMAGE_GENERATION_SUBMIT,
    LangChainMcpAgent,
    McpAgentTool,
    McpToolRegistry,
    ToolCapabilityResolver,
    ToolResultState,
    _is_image_generation_tool,
    _normalize_schema,
    _tool_result_state,
    _tool_generation_media_type,
)


def _agent_tool(
    name: str,
    capability: str = "",
    *,
    declared: bool = False,
    query_capability: str = "",
    auto_invoke: bool = True,
    requires: list[str] | None = None,
) -> McpAgentTool:
    return McpAgentTool(
        name=name,
        mcp_name=name.split("_", 1)[-1],
        description=name,
        input_schema={"type": "object", "properties": {}},
        session=None,
        capability=capability,
        query_capability=query_capability or capability,
        task_capability=capability,
        requires=requires or [],
        auto_invoke=auto_invoke,
        declared_capability=declared,
    )


def _agent() -> LangChainMcpAgent:
    return LangChainMcpAgent(Settings())


def test_declared_capability_wins_over_legacy_name_heuristic() -> None:
    resolver = ToolCapabilityResolver()
    discovered_tool = SimpleNamespace(name="generate_image", description="legacy name", inputSchema={})

    resolved = resolver.resolve(
        discovered_tool,
        "server_generate_image",
        {"name": "generate_image", "capability": MCP_IMAGE_EDIT_SUBMIT},
    )

    assert resolved.capability == MCP_IMAGE_EDIT_SUBMIT
    assert resolved.declared_capability is True


def test_undeclared_heuristic_tool_is_not_auto_exposed() -> None:
    agent = _agent()
    resolver = ToolCapabilityResolver()
    discovered_tool = SimpleNamespace(name="generate_image", description="legacy name", inputSchema={})
    resolved = resolver.resolve(discovered_tool, "server_generate_image", {})
    tool = _agent_tool("server_generate_image", resolved.capability, declared=resolved.declared_capability)

    assert resolved.capability == MCP_IMAGE_GENERATION_SUBMIT
    assert resolved.declared_capability is False
    assert agent._model_visible_tools(None, [tool]) == []


def test_pending_async_task_only_exposes_result_query_capability() -> None:
    agent = _agent()
    submit = _agent_tool(
        "server_generate_image",
        MCP_IMAGE_GENERATION_SUBMIT,
        declared=True,
        query_capability=MCP_IMAGE_GENERATION_QUERY,
    )
    query = _agent_tool("server_get_image_tasks", MCP_IMAGE_GENERATION_QUERY, declared=True)
    edit = _agent_tool("server_edit_image", MCP_IMAGE_EDIT_SUBMIT, declared=True)
    states = [
        ToolResultState(
            tool_name=submit.name,
            task_ids=["task_1"],
            statuses=["running"],
            urls=[],
            errors=[],
            capability=submit.capability,
            query_capability=submit.query_capability,
            task_capability=submit.task_capability,
            declared_capability=True,
        )
    ]

    visible = agent._round_tools(None, [submit, query, edit], None, states)

    assert [tool.name for tool in visible] == [query.name]


def test_pending_async_task_can_be_auto_queried_without_model_tool_call() -> None:
    agent = _agent()
    submit = _agent_tool(
        "server_generate_image",
        MCP_IMAGE_GENERATION_SUBMIT,
        declared=True,
        query_capability=MCP_IMAGE_GENERATION_QUERY,
    )
    query = _agent_tool("server_get_image_tasks", MCP_IMAGE_GENERATION_QUERY, declared=True)
    calls = []

    async def fake_query(arguments):
        calls.append(arguments)
        return '{"items":[{"id":"task_1","status":"succeeded","url":"https://example.com/image.png"}]}'

    query.ainvoke = fake_query
    states = [
        ToolResultState(
            tool_name=submit.name,
            task_ids=["task_1"],
            statuses=["running"],
            urls=[],
            errors=[],
            capability=submit.capability,
            query_capability=submit.query_capability,
            task_capability=submit.task_capability,
            declared_capability=True,
            async_task=True,
        )
    ]

    result = asyncio.run(agent._auto_query_pending_async_task(None, [submit, query], states))

    assert result is not None
    assert result.tool.name == query.name
    assert calls == [{"task_ids": ["task_1"]}]
    assert agent._has_completed_async_task(states) is True


def test_web_search_result_urls_are_not_treated_as_completed_image_task() -> None:
    agent = _agent()
    search = _agent_tool("server_bailian_web_search", "web.search", declared=True)
    states: list[ToolResultState] = []

    agent._remember_tool_result_state(
        states,
        search,
        search.name,
        '{"id":"web_1","status":"completed","urls":["https://weather.example.com/zhangjiajie"]}',
    )

    assert states == []
    assert agent._has_completed_async_task(states) is False
    assert agent._completed_async_task_message(states) == "异步任务已完成。"


def test_audio_generation_tool_is_not_classified_as_image() -> None:
    tool = _agent_tool("server_generate_audio", "audio.generation.submit", declared=True)

    assert _is_image_generation_tool(tool, tool.name) is False
    assert _tool_generation_media_type(tool, tool.name) == "audio"


def test_video_generation_event_uses_video_category() -> None:
    event = _agent()._mcp_image_result_event(
        "server_generate_video",
        '{"id":"video-task-1","status":"running"}',
        1,
        media_type="video",
    )

    assert event["category"] == "video"
    assert event["media_type"] == "video"
    assert event["status"] == "pending"
    assert event["message"] == "视频任务仍在生成中"


def test_image_to_video_task_can_auto_query_video_status_tool() -> None:
    agent = _agent()
    submit = _agent_tool(
        "server_image_to_video_wan26_submit_task",
        "video.generation.submit",
        declared=True,
    )
    query = _agent_tool("server_query_video_task", "video.generation.query", declared=True)
    calls = []

    async def fake_query(arguments):
        calls.append(arguments)
        return '{"task_id":"video-task-1","status":"succeeded","url":"https://example.com/video.mp4"}'

    query.ainvoke = fake_query
    states = [
        ToolResultState(
            tool_name=submit.name,
            task_ids=["video-task-1"],
            statuses=["running"],
            urls=[],
            errors=[],
            capability=submit.capability,
            query_capability=agent._tool_query_capability(submit),
            task_capability=submit.task_capability,
            declared_capability=True,
            async_task=True,
            media_type="video",
        )
    ]

    result = asyncio.run(agent._auto_query_pending_async_task(None, [submit, query], states))

    assert result is not None
    assert result.tool.name == query.name
    assert calls == [{"task_id": "video-task-1"}]
    assert agent._has_completed_async_task(states) is True


def test_video_submit_with_source_image_url_stays_pending_and_auto_queries() -> None:
    agent = _agent()
    submit = _agent_tool(
        "server_image_to_video_wan26_submit_task",
        "video.generation.submit",
        declared=True,
    )
    query = _agent_tool("server_query_video_task", "video.generation.query", declared=True)
    calls = []
    states: list[ToolResultState] = []

    async def fake_query(arguments):
        calls.append(arguments)
        return '{"task_id":"video-task-1","status":"succeeded","video_url":"https://example.com/video.mp4"}'

    query.ainvoke = fake_query

    agent._remember_tool_result_state(
        states,
        submit,
        submit.name,
        '{"task_id":"video-task-1","status":"running","image_url":"https://example.com/input.png"}',
    )

    event = agent._mcp_image_result_event(
        submit.name,
        '{"task_id":"video-task-1","status":"running","image_url":"https://example.com/input.png"}',
        0,
        media_type="video",
    )
    assert agent._has_pending_async_task(states) is True

    result = asyncio.run(agent._auto_query_pending_async_task(None, [submit, query], states))

    assert event["status"] == "pending"
    assert event["completed"] is False
    assert agent._has_pending_async_task(states) is False
    assert result is not None
    assert result.tool.name == query.name
    assert calls == [{"task_id": "video-task-1"}]
    assert agent._has_completed_async_task(states) is True


def test_video_submit_state_prefers_task_id_over_request_id() -> None:
    state = _tool_result_state(
        "server_image_to_video_wan26_submit_task",
        '{"task_status":"PENDING","task_id":"video-task-1","request_id":"request-1"}',
    )

    assert state is not None
    assert state.task_ids == ["video-task-1"]
    assert state.statuses == ["PENDING"]


def test_pending_generation_blocks_duplicate_submit_tool_call() -> None:
    agent = _agent()
    first_submit = _agent_tool(
        "server_image_to_video_wan26_submit_task",
        "video.generation.submit",
        declared=True,
    )
    second_submit = _agent_tool(
        "server_text_to_video_submit_task",
        "video.generation.submit",
        declared=True,
    )
    query = _agent_tool("server_video_task_status", "", declared=True)
    query.input_schema = {"type": "object", "properties": {"task_id": {"type": "string"}}}
    states = [
        ToolResultState(
            tool_name=first_submit.name,
            task_ids=["video-task-1"],
            statuses=["PENDING"],
            urls=[],
            errors=[],
            capability=first_submit.capability,
            query_capability=agent._tool_query_capability(first_submit),
            task_capability=first_submit.task_capability,
            declared_capability=True,
            async_task=True,
            media_type="video",
        )
    ]

    assert agent._is_duplicate_pending_submit_call(second_submit, states) is True
    assert agent._is_duplicate_pending_submit_call(query, states) is False
    assert agent._auto_query_tool(None, [first_submit, second_submit, query], states[0]) == query


def test_pending_video_task_does_not_reexpose_submit_tool_when_query_is_name_based() -> None:
    agent = _agent()
    submit = _agent_tool(
        "server_image_to_video_wan26_submit_task",
        "video.generation.submit",
        declared=True,
    )
    query = _agent_tool("server_query_video_task", "", declared=True)
    states = [
        ToolResultState(
            tool_name=submit.name,
            task_ids=["video-task-1"],
            statuses=["running"],
            urls=[],
            errors=[],
            capability=submit.capability,
            query_capability=agent._tool_query_capability(submit),
            task_capability=submit.task_capability,
            declared_capability=True,
            async_task=True,
            media_type="video",
        )
    ]

    visible = agent._round_tools(None, [submit, query], None, states)

    assert [tool.name for tool in visible] == [query.name]


def test_tool_schema_type_aliases_are_normalized_for_function_calling() -> None:
    schema = _normalize_schema({
        "type": "object",
        "properties": {
            "fresh": {"type": "bool"},
            "count": {"type": "int"},
            "filters": {
                "type": "array",
                "items": {
                    "type": "object",
                    "properties": {
                        "enabled": {"type": "bool"},
                    },
                },
            },
        },
    })

    assert schema["properties"]["fresh"]["type"] == "boolean"
    assert schema["properties"]["count"]["type"] == "integer"
    assert schema["properties"]["filters"]["type"] == "array"
    assert schema["properties"]["filters"]["items"]["properties"]["enabled"]["type"] == "boolean"


def test_edit_tool_without_image_input_is_rejected_by_gateway() -> None:
    agent = _agent()
    tool = _agent_tool(
        "server_edit_image",
        MCP_IMAGE_EDIT_SUBMIT,
        declared=True,
        requires=["image_input"],
    )

    assert agent._has_edit_image_input({"prompt": "make it blue"}) is False
    assert agent._missing_required_image_input(tool, tool.name, {"prompt": "make it blue"}) is True
    assert "edit_image_input_missing" in agent._missing_edit_image_input_result()


def test_registry_keeps_same_mcp_tool_names_distinct_by_server_prefix() -> None:
    registry = McpToolRegistry()
    first = _agent_tool("alpha_echo", MCP_IMAGE_GENERATION_QUERY, declared=True)
    second = _agent_tool("beta_echo", MCP_IMAGE_GENERATION_QUERY, declared=True)

    registry.register(first)
    registry.register(second)

    assert registry.by_name("alpha_echo") is first
    assert registry.by_name("beta_echo") is second
    assert [tool.name for tool in registry.all()] == ["alpha_echo", "beta_echo"]
