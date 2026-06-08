package com.mygpt.javabackend.chat.dto;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 会话消息分页响应，items 按时间从旧到新返回。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatMessagesPageResponse {

    private List<Map<String, Object>> items;

    private Boolean hasMore;

    private Long nextBefore;
}
