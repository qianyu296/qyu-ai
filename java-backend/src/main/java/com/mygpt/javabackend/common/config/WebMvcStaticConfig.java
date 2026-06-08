package com.mygpt.javabackend.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebMvcStaticConfig implements WebMvcConfigurer {

    /**
     * 注册静态资源映射，让后端能够通过固定 URL 对外提供 classpath 下的静态文件。
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 将 /static/** 映射到 Spring Boot 常用静态资源目录，便于后续挂载图片、脚本或样式文件。
        registry.addResourceHandler("/static/**")
                .addResourceLocations(
                        "classpath:/static/",
                        "classpath:/public/",
                        "classpath:/META-INF/resources/"
                );
    }
}
