package com.linfan.gaokao.user.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linfan.gaokao.common.Constants;
import com.linfan.gaokao.common.DeploymentGuard;
import org.springframework.core.env.Environment;
import com.linfan.gaokao.user.entity.SysUser;
import com.linfan.gaokao.user.mapper.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 仅在没有管理员角色时创建初始账号，已存在的账号由迁移脚本单独处理。
 */
@Component
public class AdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminInitializer.class);

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    @Value("${gaokao.admin.init-email:admin@example.com}")
    private String initEmail;

    @Value("${gaokao.admin.init-password:admin123}")
    private String initPassword;

    private final Environment environment;

    public AdminInitializer(SysUserMapper userMapper, PasswordEncoder passwordEncoder, Environment environment) {
        this.environment = environment;
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        Long exists = userMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getRole, Constants.ROLE_ADMIN));
        if (exists != null && exists > 0) {
            return;
        }
        if (DeploymentGuard.requiresSecrets(environment) && (initPassword.strip().length() < 12
                || initPassword.startsWith("replace_with_") || "admin@example.com".equalsIgnoreCase(initEmail.strip()))) {
            throw new IllegalStateException("首次部署请配置 ADMIN_INIT_EMAIL 和至少 12 位的 ADMIN_INIT_PASSWORD");
        }
        String email = initEmail.strip().toLowerCase(Locale.ROOT);
        if (email.length() > 100 || !email.matches("[^@\\s]+@[^@\\s]+")) {
            throw new IllegalStateException("请为 ADMIN_INIT_EMAIL 设置有效的管理员登录邮箱");
        }
        SysUser admin = new SysUser();
        admin.setUsername("admin");
        admin.setEmail(email);
        admin.setPasswordHash(passwordEncoder.encode(initPassword));
        admin.setRole(Constants.ROLE_ADMIN);
        admin.setStatus(1);
        userMapper.insert(admin);
        log.warn("已创建初始管理员，请使用初始化邮箱登录并尽快修改密码");
    }
}
