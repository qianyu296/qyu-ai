package com.mygpt.javabackend.chat.dto;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 阶段 4 内部会话窗口响应。
 * items 始终按时间从旧到新返回，pageInfo 描述窗口两侧是否还有更多消息。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatMessagesWindowResponse {

    private List<Map<String, Object>> items;

    private Map<String, Object> pageInfo;
}
