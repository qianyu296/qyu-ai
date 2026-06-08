package com.mygpt.javabackend.rag.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.dto.RetrievalQueryCollectionRequest;
import com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse;
import org.junit.jupiter.api.Test;

class RetrievalServiceTest {

    @Test
    void shouldDelegateCollectionQueryToPythonGateway() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(
                RagRuntimeConfig.builder()
                        .topK(4)
                        .scoreThreshold(0.6D)
                        .build()
        );
        List<RetrievalQueryResultItemResponse> expected = List.of(
                RetrievalQueryResultItemResponse.builder().content("hit").score(0.9D).build()
        );
        when(ragClient.query("user_1", "Redis purge", List.of("kb_1", "kb_2"), List.of(), 5, 0.6D, retrievalConfigService.getRuntimeConfig()))
                .thenReturn(expected);
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient);

        List<RetrievalQueryResultItemResponse> result = service.queryCollection(
                "user_1",
                RetrievalQueryCollectionRequest.builder()
                        .collectionNames(" kb_1 , kb_2 ")
                        .query("Redis purge")
                        .k(5)
                        .build()
        );

        assertEquals(expected, result);
        verify(ragClient).query("user_1", "Redis purge", List.of("kb_1", "kb_2"), List.of(), 5, 0.6D, retrievalConfigService.getRuntimeConfig());
    }

    @Test
    void shouldUseConfiguredTopKWhenRequestDoesNotProvideK() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        RagRuntimeConfig runtimeConfig = RagRuntimeConfig.builder()
                .topK(9)
                .scoreThreshold(0.35D)
                .build();
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(runtimeConfig);
        when(ragClient.query("chat_context", "总结", List.of("kb_1"), List.of(), 9, 0.35D, runtimeConfig))
                .thenReturn(List.of());
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient);

        service.queryKnowledgeContext(List.of("kb_1"), "总结", null);

        verify(ragClient).query("chat_context", "总结", List.of("kb_1"), List.of(), 9, 0.35D, runtimeConfig);
    }

    @Test
    void shouldRejectEmptyCollectionNames() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(
                RagRuntimeConfig.builder()
                        .topK(4)
                        .scoreThreshold(0.35D)
                        .build()
        );
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient);

        assertThrows(BusinessException.class, () -> service.queryCollection(
                "user_1",
                RetrievalQueryCollectionRequest.builder()
                        .collectionNames(" , ")
                        .query("Redis purge")
                        .build()
        ));
    }
}
