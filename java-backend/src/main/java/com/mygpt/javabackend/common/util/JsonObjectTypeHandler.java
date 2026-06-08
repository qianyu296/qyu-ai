package com.mygpt.javabackend.common.util;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/**
 * 负责在 MyBatis 和数据库之间转换 JSON 对象字段。
 * 与仅面向权限字段的 JsonMapTypeHandler 相比，这里更偏通用对象场景，例如 chat 快照和 params。
 */
public class JsonObjectTypeHandler extends BaseTypeHandler<Map<String, Object>> {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE_REFERENCE = new TypeReference<>() {
    };

    @Override
    public void setNonNullParameter(
            PreparedStatement ps,
            int i,
            Map<String, Object> parameter,
            JdbcType jdbcType
    ) throws SQLException {
        try {
            ps.setString(i, OBJECT_MAPPER.writeValueAsString(parameter));
        } catch (IOException exception) {
            throw new SQLException("无法将对象序列化为 JSON", exception);
        }
    }

    @Override
    public Map<String, Object> getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return parseJson(rs.getString(columnName));
    }

    @Override
    public Map<String, Object> getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return parseJson(rs.getString(columnIndex));
    }

    @Override
    public Map<String, Object> getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return parseJson(cs.getString(columnIndex));
    }

    private Map<String, Object> parseJson(String json) throws SQLException {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>(Collections.emptyMap());
        }
        try {
            return OBJECT_MAPPER.readValue(json, MAP_TYPE_REFERENCE);
        } catch (IOException exception) {
            throw new SQLException("无法将 JSON 反序列化为对象", exception);
        }
    }
}
