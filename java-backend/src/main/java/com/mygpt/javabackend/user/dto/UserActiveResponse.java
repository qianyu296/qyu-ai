package com.mygpt.javabackend.user.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示用户当前是否可用的状态响应。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserActiveResponse {

    private boolean active;
}
