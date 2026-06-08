package com.mygpt.javabackend.task.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示单个任务开关配置项。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskToggleItem {

    private Boolean enabled;
}
