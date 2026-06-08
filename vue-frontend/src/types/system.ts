export interface BackendConfig {
  status: boolean
  name: string
  version: string
  default_locale: string
  branding?: BrandingConfig
  enable_signup: boolean
  features: {
    enable_web_search: boolean
    enable_image_generation: boolean
    enable_notes: boolean
    enable_audio: boolean
    enable_knowledge: boolean
    [key: string]: boolean
  }
  [key: string]: unknown
}

export interface BrandingConfig {
  app_name?: string
  app_logo_url?: string
  favicon_url?: string
  default_user_avatar_url?: string
  default_model_avatar_url?: string
  appName?: string
  appLogoUrl?: string
  faviconUrl?: string
  defaultUserAvatarUrl?: string
  defaultModelAvatarUrl?: string
}

export interface VersionResponse {
  version: string
  ui: string
}

export interface CommunitySharingResponse {
  enabled: boolean
}

export interface AdminConfig {
  APP_NAME?: string
  APP_LOGO_URL?: string
  APP_FAVICON_URL?: string
  DEFAULT_USER_AVATAR_URL?: string
  DEFAULT_MODEL_AVATAR_URL?: string
  SHOW_ADMIN_DETAILS: boolean
  ADMIN_EMAIL: string | null
  WEBUI_URL: string
  ENABLE_SIGNUP: boolean
  ENABLE_API_KEYS: boolean
  ENABLE_API_KEYS_ENDPOINT_RESTRICTIONS: boolean
  API_KEYS_ALLOWED_ENDPOINTS: string
  DEFAULT_USER_ROLE: string
  DEFAULT_GROUP_ID: string
  JWT_EXPIRES_IN: string
  ENABLE_COMMUNITY_SHARING: boolean
  ENABLE_MESSAGE_RATING: boolean
  ENABLE_FOLDERS: boolean
  FOLDER_MAX_FILE_COUNT: number | string | null
  AUTOMATION_MAX_COUNT: number | string | null
  AUTOMATION_MIN_INTERVAL: number | string | null
  ENABLE_AUTOMATIONS: boolean
  ENABLE_CHANNELS: boolean
  ENABLE_CALENDAR: boolean
  ENABLE_MEMORIES: boolean
  ENABLE_NOTES: boolean
  ENABLE_USER_WEBHOOKS: boolean
  ENABLE_USER_STATUS: boolean
  PENDING_USER_OVERLAY_TITLE: string | null
  PENDING_USER_OVERLAY_CONTENT: string | null
  RESPONSE_WATERMARK: string | null
  ENABLE_CONTEXT_SUMMARY_COMPRESSION?: boolean
  CONTEXT_SUMMARY_MODEL?: string
  CONTEXT_SUMMARY_THRESHOLD_TOKENS?: number | string | null
  DEFAULT_CONTEXT_WINDOW_TOKENS?: number | string | null
  OBJECT_STORAGE_ENABLED?: boolean
  OBJECT_STORAGE_ENDPOINT?: string
  OBJECT_STORAGE_REGION?: string
  OBJECT_STORAGE_BUCKET?: string
  OBJECT_STORAGE_ACCESS_KEY?: string
  OBJECT_STORAGE_SECRET_KEY?: string
  OBJECT_STORAGE_PUBLIC_BASE_URL?: string
  OBJECT_STORAGE_PATH_PREFIX?: string
  OBJECT_STORAGE_FORCE_PATH_STYLE?: boolean
  EMAIL_VERIFICATION_ENABLED?: boolean
  EMAIL_VERIFICATION_EXPIRE_SECONDS?: number | string | null
  SMTP_HOST?: string
  SMTP_PORT?: number | string | null
  SMTP_USERNAME?: string
  SMTP_PASSWORD?: string
  SMTP_FROM_ADDRESS?: string
  SMTP_FROM_NAME?: string
  SMTP_SSL?: boolean
  SMTP_STARTTLS?: boolean
  MODEL_GATEWAY_CLIENT?: 'python'
  PYTHON_AI_GATEWAY_BASE_URL?: string
  PYTHON_AI_GATEWAY_API_KEY?: string
  PYTHON_AI_GATEWAY_CONNECT_TIMEOUT_MS?: number | string | null
  PYTHON_AI_GATEWAY_READ_TIMEOUT_MS?: number | string | null
  PYTHON_AI_GATEWAY_MCP_AGENT_ENABLED?: boolean
  WEB_SEARCH_ENABLED?: boolean
  WEB_SEARCH_PROVIDER?: 'tavily' | 'brave' | 'exa' | 'serper' | 'custom' | string
  WEB_SEARCH_ENDPOINT?: string
  WEB_SEARCH_API_KEY?: string
  WEB_SEARCH_MAX_RESULTS?: number | string | null
  WEB_SEARCH_DEPTH?: 'basic' | 'advanced' | string
  WEB_SEARCH_INCLUDE_RAW_CONTENT?: boolean
  WEB_SEARCH_TIMEOUT_SECONDS?: number | string | null
  MCP_METADATA_AI_ENABLED?: boolean
  MCP_METADATA_AI_MODE?: 'upstream' | 'custom' | string
  MCP_METADATA_AI_UPSTREAM_ID?: string
  MCP_METADATA_AI_MODEL?: string
  MCP_METADATA_AI_BASE_URL?: string
  MCP_METADATA_AI_API_KEY?: string
}
