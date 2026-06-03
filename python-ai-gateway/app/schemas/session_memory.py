from typing import Any

from pydantic import BaseModel, ConfigDict, Field

from app.schemas.rag import RagRuntimeConfig


class SessionMemoryIndexItem(BaseModel):
    """One authoritative chat message to be indexed for semantic recall."""

    message_id: str = Field(alias="messageId")
    role: str
    content: str
    message_ts: int | None = Field(default=None, alias="messageTs")
    content_hash: str = Field(default="", alias="contentHash")
    embedding_ref: str = Field(default="", alias="embeddingRef")
    metadata: dict[str, Any] = Field(default_factory=dict)

    model_config = ConfigDict(populate_by_name=True)


class SessionMemoryIndexRequest(BaseModel):
    """Internal request for indexing older chat messages into session memory."""

    user_id: str = Field(alias="userId")
    chat_id: str = Field(alias="chatId")
    messages: list[SessionMemoryIndexItem] = Field(default_factory=list)
    runtime: RagRuntimeConfig

    model_config = ConfigDict(populate_by_name=True)


class SessionMemoryQueryRequest(BaseModel):
    """Internal request for querying semantically related earlier chat turns."""

    user_id: str = Field(alias="userId")
    chat_id: str = Field(alias="chatId")
    query: str
    top_k: int = Field(default=6, alias="topK")
    score_threshold: float = Field(default=0.0, alias="scoreThreshold")
    excluded_message_ids: list[str] = Field(default_factory=list, alias="excludedMessageIds")
    runtime: RagRuntimeConfig

    model_config = ConfigDict(populate_by_name=True)


class SessionMemoryPurgeRequest(BaseModel):
    """Internal request for purging one chat's rebuildable session memory."""

    user_id: str = Field(alias="userId")
    chat_id: str = Field(alias="chatId")
    runtime: RagRuntimeConfig

    model_config = ConfigDict(populate_by_name=True)
