package com.linfan.gaokao.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linfan.gaokao.user.entity.ParentBinding;
import com.linfan.gaokao.user.service.ParentService.BoundParent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface ParentBindingMapper extends BaseMapper<ParentBinding> {
    @Select("""
            SELECT b.parent_user_id AS parentUserId, u.username, b.relation
            FROM parent_binding b JOIN sys_user u ON u.id=b.parent_user_id
            WHERE b.student_user_id=#{studentId} AND b.status=1 ORDER BY b.id
            """)
    List<BoundParent> parentsOf(Long studentId);
}
