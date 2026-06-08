package com.mygpt.javabackend.system.controller;

import java.util.List;

import com.mygpt.javabackend.system.dto.GroupOptionResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 兼容前端管理设置页的用户组列表接口。
 * 当前项目尚未实现用户组管理，先返回空列表，避免请求被静态资源处理器接管。
 */
@RestController
@RequestMapping("/api/v1/groups")
public class GroupController {

    @GetMapping({"", "/"})
    public List<GroupOptionResponse> listGroups() {
        return List.of();
    }
}
