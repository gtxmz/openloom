package com.openloom.core.service.impl.ai;

import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.GroupKeys;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.ai.AiChatMessageStatusEnum;
import com.openloom.core.domain.ai.AiChatRoleEnum;
import com.openloom.core.domain.ai.AiChatRecordListDTO;
import com.openloom.core.domain.ai.AiChatRecordQuery;
import com.openloom.core.domain.ai.AiChatRecordUserDTO;
import com.openloom.core.domain.ai.AiChatRecordUserQuery;
import com.openloom.core.domain.ai.AiChatSessionListDTO;
import com.openloom.core.domain.ai.AiChatSessionQuery;
import com.openloom.core.domain.ai.SysAiChatMessageDTO;
import com.openloom.core.domain.ai.SysAiChatMessageEntity;
import com.openloom.core.domain.ai.SysAiChatReference;
import com.openloom.core.domain.ai.SysAiChatSessionEntity;
import com.openloom.core.domain.ai.proxy.SysAiChatSessionEntityProxy;
import com.openloom.core.domain.user.SysAdminDTO;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.user.IAdminService;
import com.openloom.core.service.ai.IAiChatSessionService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import tools.jackson.core.type.TypeReference;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.text.Collator;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * AI聊天会话服务
 */
@XSlf4j
@Component
@Valid
public class AiChatSessionService extends BaseService<SysAiChatSessionEntity, SysAiChatSessionEntityProxy>
        implements IAiChatSessionService, TableSyncProvider {
    /**
     * 用户服务（管理端会话列表回填发起用户姓名）
     */
    @Inject
    private IUserService userService;
    /**
     * 管理员服务（sys_admin超管姓名回退解析）
     */
    @Inject
    private IAdminService adminService;

    /**
     * 会话标题最大长度
     */
    private static final int TITLE_MAX_LENGTH = 30;
    /**
     * 消息列表单次最多返回条数（自最新往回取）
     */
    private static final int MESSAGE_LIST_LIMIT = 500;

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysAiChatSessionEntity.class, SysAiChatMessageEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Transaction
    public @NonNull SysAiChatSessionEntity createSession(Long appId, Long pageId, Long userId, String title) {
        var session = new SysAiChatSessionEntity();
        session.setId(IdUtils.getId());
        session.setAppId(appId);
        session.setPageId(pageId);
        session.setUserId(userId);
        session.setTitle(buildTitle(title));
        session.setLastTime(LocalDateTime.now());
        AssertUtils.isTrue(insert(session) > 0, "创建会话失败");
        return session;
    }

    @Override
    public @NonNull SysAiChatSessionEntity getOwnSession(Long sessionId, Long userId) {
        var session = queryById(sessionId);
        AssertUtils.notNull(session, "会话不存在或已删除");
        AssertUtils.isTrue(Objects.equals(session.getUserId(), userId), "无权访问该会话");
        return session;
    }

    @Override
    public @NonNull EasyPageResult<AiChatSessionListDTO> getPageList(AiChatSessionQuery query, Long userId) {
        return query(aiChatSession -> {
            aiChatSession.userId().eq(userId);
            aiChatSession.pageId().eq(query.getPageId());
            aiChatSession.appId().eq(query.getAppId());
        }).orderBy(aiChatSession -> aiChatSession.lastTime().desc())
                .select(AiChatSessionListDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    public @NonNull List<SysAiChatMessageDTO> getMessages(Long sessionId, Long userId) {
        getOwnSession(sessionId, userId);
        return queryRecentMessages(sessionId, MESSAGE_LIST_LIMIT).stream().map(this::toMessageDTO).toList();
    }

    @Override
    public @NonNull List<SysAiChatMessageEntity> getHistoryMessages(Long sessionId, int limit) {
        return queryRecentMessages(sessionId, limit);
    }

    @Override
    @Transaction
    public @NonNull Integer addUserMessage(Long sessionId, String content) {
        var entity = new SysAiChatMessageEntity();
        entity.setId(IdUtils.getId());
        entity.setSessionId(sessionId);
        entity.setSeq(nextSeq(sessionId));
        entity.setRole(AiChatRoleEnum.USER);
        entity.setContent(content);
        entity.setStatus(AiChatMessageStatusEnum.OK);
        AssertUtils.isTrue(db.insertable(entity).executeRows() > 0, "保存消息失败");
        touchSession(sessionId);
        return entity.getSeq();
    }

    @Override
    public @NonNull Integer saveAssistantMessage(SysAiChatMessageEntity message) {
        AssertUtils.isTrue(db.insertable(message).executeRows() > 0, "保存消息失败");
        touchSession(message.getSessionId());
        return message.getSeq();
    }

    @Override
    @Transaction
    public void deleteSession(Long sessionId, Long userId) {
        getOwnSession(sessionId, userId);
        db.deletable(SysAiChatMessageEntity.class)
                .where(message -> message.sessionId().eq(sessionId))
                .executeRows();
        deleteById(sessionId);
    }

    @Override
    public @NonNull EasyPageResult<AiChatRecordListDTO> getRecordPageList(AiChatRecordQuery query) {
        AssertUtils.notNull(query.getAppId(), "应用ID不能为空");
        var result = db.queryable(SysAiChatSessionEntity.class)
                .where(aiChatSession -> {
                    aiChatSession.appId().eq(query.getAppId());
                    aiChatSession.title().like(query.getTitle());
                    aiChatSession.userId().eq(query.getUserId());
                })
                .orderBy(aiChatSession -> {
                    aiChatSession.lastTime().desc();
                    aiChatSession.id().desc();
                })
                .select(aiChatSession -> Select.of(AiChatRecordListDTO.class,
                        aiChatSession.FETCHER.id().appId().pageId().userId().title().lastTime().createTime()))
                .toPageResult(query.getPageNum(), query.getPageSize());
        var rows = result.getData();
        if (!rows.isEmpty()) {
            var nameMap = userNames(rows.stream().map(AiChatRecordListDTO::getUserId).toList());
            var countMap = messageCounts(rows.stream().map(AiChatRecordListDTO::getId).toList());
            rows.forEach(row -> {
                row.setUserName(nameMap.get(row.getUserId()));
                row.setMessageCount(countMap.getOrDefault(row.getId(), 0L));
            });
        }
        return result;
    }

    @Override
    public @NonNull EasyPageResult<AiChatRecordUserDTO> getRecordUserPageList(AiChatRecordUserQuery query) {
        AssertUtils.notNull(query.getAppId(), "应用ID不能为空");
        //有会话的用户（按应用去重），姓名/账号搜索需覆盖全量用户，故内存过滤分页
        var userIds = db.queryable(SysAiChatSessionEntity.class)
                .where(aiChatSession -> aiChatSession.appId().eq(query.getAppId()))
                .selectColumn(aiChatSession -> aiChatSession.userId())
                .distinct()
                .toList();
        if (userIds.isEmpty()) {
            return new DefaultPageResult<>(0L, List.of());
        }
        var profileMap = userProfiles(userIds);
        var keyword = StringUtils.isEmpty(query.getKeyword()) ? null : query.getKeyword().strip();
        var lowerKeyword = keyword == null ? null : keyword.toLowerCase(Locale.ROOT);
        var collator = Collator.getInstance(Locale.CHINA);
        Comparator<String> nameComparator = Comparator.nullsLast((a, b) -> collator.compare(a, b));
        var rows = userIds.stream().map(userId -> {
                    var profile = profileMap.get(userId);
                    var dto = new AiChatRecordUserDTO();
                    dto.setUserId(userId);
                    dto.setUserName(profile == null ? null : profile.name());
                    dto.setAccount(profile == null ? null : profile.account());
                    return dto;
                })
                .filter(dto -> keyword == null
                        || (dto.getUserName() != null && dto.getUserName().contains(keyword))
                        || (dto.getAccount() != null && dto.getAccount().toLowerCase(Locale.ROOT).contains(lowerKeyword)))
                .sorted(Comparator.comparing(AiChatRecordUserDTO::getUserName, nameComparator))
                .toList();
        var from = (query.getPageNum() - 1) * query.getPageSize();
        var data = from >= rows.size() ? List.<AiChatRecordUserDTO>of()
                : rows.subList(from, Math.min(from + query.getPageSize(), rows.size()));
        return new DefaultPageResult<>(rows.size(), data);
    }

    @Override
    public @NonNull List<SysAiChatMessageDTO> getRecordMessages(Long sessionId) {
        AssertUtils.notNull(queryById(sessionId), "会话不存在或已删除");
        return queryRecentMessages(sessionId, MESSAGE_LIST_LIMIT).stream().map(this::toMessageDTO).toList();
    }

    @Override
    @Transaction
    public void deleteRecordSession(Long sessionId) {
        AssertUtils.notNull(queryById(sessionId), "会话不存在或已删除");
        db.deletable(SysAiChatMessageEntity.class)
                .where(message -> message.sessionId().eq(sessionId))
                .executeRows();
        deleteById(sessionId);
    }

    /**
     * 查询会话最近的消息（按序号倒序取limit条后翻转为时间升序）
     *
     * @param sessionId 会话id
     * @param limit     条数上限
     * @return 消息列表（时间升序）
     */
    private List<SysAiChatMessageEntity> queryRecentMessages(Long sessionId, int limit) {
        var list = db.queryable(SysAiChatMessageEntity.class)
                .where(message -> message.sessionId().eq(sessionId))
                .orderBy(message -> message.seq().desc())
                .limit(0, limit)
                .toList();
        Collections.reverse(list);
        return list;
    }

    /**
     * 获取会话内的下一个消息序号（会话为空时从0开始）
     *
     * @param sessionId 会话id
     * @return 序号
     */
    private int nextSeq(Long sessionId) {
        var lastSeq = db.queryable(SysAiChatMessageEntity.class)
                .where(message -> message.sessionId().eq(sessionId))
                .orderBy(message -> message.seq().desc())
                .selectColumn(message -> message.seq())
                .firstOrNull();
        return lastSeq == null ? 0 : lastSeq + 1;
    }

    /**
     * 更新会话的最后对话时间
     *
     * @param sessionId 会话id
     */
    private void touchSession(Long sessionId) {
        db.updatable(SysAiChatSessionEntity.class)
                .where(session -> session.id().eq(sessionId))
                .setColumns(session -> session.lastTime().set(LocalDateTime.now()))
                .executeRows();
    }

    /**
     * 实体转消息出参（检索引用JSON解析为对象）
     *
     * @param entity 消息实体
     * @return 消息出参
     */
    private SysAiChatMessageDTO toMessageDTO(SysAiChatMessageEntity entity) {
        var dto = BeanUtils.copyProperties(entity, SysAiChatMessageDTO.class);
        dto.setReferences(parseReferences(entity.getReferences()));
        return dto;
    }

    /**
     * 解析检索引用JSON（内容为空或损坏时返回空列表）
     *
     * @param json 检索引用JSON文本
     * @return 检索引用列表
     */
    private List<SysAiChatReference> parseReferences(String json) {
        if (StringUtils.isEmpty(json)) {
            return List.of();
        }
        try {
            var type = new TypeReference<List<SysAiChatReference>>() {
            }.getType();
            List<SysAiChatReference> parsed = JsonUtils.deserialize(json, type);
            return parsed == null ? List.of() : parsed;
        } catch (Exception e) {
            log.warn("聊天检索引用解析失败：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 由首问内容生成会话标题（压缩空白并截断）
     *
     * @param content 首问内容
     * @return 会话标题
     */
    private String buildTitle(String content) {
        if (StringUtils.isEmpty(content)) {
            return "新会话";
        }
        var text = content.strip().replaceAll("\\s+", " ");
        return text.length() > TITLE_MAX_LENGTH ? text.substring(0, TITLE_MAX_LENGTH) : text;
    }

    /**
     * 批量查用户个人信息（自动去重去null，分批500）
     *
     * @param userIds 用户ID列表（可含null）
     * @return 用户ID→个人信息映射（sys_user查无的回退sys_admin超管，均无者不含）
     */
    private Map<Long, UserProfile> userProfiles(List<Long> userIds) {
        var ids = userIds == null ? List.<Long>of()
                : userIds.stream().filter(Objects::nonNull).distinct().toList();
        //统一返回HashMap：调用方存在map.get(key)动态查找，不可变Map遇null key会抛NPE（HashMap.get(null)安全）
        var map = new HashMap<Long, UserProfile>();
        if (ids.isEmpty()) {
            return map;
        }
        for (var part : ListUtils.splitList(ids, 500)) {
            userService.getByIds(part, null)
                    .forEach(u -> map.put(u.getId(), new UserProfile(u.getName(), u.getAccount())));
        }
        //超管账号在sys_admin表不在sys_user中，回退解析姓名与账号
        var missing = ids.stream().filter(id -> !map.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            var adminMap = adminService.getList().stream()
                    .collect(Collectors.toMap(SysAdminDTO::getId,
                            admin -> new UserProfile(admin.getName(), admin.getAccount()), (a, _) -> a));
            missing.forEach(id -> {
                var profile = adminMap.get(id);
                if (profile != null) {
                    map.put(id, profile);
                }
            });
        }
        return map;
    }

    /**
     * 批量查用户姓名（自动去重去null，分批500）
     *
     * @param userIds 用户ID列表（可含null）
     * @return 用户ID→姓名映射（sys_user查无的回退sys_admin超管，均无者不含）
     */
    private Map<Long, String> userNames(List<Long> userIds) {
        var map = new HashMap<Long, String>();
        userProfiles(userIds).forEach((id, profile) -> {
            if (profile.name() != null) {
                map.put(id, profile.name());
            }
        });
        return map;
    }

    /**
     * 用户姓名与账号
     *
     * @param name 姓名（sys_user查无时回退sys_admin超管，均无者为空）
     * @param account 账号（sys_user查无时回退sys_admin超管，均无者为空）
     */
    private record UserProfile(String name, String account) {
    }

    /**
     * 批量统计会话消息条数（分批500）
     *
     * @param sessionIds 会话ID列表
     * @return 会话ID→消息条数映射（无消息的会话不含）
     */
    private Map<Long, Long> messageCounts(List<Long> sessionIds) {
        var map = new HashMap<Long, Long>();
        if (sessionIds == null || sessionIds.isEmpty()) {
            return map;
        }
        for (var part : ListUtils.splitList(sessionIds, 500)) {
            var rows = db.queryable(SysAiChatMessageEntity.class)
                    .where(message -> message.sessionId().in(part))
                    .groupBy(message -> GroupKeys.of(message.sessionId()))
                    .select(group -> Select.DRAFT.of(group.key1(), group.count()))
                    .toList();
            rows.forEach(row -> map.put(row.getValue1(), row.getValue2()));
        }
        return map;
    }
}
