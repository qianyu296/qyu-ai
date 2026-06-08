package com.mygpt.javabackend.model.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示仅更新模型访问授权配置的请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateModelAccessRequest {

    private String id;
    private String name;
    private List<Object> accessGrants;
}
