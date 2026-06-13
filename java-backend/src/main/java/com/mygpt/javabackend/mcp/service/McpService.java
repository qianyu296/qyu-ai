package com.mygpt.javabackend.mcp.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.mcp.dto.McpConnectionTestResponse;
import com.mygpt.javabackend.mcp.dto.McpServerItem;
import com.mygpt.javabackend.mcp.dto.McpServerUpsertRequest;
import com.mygpt.javabackend.mcp.dto.McpToolCallRequest;
import com.mygpt.javabackend.mcp.dto.McpToolCallResponse;
import com.mygpt.javabackend.mcp.dto.McpToolItem;
import com.mygpt.javabackend.mcp.dto.McpToolItem.McpToolItemBuilder;
import com.mygpt.javabackend.membership.service.MembershipService;
import com.mygpt.javabackend.system.entity.SystemConfigEntry;
import com.mygpt.javabackend.system.repository.SystemConfigRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
public class McpService {

    private static final String CONFIG_KEY = "mcp_connections";
    private static final String INSTALLED_SERVER_IDS_BY_USER_KEY = "installedServerIdsByUser";
    private static final TypeReference<List<McpServerItem>> SERVER_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, List<String>>> INSTALLED_SERVER_IDS_TYPE = new TypeReference<>() {
    };

    private final SystemConfigRepository systemConfigRepository;
    private final ObjectMapper objectMapper;
    private final McpHttpClient mcpHttpClient;
    private final AuthorizationService authorizationService;
    private final MembershipService membershipService;

    public McpService(
            SystemConfigRepository systemConfigRepository,
            ObjectMapper objectMapper,
            McpHttpClient mcpHttpClient,
            AuthorizationService authorizationService,
            MembershipService membershipService
    ) {
        this.systemConfigRepository = systemConfigRepository;
        this.objectMapper = objectMapper;
        this.mcpHttpClient = mcpHttpClient;
        this.authorizationService = authorizationService;
        this.membershipService = membershipService;
    }

    public List<McpServerItem> listServers() {
        ensureAdmin();
        return readServers();
    }

    public List<McpServerItem> listMyServers() {
        String userId = currentPrincipal().getId();
        return readInstalledServers(userId);
    }

    /**
     * 普通用户工具广场：只展示管理员定义的系统 MCP，并标记当前用户是否已添加。
     */
    public List<McpServerItem> listMarketplaceServers() {
        String userId = currentPrincipal().getId();
        return readMarketplaceServers(userId);
    }

    public McpServerItem upsertServer(McpServerUpsertRequest request) {
        ensureAdmin();
        McpServerItem server = normalizeRequest(request, null);
        List<McpServerItem> servers = new ArrayList<>(readServers());

        int existingIndex = -1;
        for (int index = 0; index < servers.size(); index++) {
            if (servers.get(index).getId().equals(server.getId())) {
                existingIndex = index;
                break;
            }
        }

        if (existingIndex >= 0) {
            McpServerItem existing = servers.get(existingIndex);
            server.setLastStatus(existing.getLastStatus());
            server.setLastError(existing.getLastError());
            server.setLastConnectedAt(existing.getLastConnectedAt());
            servers.set(existingIndex, server);
        } else {
            servers.add(server);
        }
        writeServers(servers);
        return server;
    }

    public McpServerItem upsertMyServer(McpServerUpsertRequest request) {
        String userId = currentPrincipal().getId();
        List<McpServerItem> servers = new ArrayList<>(readServers());
        if (!StringUtils.hasText(request.getId())) {
            throw new BusinessException("只能从工具广场添加管理员定义的 MCP");
        }
        McpServerItem globalServer = findGlobalServer(servers, request.getId().trim());
        if (globalServer == null) {
            throw new BusinessException("只能从工具广场添加管理员定义的 MCP");
        }
        boolean installed = request.getEnabled() == null || request.getEnabled();
        if (installed && Boolean.FALSE.equals(globalServer.getEnabled())) {
            throw new BusinessException("MCP 服务已禁用");
        }
        return setGlobalServerInstalledForUser(servers, userId, globalServer.getId(), installed);
    }

    public Map<String, Object> deleteServer(String serverId) {
        ensureAdmin();
        List<McpServerItem> servers = readServers();
        List<McpServerItem> nextServers = servers.stream()
                .filter(server -> !server.getId().equals(serverId))
                .toList();
        writeServers(nextServers);
        return Map.of("success", nextServers.size() != servers.size());
    }

    public Map<String, Object> deleteMyServer(String serverId) {
        String userId = currentPrincipal().getId();
        List<McpServerItem> servers = readServers();
        McpServerItem globalServer = findGlobalServer(servers, serverId);
        if (globalServer != null) {
            setGlobalServerInstalledForUser(servers, userId, globalServer.getId(), false);
            return Map.of("success", true, "installed", false);
        }
        return Map.of("success", false);
    }

    public McpConnectionTestResponse connect(String serverId) {
        ensureAdmin();
        McpServerItem server = findServer(serverId);
        ensureServerEnabled(server);
        try {
            List<McpToolItem> tools = discoverTools(server);
            markServerStatus(serverId, "connected", null);
            return McpConnectionTestResponse.builder()
                    .success(true)
                    .message("MCP 连接成功")
                    .serverId(server.getId())
                    .serverName(server.getName())
                    .toolCount(tools.size())
                    .tools(tools)
                    .build();
        } catch (Exception exception) {
            String message = rootMessage(exception);
            markServerStatus(serverId, "error", message);
            return McpConnectionTestResponse.builder()
                    .success(false)
                    .message(message)
                    .serverId(server.getId())
                    .serverName(server.getName())
                    .toolCount(0)
                    .tools(List.of())
                    .build();
        }
    }

    public McpConnectionTestResponse connectMyServer(String serverId) {
        String userId = currentPrincipal().getId();
        McpServerItem server = findInstalledServerIncludingDisabled(serverId, userId);
        ensureServerEnabled(server);
        try {
            List<McpToolItem> tools = discoverTools(server);
            markServerStatus(serverId, "connected", null);
            return McpConnectionTestResponse.builder()
                    .success(true)
                    .message("MCP 连接成功")
                    .serverId(server.getId())
                    .serverName(server.getName())
                    .toolCount(tools.size())
                    .tools(tools)
                    .build();
        } catch (Exception exception) {
            String message = rootMessage(exception);
            markServerStatus(serverId, "error", message);
            return McpConnectionTestResponse.builder()
                    .success(false)
                    .message(message)
                    .serverId(server.getId())
                    .serverName(server.getName())
                    .toolCount(0)
                    .tools(List.of())
                    .build();
        }
    }

    public List<McpToolItem> listTools(boolean refresh) {
        ensureAdmin();
        List<McpToolItem> tools = new ArrayList<>();
        for (McpServerItem server : readServers()) {
            if (Boolean.FALSE.equals(server.getEnabled())) {
                continue;
            }
            if (refresh) {
                tools.addAll(discoverTools(server));
            } else {
                try {
                    tools.addAll(discoverTools(server));
                } catch (Exception ignored) {
                    // Keep one unhealthy MCP server from hiding tools from other servers.
                }
            }
        }
        return tools;
    }

    public List<McpToolItem> listMyTools(boolean refresh) {
        String userId = currentPrincipal().getId();
        List<McpToolItem> tools = new ArrayList<>();
        for (McpServerItem server : readInstalledServers(userId)) {
            if (Boolean.FALSE.equals(server.getEnabled())) {
                continue;
            }
            if (refresh) {
                tools.addAll(discoverTools(server));
            } else {
                try {
                    tools.addAll(discoverTools(server));
                } catch (Exception ignored) {
                    // Keep one unhealthy MCP server from hiding tools from other servers.
                }
            }
        }
        return tools;
    }

    /**
     * 供内部聊天链路读取当前启用的 MCP 服务。
     * 这里不做管理员校验，因为普通用户发起聊天时也需要复用管理员在后台保存的 MCP 配置。
     */
    public List<McpServerItem> listEnabledServersForGateway(String userId) {
        return readInstalledServers(userId).stream()
                .filter(server -> !Boolean.FALSE.equals(server.getEnabled()))
                .toList();
    }

    public McpToolCallResponse callTool(String serverId, McpToolCallRequest request) {
        ensureAdmin();
        if (!StringUtils.hasText(request.getName())) {
            throw new BusinessException("工具名称不能为空");
        }
        McpServerItem server = findServer(serverId);
        ensureServerEnabled(server);
        return invokeTool(server, serverId, request);
    }

    public McpToolCallResponse callMyTool(String serverId, McpToolCallRequest request) {
        UserPrincipal principal = currentPrincipal();
        String userId = principal.getId();
        if (!StringUtils.hasText(request.getName())) {
            throw new BusinessException("工具名称不能为空");
        }
        McpServerItem server = findInstalledServerIncludingDisabled(serverId, userId);
        ensureServerEnabled(server);
        boolean imageGenerationTool = isImageGenerationTool(server, request.getName());
        if (imageGenerationTool) {
            membershipService.assertCanRequestImageGeneration(principal);
        }
        McpToolCallResponse response = invokeTool(server, serverId, request);
        if (imageGenerationTool && response.isSuccess()) {
            membershipService.recordImageGenerationUsage(userId);
        }
        return response;
    }

    private List<McpToolItem> discoverTools(McpServerItem server) {
        List<Map<String, Object>> rawTools = mcpHttpClient.listTools(server);
        return rawTools.stream()
                .map(raw -> toToolItem(server, raw))
                .toList();
    }

    private McpToolItem toToolItem(McpServerItem server, Map<String, Object> raw) {
        Object inputSchema = raw.get("inputSchema");
        Map<String, Object> schema = inputSchema instanceof Map<?, ?> schemaMap
                ? new LinkedHashMap<>((Map<String, Object>) schemaMap)
                : new LinkedHashMap<>();

        String toolName = stringValue(raw.get("name"));
        Map<String, Object> metadata = findToolMetadata(server, toolName);
        List<String> requires = stringList(metadata == null ? null : metadata.get("requires"));
        Map<String, Object> task = mapValue(metadata == null ? null : metadata.get("task"));
        Boolean autoInvoke = booleanValue(metadata == null ? null : metadata.get("autoInvoke"));
        Boolean acceptsTaskIds = booleanValue(metadata == null ? null : metadata.get("acceptsTaskIds"));

        return McpToolItem.builder()
                .serverId(server.getId())
                .serverName(server.getName())
                .name(toolName)
                .description(stringValue(raw.get("description")))
                .capability(stringValue(metadata == null ? null : metadata.get("capability")))
                .acceptsTaskIds(acceptsTaskIds)
                .autoInvoke(autoInvoke)
                .requires(requires)
                .task(task)
                .inputSchema(schema)
                .metadata(metadata == null ? new LinkedHashMap<>() : new LinkedHashMap<>(metadata))
                .build();
    }

    private McpServerItem normalizeRequest(McpServerUpsertRequest request, String ownerUserId) {
        if (!StringUtils.hasText(request.getName())) {
            throw new BusinessException("MCP 服务名称不能为空");
        }
        if (!StringUtils.hasText(request.getBaseUrl())) {
            throw new BusinessException("MCP 服务 URL 不能为空");
        }

        String id = StringUtils.hasText(request.getId())
                ? request.getId().trim()
                : "mcp_" + UUID.randomUUID().toString().replace("-", "");
        String authType = StringUtils.hasText(request.getAuthType()) ? request.getAuthType().trim().toLowerCase() : "none";
        if (!List.of("none", "bearer").contains(authType)) {
            throw new BusinessException("MCP 鉴权类型暂只支持 none 或 bearer");
        }

        return McpServerItem.builder()
                .id(id)
                .name(request.getName().trim())
                .ownerUserId(ownerUserId)
                .baseUrl(request.getBaseUrl().trim())
                .transport(StringUtils.hasText(request.getTransport()) ? request.getTransport().trim() : "streamable_http")
                .enabled(request.getEnabled() == null || request.getEnabled())
                .authType(authType)
                .bearerToken(request.getBearerToken() == null ? "" : request.getBearerToken().trim())
                .headers(cleanHeaders(request.getHeaders()))
                .timeoutSeconds(request.getTimeoutSeconds() == null ? 30 : request.getTimeoutSeconds())
                .toolMetadata(cleanToolMetadata(request.getToolMetadata()))
                .lastStatus("unknown")
                .build();
    }

    private Map<String, String> cleanHeaders(Map<String, String> headers) {
        Map<String, String> cleaned = new LinkedHashMap<>();
        if (headers == null) {
            return cleaned;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (StringUtils.hasText(entry.getKey()) && StringUtils.hasText(entry.getValue())) {
                cleaned.put(entry.getKey().trim(), entry.getValue().trim());
            }
        }
        return cleaned;
    }

    private List<Map<String, Object>> cleanToolMetadata(List<Map<String, Object>> toolMetadata) {
        List<Map<String, Object>> cleaned = new ArrayList<>();
        if (toolMetadata == null) {
            return cleaned;
        }
        for (Map<String, Object> entry : toolMetadata) {
            if (entry == null || entry.isEmpty()) {
                continue;
            }
            Map<String, Object> normalized = new LinkedHashMap<>();
            for (Map.Entry<String, Object> item : entry.entrySet()) {
                if (item.getKey() != null && StringUtils.hasText(item.getKey())) {
                    normalized.put(item.getKey().trim(), item.getValue());
                }
            }
            if (!normalized.isEmpty()) {
                cleaned.add(normalized);
            }
        }
        return cleaned;
    }

    @SuppressWarnings("unchecked")
    private List<McpServerItem> readServers() {
        Map<String, Object> configValue = readConfigValue();
        Object rawServers = configValue.get("servers");
        if (!(rawServers instanceof List<?>)) {
            return List.of();
        }
        return objectMapper.convertValue(rawServers, SERVER_LIST_TYPE);
    }

    private Map<String, List<String>> readInstalledServerIdsByUser() {
        Map<String, Object> configValue = readConfigValue();
        Object rawInstalled = configValue.get(INSTALLED_SERVER_IDS_BY_USER_KEY);
        if (!(rawInstalled instanceof Map<?, ?>)) {
            return new LinkedHashMap<>();
        }
        return new LinkedHashMap<>(objectMapper.convertValue(rawInstalled, INSTALLED_SERVER_IDS_TYPE));
    }

    private Map<String, Object> readConfigValue() {
        SystemConfigEntry entry = systemConfigRepository.findByConfigKey(CONFIG_KEY);
        if (entry == null || entry.getConfigValue() == null) {
            return new LinkedHashMap<>();
        }
        return new LinkedHashMap<>(entry.getConfigValue());
    }

    private List<McpServerItem> readMarketplaceServers(String userId) {
        List<McpServerItem> servers = readServers();
        List<String> installedIds = readInstalledServerIdsByUser().getOrDefault(userId, List.of());
        return servers.stream()
                .filter(this::isGlobalServer)
                .filter(server -> !Boolean.FALSE.equals(server.getEnabled()) || installedIds.contains(server.getId()))
                .map(server -> {
                    McpServerItem copy = copyServer(server);
                    copy.setInstalled(installedIds.contains(server.getId()));
                    return copy;
                })
                .toList();
    }

    private List<McpServerItem> readInstalledServers(String userId) {
        List<McpServerItem> servers = readServers();
        List<String> installedIds = readInstalledServerIdsByUser().getOrDefault(userId, List.of());
        return servers.stream()
                .filter(this::isGlobalServer)
                .filter(server -> installedIds.contains(server.getId()))
                .map(server -> {
                    McpServerItem copy = copyServer(server);
                    copy.setInstalled(true);
                    return copy;
                })
                .toList();
    }

    private void writeServers(List<McpServerItem> servers) {
        writeConfig(servers, readInstalledServerIdsByUser());
    }

    private void writeConfig(List<McpServerItem> servers, Map<String, List<String>> installedServerIdsByUser) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> configValue = new LinkedHashMap<>();
        configValue.put("servers", servers);
        Map<String, List<String>> cleanedInstalled = cleanServerIdsByUser(installedServerIdsByUser, servers);
        if (!cleanedInstalled.isEmpty()) {
            configValue.put(INSTALLED_SERVER_IDS_BY_USER_KEY, cleanedInstalled);
        }

        SystemConfigEntry existing = systemConfigRepository.findByConfigKey(CONFIG_KEY);
        if (existing == null) {
            systemConfigRepository.insert(SystemConfigEntry.builder()
                    .id(UUID.randomUUID().toString())
                    .configKey(CONFIG_KEY)
                    .configValue(configValue)
                    .description("MCP external server connections")
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
            return;
        }

        existing.setConfigValue(configValue);
        existing.setDescription("MCP external server connections");
        existing.setUpdatedAt(now);
        systemConfigRepository.updateByConfigKey(existing);
    }

    private Map<String, List<String>> cleanServerIdsByUser(
            Map<String, List<String>> serverIdsByUser,
            List<McpServerItem> servers
    ) {
        Map<String, List<String>> cleaned = new LinkedHashMap<>();
        List<String> globalIds = new ArrayList<>(globalServerIds(servers));
        if (serverIdsByUser == null || serverIdsByUser.isEmpty() || globalIds.isEmpty()) {
            return cleaned;
        }
        for (Map.Entry<String, List<String>> entry : serverIdsByUser.entrySet()) {
            if (!StringUtils.hasText(entry.getKey()) || entry.getValue() == null) {
                continue;
            }
            List<String> ids = entry.getValue().stream()
                    .filter(globalIds::contains)
                    .distinct()
                    .toList();
            if (!ids.isEmpty()) {
                cleaned.put(entry.getKey(), ids);
            }
        }
        return cleaned;
    }

    private McpServerItem findServer(String serverId) {
        return readServers().stream()
                .filter(server -> server.getId().equals(serverId))
                .findFirst()
                .orElseThrow(() -> new BusinessException("MCP 服务不存在"));
    }

    private McpServerItem findInstalledServerIncludingDisabled(String serverId, String userId) {
        List<McpServerItem> servers = readServers();
        List<String> installedIds = readInstalledServerIdsByUser().getOrDefault(userId, List.of());
        return servers.stream()
                .filter(this::isGlobalServer)
                .filter(server -> installedIds.contains(server.getId()))
                .filter(server -> server.getId().equals(serverId))
                .map(server -> {
                    McpServerItem copy = copyServer(server);
                    copy.setInstalled(true);
                    return copy;
                })
                .findFirst()
                .orElseThrow(() -> new BusinessException("MCP 服务不存在"));
    }

    private void ensureServerEnabled(McpServerItem server) {
        if (Boolean.FALSE.equals(server.getEnabled())) {
            throw new BusinessException("MCP 服务已禁用");
        }
    }

    /**
     * 普通用户从工具广场添加或移除系统 MCP，只写个人已安装列表，绝不改动管理员保存的系统连接本体。
     */
    private McpServerItem setGlobalServerInstalledForUser(
            List<McpServerItem> servers,
            String userId,
            String serverId,
            boolean installed
    ) {
        Map<String, List<String>> installedByUser = readInstalledServerIdsByUser();
        List<String> installedIds = new ArrayList<>(installedByUser.getOrDefault(userId, List.of()));
        if (installed) {
            if (!installedIds.contains(serverId)) {
                installedIds.add(serverId);
            }
        } else {
            installedIds.remove(serverId);
        }

        if (installedIds.isEmpty()) {
            installedByUser.remove(userId);
        } else {
            installedByUser.put(userId, installedIds);
        }
        writeConfig(servers, installedByUser);

        McpServerItem globalServer = findGlobalServer(servers, serverId);
        McpServerItem effectiveServer = copyServer(globalServer);
        effectiveServer.setInstalled(installed);
        return effectiveServer;
    }

    private McpServerItem findGlobalServer(List<McpServerItem> servers, String serverId) {
        if (!StringUtils.hasText(serverId)) {
            return null;
        }
        return servers.stream()
                .filter(server -> serverId.equals(server.getId()) && isGlobalServer(server))
                .findFirst()
                .orElse(null);
    }

    private List<String> globalServerIds(List<McpServerItem> servers) {
        return servers.stream()
                .filter(this::isGlobalServer)
                .map(McpServerItem::getId)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
    }

    private McpServerItem copyServer(McpServerItem server) {
        if (server == null) {
            return null;
        }
        return McpServerItem.builder()
                .id(server.getId())
                .name(server.getName())
                .ownerUserId(server.getOwnerUserId())
                .installed(server.getInstalled())
                .baseUrl(server.getBaseUrl())
                .transport(server.getTransport())
                .enabled(server.getEnabled())
                .authType(server.getAuthType())
                .bearerToken(server.getBearerToken())
                .headers(server.getHeaders() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(server.getHeaders()))
                .timeoutSeconds(server.getTimeoutSeconds())
                .lastStatus(server.getLastStatus())
                .lastError(server.getLastError())
                .lastConnectedAt(server.getLastConnectedAt())
                .toolMetadata(server.getToolMetadata() == null ? new ArrayList<>() : new ArrayList<>(server.getToolMetadata()))
                .build();
    }

    private void markServerStatus(String serverId, String status, String error) {
        List<McpServerItem> servers = new ArrayList<>(readServers());
        long now = Instant.now().getEpochSecond();
        for (McpServerItem server : servers) {
            if (!server.getId().equals(serverId)) {
                continue;
            }
            server.setLastStatus(status);
            server.setLastError(error);
            if ("connected".equals(status)) {
                server.setLastConnectedAt(now);
            }
            break;
        }
        writeServers(servers);
    }

    private McpToolCallResponse invokeTool(McpServerItem server, String serverId, McpToolCallRequest request) {
        try {
            Map<String, Object> result = mcpHttpClient.callTool(server, request.getName().trim(), request.getArguments());
            markServerStatus(serverId, "connected", null);
            return McpToolCallResponse.builder()
                    .success(true)
                    .serverId(serverId)
                    .toolName(request.getName().trim())
                    .result(result)
                    .message("调用成功")
                    .build();
        } catch (Exception exception) {
            String message = rootMessage(exception);
            markServerStatus(serverId, "error", message);
            throw new BusinessException(message);
        }
    }

    private void ensureAdmin() {
        authorizationService.requirePermission(currentPrincipal(), "admin:access");
    }

    private boolean isGlobalServer(McpServerItem server) {
        return server != null && !StringUtils.hasText(server.getOwnerUserId());
    }

    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        return new LinkedHashMap<>();
    }

    private List<String> stringList(Object value) {
        List<String> results = new ArrayList<>();
        if (!(value instanceof List<?> items)) {
            return results;
        }
        for (Object item : items) {
            if (item != null && StringUtils.hasText(String.valueOf(item))) {
                results.add(String.valueOf(item).trim());
            }
        }
        return results;
    }

    private Boolean booleanValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text && StringUtils.hasText(text)) {
            return Boolean.parseBoolean(text.trim());
        }
        return null;
    }

    private Map<String, Object> findToolMetadata(McpServerItem server, String toolName) {
        if (server == null || !StringUtils.hasText(toolName) || server.getToolMetadata() == null) {
            return null;
        }
        for (Map<String, Object> metadata : server.getToolMetadata()) {
            if (metadata == null) {
                continue;
            }
            Object name = metadata.get("name");
            if (toolName.equals(String.valueOf(name))) {
                return metadata;
            }
        }
        return null;
    }

    /**
     * 普通用户手动调用 MCP 工具时，也需要识别图像生成类工具并套用会员额度。
     * 管理端可以通过 capability/mediaType 标注工具；未标注时退化为工具名和描述的关键词判断。
     */
    private boolean isImageGenerationTool(McpServerItem server, String toolName) {
        Map<String, Object> metadata = findToolMetadata(server, toolName);
        if (metadata != null && isImageGenerationMetadata(metadata)) {
            return true;
        }
        return looksLikeImageGenerationText(toolName)
                || looksLikeImageGenerationText(metadata == null ? null : stringValue(metadata.get("description")));
    }

    private boolean isImageGenerationMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return false;
        }
        return looksLikeImageGenerationText(stringValue(metadata.get("capability")))
                || looksLikeImageGenerationText(stringValue(metadata.get("name")))
                || looksLikeImageGenerationText(stringValue(metadata.get("description")))
                || looksLikeImageGenerationText(firstMetadataString(metadata, "mediaType", "media_type", "outputType", "output_type", "type", "kind"))
                || looksLikeImageGenerationText(firstNestedMetadataString(metadata, "metadata", "mediaType", "media_type", "outputType", "output_type", "type", "kind"))
                || looksLikeImageGenerationText(firstNestedMetadataString(metadata, "task", "capability", "mediaType", "media_type", "outputType", "output_type", "type", "kind"));
    }

    private String firstNestedMetadataString(Map<String, Object> source, String nestedKey, String... keys) {
        Object nested = source == null ? null : source.get(nestedKey);
        if (!(nested instanceof Map<?, ?> map)) {
            return "";
        }
        Map<String, Object> normalized = new LinkedHashMap<>();
        map.forEach((key, value) -> normalized.put(String.valueOf(key), value));
        return firstMetadataString(normalized, keys);
    }

    private String firstMetadataString(Map<String, Object> source, String... keys) {
        if (source == null || source.isEmpty()) {
            return "";
        }
        for (String key : keys) {
            String value = stringValue(source.get(key));
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return "";
    }

    private boolean looksLikeImageGenerationText(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String normalized = value.toLowerCase();
        String compact = normalized.replaceAll("[^a-z0-9\\u4e00-\\u9fa5]+", "");
        if (normalized.contains("image.generation")
                || normalized.contains("image_generation")
                || normalized.contains("image.edit")
                || normalized.contains("generate_image")
                || normalized.contains("edit_image")
                || normalized.contains("text_to_image")
                || normalized.contains("mcp_image")) {
            return true;
        }
        return compact.contains("generateimage")
                || compact.contains("texttoimage")
                || compact.contains("imagetoimage")
                || compact.contains("editimage")
                || compact.contains("图片生成")
                || compact.contains("生成图片")
                || compact.contains("文生图")
                || compact.contains("图生图");
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return StringUtils.hasText(current.getMessage())
                ? current.getMessage()
                : current.getClass().getSimpleName();
    }

}
