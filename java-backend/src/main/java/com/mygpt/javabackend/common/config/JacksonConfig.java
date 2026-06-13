package com.mygpt.javabackend.common.config;

import java.text.SimpleDateFormat;
import java.util.TimeZone;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class JacksonConfig {

    /**
     * 统一定制 Jackson 的序列化和反序列化行为，避免各接口输出格式不一致。
     */
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer jackson2ObjectMapperBuilderCustomizer() {
        return builder -> {
            // 统一按东八区处理日期时间，和当前项目的默认运行时区保持一致。
            builder.timeZone(TimeZone.getTimeZone("Asia/Shanghai"));
            // Date 类型默认按可读字符串输出，避免直接返回时间戳影响调试。
            builder.dateFormat(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss"));
            // 统一使用 snake_case，与 API 文档中的 JSON 字段命名保持一致。
            builder.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
            // 返回 JSON 时忽略 null 字段，减少无意义空值噪音。
            builder.serializationInclusion(JsonInclude.Include.NON_NULL);
            // 避免将日期序列化成时间戳数组或毫秒值，优先输出可读格式。
            builder.featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
            // 前端字段扩展较快，先允许出现未知字段，降低联调时的反序列化失败概率。
            builder.featuresToDisable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        };
    }
}
