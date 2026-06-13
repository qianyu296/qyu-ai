package com.mygpt.javabackend.task.service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.mygpt.javabackend.system.entity.SystemConfigEntry;
import com.mygpt.javabackend.system.repository.SystemConfigRepository;
import com.mygpt.javabackend.task.dto.TaskConfigResponse;
import com.mygpt.javabackend.task.dto.TaskToggleItem;
import com.mygpt.javabackend.task.dto.UpdateTaskConfigRequest;
import org.springframework.stereotype.Service;

/**
 * 负责读取和保存任务模块配置。
 * 第二阶段开始把任务开关正式写入 system_config，而不是继续散落在代码常量中。
 */
@Service
public class TaskConfigService {

    private static final String TASK_CONFIG_KEY = "task_config";

    private final SystemConfigRepository systemConfigRepository;

    public TaskConfigService(SystemConfigRepository systemConfigRepository) {
        this.systemConfigRepository = systemConfigRepository;
    }

    /**
     * 返回当前任务配置。
     * 如果数据库中没有记录，则返回一份稳定默认值。
     */
    public TaskConfigResponse getTaskConfig() {
        return toResponse(loadConfigMap());
    }

    /**
     * 更新任务配置。
     * 这里采用按字段合并的方式，避免局部更新把整份任务配置覆盖掉。
     */
    public TaskConfigResponse updateTaskConfig(UpdateTaskConfigRequest request) {
        Map<String, Object> merged = new LinkedHashMap<>(loadConfigMap());

        mergeToggle(merged, "title", request.getTitle());
        mergeToggle(merged, "follow_ups", request.getFollowUps());
        mergeToggle(merged, "tags", request.getTags());
        mergeToggle(merged, "emoji", request.getEmoji());
        mergeToggle(merged, "queries", request.getQueries());
        mergeToggle(merged, "auto", request.getAuto());
        mergeToggle(merged, "moa", request.getMoa());

        saveConfigMap(merged);
        return toResponse(merged);
    }

    /**
     * 判断指定任务类型当前是否启用。
     * 任务接口可用这个开关做统一拦截。
     */
    @SuppressWarnings("unchecked")
    public boolean isEnabled(String taskKey) {
        Object configItem = loadConfigMap().get(taskKey);
        if (configItem instanceof Map<?, ?> itemMap) {
            Object enabled = ((Map<String, Object>) itemMap).get("enabled");
            return !Boolean.FALSE.equals(enabled);
        }
        return true;
    }

    private Map<String, Object> loadConfigMap() {
        Map<String, Object> defaults = defaultConfigMap();
        SystemConfigEntry entry;
        try {
            entry = systemConfigRepository.findByConfigKey(TASK_CONFIG_KEY);
        } catch (Exception exception) {
            // 第二阶段文档虽然要求走 system_config，但运行环境可能还没有同步表结构或初始化数据。
            // 这里先对读取异常做默认值回退，避免任务接口因此整体不可用。
            return defaults;
        }

        if (entry == null || entry.getConfigValue() == null || entry.getConfigValue().isEmpty()) {
            return defaults;
        }

        Map<String, Object> merged = new LinkedHashMap<>(defaults);
        merged.putAll(entry.getConfigValue());
        return merged;
    }

    private void saveConfigMap(Map<String, Object> configMap) {
        long now = Instant.now().toEpochMilli();
        SystemConfigEntry existing = systemConfigRepository.findByConfigKey(TASK_CONFIG_KEY);

        if (existing == null) {
            systemConfigRepository.insert(SystemConfigEntry.builder()
                    .id("cfg_" + UUID.randomUUID().toString().replace("-", ""))
                    .configKey(TASK_CONFIG_KEY)
                    .configValue(configMap)
                    .description("第二阶段任务模块开关配置")
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
            return;
        }

        existing.setConfigValue(configMap);
        existing.setDescription("第二阶段任务模块开关配置");
        existing.setUpdatedAt(now);
        systemConfigRepository.updateByConfigKey(existing);
    }

    private void mergeToggle(Map<String, Object> target, String key, TaskToggleItem item) {
        if (item == null || item.getEnabled() == null) {
            return;
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("enabled", item.getEnabled());
        target.put(key, value);
    }

    private Map<String, Object> defaultConfigMap() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("title", enabledItemMap(true));
        config.put("follow_ups", enabledItemMap(true));
        config.put("tags", enabledItemMap(true));
        config.put("emoji", enabledItemMap(true));
        config.put("queries", enabledItemMap(true));
        config.put("auto", enabledItemMap(true));
        config.put("moa", enabledItemMap(true));
        return config;
    }

    private Map<String, Object> enabledItemMap(boolean enabled) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("enabled", enabled);
        return item;
    }

    @SuppressWarnings("unchecked")
    private TaskConfigResponse toResponse(Map<String, Object> configMap) {
        return TaskConfigResponse.builder()
                .title(toToggleItem((Map<String, Object>) configMap.get("title")))
                .followUps(toToggleItem((Map<String, Object>) configMap.get("follow_ups")))
                .tags(toToggleItem((Map<String, Object>) configMap.get("tags")))
                .emoji(toToggleItem((Map<String, Object>) configMap.get("emoji")))
                .queries(toToggleItem((Map<String, Object>) configMap.get("queries")))
                .auto(toToggleItem((Map<String, Object>) configMap.get("auto")))
                .moa(toToggleItem((Map<String, Object>) configMap.get("moa")))
                .build();
    }

    private TaskToggleItem toToggleItem(Map<String, Object> itemMap) {
        boolean enabled = itemMap == null || !Boolean.FALSE.equals(itemMap.get("enabled"));
        return TaskToggleItem.builder().enabled(enabled).build();
    }
}
