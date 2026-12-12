package com.linfan.gaokao.user.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.user.dto.EmailCodeRequest;
import com.linfan.gaokao.user.dto.ResetPasswordRequest;
import com.linfan.gaokao.user.entity.SysUser;
import com.linfan.gaokao.user.mapper.SysUserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AuthServiceTest {
    private final SysUserMapper users = mock(SysUserMapper.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final JavaMailSender sender = mock(JavaMailSender.class);

    private AuthService service(boolean mockCodes, boolean mailEnabled, String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return new AuthService(users, null, null, redis, sender, environment, mockCodes, mailEnabled);
    }

    private EmailCodeRequest request() {
        EmailCodeRequest request = new EmailCodeRequest();
        request.setEmail("test@example.org");
        request.setScene("REGISTER");
        return request;
    }

    @Test
    void bothIssuanceAndResetAreDisabledOutsideExplicitLocalMode() {
        for (AuthService auth : new AuthService[]{
                service(false, false), service(true, false), service(false, false, "local"),
                service(true, false, "local", "production"), service(true, false, "production")}) {
            assertThatThrownBy(() -> auth.sendEmailCode(request())).isInstanceOf(BizException.class);
            ResetPasswordRequest reset = new ResetPasswordRequest();
            reset.setEmail("test@example.org");
            reset.setCode("123456");
            reset.setNewPassword("updated123");
            assertThatThrownBy(() -> auth.resetPassword(reset)).hasMessageContaining("暂未启用");
        }
        verifyNoInteractions(users, redis, sender);
    }

    @Test
    @SuppressWarnings("unchecked")
    void onlyLocalDemoCanReturnCodes() {
        AuthService local = service(true, false, "local");
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        assertThat(local.sendEmailCode(request())).containsEntry("mock", true).containsKey("code");
        when(users.selectOne(any())).thenReturn(new SysUser());
        EmailCodeRequest reset = request();
        reset.setScene("RESET");
        assertThat(local.sendEmailCode(reset)).containsEntry("mock", true).containsKey("code");
        verifyNoInteractions(sender);
    }

    @Test
    void demoEmailAddressesNeverSendPhysicalMail() {
        AuthService live = service(false, true);
        EmailCodeRequest req = request();
        req.setScene("RESET");
        for (String email : new String[]{" Admin@Example.com ", "stu001@example.com", "test@example.invalid"}) {
            req.setEmail(email);
            assertThatThrownBy(() -> live.sendEmailCode(req)).hasMessageContaining("演示邮箱");
        }
        verifyNoInteractions(users, redis, sender);
    }

    @Test
    @SuppressWarnings("unchecked")
    void liveMailNeverReturnsCodeEvenWhenMockRequestedLocally() {
        AuthService live = service(true, true, "local");
        ReflectionTestUtils.setField(live, "mailFrom", "sender@example.org");
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        assertThat(live.sendEmailCode(request())).containsEntry("mock", false).doesNotContainKey("code");
        verify(sender).send(any(SimpleMailMessage.class));
    }
}
