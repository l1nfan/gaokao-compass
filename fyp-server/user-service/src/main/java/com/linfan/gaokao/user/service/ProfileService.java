package com.linfan.gaokao.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.Constants;
import com.linfan.gaokao.common.ScoreLimits;
import com.linfan.gaokao.user.dto.ProfileUpdateRequest;
import com.linfan.gaokao.user.dto.StudentProfileVO;
import com.linfan.gaokao.user.dto.ParentProfileVO;
import com.linfan.gaokao.user.entity.StudentProfile;
import com.linfan.gaokao.user.entity.SysUser;
import com.linfan.gaokao.user.mapper.StudentProfileMapper;
import com.linfan.gaokao.user.mapper.SysUserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 考生档案服务。考生本人可读写；家长仅能读取已绑定考生的档案。
 */
@Service
public class ProfileService {

    private final StudentProfileMapper profileMapper;
    private final SysUserMapper userMapper;
    private final ParentService parentService;

    public ProfileService(StudentProfileMapper profileMapper,
                          SysUserMapper userMapper,
                          ParentService parentService) {
        this.profileMapper = profileMapper;
        this.userMapper = userMapper;
        this.parentService = parentService;
    }

    /**
     * 查询本人档案。
     */
    public StudentProfileVO getMyProfile(Long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(401, "用户不存在");
        }
        if (!Constants.ROLE_STUDENT.equals(user.getRole())) {
            throw new BizException(403, "仅考生可查看本人档案");
        }
        return StudentProfileVO.from(findProfile(userId));
    }

    /**
     * 更新本人档案。
     */
    @Transactional(rollbackFor = Exception.class)
    public StudentProfileVO updateMyProfile(Long userId, ProfileUpdateRequest req) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(401, "用户不存在");
        }
        if (!Constants.ROLE_STUDENT.equals(user.getRole())) {
            throw new BizException(403, "仅考生可修改本人档案");
        }

        StudentProfile saved = findProfile(userId);
        ScoreLimits.validate(saved == null || req.getProvince() != null ? req.getProvince() : saved.getProvince(),
                saved == null || req.hasScore() ? req.getScore() : saved.getScore());
        StudentProfile profile = new StudentProfile();
        profile.setUserId(userId);
        profile.setRealName(req.getRealName());
        profile.setProvince(req.getProvince());
        profile.setExamYear(req.getExamYear());
        profile.setCategory(req.getCategory());
        profile.setSubjectChoice(req.getSubjectChoice());
        profile.setScore(req.getScore());
        profile.setRankNo(req.getRankNo());
        profile.setTargetBatch(req.getTargetBatch());
        profile.setPreferredProvinces(req.getPreferredProvinces());
        profile.setPreferredMajors(req.getPreferredMajors());
        profile.setPreferredCities(req.getPreferredCities());
        profile.setMaxTuition(req.getMaxTuition());
        profile.setPreferenceNote(req.getPreferenceNote());

        if (saved == null) {
            profileMapper.insert(profile);
        } else {
            // 实体更新默认忽略 null，仅将请求中主动清空的数字字段写为 SQL NULL。
            profileMapper.update(profile, new LambdaUpdateWrapper<StudentProfile>()
                    .eq(StudentProfile::getId, saved.getId())
                    .set(req.hasExamYear() && req.getExamYear() == null, StudentProfile::getExamYear, null)
                    .set(req.hasScore() && req.getScore() == null, StudentProfile::getScore, null)
                    .set(req.hasRankNo() && req.getRankNo() == null, StudentProfile::getRankNo, null)
                    .set(req.hasMaxTuition() && req.getMaxTuition() == null, StudentProfile::getMaxTuition, null));
        }
        return StudentProfileVO.from(findProfile(userId));
    }

    /**
     * 家长查看已绑定考生的档案（只读）。
     */
    public ParentProfileVO getStudentProfileForParent(Long parentUserId, Long studentUserId) {
        if (!parentService.isBound(parentUserId, studentUserId)) {
            throw new BizException(403, "未绑定该考生，无权查看");
        }
        return ParentProfileVO.from(findProfile(studentUserId));
    }

    private StudentProfile findProfile(Long userId) {
        return profileMapper.selectOne(
                new LambdaQueryWrapper<StudentProfile>().eq(StudentProfile::getUserId, userId));
    }
}
