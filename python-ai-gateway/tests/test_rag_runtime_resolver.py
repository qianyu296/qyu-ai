from app.schemas.rag import RagRuntimeConfig
from app.services.rag_runtime_resolver import RagRuntimeResolver


def test_resolve_manual_openai_runtime() -> None:
    runtime = RagRuntimeConfig.model_validate(
        {
            "enabled": True,
            "embeddingEngine": "openai",
            "embeddingModel": "BAAI/bge-m3",
            "openaiConfig": {
                "baseUrl": "https://api.siliconflow.cn/v1",
                "apiKey": "sk-manual",
            },
        }
    )

    resolved = RagRuntimeResolver().resolve(runtime)

    assert resolved.source_type == "manual"
    assert resolved.base_url == "https://api.siliconflow.cn/v1"
    assert resolved.api_key == "sk-manual"
    assert resolved.model_name == "BAAI/bge-m3"


def test_resolve_gateway_default_upstream_runtime() -> None:
    runtime = RagRuntimeConfig.model_validate(
        {
            "enabled": True,
            "embeddingEngine": "openai",
            "embeddingModel": "text-embedding-3-small",
            "openaiConfig": {},
            "gatewayOpenaiConfig": {
                "OPENAI_DEFAULT_UPSTREAM_ID": "upstream_default",
                "OPENAI_UPSTREAMS": [
                    {
                        "id": "upstream_default",
                        "name": "Default Upstream",
                        "baseUrl": "https://api.example.com/v1",
                        "apiKey": "sk-default",
                        "enabled": True,
                    }
                ],
            },
        }
    )

    resolved = RagRuntimeResolver().resolve(runtime)

    assert resolved.source_type == "default_upstream"
    assert resolved.upstream_id == "upstream_default"
    assert resolved.upstream_name == "Default Upstream"
    assert resolved.base_url == "https://api.example.com/v1"
    assert resolved.api_key == "sk-default"
