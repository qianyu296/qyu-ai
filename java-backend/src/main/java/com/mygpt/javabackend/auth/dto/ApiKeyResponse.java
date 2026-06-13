package com.mygpt.javabackend.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 返回给前端的 API Key 结构。
 */
@Data
@AllArgsConstructor
public class ApiKeyResponse {

    private String apiKey;
}
