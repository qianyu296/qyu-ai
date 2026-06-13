package com.mygpt.javabackend.common.util;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/**
 * 负责在 MyBatis 和数据库之间转换 JSON 数组字段。
 * 第一阶段主要用于 models、tags、files 这类列表型快照字段。
 */
public class JsonListTypeHandler extends BaseTypeHandler<List<Object>> {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final TypeReference<List<Object>> LIST_TYPE_REFERENCE = new TypeReference<>() {
    };

    @Override
    public void setNonNullParameter(
            PreparedStatement ps,
            int i,
            List<Object> parameter,
            JdbcType jdbcType
    ) throws SQLException {
        try {
            ps.setString(i, OBJECT_MAPPER.writeValueAsString(parameter));
        } catch (IOException exception) {
            throw new SQLException("无法将列表序列化为 JSON", exception);
        }
    }

    @Override
    public List<Object> getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return parseJson(rs.getString(columnName));
    }

    @Override
    public List<Object> getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return parseJson(rs.getString(columnIndex));
    }

    @Override
    public List<Object> getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return parseJson(cs.getString(columnIndex));
    }

    private List<Object> parseJson(String json) throws SQLException {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            return OBJECT_MAPPER.readValue(json, LIST_TYPE_REFERENCE);
        } catch (IOException exception) {
            throw new SQLException("无法将 JSON 反序列化为列表", exception);
        }
    }
}
