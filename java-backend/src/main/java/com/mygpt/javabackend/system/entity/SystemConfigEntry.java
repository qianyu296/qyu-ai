package com.mygpt.javabackend.system.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 system_config 表中的配置项。
 * 第二阶段开始把任务配置、模型网关配置等系统级开关逐步沉淀到这张表中。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SystemConfigEntry {

    private String id;
    private String configKey;
    private Map<String, Object> configValue;
    private String description;
    private Long createdAt;
    private Long updatedAt;
}
