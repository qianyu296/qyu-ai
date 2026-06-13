package com.mygpt.javabackend.model.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.model.dto.CreateModelRequest;
import com.mygpt.javabackend.model.entity.ModelConfig;
import com.mygpt.javabackend.model.repository.ModelConfigRepository;
import com.mygpt.javabackend.openai.dto.OpenAiConfigResponse;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import com.mygpt.javabackend.system.service.AdminConfigService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ModelAdminServiceTest {

    @Test
    void createModelRestoresSoftDeletedRecordInsteadOfInsertingDuplicatePrimaryKey() {
        ModelConfigRepository repository = mock(ModelConfigRepository.class);
        AdminConfigService adminConfigService = mock(AdminConfigService.class);
        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        ModelAdminService service = new ModelAdminService(repository, adminConfigService, openAiConfigService, 100000);
        String modelId = "upstream_1779088135029/deepseek-v4-pro";
        when(repository.findAnyById(modelId)).thenReturn(ModelConfig.builder()
                .id(modelId)
                .baseModelId("deepseek-v4-pro")
                .provider("deepseek")
                .paramsJson(Map.of("upstream_id", "upstream_1779088135029"))
                .isDeleted(true)
                .build());
        when(openAiConfigService.getConfig()).thenReturn(OpenAiConfigResponse.builder()
                .openaiUpstreams(List.of(OpenAiUpstreamItem.builder()
                        .id("upstream_1779088135029")
                        .enabled(true)
                        .build()))
                .build());

        service.createModel(CreateModelRequest.builder()
                .id(modelId)
                .baseModelId("deepseek-v4-pro")
                .name("DeepSeek V4 Pro")
                .provider("deepseek")
                .upstreamId("upstream_1779088135029")
                .build());

        ArgumentCaptor<ModelConfig> captor = ArgumentCaptor.forClass(ModelConfig.class);
        verify(repository).restoreDeleted(captor.capture());
        verify(repository, never()).insert(any(ModelConfig.class));
        ModelConfig restored = captor.getValue();
        assertEquals(modelId, restored.getId());
        assertEquals("deepseek-v4-pro", restored.getBaseModelId());
        assertFalse(Boolean.TRUE.equals(restored.getIsDeleted()));
    }

    @Test
    void createModelStillRejectsExistingActiveRecord() {
        ModelConfigRepository repository = mock(ModelConfigRepository.class);
        AdminConfigService adminConfigService = mock(AdminConfigService.class);
        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        ModelAdminService service = new ModelAdminService(repository, adminConfigService, openAiConfigService, 100000);
        String modelId = "upstream_1779088135029/deepseek-v4-pro";
        when(repository.findAnyById(modelId)).thenReturn(ModelConfig.builder()
                .id(modelId)
                .isDeleted(false)
                .build());

        BusinessException exception = assertThrows(BusinessException.class, () -> service.createModel(CreateModelRequest.builder()
                .id(modelId)
                .name("DeepSeek V4 Pro")
                .build()));

        assertEquals("模型ID已存在", exception.getMessage());
        verify(repository, never()).restoreDeleted(any(ModelConfig.class));
        verify(repository, never()).insert(any(ModelConfig.class));
    }

    @Test
    void createModelRejectsRestoreWhenSoftDeletedRecordBelongsToDifferentUpstream() {
        ModelConfigRepository repository = mock(ModelConfigRepository.class);
        AdminConfigService adminConfigService = mock(AdminConfigService.class);
        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        ModelAdminService service = new ModelAdminService(repository, adminConfigService, openAiConfigService, 100000);
        String modelId = "upstream_1779088135029/deepseek-v4-pro";
        when(repository.findAnyById(modelId)).thenReturn(ModelConfig.builder()
                .id(modelId)
                .baseModelId("deepseek-v4-pro")
                .provider("deepseek")
                .paramsJson(Map.of("upstream_id", "upstream_old"))
                .isDeleted(true)
                .build());
        when(openAiConfigService.getConfig()).thenReturn(OpenAiConfigResponse.builder()
                .openaiUpstreams(List.of(OpenAiUpstreamItem.builder()
                        .id("upstream_1779088135029")
                        .enabled(true)
                        .build()))
                .build());

        BusinessException exception = assertThrows(BusinessException.class, () -> service.createModel(CreateModelRequest.builder()
                .id(modelId)
                .baseModelId("deepseek-v4-pro")
                .name("DeepSeek V4 Pro")
                .provider("deepseek")
                .upstreamId("upstream_1779088135029")
                .build()));

        assertEquals("模型ID已被历史删除记录占用，请更换模型ID或清理旧记录后再添加", exception.getMessage());
        verify(repository, never()).restoreDeleted(any(ModelConfig.class));
        verify(repository, never()).insert(any(ModelConfig.class));
    }
}
