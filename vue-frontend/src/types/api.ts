export interface ApiError {
  detail: string | Array<{ msg: string }>
}

export interface PaginationParams {
  page?: number
  query?: string
  order_by?: string
  direction?: 'asc' | 'desc'
}

export interface PaginatedResponse<T> {
  items: T[]
  total: number
  page: number
  per_page: number
}

