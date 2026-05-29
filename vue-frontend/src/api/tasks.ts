import { apiClient } from './client'

export const taskApi = {
  generateTitle(body: { chat_id: string; content: string }): Promise<{ title: string }> {
    return apiClient.post('/tasks/title/completions', body)
  },

  generateFollowUps(body: { chat_id: string }): Promise<unknown> {
    return apiClient.post('/tasks/follow_ups/completions', body)
  },

  generateTags(body: { chat_id: string }): Promise<unknown> {
    return apiClient.post('/tasks/tags/completions', body)
  },

  stopGeneration(taskId: string): Promise<void> {
    return apiClient.post(`/tasks/stop/${taskId}`)
  },
}
