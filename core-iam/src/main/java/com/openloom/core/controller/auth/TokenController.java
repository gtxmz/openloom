package com.openloom.core.controller.auth;

import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.security.SysTokenDTO;
import com.openloom.core.domain.security.TokenQuery;
import com.openloom.core.service.auth.ITokenService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;

@Controller
@Mapping("/token")
@Valid
@XSlf4j
@Post
@SuperAdmin
public class TokenController {
    @Inject
    private ITokenService tokenService;

    @Mapping("/list")
    public Object list(TokenQuery query) {
        return tokenService.getPageList(query);
    }

    @Mapping("/addOrUpdate")
    public void addOrUpdate(SysTokenDTO dto) {
        tokenService.addOrUpdate(dto);
    }

    @Mapping("/changeStatus")
    public void changeStatus(Long id, Boolean enable) {
        tokenService.changeStatus(id, enable);
    }

    @Mapping("/delete")
    public void delete(Long id) {
        tokenService.delete(id);
    }

    @Mapping("/refreshPerms")
    public void refreshPerms(Long userId) {
        tokenService.refreshPerms(userId);
    }

    @Mapping("/refreshCache")
    public void refreshCache() {
        tokenService.refreshCache();
    }
}
