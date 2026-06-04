export interface FileRecord {
  id: string
  filename: string
  content_type?: string
  contentType?: string
  size: number
  status: string
  url?: string | null
  metadata?: Record<string, unknown>
  extracted_text?: string
  created_at: number
  updated_at: number
}

export interface FileProcessStatus {
  status: 'uploaded' | 'processing' | 'parsing' | 'completed' | 'failed'
  progress: number
  message?: string
}

export interface UpdateFileContentRequest {
  content: string
}
