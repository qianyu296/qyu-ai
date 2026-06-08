package com.mygpt.javabackend.mcp.controller;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.mcp.dto.McpConnectionTestResponse;
import com.mygpt.javabackend.mcp.dto.McpMetadataGenerateRequest;
import com.mygpt.javabackend.mcp.dto.McpMetadataGenerateResponse;
import com.mygpt.javabackend.mcp.dto.McpServerItem;
import com.mygpt.javabackend.mcp.dto.McpServerUpsertRequest;
import com.mygpt.javabackend.mcp.dto.McpToolCallRequest;
import com.mygpt.javabackend.mcp.dto.McpToolCallResponse;
import com.mygpt.javabackend.mcp.dto.McpToolItem;
import com.mygpt.javabackend.mcp.service.McpMetadataAiService;
import com.mygpt.javabackend.mcp.service.McpService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/mcp")
public class McpController {

    private final McpService mcpService;
    private final McpMetadataAiService mcpMetadataAiService;
    private final AuthorizationService authorizationService;

    public McpController(
            McpService mcpService,
            McpMetadataAiService mcpMetadataAiService,
            AuthorizationService authorizationService
    ) {
        this.mcpService = mcpService;
        this.mcpMetadataAiService = mcpMetadataAiService;
        this.authorizationService = authorizationService;
    }

    @GetMapping("/servers")
    public List<McpServerItem> listServers() {
        return mcpService.listServers();
    }

    @GetMapping("/me/servers")
    public List<McpServerItem> listMyServers() {
        return mcpService.listMyServers();
    }

    @GetMapping("/me/marketplace")
    public List<McpServerItem> listMarketplaceServers() {
        return mcpService.listMarketplaceServers();
    }

    @PostMapping("/servers")
    public McpServerItem upsertServer(@RequestBody McpServerUpsertRequest request) {
        return mcpService.upsertServer(request);
    }

    @PostMapping("/me/servers")
    public McpServerItem upsertMyServer(@RequestBody McpServerUpsertRequest request) {
        return mcpService.upsertMyServer(request);
    }

    @DeleteMapping("/servers/{serverId}")
    public Map<String, Object> deleteServer(@PathVariable String serverId) {
        return mcpService.deleteServer(serverId);
    }

    @DeleteMapping("/me/servers/{serverId}")
    public Map<String, Object> deleteMyServer(@PathVariable String serverId) {
        return mcpService.deleteMyServer(serverId);
    }

    @PostMapping("/servers/{serverId}/connect")
    public McpConnectionTestResponse connect(@PathVariable String serverId) {
        return mcpService.connect(serverId);
    }

    @PostMapping("/me/servers/{serverId}/connect")
    public McpConnectionTestResponse connectMyServer(@PathVariable String serverId) {
        return mcpService.connectMyServer(serverId);
    }

    @PostMapping("/metadata/generate")
    public McpMetadataGenerateResponse generateToolMetadata(@RequestBody McpMetadataGenerateRequest request) {
        authorizationService.requirePermission(currentPrincipal(), "admin:access");
        return mcpMetadataAiService.generate(request);
    }

    @GetMapping("/tools")
    public List<McpToolItem> listTools(@RequestParam(defaultValue = "false") boolean refresh) {
        return mcpService.listTools(refresh);
    }

    @GetMapping("/me/tools")
    public List<McpToolItem> listMyTools(@RequestParam(defaultValue = "false") boolean refresh) {
        return mcpService.listMyTools(refresh);
    }

    @PostMapping("/servers/{serverId}/tools/call")
    public McpToolCallResponse callTool(
            @PathVariable String serverId,
            @RequestBody McpToolCallRequest request
    ) {
        return mcpService.callTool(serverId, request);
    }

    @PostMapping("/me/servers/{serverId}/tools/call")
    public McpToolCallResponse callMyTool(
            @PathVariable String serverId,
            @RequestBody McpToolCallRequest request
    ) {
        return mcpService.callMyTool(serverId, request);
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }
}
