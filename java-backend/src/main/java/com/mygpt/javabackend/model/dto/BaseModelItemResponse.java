package com.mygpt.javabackend.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示基础模型列表中的单个模型项。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BaseModelItemResponse {

    private String id;
    private String name;
}
