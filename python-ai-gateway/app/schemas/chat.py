from typing import Any

from pydantic import BaseModel, ConfigDict, Field


class ChatMessage(BaseModel):
    """A permissive OpenAI-style message.

    Content is intentionally typed as Any so the gateway can later accept
    multimodal and tool messages without changing the external schema. The
    first stage only routes plain text in Java.
    """

    role: str
    content: Any = None

    model_config = ConfigDict(extra="allow")


class ChatCompletionRequest(BaseModel):
    """OpenAI-compatible chat completion request subset."""

    model: str
    messages: list[ChatMessage] = Field(default_factory=list)
    stream: bool = False

    model_config = ConfigDict(extra="allow")
