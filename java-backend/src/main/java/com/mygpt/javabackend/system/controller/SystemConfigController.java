package com.mygpt.javabackend.system.controller;

import java.util.Map;

import com.mygpt.javabackend.system.dto.BackendConfigResponse;
import com.mygpt.javabackend.system.dto.CommunitySharingResponse;
import com.mygpt.javabackend.system.dto.VersionResponse;
import com.mygpt.javabackend.system.service.SystemConfigService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class SystemConfigController {

    private final SystemConfigService systemConfigService;

    public SystemConfigController(SystemConfigService systemConfigService) {
        this.systemConfigService = systemConfigService;
    }

    /**
     * 返回前端启动阶段必须依赖的系统配置对象。
     */
    @GetMapping("/config")
    public BackendConfigResponse getConfig() {
        return systemConfigService.getBackendConfig();
    }

    /**
     * 返回当前部署版本和部署标识，供前端判断是否需要刷新资源。
     */
    @GetMapping("/version")
    public VersionResponse getVersion() {
        return systemConfigService.getVersion();
    }

    /**
     * 返回可供前端“更新日志”弹窗渲染的简化 changelog 数据。
     */
    @GetMapping("/changelog")
    public Map<String, Map<String, Object>> getChangelog() {
        return systemConfigService.getChangelog();
    }

    /**
     * 返回社区分享功能当前是否启用。
     */
    @GetMapping("/community_sharing")
    public CommunitySharingResponse getCommunitySharingStatus() {
        return systemConfigService.getCommunitySharingStatus();
    }

    /**
     * 切换社区分享功能开关，当前阶段仅用于前端调试。
     */
    @GetMapping("/community_sharing/toggle")
    public CommunitySharingResponse toggleCommunitySharingStatus() {
        return systemConfigService.toggleCommunitySharingStatus();
    }
}
