package com.mygpt.javabackend.system.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示社区分享开关状态。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CommunitySharingResponse {

    private boolean enabled;
}
