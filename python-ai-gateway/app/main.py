from fastapi import FastAPI

from app.api.internal.context import router as internal_context_router
from app.api.internal.rag import router as internal_rag_router
from app.api.internal.session_memory import router as internal_session_memory_router
from app.api.v1.chat_completions import router as chat_completions_router
from app.api.v1.models import router as models_router

app = FastAPI(title="Python AI Gateway", version="0.1.0")


@app.get("/health")
async def health() -> dict[str, str]:
    """Return a small probe payload for Java startup checks and local debugging."""
    return {"status": "ok", "service": "python-ai-gateway"}


app.include_router(models_router, prefix="/v1")
app.include_router(chat_completions_router, prefix="/v1")
app.include_router(internal_context_router, prefix="/internal")
app.include_router(internal_rag_router, prefix="/internal")
app.include_router(internal_session_memory_router, prefix="/internal")
