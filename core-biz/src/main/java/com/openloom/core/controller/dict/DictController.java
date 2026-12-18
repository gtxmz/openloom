package com.openloom.core.controller.dict;

import com.openloom.common.utils.AssertUtils;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.dict.SysDictDTO;
import com.openloom.core.domain.dict.SysDictItemDTO;
import com.openloom.core.service.dict.IDictService;
import com.openloom.core.service.dypage.IDynamicPageService;
import com.openloom.core.service.impl.auth.AuthSupport;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

/**
 * 字典接口：读接口（字典定义/字典项）对全部登录用户开放，不校验权限码——表单、列表渲染需要取枚举值；
 * 写接口仍受权限码/超管控制
 */
@Controller
@Mapping("/dict")
@Post
@Valid
public class DictController {
    @Inject
    private IDictService dictService;
    @Inject
    private IDynamicPageService dynamicPageService;

    @Mapping("/addOrUpdate")
    @AuthPerm(Perms.DICT_EDIT)
    public void addOrUpdate(SysDictDTO dto) {
        dictService.addOrUpdate(dto);
    }

    @Mapping("/delete")
    @SuperAdmin
    public void delete(Long id) {
        dictService.delete(id);
    }

    @Mapping("/getAll")
    public List<SysDictDTO> getAll() {
        return dictService.getAll();
    }

    @Mapping("/getList")
    public List<SysDictDTO> getList(SysDictDTO dto) {
        return dictService.getList(dto);
    }

    @Mapping("/getByCode")
    public SysDictDTO getByCode(String code) {
        return dictService.getByCode(code);
    }

    @Mapping("/getById")
    public SysDictDTO getById(Long id) {
        checkShareDictGrant(id);
        return dictService.getById(id);
    }

    @Mapping("/addOrUpdateItem")
    @AuthPerm(Perms.DICT_ITEM_EDIT)
    public void addOrUpdateItem(SysDictItemDTO dto) {
        dictService.addOrUpdateItem(dto);
    }

    @Mapping("/deleteItem")
    @SuperAdmin
    public void deleteItem(Long itemId) {
        dictService.deleteItem(itemId);
    }

    @Mapping("/getItemById")
    public SysDictItemDTO getItemById(Long itemId) {
        return dictService.getItemById(itemId);
    }

    @Mapping("/getItemListById")
    public List<SysDictItemDTO> getItemList(Long dictId) {
        checkShareDictGrant(dictId);
        return dictService.getItemList(dictId);
    }

    @Mapping("/getItemListByCode")
    public List<SysDictItemDTO> getItemList(String code) {
        return dictService.getItemList(code);
    }

    /**
     * 分享上下文下校验字典是否在分享页schema声明集内（声明集外一律拒绝，防拿分享页ID探测字典数据）；
     * 非分享上下文不处理，走原@AuthPerm逻辑
     *
     * @param dictId 字典ID
     */
    private void checkShareDictGrant(Long dictId) {
        if (!AuthSupport.isShareContext()) {
            return;
        }
        var grants = dynamicPageService.getShareGrants(AuthSupport.getSharePageId());
        AssertUtils.isTrue(grants.getDictIds().contains(dictId), "分享页面无权访问该字典数据");
    }
}
