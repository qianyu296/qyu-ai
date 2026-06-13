package com.mygpt.javabackend.system.service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import com.mygpt.javabackend.auth.repository.UserRepository;
import com.mygpt.javabackend.system.dto.BackendConfigResponse;
import com.mygpt.javabackend.system.dto.CommunitySharingResponse;
import com.mygpt.javabackend.system.dto.VersionResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 提供前端启动阶段所需的系统配置、版本信息和功能开关数据。
 */
@Service
public class SystemConfigService {

    private final String applicationVersion;
    private final UserRepository userRepository;
    private final AdminConfigService adminConfigService;
    private final AtomicBoolean communitySharingEnabled = new AtomicBoolean(false);

    public SystemConfigService(
            @Value("${app.version:0.0.1-SNAPSHOT}") String applicationVersion,
            UserRepository userRepository,
            AdminConfigService adminConfigService
    ) {
        this.applicationVersion = applicationVersion;
        this.userRepository = userRepository;
        this.adminConfigService = adminConfigService;
    }

    /**
     * 返回前端启动阶段依赖的最小系统配置，字段结构尽量和前端 store 保持一致。
     */
    public BackendConfigResponse getBackendConfig() {
        int userCount = userRepository.countActiveUsers();
        boolean onboarding = userCount == 0;
        String appName = adminConfigService.getAppName();

        return BackendConfigResponse.builder()
                .status(true)
                .name(appName)
                .version(applicationVersion)
                .onboarding(onboarding)
                .defaultLocale("zh-CN")
                // 第一阶段先返回空默认模型，避免前端在模型接口未完全就绪时绑定到不存在的模型 ID。
                .defaultModels("")
                .defaultPinnedModels("")
                .defaultPromptSuggestions(defaultPromptSuggestions())
                .userCount(userCount)
                .features(
                        BackendConfigResponse.Features.builder()
                                .auth(true)
                                .authTrustedHeader(false)
                                .enableApiKeys(true)
                                .enableSignup(true)
                                .enableSignupPasswordConfirmation(false)
                                .enableLoginForm(true)
                                .enablePasswordChangeForm(true)
                                // 当前后端尚未提供 websocket 能力，显式关闭，避免前端按默认值尝试连接。
                                .enableWebsocket(false)
                                .enableWebSearch(adminConfigService.isWebSearchEnabled())
                                .enableGoogleDriveIntegration(false)
                                .enableOnedriveIntegration(false)
                                .enableImageGeneration(false)
                                .enableAdminExport(false)
                                .enableAdminChatAccess(false)
                                .enableAdminAnalytics(false)
                                .enableCommunitySharing(communitySharingEnabled.get())
                                .enableMemories(false)
                                .enableAutocompleteGeneration(false)
                                .enableDirectConnections(false)
                                .enableVersionUpdateCheck(false)
                                .folderMaxFileCount(20)
                                .build()
                )
                .oauth(BackendConfigResponse.OAuthConfig.builder().providers(Collections.emptyMap()).build())
                .metadata(
                        BackendConfigResponse.MetadataConfig.builder()
                                .loginFooter("")
                                .authLogoPosition("")
                                .build()
                )
                .ui(
                        BackendConfigResponse.UiConfig.builder()
                                .pendingUserOverlayTitle("账号待审核")
                                .pendingUserOverlayContent("当前环境为学习版后端，部分功能仍在逐步补齐。")
                                .responseWatermark("")
                                .build()
                )
                .branding(
                        BackendConfigResponse.BrandingConfig.builder()
                                .appName(appName)
                                .appLogoUrl(adminConfigService.getAppLogoUrl())
                                .faviconUrl(adminConfigService.getFaviconUrl())
                                .defaultUserAvatarUrl(adminConfigService.getDefaultUserAvatarUrl())
                                .defaultModelAvatarUrl(adminConfigService.getDefaultModelAvatarUrl())
                                .build()
                )
                .licenseMetadata(Collections.emptyMap())
                .build();
    }

    /**
     * 返回当前部署版本，供前端比较是否需要刷新页面。
     */
    public VersionResponse getVersion() {
        return VersionResponse.builder()
                .version(applicationVersion)
                .deploymentId("java-backend-local")
                .build();
    }

    /**
     * 返回简化版更新日志，满足前端弹窗渲染需要。
     */
    public Map<String, Map<String, Object>> getChangelog() {
        Map<String, Map<String, Object>> changelog = new LinkedHashMap<>();

        Map<String, Object> current = new LinkedHashMap<>();
        current.put("date", "2026-05-08");
        current.put("added", List.of(
                "Spring Boot Java backend bootstrap completed",
                "Auth module with JWT sign-in and sign-up is available",
                "System config endpoints added for frontend startup"
        ));
        current.put("changed", List.of(
                "Security configuration now protects /api/v1/**",
                "Jackson JSON fields now use snake_case naming strategy"
        ));
        current.put("fixed", List.of(
                "MyBatis JSON field mapping for permissions_json"
        ));
        changelog.put(applicationVersion, current);

        return changelog;
    }

    /**
     * 查询社区分享功能当前是否启用。
     */
    public CommunitySharingResponse getCommunitySharingStatus() {
        return new CommunitySharingResponse(communitySharingEnabled.get());
    }

    /**
     * 切换社区分享功能开关，当前阶段先使用内存态保存，便于前端调试。
     */
    public CommunitySharingResponse toggleCommunitySharingStatus() {
        boolean enabled = !communitySharingEnabled.get();
        communitySharingEnabled.set(enabled);
        return new CommunitySharingResponse(enabled);
    }

    private List<BackendConfigResponse.PromptSuggestion> defaultPromptSuggestions() {
        return List.of(
                BackendConfigResponse.PromptSuggestion.builder()
                        .content("帮我总结这段内容的重点")
                        .title(List.of("快速总结", "提炼核心信息"))
                        .build(),
                BackendConfigResponse.PromptSuggestion.builder()
                        .content("请给我一个分步骤的解决方案")
                        .title(List.of("解决方案", "按步骤拆解"))
                        .build()
        );
    }
}
