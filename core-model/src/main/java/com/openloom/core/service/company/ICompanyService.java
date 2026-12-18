package com.openloom.core.service.company;

import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.domain.company.SysCompDTO;

import java.util.Collection;
import java.util.List;

public interface ICompanyService {
    /**
     * 根据公司/租户编码查询公司/租户信息
     *
     * @param code 公司/租户编码
     * @return 公司/租户信息
     */
    SysCompEntity getByCode(String code);

    /**
     * 根据公司/租户id查询公司/租户信息
     *
     * @param id 公司/租户id
     * @return 公司/租户信息
     */
    SysCompEntity getById(Long id);

    /**
     * 获取当前登录用户的公司/租户信息
     *
     * @return 公司/租户信息
     */
    SysCompEntity getByCurrentUser();

    /**
     * 根据域控地址查询公司/租户信息，若有多个，则只返回按asc升序排列的第一个
     *
     * @param domainServer 域控地址
     * @return 公司/租户信息
     */
    SysCompEntity getByDomainServer(String domainServer);

    /**
     * 获取默认公司/租户信息
     *
     * @return 默认公司/租户信息
     */
    SysCompEntity getDefaultCompany();

    /**
     * 获取配置了域控信息的第一个公司/租户信息，以asc升序排序
     *
     * @return 公司/租户信息
     */
    SysCompEntity getDefaultCompWithDomain();

    /**
     * 新增公司/租户
     *
     * @param dto 公司/租户信息
     */
    void add(SysCompDTO dto);

    /**
     * 修改公司/租户启用状态
     *
     * @param id     公司/租户ID
     * @param enable 启用状态
     */
    void changeStatus(Long id, Boolean enable);

    /**
     * 根据公司/租户信息中的信息，以ID为筛选条件
     *
     * @param compVo 公司/租户信息
     */
    void update(SysCompDTO compVo);

    /**
     * 查询所有公司/租户列表（未停用的）
     *
     * @return 公司/租户列表
     */
    List<SysCompDTO> getList();

    /**
     * 查询ID在指定列表中的公司/租户列表
     *
     * @param ids id列表
     * @return 公司/租户列表
     */
    List<SysCompDTO> getList(Collection<Long> ids);
}
