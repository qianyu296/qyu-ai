import type { StreamDelta } from '@/types'
import { ref } from 'vue'

interface StreamCallbacks {
  onDelta: (delta: StreamDelta, raw: string) => void
  onDone: () => void
  onError: (error: Error) => void
  onStreamEvent?: (streamId: string, streamSeq: number, delta: StreamDelta) => void
  onRouteSwitch?: (delta: StreamDelta) => void
}

function getStreamErrorMessage(delta: StreamDelta) {
  if (!delta.error) {
    return ''
  }
  if (typeof delta.error === 'string') {
    return delta.error
  }
  return delta.error.message || delta.error.code || delta.error.type || '模型流式响应失败'
}

export function useSSE() {
  const isStreaming = ref(false)

  let reader: ReadableStreamDefaultReader<Uint8Array> | null = null
  let stoppedManually = false

  async function startStream(response: Response, callbacks: StreamCallbacks) {
    stopStream()

    if (!response.body) {
      callbacks.onError(new Error('Response body is null'))
      return
    }

    isStreaming.value = true
    stoppedManually = false
    reader = response.body.getReader()

    const decoder = new TextDecoder()
    let buffer = ''
    let hasCompleted = false

    try {
      while (true) {
        const { done, value } = await reader.read()

        if (done) {
          if (!stoppedManually && !hasCompleted) {
            callbacks.onError(new Error('连接中断，未收到完成标记'))
          }
          break
        }

        buffer += decoder.decode(value, { stream: true })
        const events = buffer.split(/\r?\n\r?\n/)
        buffer = events.pop() ?? ''

        for (const event of events) {
          const dataLines = event
            .split(/\r?\n/)
            .filter((line) => line.startsWith('data:'))
            .map((line) => line.slice(5).trimStart())

          if (!dataLines.length) {
            continue
          }

          const raw = dataLines.join('\n').trim()
          if (!raw) {
            continue
          }

          if (raw === '[DONE]') {
            hasCompleted = true
            callbacks.onDone()
            return
          }

          try {
            const parsed = JSON.parse(raw) as StreamDelta
            const streamId = typeof parsed.stream_id === 'string' ? parsed.stream_id : ''
            const streamSeq = typeof parsed.stream_seq === 'number' ? parsed.stream_seq : -1
            if (streamId && streamSeq >= 0) {
              callbacks.onStreamEvent?.(streamId, streamSeq, parsed)
            }
            if (parsed.type === 'stream_route_switch') {
              callbacks.onRouteSwitch?.(parsed)
            }
            const streamErrorMessage = getStreamErrorMessage(parsed)
            if (streamErrorMessage) {
              hasCompleted = true
              callbacks.onError(new Error(streamErrorMessage))
              return
            }
            callbacks.onDelta(parsed, raw)
          } catch {
            continue
          }
        }

        if (stoppedManually) {
          break
        }
      }
    } catch (error) {
      if (stoppedManually) {
        return
      }

      callbacks.onError(error instanceof Error ? error : new Error('Stream parsing failed'))
    } finally {
      try {
        reader?.releaseLock()
      } catch {
        // ignore
      }

      reader = null
      isStreaming.value = false
      stoppedManually = false
    }
  }

  function stopStream() {
    stoppedManually = true
    const currentReader = reader
    reader = null
    isStreaming.value = false
    void currentReader?.cancel().catch(() => undefined)
  }

  return {
    isStreaming,
    startStream,
    stopStream,
  }
}
