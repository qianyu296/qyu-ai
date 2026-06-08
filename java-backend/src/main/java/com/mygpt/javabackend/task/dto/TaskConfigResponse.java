package com.mygpt.javabackend.task.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示任务配置返回体。
 * 字段结构与第二阶段 API 文档保持一致，便于前端直接消费。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskConfigResponse {

    private TaskToggleItem title;
    private TaskToggleItem followUps;
    private TaskToggleItem tags;
    private TaskToggleItem emoji;
    private TaskToggleItem queries;
    private TaskToggleItem auto;
    private TaskToggleItem moa;
}
