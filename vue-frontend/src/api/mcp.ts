import { apiClient } from './client'

export interface McpServerItem {
  id: string
  name: string
  ownerUserId?: string
  installed?: boolean
  baseUrl: string
  transport?: string
  enabled: boolean
  authType: 'none' | 'bearer'
  bearerToken?: string
  headers?: Record<string, string>
  timeoutSeconds?: number
  lastStatus?: string
  lastError?: string
  lastConnectedAt?: number
  toolMetadata?: McpToolMetadata[]
}

export interface McpToolMetadata {
  name: string
  capability?: string
  requires?: string[]
  task?: Record<string, unknown>
  acceptsTaskIds?: boolean
  autoInvoke?: boolean
  metadata?: Record<string, unknown>
}

export interface McpToolItem {
  serverId: string
  serverName: string
  name: string
  description?: string
  capability?: string
  acceptsTaskIds?: boolean
  autoInvoke?: boolean
  requires?: string[]
  task?: Record<string, unknown>
  inputSchema?: Record<string, unknown>
  metadata?: Record<string, unknown>
}

export interface McpConnectionTestResponse {
  success: boolean
  message: string
  serverId: string
  serverName: string
  toolCount: number
  tools: McpToolItem[]
}

export interface McpMetadataGenerateRequest {
  serverId?: string
  serverName?: string
  tools: McpToolItem[]
}

export interface McpMetadataGenerateResponse {
  generated: boolean
  message?: string
  toolMetadata: McpToolMetadata[]
}

export interface McpToolCallResponse {
  success: boolean
  serverId: string
  toolName: string
  result: Record<string, unknown>
  message?: string
}

export const mcpApi = {
  listServers(): Promise<McpServerItem[]> {
    return apiClient.get('/mcp/servers')
  },

  listMyServers(): Promise<McpServerItem[]> {
    return apiClient.get('/mcp/me/servers')
  },

  listMarketplaceServers(): Promise<McpServerItem[]> {
    return apiClient.get('/mcp/me/marketplace')
  },

  saveServer(body: Partial<McpServerItem>): Promise<McpServerItem> {
    return apiClient.post('/mcp/servers', body)
  },

  saveMyServer(body: Partial<McpServerItem>): Promise<McpServerItem> {
    return apiClient.post('/mcp/me/servers', body)
  },

  deleteServer(serverId: string): Promise<{ success: boolean }> {
    return apiClient.del(`/mcp/servers/${encodeURIComponent(serverId)}`)
  },

  deleteMyServer(serverId: string): Promise<{ success: boolean }> {
    return apiClient.del(`/mcp/me/servers/${encodeURIComponent(serverId)}`)
  },

  connect(serverId: string): Promise<McpConnectionTestResponse> {
    return apiClient.post(`/mcp/servers/${encodeURIComponent(serverId)}/connect`)
  },

  connectMyServer(serverId: string): Promise<McpConnectionTestResponse> {
    return apiClient.post(`/mcp/me/servers/${encodeURIComponent(serverId)}/connect`)
  },

  generateToolMetadata(body: McpMetadataGenerateRequest): Promise<McpMetadataGenerateResponse> {
    return apiClient.post('/mcp/metadata/generate', body)
  },

  listTools(refresh = false): Promise<McpToolItem[]> {
    return apiClient.get('/mcp/tools', { refresh })
  },

  listMyTools(refresh = false): Promise<McpToolItem[]> {
    return apiClient.get('/mcp/me/tools', { refresh })
  },

  callTool(serverId: string, name: string, args: Record<string, unknown>): Promise<McpToolCallResponse> {
    return apiClient.post(`/mcp/servers/${encodeURIComponent(serverId)}/tools/call`, {
      name,
      arguments: args,
    })
  },

  callMyTool(serverId: string, name: string, args: Record<string, unknown>): Promise<McpToolCallResponse> {
    return apiClient.post(`/mcp/me/servers/${encodeURIComponent(serverId)}/tools/call`, {
      name,
      arguments: args,
    })
  },
}
