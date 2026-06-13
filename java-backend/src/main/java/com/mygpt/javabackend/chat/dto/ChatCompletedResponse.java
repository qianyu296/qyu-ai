package com.mygpt.javabackend.chat.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示聊天完成收尾接口的响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatCompletedResponse {

    private boolean success;
    private String chatId;
    private String id;
    private String title;
    private Long updatedAt;
}
