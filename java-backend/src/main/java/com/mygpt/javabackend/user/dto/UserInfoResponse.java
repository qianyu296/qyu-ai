package com.mygpt.javabackend.user.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示当前用户资料响应。
 * 第一阶段先覆盖前端已明确依赖的基础字段，并兼容扩展资料字段。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserInfoResponse {

    private String id;
    private String name;
    private String email;
    private String role;
    private String timezone;
    private String location;
    private String profileImageUrl;
    private String bio;
    private String gender;
    private String dateOfBirth;
}
