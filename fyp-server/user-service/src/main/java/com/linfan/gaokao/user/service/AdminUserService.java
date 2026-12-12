package com.linfan.gaokao.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.Constants;
import com.linfan.gaokao.common.PageResult;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.user.entity.SysUser;
import com.linfan.gaokao.user.mapper.SysUserMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理后台-用户管理服务（模块10）。
 */
@Service
public class AdminUserService {

    /** 临时密码字符集（去掉易混淆字符） */
    private static final String TEMP_PASSWORD_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    private final StringRedisTemplate redis;

    public AdminUserService(SysUserMapper userMapper, PasswordEncoder passwordEncoder, StringRedisTemplate redis) {
        this.redis = redis;
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * 用户统计：总数、各角色数量、启用/禁用数量。
     */
    public Map<String, Object> stats() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", userMapper.selectCount(null));
        result.put("students", countByRole(Constants.ROLE_STUDENT));
        result.put("parents", countByRole(Constants.ROLE_PARENT));
        result.put("admins", countByRole(Constants.ROLE_ADMIN));
        result.put("active", userMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getStatus, 1)));
        result.put("disabled", userMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getStatus, 0)));
        return result;
    }

    /**
     * 用户分页列表（不返回密码哈希）。
     */
    public PageResult<Map<String, Object>> page(String keyword, String role, long page, long size) {
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            final String kw = keyword.trim();
            wrapper.and(w -> w.like(SysUser::getUsername, kw)
                    .or().like(SysUser::getEmail, kw));
        }
        if (StringUtils.hasText(role)) {
            wrapper.eq(SysUser::getRole, role.trim());
        }
        wrapper.orderByDesc(SysUser::getCreatedAt);
        Page<SysUser> result = userMapper.selectPage(new Page<>(page, size), wrapper);
        List<Map<String, Object>> records = new ArrayList<>();
        for (SysUser user : result.getRecords()) {
            records.add(toVO(user));
        }
        return PageResult.of(result.getTotal(), page, size, records);
    }

    /**
     * 启用/禁用用户（不允许禁用当前登录的管理员账号）。
     */
    @Transactional
    public Map<String, Object> updateStatus(Long userId, Integer status) {
        if (status == null || (status != 0 && status != 1)) {
            throw new BizException("状态参数不合法：0=禁用，1=启用");
        }
        SysUser user = requireUser(userId);
        if (status == 0 && userId.equals(UserContext.getUserId())) {
            throw new BizException("不能禁用当前登录的管理员账号");
        }
        SysUser changes = new SysUser();
        changes.setId(userId);
        changes.setStatus(status);
        userMapper.updateById(changes);
        if (status == 0) redis.delete(Constants.SESSION_GROUP + userId);
        user.setStatus(status);
        return toVO(user);
    }

    /**
     * 管理员重置用户密码：生成一次性随机临时密码，返回给管理员告知用户。
     * 不再使用固定的 123456，避免重置后所有账号密码相同。
     */
    @Transactional
    public Map<String, Object> resetPassword(Long userId) {
        SysUser user = requireUser(userId);
        String temporaryPassword = generateTemporaryPassword();
        SysUser changes = new SysUser();
        changes.setId(userId);
        changes.setPasswordHash(passwordEncoder.encode(temporaryPassword));
        changes.setTemporaryPasswordExpiresAt(LocalDateTime.now().plusMinutes(30));
        userMapper.updateById(changes);
        redis.delete(Constants.SESSION_GROUP + userId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("username", user.getUsername());
        result.put("temporaryPassword", temporaryPassword);
        result.put("expiresAt", changes.getTemporaryPasswordExpiresAt());
        result.put("message", "临时密码 30 分钟内有效，登录后仅能修改密码");
        return result;
    }

    private String generateTemporaryPassword() {
        StringBuilder sb = new StringBuilder("Gk@");
        for (int i = 0; i < 7; i++) {
            sb.append(TEMP_PASSWORD_CHARS.charAt(RANDOM.nextInt(TEMP_PASSWORD_CHARS.length())));
        }
        return sb.toString();
    }

    private SysUser requireUser(Long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException("用户不存在");
        }
        return user;
    }

    private long countByRole(String role) {
        Long count = userMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getRole, role));
        return count == null ? 0 : count;
    }

    private Map<String, Object> toVO(SysUser user) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", user.getId());
        map.put("username", user.getUsername());
        map.put("email", user.getEmail());
        map.put("role", user.getRole());
        map.put("status", user.getStatus());
        map.put("lastLoginTime", user.getLastLoginTime());
        map.put("createdAt", user.getCreatedAt());
        return map;
    }
}
