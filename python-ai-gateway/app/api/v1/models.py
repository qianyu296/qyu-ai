from fastapi import APIRouter, Depends

from app.core.config import get_settings
from app.core.security import require_internal_token
from app.services.client_factory import create_chat_client

router = APIRouter(dependencies=[Depends(require_internal_token)])


@router.get("/models")
async def list_models() -> dict:
    """Expose an OpenAI-compatible model list for Java and local checks."""
    client = create_chat_client(get_settings())
    return await client.list_models()
