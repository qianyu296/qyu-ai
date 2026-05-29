const PENDING_INITIAL_MESSAGE_PREFIX = 'qyu.ai.pendingInitialMessage.'

export function setPendingInitialMessage(chatId: string, content: string) {
  sessionStorage.setItem(`${PENDING_INITIAL_MESSAGE_PREFIX}${chatId}`, content)
}

export function takePendingInitialMessage(chatId: string) {
  const key = `${PENDING_INITIAL_MESSAGE_PREFIX}${chatId}`
  const content = sessionStorage.getItem(key)
  sessionStorage.removeItem(key)
  return content
}
