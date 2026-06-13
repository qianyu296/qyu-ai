package com.mygpt.javabackend.task.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示任务配置更新请求。
 * 第二阶段允许前端只更新其中一部分任务开关，因此所有字段都保持可选。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateTaskConfigRequest {

    private TaskToggleItem title;
    private TaskToggleItem followUps;
    private TaskToggleItem tags;
    private TaskToggleItem emoji;
    private TaskToggleItem queries;
    private TaskToggleItem auto;
    private TaskToggleItem moa;
}
