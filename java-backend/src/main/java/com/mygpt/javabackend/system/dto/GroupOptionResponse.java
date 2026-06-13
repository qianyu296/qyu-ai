package com.mygpt.javabackend.system.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 管理设置页默认用户组下拉使用的轻量响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GroupOptionResponse {

    private String id;

    private String name;

    private String description;
}
