package com.mygpt.javabackend.task.controller;

import java.util.Map;

import com.mygpt.javabackend.task.dto.GenerateFollowUpsRequest;
import com.mygpt.javabackend.task.dto.GenerateTagsRequest;
import com.mygpt.javabackend.task.dto.GenerateTitleRequest;
import com.mygpt.javabackend.task.dto.TaskCompletionRequest;
import com.mygpt.javabackend.task.dto.TaskConfigResponse;
import com.mygpt.javabackend.task.dto.UpdateTaskConfigRequest;
import com.mygpt.javabackend.task.service.TaskConfigService;
import com.mygpt.javabackend.task.service.TaskService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供第一阶段任务生成接口。
 */
@RestController
@RequestMapping("/api/v1/tasks")
public class TaskController {

    private final TaskService taskService;
    private final TaskConfigService taskConfigService;

    public TaskController(TaskService taskService, TaskConfigService taskConfigService) {
        this.taskService = taskService;
        this.taskConfigService = taskConfigService;
    }

    /**
     * 返回当前任务模块配置。
     * 第二阶段开始把各类自动任务的启用状态显式暴露出来，便于前端按能力开关渲染。
     */
    @GetMapping("/config")
    public TaskConfigResponse getTaskConfig() {
        return taskConfigService.getTaskConfig();
    }

    /**
     * 更新任务模块配置。
     * 当前先支持任务启用开关，后续如果要补更多策略项，再在同一个配置对象中继续扩展。
     */
    @PostMapping("/config/update")
    public TaskConfigResponse updateTaskConfig(@RequestBody UpdateTaskConfigRequest request) {
        return taskConfigService.updateTaskConfig(request);
    }

    /**
     * 生成聊天标题。
     * 返回结构保持 OpenAI 风格，便于前端沿用现有解析逻辑。
     */
    @PostMapping("/title/completions")
    public Map<String, Object> generateTitle(@Valid @RequestBody GenerateTitleRequest request) {
        return taskService.generateTitle(request);
    }

    /**
     * 生成追问建议。
     * 第一阶段先返回稳定的规则生成结果，后续可替换为真实模型调用。
     */
    @PostMapping("/follow_ups/completions")
    public Map<String, Object> generateFollowUps(@Valid @RequestBody GenerateFollowUpsRequest request) {
        return taskService.generateFollowUps(request);
    }

    /**
     * 生成聊天标签。
     * 第一阶段先返回稳定的规则生成结果，便于前端自动标签流程联调。
     */
    @PostMapping("/tags/completions")
    public Map<String, Object> generateTags(@Valid @RequestBody GenerateTagsRequest request) {
        return taskService.generateTags(request);
    }

    /**
     * 生成表情建议。
     * 第二阶段先和其他任务接口共用统一模型网关入口，保持返回结构一致。
     */
    @PostMapping("/emoji/completions")
    public Map<String, Object> generateEmoji(@Valid @RequestBody TaskCompletionRequest request) {
        return taskService.generateEmoji(request);
    }

    /**
     * 生成检索查询建议。
     */
    @PostMapping("/queries/completions")
    public Map<String, Object> generateQueries(@Valid @RequestBody TaskCompletionRequest request) {
        return taskService.generateQueries(request);
    }

    /**
     * 生成自动处理建议。
     */
    @PostMapping("/auto/completions")
    public Map<String, Object> generateAuto(@Valid @RequestBody TaskCompletionRequest request) {
        return taskService.generateAuto(request);
    }

    /**
     * 生成多代理分析建议。
     */
    @PostMapping("/moa/completions")
    public Map<String, Object> generateMoa(@Valid @RequestBody TaskCompletionRequest request) {
        return taskService.generateMoa(request);
    }
}
