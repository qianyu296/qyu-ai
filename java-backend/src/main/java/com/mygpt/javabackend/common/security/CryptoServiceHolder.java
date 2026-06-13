package com.mygpt.javabackend.common.security;

import org.springframework.stereotype.Component;

/**
 * 为 MyBatis TypeHandler 提供 {@link AesGcmCryptoService} 的静态访问入口。
 *
 * <p>MyBatis 通过注解引用 {@link EncryptedStringTypeHandler} 时会自行用无参构造实例化，
 * 不经过 Spring 容器，无法构造注入。这里在 Spring 启动时把单例写入静态字段，
 * 供 TypeHandler 在运行期读取。
 */
@Component
public class CryptoServiceHolder {

    private static volatile AesGcmCryptoService instance;

    public CryptoServiceHolder(AesGcmCryptoService cryptoService) {
        instance = cryptoService;
    }

    /** 返回当前 Spring 管理的加密服务实例；未初始化时返回 null。 */
    public static AesGcmCryptoService get() {
        return instance;
    }
}
