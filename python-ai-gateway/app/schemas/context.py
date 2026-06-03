from typing import Any

from pydantic import BaseModel, ConfigDict, Field


class ContextMessage(BaseModel):
    """Permissive message used by the internal context assembler."""

    role: str
    content: Any = None

    model_config = ConfigDict(extra="allow")


class ContextHistoryPage(BaseModel):
    """One Java-provided history window.

    Java remains the authority for permissions and persisted history. The
    gateway receives only a bounded page and may ask Java for another page in a
    later iteration.
    """

    direction: str = "before"
    anchor_message_id: str | None = Field(default=None, alias="anchorMessageId")
    limit: int = 80
    messages: list[dict[str, Any]] = Field(default_factory=list)
    has_more_before: bool = Field(default=False, alias="hasMoreBefore")
    has_more_after: bool = Field(default=False, alias="hasMoreAfter")

    model_config = ConfigDict(populate_by_name=True)


class ContextAssembleRequest(BaseModel):
    """Internal Java-to-Python context assembly request."""

    chat_id: str | None = Field(default=None, alias="chatId")
    user_id: str | None = Field(default=None, alias="userId")
    model: str
    context_window_tokens: int = Field(default=100000, alias="contextWindowTokens")
    reserved_output_tokens: int = Field(default=2048, alias="reservedOutputTokens")
    reserved_tool_tokens: int = Field(default=4096, alias="reservedToolTokens")
    reserved_rag_tokens: int = Field(default=4096, alias="reservedRagTokens")
    reserved_system_tokens: int = Field(default=1024, alias="reservedSystemTokens")
    compression_threshold_tokens: int | None = Field(default=None, alias="compressionThresholdTokens")
    compression_model: str | None = Field(default=None, alias="compressionModel")
    compression_base_url: str | None = Field(default=None, alias="compressionBaseUrl")
    compression_api_key: str | None = Field(default=None, alias="compressionApiKey")
    current_input: dict[str, Any] | None = Field(default=None, alias="currentInput")
    system_messages: list[ContextMessage] = Field(default_factory=list, alias="systemMessages")
    history_page: ContextHistoryPage = Field(default_factory=ContextHistoryPage, alias="historyPage")
    existing_memory: dict[str, Any] = Field(default_factory=dict, alias="existingMemory")
    semantic_memory: dict[str, Any] = Field(default_factory=dict, alias="semanticMemory")
    knowledge: dict[str, Any] = Field(default_factory=dict)
    files: list[Any] = Field(default_factory=list)

    model_config = ConfigDict(populate_by_name=True)
