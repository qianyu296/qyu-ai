package com.mygpt.javabackend.model.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示前端模型列表接口的统一响应结构。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelListResponse<T> {

    private List<T> data;
}
