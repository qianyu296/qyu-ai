package com.mygpt.javabackend.mcp.controller;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.mcp.dto.McpToolCallRequest;
import com.mygpt.javabackend.mcp.dto.McpToolCallResponse;
import com.mygpt.javabackend.mcp.service.McpMetadataAiService;
import com.mygpt.javabackend.mcp.service.McpService;
import org.junit.jupiter.api.Test;

class McpControllerTest {

    @Test
    void callMyToolUsesUserScopedServiceMethod() {
        McpService service = mock(McpService.class);
        McpController controller = new McpController(
                service,
                mock(McpMetadataAiService.class),
                mock(AuthorizationService.class)
        );
        McpToolCallRequest request = new McpToolCallRequest();
        request.setName("mcp_generate_image");
        request.setArguments(Map.of("prompt", "cat"));
        McpToolCallResponse expected = McpToolCallResponse.builder()
                .success(true)
                .serverId("server_1")
                .toolName("mcp_generate_image")
                .result(Map.of("status", "ok"))
                .build();
        when(service.callMyTool("server_1", request)).thenReturn(expected);

        McpToolCallResponse actual = controller.callMyTool("server_1", request);

        assertSame(expected, actual);
        verify(service).callMyTool("server_1", request);
    }
}
