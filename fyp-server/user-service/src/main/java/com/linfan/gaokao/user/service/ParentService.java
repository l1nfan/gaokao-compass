package com.linfan.gaokao.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.Constants;
import com.linfan.gaokao.user.dto.BoundStudentVO;
import com.linfan.gaokao.user.dto.ParentProfileVO;
import com.linfan.gaokao.user.entity.ParentBinding;
import com.linfan.gaokao.user.entity.StudentProfile;
import com.linfan.gaokao.user.entity.SysUser;
import com.linfan.gaokao.user.mapper.ParentBindingMapper;
import com.linfan.gaokao.user.mapper.StudentProfileMapper;
import com.linfan.gaokao.user.mapper.SysUserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 家长绑定服务：考生生成邀请码，家长凭码绑定，绑定后只读访问考生数据。
 */
@Service
public class ParentService {

    private final ParentBindingMapper bindingMapper;
    private final StudentProfileMapper profileMapper;
    private final SysUserMapper userMapper;
    private final AuthService authService;

    public ParentService(ParentBindingMapper bindingMapper,
                         StudentProfileMapper profileMapper,
                         SysUserMapper userMapper,
                         AuthService authService) {
        this.bindingMapper = bindingMapper;
        this.profileMapper = profileMapper;
        this.userMapper = userMapper;
        this.authService = authService;
    }

    /**
     * 考生获取自己的邀请码（首次访问时生成）。
     */
    @Transactional(rollbackFor = Exception.class)
    public String getMyInviteCode(Long studentUserId) {
        requireRole(studentUserId, Constants.ROLE_STUDENT);
        StudentProfile profile = profileMapper.selectOne(
                new LambdaQueryWrapper<StudentProfile>().eq(StudentProfile::getUserId, studentUserId).last("FOR UPDATE"));
        if (profile == null) {
            throw new BizException("考生档案不存在");
        }
        if (profile.getInviteCode() == null || profile.getInviteCode().isBlank()) {
            profile.setInviteCode(authService.generateInviteCode());
            profileMapper.updateById(profile);
        }
        return profile.getInviteCode();
    }

    /**
     * 考生重新生成邀请码（旧邀请码立即失效，已绑定的家长不受影响）。
     */
    @Transactional(rollbackFor = Exception.class)
    public String regenerateInviteCode(Long studentUserId) {
        requireRole(studentUserId, Constants.ROLE_STUDENT);
        StudentProfile profile = profileMapper.selectOne(
                new LambdaQueryWrapper<StudentProfile>().eq(StudentProfile::getUserId, studentUserId).last("FOR UPDATE"));
        if (profile == null) {
            throw new BizException("考生档案不存在");
        }
        profile.setInviteCode(authService.generateInviteCode());
        profileMapper.updateById(profile);
        return profile.getInviteCode();
    }

    public record BoundParent(Long parentUserId, String username, String relation) {}

    public List<BoundParent> listParents(Long studentId) {
        requireRole(studentId, Constants.ROLE_STUDENT);
        return bindingMapper.parentsOf(studentId);
    }

    @Transactional
    public String revokeParent(Long studentId, Long parentId) {
        // 与绑定接口以相同顺序锁定档案和绑定，防止旧码在撤销时重新生效。
        String code = regenerateInviteCode(studentId);
        unbind(parentId, studentId);
        return code;
    }

    /**
     * 家长凭邀请码绑定考生。
     */
    @Transactional(rollbackFor = Exception.class)
    public void bind(Long parentUserId, String inviteCode, String relation) {
        requireRole(parentUserId, Constants.ROLE_PARENT);

        StudentProfile profile = profileMapper.selectOne(new LambdaQueryWrapper<StudentProfile>()
                .eq(StudentProfile::getInviteCode, inviteCode.trim()).last("FOR UPDATE"));
        if (profile == null) {
            throw new BizException("邀请码无效");
        }

        ParentBinding existing = bindingMapper.selectOne(new LambdaQueryWrapper<ParentBinding>()
                .eq(ParentBinding::getParentUserId, parentUserId)
                .eq(ParentBinding::getStudentUserId, profile.getUserId()));
        if (existing != null) {
            if (existing.getStatus() != null && existing.getStatus() == 1) {
                throw new BizException("已绑定该考生，无需重复绑定");
            }
            existing.setStatus(1);
            existing.setRelation(relation);
            bindingMapper.updateById(existing);
            return;
        }

        ParentBinding binding = new ParentBinding();
        binding.setParentUserId(parentUserId);
        binding.setStudentUserId(profile.getUserId());
        binding.setRelation(relation);
        binding.setStatus(1);
        bindingMapper.insert(binding);
    }

    /**
     * 家长查询已绑定的考生列表。
     */
    public List<BoundStudentVO> listMyStudents(Long parentUserId) {
        requireRole(parentUserId, Constants.ROLE_PARENT);

        List<ParentBinding> bindings = bindingMapper.selectList(new LambdaQueryWrapper<ParentBinding>()
                .eq(ParentBinding::getParentUserId, parentUserId)
                .eq(ParentBinding::getStatus, 1));

        List<BoundStudentVO> result = new ArrayList<>();
        for (ParentBinding b : bindings) {
            SysUser student = userMapper.selectById(b.getStudentUserId());
            if (student == null) {
                continue;
            }
            StudentProfile profile = profileMapper.selectOne(
                    new LambdaQueryWrapper<StudentProfile>().eq(StudentProfile::getUserId, student.getId()));

            BoundStudentVO vo = new BoundStudentVO();
            vo.setStudentUserId(student.getId());
            vo.setUsername(student.getUsername());
            vo.setRelation(b.getRelation());
            vo.setProfile(ParentProfileVO.from(profile));
            result.add(vo);
        }
        return result;
    }

    /**
     * 家长解绑考生。
     */
    @Transactional(rollbackFor = Exception.class)
    public void unbind(Long parentUserId, Long studentUserId) {
        ParentBinding binding = bindingMapper.selectOne(new LambdaQueryWrapper<ParentBinding>()
                .eq(ParentBinding::getParentUserId, parentUserId)
                .eq(ParentBinding::getStudentUserId, studentUserId)
                .eq(ParentBinding::getStatus, 1));
        if (binding == null) {
            throw new BizException("未绑定该考生");
        }
        binding.setStatus(0);
        bindingMapper.updateById(binding);
    }

    /**
     * 校验家长是否已绑定指定考生，供其他服务做只读权限判断。
     */
    public boolean isBound(Long parentUserId, Long studentUserId) {
        Long count = bindingMapper.selectCount(new LambdaQueryWrapper<ParentBinding>()
                .eq(ParentBinding::getParentUserId, parentUserId)
                .eq(ParentBinding::getStudentUserId, studentUserId)
                .eq(ParentBinding::getStatus, 1));
        return count != null && count > 0;
    }

    private void requireRole(Long userId, String role) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(401, "用户不存在");
        }
        if (!role.equals(user.getRole())) {
            throw new BizException(403, "当前角色无权执行该操作");
        }
    }
}
