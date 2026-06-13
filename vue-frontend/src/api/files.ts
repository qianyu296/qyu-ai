import type { FileProcessStatus, FileRecord, UpdateFileContentRequest } from '@/types'
import { apiClient, fetchFileProcessStatusStream } from './client'

const FILE_UPLOAD_TIMEOUT_MS = 5 * 60 * 1000

export const fileApi = {
  upload(file: File, metadata?: Record<string, unknown>): Promise<FileRecord> {
    const formData = new FormData()
    formData.append('file', file)

    if (metadata) {
      formData.append('metadata', JSON.stringify(metadata))
    }

    return apiClient.upload('/files/?process=true', formData, FILE_UPLOAD_TIMEOUT_MS)
  },

  list(): Promise<FileRecord[]> {
    return apiClient.get('/files/')
  },

  getById(fileId: string): Promise<FileRecord> {
    return apiClient.get(`/files/${fileId}`)
  },

  updateContent(fileId: string, body: UpdateFileContentRequest): Promise<void> {
    return apiClient.post(`/files/${fileId}/data/content/update`, body)
  },

  delete(fileId: string): Promise<void> {
    return apiClient.del(`/files/${fileId}`)
  },

  deleteAll(): Promise<void> {
    return apiClient.del('/files/all')
  },

  getProcessStatusStream(fileId: string): Promise<Response> {
    return fetchFileProcessStatusStream(fileId)
  },
}

export type { FileProcessStatus, FileRecord }
