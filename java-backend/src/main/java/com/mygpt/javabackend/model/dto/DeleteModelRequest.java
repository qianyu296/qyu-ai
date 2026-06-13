package com.mygpt.javabackend.model.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示删除模型的请求体。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeleteModelRequest {

    private String id;
}
