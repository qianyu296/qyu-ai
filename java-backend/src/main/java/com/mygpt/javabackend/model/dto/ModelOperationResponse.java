package com.mygpt.javabackend.model.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示模型模块中的简单操作结果。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ModelOperationResponse {

    private boolean success;

    public static ModelOperationResponse success() {
        return new ModelOperationResponse(true);
    }
}
