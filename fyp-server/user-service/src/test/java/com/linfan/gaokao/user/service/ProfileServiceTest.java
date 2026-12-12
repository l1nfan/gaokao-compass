package com.linfan.gaokao.user.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.user.dto.ProfileUpdateRequest;
import com.linfan.gaokao.user.dto.StudentProfileVO;
import com.linfan.gaokao.user.entity.SysUser;
import com.linfan.gaokao.user.mapper.StudentProfileMapper;
import com.linfan.gaokao.user.mapper.SysUserMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProfileServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private SqlSession session;
    private ProfileService service;

    @BeforeEach
    void setup() throws Exception {
        JdbcDataSource db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:profile;MODE=MySQL");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("test", new JdbcTransactionFactory(), db));
        configuration.addMapper(StudentProfileMapper.class);
        session = new MybatisSqlSessionFactoryBuilder().build(configuration).openSession(true);
        try (var stmt = session.getConnection().createStatement()) {
            stmt.execute("""
                  CREATE TABLE student_profile (
                      id BIGINT PRIMARY KEY AUTO_INCREMENT, user_id BIGINT, real_name VARCHAR, province VARCHAR,
                      exam_year INT, category VARCHAR, subject_choice VARCHAR, score INT, rank_no INT,
                      target_batch VARCHAR, invite_code VARCHAR, preferred_provinces VARCHAR, preferred_majors VARCHAR,
                      preferred_cities VARCHAR, max_tuition INT, preference_note VARCHAR,
                      created_at TIMESTAMP, updated_at TIMESTAMP
                  )
                  """);
            stmt.execute("""
                  INSERT INTO student_profile (user_id, province, exam_year, score, rank_no, max_tuition, invite_code)
                  VALUES (1, '广东', 2026, 600, 30000, 12000, 'ABC123')
                  """);
        }
        SysUser student = new SysUser();
        student.setRole("STUDENT");
        SysUserMapper users = mock(SysUserMapper.class);
        when(users.selectById(1L)).thenReturn(student);
        service = new ProfileService(session.getMapper(StudentProfileMapper.class), users, null);
    }

    @AfterEach
    void closeSession() {
        session.close();
    }

    private StudentProfileVO update(String payload) throws Exception {
        return service.updateMyProfile(1L, json.readValue(payload, ProfileUpdateRequest.class));
    }

    @Test
    void explicitNullClearsFieldsWhileOmittedValuesSurvive() throws Exception {
        StudentProfileVO result = update("{\"rankNo\":null}");
        assertThat(result.getRankNo()).isNull();
        assertThat(result.getScore()).isEqualTo(600);
        assertThat(result.getMaxTuition()).isEqualTo(12000);
        update("{\"score\":null,\"maxTuition\":null,\"examYear\":null}");
        session.clearCache();
        StudentProfileVO saved = service.getMyProfile(1L);
        assertThat(saved.getScore()).isNull();
        assertThat(saved.getRankNo()).isNull();
        assertThat(saved.getExamYear()).isNull();
        assertThat(saved.getMaxTuition()).isNull();
        assertThat(saved.getInviteCode()).isEqualTo("ABC123");
    }

    @Test
    void validatesTheResultingProvinceAndScoreForPartialEdits() throws Exception {
        assertThatThrownBy(() -> update("{\"score\":800}")).isInstanceOf(BizException.class);
        update("{\"province\":\"海南\"}");
        assertThat(update("{\"score\":900}").getScore()).isEqualTo(900);
        assertThatThrownBy(() -> update("{\"province\":\"广东\"}")).isInstanceOf(BizException.class);
        assertThat(update("{\"province\":\"广东\",\"score\":0}").getScore()).isZero();
    }
}
