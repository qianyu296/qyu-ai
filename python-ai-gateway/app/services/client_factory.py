from app.core.config import Settings
from app.services.openai_compatible_client import OpenAiCompatibleClient


def create_chat_client(settings: Settings):
    """Build the configured chat client.

    LangChain is imported lazily so the default httpx engine remains lightweight
    and can still run in minimal local environments.
    """

    if settings.engine == "langchain":
        from app.services.langchain_chat_client import LangChainChatClient

        return LangChainChatClient(settings)
    return OpenAiCompatibleClient(settings)
