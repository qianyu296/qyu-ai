package com.mygpt.javabackend.common.security;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/**
 * MyBatis 字段级加密 TypeHandler：写库前加密、读库后解密。
 *
 * <p>仅挂在需要加密的列（如 {@code openai_upstream.api_key}）上，不做全局注册，
 * 避免影响其他字符串列。MyBatis 通过注解引用本类时会自行实例化（不走 Spring 注入），
 * 因此加密能力由 {@link AesGcmCryptoService} 的静态持有者提供。
 */
public class EncryptedStringTypeHandler extends BaseTypeHandler<String> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType)
            throws SQLException {
        ps.setString(i, crypto().encrypt(parameter));
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return crypto().decrypt(rs.getString(columnName));
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return crypto().decrypt(rs.getString(columnIndex));
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return crypto().decrypt(cs.getString(columnIndex));
    }

    private AesGcmCryptoService crypto() {
        AesGcmCryptoService service = CryptoServiceHolder.get();
        if (service == null) {
            throw new IllegalStateException("AesGcmCryptoService 尚未初始化，无法处理加密字段");
        }
        return service;
    }
}
