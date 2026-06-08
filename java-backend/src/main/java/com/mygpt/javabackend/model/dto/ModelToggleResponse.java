package com.mygpt.javabackend.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示模型启用状态切换结果。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelToggleResponse {

    private String id;
    private Boolean isActive;
}
