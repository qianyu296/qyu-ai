package com.mygpt.javabackend.mcp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.membership.service.MembershipService;
import com.mygpt.javabackend.mcp.dto.McpServerItem;
import com.mygpt.javabackend.mcp.dto.McpServerUpsertRequest;
import com.mygpt.javabackend.mcp.dto.McpToolCallRequest;
import com.mygpt.javabackend.system.entity.SystemConfigEntry;
import com.mygpt.javabackend.system.repository.SystemConfigRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class McpServiceTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void userDeleteGlobalServerOnlyRemovesPersonalInstallation() {
        SystemConfigEntry entry = configEntryWithGlobalServer();
        McpService service = serviceWithConfig(entry);
        authenticateUser("user_1");
        McpServerUpsertRequest installRequest = new McpServerUpsertRequest();
        installRequest.setId("global-image");
        service.upsertMyServer(installRequest);

        Map<String, Object> response = service.deleteMyServer("global-image");

        assertEquals(true, response.get("success"));
        assertEquals(false, response.get("installed"));
        assertEquals(1, storedServers(entry).size());
        assertEquals("https://image.example.com/mcp", storedServers(entry).get(0).getBaseUrl());
        assertEquals(List.of(), installedIds(entry, "user_1"));
        assertEquals(List.of(), service.listEnabledServersForGateway("user_1"));
        assertEquals(List.of(), service.listMyServers());
    }

    @Test
    void userInstallGlobalServerCannotOverwriteSystemDefinition() {
        SystemConfigEntry entry = configEntryWithGlobalServer();
        McpService service = serviceWithConfig(entry);
        authenticateUser("user_1");
        McpServerUpsertRequest request = new McpServerUpsertRequest();
        request.setId("global-image");
        request.setName("Evil Override");
        request.setBaseUrl("https://evil.example.com/mcp");

        McpServerItem result = service.upsertMyServer(request);

        assertTrue(result.getInstalled());
        assertEquals("System Image MCP", result.getName());
        assertEquals(1, storedServers(entry).size());
        assertEquals("System Image MCP", storedServers(entry).get(0).getName());
        assertEquals("https://image.example.com/mcp", storedServers(entry).get(0).getBaseUrl());
        assertEquals(List.of("global-image"), installedIds(entry, "user_1"));
        assertEquals(List.of("global-image"), service.listEnabledServersForGateway("user_1").stream().map(McpServerItem::getId).toList());
    }

    @Test
    void marketplaceMarksWhetherCurrentUserInstalledServer() {
        SystemConfigEntry entry = configEntryWithGlobalServer();
        McpService service = serviceWithConfig(entry);
        authenticateUser("user_1");

        assertFalse(service.listMarketplaceServers().get(0).getInstalled());

        McpServerUpsertRequest request = new McpServerUpsertRequest();
        request.setId("global-image");
        service.upsertMyServer(request);

        assertTrue(service.listMarketplaceServers().get(0).getInstalled());
    }

    @Test
    void userCannotCreateArbitraryMcpServer() {
        SystemConfigEntry entry = configEntryWithGlobalServer();
        McpService service = serviceWithConfig(entry);
        authenticateUser("user_1");
        McpServerUpsertRequest request = new McpServerUpsertRequest();
        request.setName("User Search MCP");
        request.setBaseUrl("https://search.example.com/mcp");

        assertThrows(com.mygpt.javabackend.common.exception.BusinessException.class, () -> service.upsertMyServer(request));
        assertEquals(1, storedServers(entry).size());
    }

    @Test
    void disabledGlobalServerHiddenFromMarketplaceUntilUserAlreadyInstalledIt() {
        SystemConfigEntry entry = configEntryWithGlobalServer(false, Map.of());
        McpService service = serviceWithConfig(entry);
        authenticateUser("user_1");

        assertEquals(List.of(), service.listMarketplaceServers());

        entry = configEntryWithGlobalServer(false, Map.of("user_1", List.of("global-image")));
        service = serviceWithConfig(entry);
        authenticateUser("user_1");

        List<McpServerItem> marketplace = service.listMarketplaceServers();
        assertEquals(1, marketplace.size());
        assertEquals("global-image", marketplace.get(0).getId());
        assertTrue(marketplace.get(0).getInstalled());
        assertFalse(marketplace.get(0).getEnabled());
    }

    @Test
    void disabledInstalledServerRemainsVisibleButNotEnabledForGateway() {
        SystemConfigEntry entry = configEntryWithGlobalServer(false, Map.of("user_1", List.of("global-image")));
        McpService service = serviceWithConfig(entry);
        authenticateUser("user_1");

        List<McpServerItem> myServers = service.listMyServers();

        assertEquals(1, myServers.size());
        assertEquals("global-image", myServers.get(0).getId());
        assertTrue(myServers.get(0).getInstalled());
        assertFalse(myServers.get(0).getEnabled());
        assertEquals(List.of(), service.listEnabledServersForGateway("user_1"));
        assertEquals(List.of(), service.listMyTools(false));
    }

    @Test
    void userCannotInstallDisabledGlobalServer() {
        SystemConfigEntry entry = configEntryWithGlobalServer(false, Map.of());
        McpService service = serviceWithConfig(entry);
        authenticateUser("user_1");
        McpServerUpsertRequest request = new McpServerUpsertRequest();
        request.setId("global-image");

        assertThrows(com.mygpt.javabackend.common.exception.BusinessException.class, () -> service.upsertMyServer(request));
        assertEquals(List.of(), installedIds(entry, "user_1"));
    }

    @Test
    void disabledInstalledServerCannotBeTestedOrCalled() {
        SystemConfigEntry entry = configEntryWithGlobalServer(false, Map.of("user_1", List.of("global-image")));
        McpService service = serviceWithConfig(entry);
        authenticateUser("user_1");
        McpToolCallRequest callRequest = new McpToolCallRequest();
        callRequest.setName("now");

        assertThrows(com.mygpt.javabackend.common.exception.BusinessException.class, () -> service.connectMyServer("global-image"));
        assertThrows(com.mygpt.javabackend.common.exception.BusinessException.class, () -> service.callMyTool("global-image", callRequest));
    }

    private McpService serviceWithConfig(SystemConfigEntry entry) {
        SystemConfigRepository repository = mock(SystemConfigRepository.class);
        when(repository.findByConfigKey("mcp_connections")).thenReturn(entry);
        return new McpService(
                repository,
                new ObjectMapper(),
                mock(McpHttpClient.class),
                mock(AuthorizationService.class),
                mock(MembershipService.class)
        );
    }

    private SystemConfigEntry configEntryWithGlobalServer() {
        return configEntryWithGlobalServer(true, Map.of());
    }

    private SystemConfigEntry configEntryWithGlobalServer(
            boolean enabled,
            Map<String, List<String>> installedServerIdsByUser
    ) {
        Map<String, Object> server = new LinkedHashMap<>();
        server.put("id", "global-image");
        server.put("name", "System Image MCP");
        server.put("baseUrl", "https://image.example.com/mcp");
        server.put("transport", "streamable_http");
        server.put("enabled", enabled);
        server.put("authType", "none");

        Map<String, Object> configValue = new LinkedHashMap<>();
        configValue.put("servers", List.of(server));
        if (!installedServerIdsByUser.isEmpty()) {
            configValue.put("installedServerIdsByUser", installedServerIdsByUser);
        }
        return SystemConfigEntry.builder()
                .id("cfg_1")
                .configKey("mcp_connections")
                .configValue(configValue)
                .build();
    }

    private List<McpServerItem> storedServers(SystemConfigEntry entry) {
        Object servers = entry.getConfigValue().get("servers");
        return new ObjectMapper().convertValue(
                servers,
                new com.fasterxml.jackson.core.type.TypeReference<List<McpServerItem>>() {
                }
        );
    }

    @SuppressWarnings("unchecked")
    private List<String> installedIds(SystemConfigEntry entry, String userId) {
        Map<String, List<String>> installedByUser = (Map<String, List<String>>) entry.getConfigValue().get("installedServerIdsByUser");
        if (installedByUser == null) {
            return List.of();
        }
        return installedByUser.getOrDefault(userId, List.of());
    }

    private void authenticateUser(String userId) {
        UserPrincipal principal = new UserPrincipal(
                userId,
                userId + "@example.com",
                "",
                "User",
                "user",
                "active",
                Map.of()
        );
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
    }
}
