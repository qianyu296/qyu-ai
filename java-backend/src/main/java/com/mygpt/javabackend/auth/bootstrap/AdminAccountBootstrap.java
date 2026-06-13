package com.mygpt.javabackend.auth.bootstrap;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.UUID;

import com.mygpt.javabackend.auth.entity.AuthUser;
import com.mygpt.javabackend.auth.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 启动时确保系统至少有一个管理员，且绝不使用硬编码弱口令。
 *
 * <p>规则：
 * <ul>
 *   <li>已存在有效管理员 → 不做任何事（绝不改动既有账号密码）。</li>
 *   <li>不存在管理员且配置了 {@code app.security.admin.password} → 用该密码创建初始管理员。</li>
 *   <li>不存在管理员且未配置密码 → 生成一次性强随机密码，创建管理员并在日志打印一次，
 *       同时强提示尽快登录修改。</li>
 * </ul>
 *
 * <p>这样替代了早期 schema 里 {@code admin@example.com / 123456} 的弱口令种子：
 * 全新部署不会再出现可被爆破的默认口令，注册接口又只能创建普通用户，必须由此引导首个管理员。
 */
@Component
@Order(100)
public class AdminAccountBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminAccountBootstrap.class);
    private static final String DEFAULT_PROFILE_IMAGE_URL = "/static/qyu-user-avatar.svg";
    // 随机口令使用的字符集：去掉了易混淆字符（0/O、1/l/I），便于运维一次性手抄。
    private static final String PASSWORD_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*";
    private static final int GENERATED_PASSWORD_LENGTH = 20;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String adminEmail;
    private final String adminName;
    private final String configuredPassword;
    private final SecureRandom secureRandom = new SecureRandom();

    public AdminAccountBootstrap(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            @Value("${app.security.admin.email:admin@qyu.ai}") String adminEmail,
            @Value("${app.security.admin.name:Administrator}") String adminName,
            @Value("${app.security.admin.password:}") String configuredPassword
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.adminEmail = adminEmail;
        this.adminName = adminName;
        this.configuredPassword = configuredPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (userRepository.countActiveAdmins() > 0) {
                // 已有管理员，绝不触碰既有账号；存量弱口令需管理员登录后自行修改。
                return;
            }

            String email = StringUtils.hasText(adminEmail) ? adminEmail.trim().toLowerCase() : "admin@qyu.ai";
            if (userRepository.findByEmail(email) != null) {
                // 邮箱已被占用（可能是普通用户），不擅自提权或覆盖，交由运维处理。
                log.warn("未创建初始管理员：邮箱 {} 已存在但其角色不是 admin，请人工确认。", email);
                return;
            }

            boolean generated = !StringUtils.hasText(configuredPassword);
            String rawPassword = generated ? generateStrongPassword() : configuredPassword;

            long now = System.currentTimeMillis();
            AuthUser admin = AuthUser.builder()
                    .id("u_" + UUID.randomUUID().toString().replace("-", ""))
                    .email(email)
                    .passwordHash(passwordEncoder.encode(rawPassword))
                    .name(StringUtils.hasText(adminName) ? adminName : "Administrator")
                    .role("admin")
                    .status("active")
                    .profileImageUrl(DEFAULT_PROFILE_IMAGE_URL)
                    .timezone("Asia/Shanghai")
                    .permissionsJson(Collections.emptyMap())
                    .lastLoginAt(null)
                    .createdAt(now)
                    .updatedAt(now)
                    .deleted(false)
                    .build();
            userRepository.insert(admin);

            if (generated) {
                // 仅在生成随机口令时打印一次，方便首次登录；配置口令时绝不回显。
                log.warn("================ 初始管理员已创建 ================");
                log.warn("邮箱: {}", email);
                log.warn("临时密码: {}", rawPassword);
                log.warn("请立即登录并修改密码；该密码仅本次启动打印，不会再次显示。");
                log.warn("可通过环境变量 APP_SECURITY_ADMIN_PASSWORD 预设密码以避免随机生成。");
                log.warn("=================================================");
            } else {
                log.info("初始管理员已创建：{}（使用配置的 app.security.admin.password）。", email);
            }
        } catch (Exception ex) {
            // 引导失败不应阻断应用启动（如 sys_user 表尚未建好），记录后由运维介入。
            log.error("初始管理员引导执行失败：{}", ex.getMessage(), ex);
        }
    }

    private String generateStrongPassword() {
        StringBuilder builder = new StringBuilder(GENERATED_PASSWORD_LENGTH);
        for (int i = 0; i < GENERATED_PASSWORD_LENGTH; i++) {
            builder.append(PASSWORD_ALPHABET.charAt(secureRandom.nextInt(PASSWORD_ALPHABET.length())));
        }
        return builder.toString();
    }
}
