from typing import Any

from pydantic import BaseModel, ConfigDict, Field


class RagRuntimeConfig(BaseModel):
    """Runtime config passed by Java to Python RAG services."""

    provider: str = "qdrant"
    enabled: bool = True
    chunk_size: int = Field(default=800, alias="chunkSize")
    chunk_overlap: int = Field(default=120, alias="chunkOverlap")
    top_k: int = Field(default=4, alias="topK")
    candidate_pool_size: int = Field(default=30, alias="candidatePoolSize")
    score_threshold: float = Field(default=0.0, alias="scoreThreshold")
    collection_name: str = Field(default="rag_document_chunk", alias="collectionName")
    embedding_engine: str = Field(default="openai", alias="embeddingEngine")
    embedding_model: str = Field(default="text-embedding-3-small", alias="embeddingModel")
    openai_config: dict[str, Any] = Field(default_factory=dict, alias="openaiConfig")
    gateway_openai_config: dict[str, Any] = Field(default_factory=dict, alias="gatewayOpenaiConfig")
    qdrant_url: str = Field(default="", alias="qdrantUrl")
    qdrant_api_key: str = Field(default="", alias="qdrantApiKey")
    reranking_provider: str = Field(default="deterministic", alias="rerankingProvider")
    reranking_model: str = Field(default="", alias="rerankingModel")
    reranking_base_url: str = Field(default="", alias="rerankingBaseUrl")
    reranking_api_key: str = Field(default="", alias="rerankingApiKey")

    model_config = ConfigDict(populate_by_name=True)


class RagIndexFileRequest(BaseModel):
    """Internal request for chunking, embedding, and indexing one file."""

    user_id: str | None = Field(default=None, alias="userId")
    knowledge_id: str = Field(alias="knowledgeId")
    file_id: str = Field(alias="fileId")
    filename: str = ""
    content_type: str = Field(default="", alias="contentType")
    extracted_text: str = Field(default="", alias="extractedText")
    metadata: dict[str, Any] = Field(default_factory=dict)
    runtime: RagRuntimeConfig

    model_config = ConfigDict(populate_by_name=True)


class RagDeleteFileRequest(BaseModel):
    """Internal request for deleting one file's vectors from Qdrant."""

    user_id: str | None = Field(default=None, alias="userId")
    knowledge_id: str = Field(alias="knowledgeId")
    file_id: str = Field(alias="fileId")
    runtime: RagRuntimeConfig

    model_config = ConfigDict(populate_by_name=True)


class RagQueryRequest(BaseModel):
    """Internal request for basic vector retrieval without rerank."""

    user_id: str | None = Field(default=None, alias="userId")
    query: str
    knowledge_ids: list[str] = Field(default_factory=list, alias="knowledgeIds")
    file_ids: list[str] = Field(default_factory=list, alias="fileIds")
    top_k: int = Field(default=4, alias="topK")
    score_threshold: float = Field(default=0.0, alias="scoreThreshold")
    runtime: RagRuntimeConfig

    model_config = ConfigDict(populate_by_name=True)


class RagEmbeddingTestRequest(BaseModel):
    """Internal request for testing embedding connectivity through Python."""

    user_id: str | None = Field(default=None, alias="userId")
    sample_text: str = Field(default="", alias="sampleText")
    runtime: RagRuntimeConfig

    model_config = ConfigDict(populate_by_name=True)
