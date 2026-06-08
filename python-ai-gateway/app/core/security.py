from fastapi import Header, HTTPException

from app.core.config import get_settings


async def require_internal_token(authorization: str | None = Header(default=None)) -> None:
    """Validate Java-to-Python service token when one is configured.

    Local development can leave `AI_GATEWAY_INTERNAL_TOKEN` empty. Production
    deployments should set it and keep the FastAPI service off the public
    internet as described in the migration plan.
    """

    expected = get_settings().internal_token
    if not expected:
        return

    actual = authorization or ""
    prefix = "Bearer "
    token = actual[len(prefix) :] if actual.startswith(prefix) else actual
    if token != expected:
        raise HTTPException(
            status_code=401,
            detail={
                "error": {
                    "message": "内部服务 token 无效",
                    "type": "authentication_error",
                    "code": "invalid_internal_token",
                }
            },
        )
