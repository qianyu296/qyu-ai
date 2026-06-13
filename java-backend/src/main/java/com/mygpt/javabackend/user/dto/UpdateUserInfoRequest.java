package com.mygpt.javabackend.user.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示当前用户资料更新请求。
 * 第一阶段先支持 location、bio 以及账户页已在使用的扩展资料字段。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateUserInfoRequest {

    private String location;
    private String bio;
    private String gender;
    private String dateOfBirth;
}
