package com.mygpt.javabackend.system.dto;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示前端启动阶段依赖的系统配置对象，字段结构尽量贴近现有前端读取方式。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BackendConfigResponse {

    private boolean status;
    private String name;
    private String version;
    private Boolean onboarding;
    private String defaultLocale;
    private String defaultModels;
    private String defaultPinnedModels;
    private List<PromptSuggestion> defaultPromptSuggestions;
    private Integer userCount;
    private Features features;
    private OAuthConfig oauth;
    private MetadataConfig metadata;
    private UiConfig ui;
    private BrandingConfig branding;
    private Map<String, Object> licenseMetadata;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Features {

        private boolean auth;
        private boolean authTrustedHeader;
        private boolean enableApiKeys;
        private boolean enableSignup;
        private boolean enableSignupPasswordConfirmation;
        private boolean enableLoginForm;
        private boolean enablePasswordChangeForm;
        private boolean enableWebsocket;
        private boolean enableWebSearch;
        private boolean enableGoogleDriveIntegration;
        private boolean enableOnedriveIntegration;
        private boolean enableImageGeneration;
        private boolean enableAdminExport;
        private boolean enableAdminChatAccess;
        private boolean enableAdminAnalytics;
        private boolean enableCommunitySharing;
        private boolean enableMemories;
        private boolean enableAutocompleteGeneration;
        private boolean enableDirectConnections;
        private boolean enableVersionUpdateCheck;
        private int folderMaxFileCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OAuthConfig {

        private Map<String, String> providers;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UiConfig {

        private String pendingUserOverlayTitle;
        private String pendingUserOverlayContent;
        private String responseWatermark;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MetadataConfig {

        private String loginFooter;
        private String authLogoPosition;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BrandingConfig {

        private String appName;
        private String appLogoUrl;
        private String faviconUrl;
        private String defaultUserAvatarUrl;
        private String defaultModelAvatarUrl;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PromptSuggestion {

        private String content;
        private List<String> title;
    }
}
