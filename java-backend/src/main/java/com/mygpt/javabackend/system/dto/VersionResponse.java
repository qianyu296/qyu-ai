package com.mygpt.javabackend.system.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示应用版本信息，供前端检测部署版本和页面刷新策略使用。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VersionResponse {

    private String version;
    private String deploymentId;
}
