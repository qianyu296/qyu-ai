from fastapi import APIRouter, Depends

from app.core.config import get_settings
from app.core.security import require_internal_token
from app.services.openai_compatible_client import OpenAiCompatibleClient

router = APIRouter(dependencies=[Depends(require_internal_token)])


@router.get("/models")
async def list_models() -> dict:
    """Expose an OpenAI-compatible model list for Java and local checks."""
    client = OpenAiCompatibleClient(get_settings())
    return await client.list_models()
