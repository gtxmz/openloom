package com.openloom.core.controller.dypage;

import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.dypage.DynamicPageQuery;
import com.openloom.core.domain.dypage.SysDynamicPageDTO;
import com.openloom.core.service.dypage.IDynamicPageService;
import com.openloom.core.service.menu.IMenuService;
import com.openloom.core.service.perm.IPermService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

@Controller
@Mapping("/dyPage")
@Post
public class DynamicPageController {
    @Inject
    protected IDynamicPageService dynamicPageService;
    @Inject
    protected IMenuService menuService;
    @Inject
    protected IPermService permService;

    @Mapping("/addOrUpdate")
    @Log(module = "动态页面", businessType = BusinessType.ADD_OR_UPDATE)
    @SuperAdmin
    public void addOrUpdate(SysDynamicPageDTO dto) throws InterruptedException {
        dynamicPageService.addOrUpdate(dto);
    }

    @Mapping("/saveDraft")
    @Log(module = "动态页面", businessType = BusinessType.ADD_OR_UPDATE)
    @SuperAdmin
    public Object saveDraft(SysDynamicPageDTO dto) {
        return dynamicPageService.saveDraft(dto);
    }

    @Mapping("/publish")
    @Log(module = "动态页面", businessType = BusinessType.UPDATE)
    @SuperAdmin
    public Object publish(SysDynamicPageDTO dto) {
        return dynamicPageService.publish(dto);
    }

    @Mapping("/getVersions")
    @SuperAdmin
    public Object getVersions(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "页码不能为空") Integer pageNum,
                              @NotNull(message = "每页条数不能为空") Integer pageSize) {
        return dynamicPageService.getVersions(id, pageNum, pageSize);
    }

    @Mapping("/restoreVersion")
    @Log(module = "动态页面", businessType = BusinessType.UPDATE)
    @SuperAdmin
    public void restoreVersion(@NotNull(message = "id不能为空") Long id,
                               @NotNull(message = "版本号不能为空") Integer version) {
        dynamicPageService.restoreVersion(id, version);
    }

    @Mapping("/deleteVersion")
    @Log(module = "动态页面", businessType = BusinessType.DELETE)
    @SuperAdmin
    public void deleteVersion(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "版本号不能为空") Integer version) {
        dynamicPageService.deleteVersion(id, version);
    }

    @Mapping("/setEnable")
    @Log(module = "动态页面", businessType = BusinessType.UPDATE)
    @SuperAdmin
    public void setEnable(Long id, Boolean enable) {
        dynamicPageService.setEnable(id, enable);
    }

    @Mapping("/setShare")
    @Log(module = "动态页面", businessType = BusinessType.UPDATE)
    @SuperAdmin
    public void setShare(Long id, Boolean shareable, Boolean shareLoginRequired) {
        dynamicPageService.setShare(id, shareable, shareLoginRequired);
    }

    @Mapping("/delete")
    @Log(module = "动态页面", businessType = BusinessType.DELETE)
    @SuperAdmin
    public void delete(Long id) {
        dynamicPageService.delete(id);
    }

    @Mapping("/getById")
    @SuperAdmin
    public SysDynamicPageDTO getById(Long id) {
        return dynamicPageService.getById(id);
    }

    @Mapping("/getTree")
    @SuperAdmin
    public List<SysDynamicPageDTO> getTree(DynamicPageQuery query) {
        return dynamicPageService.getTree(query);
    }

    @Mapping("/getSchema")
    @AuthIgnore
    public String getSchema(Long id) {
        return dynamicPageService.getSchema(id, true);
    }

    @Mapping("/getShareSchema")
    @AuthIgnore
    public String getShareSchema(Long id) {
        return dynamicPageService.getShareSchema(id);
    }
}
