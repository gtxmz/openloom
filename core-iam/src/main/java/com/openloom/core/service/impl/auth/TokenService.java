package com.openloom.core.service.impl.auth;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.constant.ValidMsg;
import com.openloom.core.domain.security.*;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.domain.security.proxy.SysTokenEntityProxy;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.service.*;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;
import com.openloom.core.service.auth.IAuthService;
import com.openloom.core.service.auth.ITokenService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.user.IUserService;

@Component
@Valid
@XSlf4j
public class TokenService extends BaseService<SysTokenEntity, SysTokenEntityProxy> implements ITokenService, TableSyncProvider {
    @Inject
    protected IUserService userService;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IAuthService authService;

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysTokenEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    public void checkUsersDeletable(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        var list = query()
                .leftJoin(SysUserEntity.class, (token, user) -> token.userId().eq(user.id()))
                .where((token, user) -> token.userId().in(userIds))
                .select((token, user) -> Select.of(SysTokenDTO.class, token.FETCHER.id().token().userId().allowedIpList().overdueTime().enable(),
                        user.expression().caseWhen(() -> user.account().isNotNull())
                                .then(user.expression().stringFormat("{0}({1})", user.account(), user.name()))
                                .elseEnd(null)
                                .as(SysTokenDTO.Fields.user)))
                .toList();
        if (!list.isEmpty()) {
            throw new NotAllowedException("用户[" + String.join(",", list.stream().map(item -> item.getUser()).toList()) + "]已绑定令牌，无法删除");
        }
    }

    @Override
    @Lock(value = LockKey.TOKEN_EDIT, name = "TOKEN")
    public void addOrUpdate(@Validated @NotNull(message = ValidMsg.PARAM_CAN_NOT_BE_NULL) SysTokenDTO token) {
        var userEntity = userService.getById(token.getUserId());
        AssertUtils.notNull(userEntity, "用户ID[" + token.getUserId() + "]不存在！");
        AssertUtils.isTrue(userEntity.getEnable(), "用户[" + userEntity.getAccount() + "(" + userEntity.getName() + ")]已禁用！");
        if (userEntity.getOverdueTime() != null) {
            AssertUtils.isTrue(userEntity.getOverdueTime().isAfter(LocalDateTime.now()),
                    "用户[" + userEntity.getAccount() + "(" + userEntity.getName() + ")]已过期！");
        }
        if (userEntity.getOverdueTime() != null) {
            AssertUtils.notNull(token.getOverdueTime(), "用户[" + userEntity.getAccount() + "(" + userEntity.getName() + ")]存在过期时间，其对应token必须同样配置，并且应该不晚于该过期时间");
            AssertUtils.isFalse(token.getOverdueTime().isAfter(userEntity.getOverdueTime()), "token对应的过期时间必须早于用户的过期时间");
        }
        if (token.getId() == null) {//新增
            token.setId(IdUtils.getId());
            token.setToken(IdUtils.getSimpleUUID());
            db.insertable(token.toEntity()).executeRows();
            if (token.getEnable()) {
                saveTokenCache(token, userEntity);
            }
        } else {//更新
            var dbEntity = db.queryable(SysTokenEntity.class).whereById(token.getId()).firstOrNull();
            AssertUtils.notNull(dbEntity, "id[" + token.getId() + "]的记录不存在！");
            token.setToken(dbEntity.getToken());//直接用数据库值去覆盖，不允许前端修改token的值
            if (!dbEntity.getEnable().equals(token.getEnable()) && !token.getEnable()) {//前端修改了启用状态
                removeCache(token.getToken(), token.getUserId());
            } else {
                saveTokenCache(token, userEntity);
            }
            update(token.toEntity());
        }
    }

    @Override
    @Lock(value = LockKey.TOKEN_EDIT, name = "TOKEN")
    public void changeStatus(@NotNull(message = "id不能为空") Long id, @NotNull(message = "enable不能为空") Boolean enable) {
        var dbToken = query(token -> token.id().eq(id)).select(SysTokenDTO.class).firstOrNull();
        AssertUtils.notNull(dbToken, "id[" + id + "]的记录不存在！");
        var userEntity = userService.getById(dbToken.getUserId());
        if (!dbToken.getEnable().equals(enable)) {
            if (enable) {
                //调整为启用则添加缓存
                dbToken.setEnable(true);
                saveTokenCache(dbToken, userEntity);
            } else {
                //调整为禁用则删除tokenInfo缓存
                removeCache(dbToken.getToken(), dbToken.getUserId());
            }
            updatable().setColumns(token -> token.enable().set(enable)).whereById(id).executeRows();
        }
    }

    @Override
    @Lock(value = LockKey.TOKEN_EDIT, name = "TOKEN")
    public void delete(@NotNull(message = "id不能为空") Long id) {
        var entity = db.queryable(SysTokenEntity.class).whereById(id).firstOrNull();
        if (entity != null) {
            deleteById(id);
            removeCache(entity.getToken(), entity.getUserId());
        }
    }

    @Override
    public EasyPageResult<SysTokenDTO> getPageList(@Validated @NotNull(message = "查询参数不能为空") TokenQuery query) {
        return db.queryable(SysTokenEntity.class)
                .leftJoin(SysUserEntity.class, (token, user) -> token.userId().eq(user.id()))
                .whereObject(query)
                .where((_, user) -> {
                    if (StringUtils.isNotEmpty(query.getUser())) {
                        user.or(() -> {
                            user.account().like(query.getUser());
                            user.name().like(query.getUser());
                        });
                    }
                })
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .select((token, user) -> Select.of(SysTokenDTO.class, token.FETCHER.id().token().userId().allowedIpList().overdueTime().enable(),
                        user.expression().caseWhen(() -> user.account().isNotNull())
                                .then(user.expression().stringFormat("{0}({1})", user.account(), user.name()))
                                .elseEnd(null)
                                .as(SysTokenDTO.Fields.user)))
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    public SysTokenDTO getToken(@NotNull(message = "tokenId不能为null") Long tokenId) {
        return query(token -> token.id().eq(tokenId)).select(SysTokenDTO.class).firstOrNull();
    }

    @Override
    public SysTokenDTO getToken(String token) {
        return query(t -> t.token().eq(token)).select(SysTokenDTO.class).firstOrNull();
    }

    @Override
    public Long getUserId(Long tokenId) {
        return query(token -> token.id().eq(tokenId)).select(token -> token.userId()).firstOrNull();
    }

    @Override
    public Long getUserId(String token) {
        return query(t -> t.token().eq(token)).select(t -> t.userId()).firstOrNull();
    }

    @Override
    public void refreshPerms(@NotNull(message = "用户ID不能为空") Long userId) {
        var userInfo = authService.getUserInfo(userId);//userId不存在时会抛出异常
        AuthSupport.mutateUserInfo(userId, cacheUserInfo -> {
            if (cacheUserInfo != null && ListUtils.isNotEmpty(cacheUserInfo.getTokens())) {
                userInfo.setTokens(cacheUserInfo.getTokens());
            }
            return userInfo;
        });
    }

    @Override
    public List<String> tokensOfUser(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return query().where(t -> t.userId().eq(userId))
                .selectColumn(t -> t.token())
                .toList();
    }

    @Override
    @Lock(value = LockKey.TOKEN_EDIT, name = "TOKEN")
    public void refreshCache() {
        var dbTokenList = query().select(SysTokenDTO.class).toList();
        //先清理库中已删除/禁用的API会话：按在线索引定位，不再SCAN全部token键
        var dbTokens = dbTokenList.stream().map(SysTokenDTO::getToken).collect(Collectors.toSet());
        for (var info : AuthSupport.getOnlineTokens(AuthSupport.getCompIdNotNull())) {
            if (LoginType.API.equals(info.getLoginType()) && !dbTokens.contains(info.getTokenValue())) {
                AuthSupport.evictTokenInfo(info.getTokenValue());
            }
        }
        StringBuilder msg = new StringBuilder();
        boolean needRefreshTip = false;
        for (var dbToken : dbTokenList) {
            var user = userService.getById(dbToken.getUserId());
            if (user == null) {
                msg.append("token[").append(dbToken.getToken()).append("]对应的用户ID[").append(dbToken.getUserId()).append("]不存在<br/>");
            } else {
                if (user.getOverdueTime() != null) {
                    if (dbToken.getOverdueTime() == null) {
                        msg.append("token[").append(dbToken.getToken()).append("]对应的用户存在过期时间，而token未配置过期时间，已强制更新为与用户相同的过期时间<br/>");
                        dbToken.setOverdueTime(user.getOverdueTime());
                        needRefreshTip = true;
                        update(dbToken.toEntity());
                    } else if (dbToken.getOverdueTime().isAfter(user.getOverdueTime())) {
                        msg.append("token[").append(dbToken.getToken()).append("]对应的用户存的过期时间早于token的过期时间，已强制更新为与用户相同的过期时间<br/>");
                        needRefreshTip = true;
                        dbToken.setOverdueTime(user.getOverdueTime());
                        update(dbToken.toEntity());
                    }
                }
                if (user.getEnable() != null && !user.getEnable() && dbToken.getEnable() != null && dbToken.getEnable()) {
                    msg.append("token[").append(dbToken.getToken()).append("]对应的用户已禁用，已强制更新token为禁用<br/>");
                    needRefreshTip = true;
                    dbToken.setEnable(false);
                    update(dbToken.toEntity());
                }
                saveTokenCache(dbToken, userService.getById(dbToken.getUserId()));
            }
        }
        if (needRefreshTip) {
            msg.append("请刷新页面");
        }
        if (!msg.isEmpty()) {
            throw new BusinessException(msg.toString());
        }
    }

    @Override
    public boolean ensureApiCache(String token) {
        if (StringUtils.isEmpty(token)) {
            return false;
        }
        if (AuthSupport.getTokenInfo(token) != null) {
            return true;
        }
        var dbToken = getToken(token);
        if (dbToken == null || dbToken.getEnable() == null || !dbToken.getEnable()) {
            return false;
        }
        var user = userService.getById(dbToken.getUserId());
        if (user == null || (user.getEnable() != null && !user.getEnable())) {
            return false;
        }
        saveTokenCache(dbToken, user);
        return AuthSupport.getTokenInfo(token) != null;
    }

    protected void saveTokenCache(SysTokenDTO token, SysUserEntity userEntity) {
        AssertUtils.notNull(token, "tokenDTO不能为null");
        AssertUtils.notNull(userEntity, "userEntity不能为null");
        if (token.getEnable() != null && !token.getEnable()) {
            removeCache(token.getToken(), token.getUserId());
            return;
        }
        if (token.getOverdueTime() == null) {//没有设置过期时间则永久保存
            AuthSupport.storeTokenInfo(getNewTokenInfo(token), null);
            AuthSupport.mutateUserInfo(token.getUserId(), latest -> getNewUserInfo(userEntity, token.getToken(), null, latest));
        } else {
            var now = LocalDateTime.now();
            if (token.getOverdueTime().isAfter(now)) {//token还未过期
                //计算离过期还剩的秒数
                long longDiff = Duration.between(now, token.getOverdueTime()).getSeconds();
                //如果秒数大于Integer.MAX_VALUE则设置为Integer.MAX_VALUE
                int diff = longDiff > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) longDiff;
                //储存token信息到缓存
                AuthSupport.storeTokenInfo(getNewTokenInfo(token), diff);
                //储存用户信息到缓存
                AuthSupport.mutateUserInfo(token.getUserId(), latest -> getNewUserInfo(userEntity, token.getToken(), null, latest));
            } else {
                removeCache(token.getToken(), token.getUserId());
            }
        }
    }

    protected TokenInfo getNewTokenInfo(SysTokenDTO token) {
        var tokenInfo = cacheService.get(AuthSupport.getTokenInfoKey(token.getToken()), TokenInfo.class);
        if (tokenInfo == null) {
            tokenInfo = new TokenInfo();
        }
        tokenInfo.setTokenValue(token.getToken());
        tokenInfo.setUserId(token.getUserId());
        tokenInfo.setLoginType(LoginType.API);
        tokenInfo.setCompId(AuthSupport.getCompIdNotNull());
        tokenInfo.setIpAllowedList(token.getAllowedIpList());
        return tokenInfo;
    }

    protected UserInfo getNewUserInfo(SysUserEntity userEntity, String addToken, String delToken, UserInfo cacheUserInfo) {
        userEntity.setSuperAdmin(false);
        var userInfo = authService.getUserInfo(userEntity);
        var reqTokenInfo = AuthSupport.getTokenInfo();
        if (reqTokenInfo != null) {//authService的getUserInfo会自动把当前上下文的token加进去，这边需要处理下
            userInfo.getTokens().remove(reqTokenInfo.getTokenValue());
        }
        if (cacheUserInfo != null && ListUtils.isNotEmpty(cacheUserInfo.getTokens())) {
            userInfo.getTokens().addAll(cacheUserInfo.getTokens());
        }
        if (addToken != null && !userInfo.getTokens().contains(addToken)) {
            userInfo.getTokens().add(addToken);
        }
        if (delToken != null) {
            userInfo.getTokens().remove(delToken);
        }
        //遍历userInfo的token列表，如果列表中的token对应的缓存信息不存在则删除
        for (var i = userInfo.getTokens().size() - 1; i >= 0; i--) {
            var token = userInfo.getTokens().get(i);
            var key = AuthSupport.getTokenInfoKey(token);
            var tokenInfo = cacheService.get(key, TokenInfo.class);
            if (tokenInfo == null) {
                cacheService.remove(key);
                userInfo.getTokens().remove(i);
            } else if (!userEntity.getId().equals(tokenInfo.getUserId())) {
                //如果因为BUG或者其他原因导致userInfo中的tokens里的token对应的userId不是当前user则移除该token
                userInfo.getTokens().remove(i);
            }
        }
        return userInfo;
    }

    protected void removeCache(String token, Long userId) {
        //先删除tokenInfo并同步移除在线索引
        AuthSupport.evictTokenInfo(token);
        //锁内基于最新会话信息移除token，避免并发登录/注销互相覆盖
        AuthSupport.mutateUserInfo(userId, userInfo -> {
            if (userInfo == null) {
                return null;
            }
            var tokens = userInfo.getTokens();
            if (tokens == null || tokens.isEmpty()) {
                return null;
            }
            tokens.remove(token);
            return tokens.isEmpty() ? null : userInfo;
        });
    }
}
