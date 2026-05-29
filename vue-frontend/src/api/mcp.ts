import { apiClient } from './client'

export interface McpServerItem {
  id: string
  name: string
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
}

export interface McpToolItem {
  serverId: string
  serverName: string
  name: string
  description?: string
  inputSchema?: Record<string, unknown>
}

export interface McpConnectionTestResponse {
  success: boolean
  message: string
  serverId: string
  serverName: string
  toolCount: number
  tools: McpToolItem[]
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

  saveServer(body: Partial<McpServerItem>): Promise<McpServerItem> {
    return apiClient.post('/mcp/servers', body)
  },

  deleteServer(serverId: string): Promise<{ success: boolean }> {
    return apiClient.del(`/mcp/servers/${encodeURIComponent(serverId)}`)
  },

  connect(serverId: string): Promise<McpConnectionTestResponse> {
    return apiClient.post(`/mcp/servers/${encodeURIComponent(serverId)}/connect`)
  },

  listTools(refresh = false): Promise<McpToolItem[]> {
    return apiClient.get('/mcp/tools', { refresh })
  },

  callTool(serverId: string, name: string, args: Record<string, unknown>): Promise<McpToolCallResponse> {
    return apiClient.post(`/mcp/servers/${encodeURIComponent(serverId)}/tools/call`, {
      name,
      arguments: args,
    })
  },
}
