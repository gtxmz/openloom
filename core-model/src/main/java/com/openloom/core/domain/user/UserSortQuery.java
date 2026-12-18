package com.openloom.core.domain.user;

import com.openloom.core.kernel.common.TableSort;

import java.time.LocalDateTime;
import java.util.List;

public interface UserSortQuery {
    List<Long> getIds();

    void setIds(List<Long> ids);

    String getAccount();

    void setAccount(String account);

    String getName();

    void setName(String name);

    String getUserName();

    void setUserName(String userName);

    String getPhone();

    void setPhone(String phone);

    String getEmail();

    void setEmail(String email);

    Gender getGender();

    void setGender(Gender gender);

    Boolean getAduser();

    void setAduser(Boolean aduser);

    Boolean getAdmin();

    void setAdmin(Boolean admin);

    List<LocalDateTime> getOverdueTime();

    void setOverdueTime(List<LocalDateTime> overdueTime);

    Boolean getEnable();

    void setEnable(Boolean enable);

    Long getCompId();

    void setCompId(Long compId);

    Long getPostId();

    void setPostId(Long postId);

    List<Long> getPostIds();

    void setPostIds(List<Long> postIds);

    /**
     * 获取角色ID列表（筛选命中任一所配置角色的用户）
     *
     * @return 角色ID列表
     */
    List<Long> getRoleIds();

    /**
     * 设置角色ID列表
     *
     * @param roleIds 角色ID列表
     */
    void setRoleIds(List<Long> roleIds);

    Long getDeptId();

    void setDeptId(Long deptId);

    List<Long> getDeptIds();

    void setDeptIds(List<Long> deptIds);

    Boolean getAllowDisabledUser();

    void setAllowDisabledUser(Boolean allowDisabledUser);

    Boolean getIncludeSub();

    void setIncludeSub(Boolean includeSub);

    TableSort getSortParam();

    void setSortParam(TableSort sortParam);
}
