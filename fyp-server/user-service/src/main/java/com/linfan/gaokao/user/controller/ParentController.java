package com.linfan.gaokao.user.controller;

import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.user.dto.BindRequest;
import com.linfan.gaokao.user.dto.BoundStudentVO;
import com.linfan.gaokao.user.dto.ParentProfileVO;
import com.linfan.gaokao.user.service.ParentService;
import com.linfan.gaokao.user.service.ProfileService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 家长绑定接口。
 * 考生：获取本人邀请码；家长：凭码绑定、查询已绑定考生、查看档案（只读）、解绑。
 */
@RestController
@RequestMapping("/api/user/parent")
public class ParentController {

    private final ParentService parentService;
    private final ProfileService profileService;

    public ParentController(ParentService parentService, ProfileService profileService) {
        this.parentService = parentService;
        this.profileService = profileService;
    }

    /** 考生获取本人邀请码 */
    @GetMapping("/invite-code")
    public Result<String> myInviteCode() {
        return Result.ok(parentService.getMyInviteCode(UserContext.getUserId()));
    }

    /** 考生重新生成邀请码（旧码立即失效，已绑定的家长不受影响） */
    @PostMapping("/invite-code/refresh")
    public Result<String> refreshInviteCode() {
        return Result.ok(parentService.regenerateInviteCode(UserContext.getUserId()));
    }

    @GetMapping("/parents")
    public Result<List<ParentService.BoundParent>> parents() {
        return Result.ok(parentService.listParents(UserContext.getUserId()));
    }

    @DeleteMapping("/parents/{parentUserId}")
    public Result<String> revoke(@PathVariable Long parentUserId) {
        return Result.ok(parentService.revokeParent(UserContext.getUserId(), parentUserId));
    }

    /** 家长凭邀请码绑定考生 */
    @PostMapping("/bind")
    public Result<Void> bind(@Valid @RequestBody BindRequest req) {
        parentService.bind(UserContext.getUserId(), req.getInviteCode(), req.getRelation());
        return Result.ok();
    }

    /** 家长查询已绑定的考生 */
    @GetMapping("/students")
    public Result<List<BoundStudentVO>> myStudents() {
        return Result.ok(parentService.listMyStudents(UserContext.getUserId()));
    }

    /** 家长查看已绑定考生的档案（只读） */
    @GetMapping("/students/{studentUserId}/profile")
    public Result<ParentProfileVO> studentProfile(@PathVariable("studentUserId") Long studentUserId) {
        return Result.ok(profileService.getStudentProfileForParent(UserContext.getUserId(), studentUserId));
    }

    /** 家长解绑考生 */
    @DeleteMapping("/students/{studentUserId}")
    public Result<Void> unbind(@PathVariable("studentUserId") Long studentUserId) {
        parentService.unbind(UserContext.getUserId(), studentUserId);
        return Result.ok();
    }
}
