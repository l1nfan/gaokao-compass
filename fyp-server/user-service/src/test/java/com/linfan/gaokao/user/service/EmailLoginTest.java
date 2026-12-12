package com.linfan.gaokao.user.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.linfan.gaokao.common.GlobalExceptionHandler;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.user.config.AdminInitializer;
import com.linfan.gaokao.user.controller.AuthController;
import com.linfan.gaokao.user.entity.SysUser;
import com.linfan.gaokao.user.mapper.SysUserMapper;
import org.apache.ibatis.mapping.Environment;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.sql.Connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.matchesPattern;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** 真实 MVC 校验、MyBatis 查询和唯一键，使用内存库及本地模拟验证码。 */
class EmailLoginTest {
    private static final String LOGIN = """
            {"email":"  Family@Example.ORG ","password":"demo123"}
            """;
    private static final String REGISTER = """
            {"email":" Family@example.org ","password":"demo123","role":"PARENT","code":"123456"}
            """;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(4);
    private Connection connection;
    private SysUserMapper users;
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() throws Exception {
        JdbcDataSource db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:email_login;MODE=MySQL");
        connection = db.getConnection();
        try (var stmt = connection.createStatement()) {
            stmt.execute("""
                    CREATE TABLE sys_user (
                        id BIGINT PRIMARY KEY AUTO_INCREMENT, username VARCHAR(50) NOT NULL UNIQUE,
                        email VARCHAR(100) NOT NULL UNIQUE, password_hash VARCHAR(100) NOT NULL,
                        role VARCHAR, status INT, last_login_time TIMESTAMP, temporary_password_expires_at TIMESTAMP,
                        created_at TIMESTAMP, updated_at TIMESTAMP)
                    """);
        }
        MybatisConfiguration config = new MybatisConfiguration();
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), db));
        config.addMapper(SysUserMapper.class);
        users = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config))
                .getMapper(SysUserMapper.class);
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get("captcha:mock:email:REGISTER:family@example.org")).thenReturn("123456");
        when(values.get("captcha:mock:email:RESET:family@example.org")).thenReturn("234567");
        AuthService auth = new AuthService(users, null, passwords, redis, null, environment, true, false);
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(auth))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @AfterEach
    void close() throws Exception {
        UserContext.clear();
        connection.close();
    }

    private ResultActions request(String action, String payload, int code) throws Exception {
        return mvc.perform(post("/api/user/auth/" + action)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void registrationRequiresVerifiedEmailAndLoginNeverUsesUsername() throws Exception {
        request("register", """
                {"username":"legacy","password":"demo123"}
                """, 400);
        request("register", LOGIN, 400);
        request("register", REGISTER.replace("123456", "000000"), 1);
        request("register", REGISTER, 0)
                .andExpect(jsonPath("$.data.email").value("family@example.org"))
                .andExpect(jsonPath("$.data.username").value(matchesPattern("家长_[0-9]{8}")));
        request("register", REGISTER, 1);
        request("login", """
                {"username":"family@example.org","password":"demo123"}
                """, 400);
        request("login", LOGIN.replace("Family@Example.ORG", users.selectById(1L).getUsername()), 400);
        request("login", LOGIN.replace("demo123", "incorrect"), 1);
        request("login", LOGIN, 0)
                .andExpect(jsonPath("$.data.user.id").value(1))
                .andExpect(jsonPath("$.data.user.keys()",
                        containsInAnyOrder("id", "username", "role", "email", "profile", "mustChangePassword")));
        SysUser disabled = new SysUser();
        disabled.setId(1L);
        disabled.setStatus(0);
        users.updateById(disabled);
        request("login", LOGIN, 1);
    }

    @Test
    void recoveryRequiresAValidEmailEvenInLocalMode() throws Exception {
        request("email-code", """
                {"scene":"RESET"}
                """, 400);
        request("email-code", """
                {"scene":"RESET","email":"13000000000"}
                """, 400);
        request("reset-password", """
                {"code":"234567","newPassword":"updated123"}
                """, 400);
        request("reset-password", """
                {"email":"13000000000","code":"234567","newPassword":"updated123"}
                """, 400);
    }

    @Test
    void renameIsScopedToTheSessionAndPreservesEmailLoginAndRecovery() throws Exception {
        request("register", REGISTER, 0);
        String name = """
                {"username":" 星辰_02 ","id":99,"email":"other@example.org","role":"ADMIN"}
                """;
        request("change-username", name, 401);
        UserContext.set(new UserContext.LoginUser(1L, "PARENT", "session"));
        request("change-username", "{\"username\":\"x\"}", 400);
        request("change-username", "{\"username\":\"a@b.com\"}", 400);
        request("change-username", name, 0)
                .andExpect(jsonPath("$.data.username").value("星辰_02"))
                .andExpect(jsonPath("$.data.email").value("family@example.org"))
                .andExpect(jsonPath("$.data.role").value("PARENT"));
        request("change-username", name, 0);
        request("login", LOGIN, 0).andExpect(jsonPath("$.data.user.username").value("星辰_02"));
        request("reset-password", """
                {"email":" FAMILY@example.org ","code":"234567","newPassword":"updated123"}
                """, 0);
        request("login", LOGIN, 1);
        request("login", LOGIN.replace("demo123", "updated123"), 0)
                .andExpect(jsonPath("$.data.user.username").value("星辰_02"));
    }

    @Test
    void renamingAdminCannotCreateAnotherAdminAndNameConflictsAreReported() throws Exception {
        AdminInitializer initializer = new AdminInitializer(users, passwords, new org.springframework.mock.env.MockEnvironment());
        ReflectionTestUtils.setField(initializer, "initPassword", "demo123");
        ReflectionTestUtils.setField(initializer, "initEmail", " Admin@Example.com ");
        initializer.run(null);
        UserContext.set(new UserContext.LoginUser(1L, "ADMIN", "session"));
        String name = "{\"username\":\"站点管理\"}";
        request("change-username", name, 0);
        initializer.run(null);
        assertThat(users.selectCount(null)).isEqualTo(1);
        request("login", LOGIN.replace("Family@Example.ORG", "admin@example.com"), 0)
                .andExpect(jsonPath("$.data.user.role").value("ADMIN"));
        request("register", REGISTER, 0);
        UserContext.set(new UserContext.LoginUser(2L, "PARENT", "another"));
        request("change-username", name, 1)
                .andExpect(jsonPath("$.message").value("用户名已被使用，请换一个"));
        assertThat(users.selectById(2L).getUsername()).startsWith("家长_");
    }
}
