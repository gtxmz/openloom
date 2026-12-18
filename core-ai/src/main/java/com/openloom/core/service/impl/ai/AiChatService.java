package com.openloom.core.service.impl.ai;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.domain.ai.ChatStreamChunk;
import com.openloom.common.domain.ai.Message;
import com.openloom.common.domain.ai.ModelRequest;
import com.openloom.common.domain.ai.StreamOptions;
import com.openloom.common.domain.ai.ToolCall;
import com.openloom.common.domain.ai.ToolDef;
import com.openloom.common.domain.ai.Usage;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.domain.ai.AiAppStatusEnum;
import com.openloom.core.domain.ai.AiChatFrame;
import com.openloom.core.domain.ai.AiChatMessageStatusEnum;
import com.openloom.core.domain.ai.AiChatRoleEnum;
import com.openloom.core.domain.ai.AiChatSendDTO;
import com.openloom.core.domain.ai.AiChatTestDTO;
import com.openloom.core.domain.ai.AiImageSourceEnum;
import com.openloom.core.domain.ai.AiModelTypeEnum;
import com.openloom.core.domain.ai.AiRunStatusEnum;
import com.openloom.core.domain.ai.AiRunStepKindEnum;
import com.openloom.core.domain.ai.AiRunStepStatusEnum;
import com.openloom.core.domain.ai.SysAiAppEntity;
import com.openloom.core.domain.ai.SysAiAppKbEntity;
import com.openloom.core.domain.ai.SysAiChatMessageEntity;
import com.openloom.core.domain.ai.SysAiChatReference;
import com.openloom.core.domain.ai.SysAiChatReferenceImage;
import com.openloom.core.domain.ai.SysAiKbChunkEntity;
import com.openloom.core.domain.ai.SysAiKbChunkImageEntity;
import com.openloom.core.domain.ai.SysAiKbDocEntity;
import com.openloom.core.domain.ai.SysAiKbEntity;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.domain.ai.SysAiRunEntity;
import com.openloom.core.domain.ai.SysAiRunStepEntity;
import com.openloom.core.domain.ai.VectorHit;
import com.openloom.core.domain.mcp.McpCaller;
import com.openloom.core.domain.mcp.McpToolCallResult;
import com.openloom.core.domain.mcp.McpToolViewDTO;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.service.ai.IAiChatService;
import com.openloom.core.service.ai.IAiChatSessionService;
import com.openloom.core.service.ai.IAiDocProcessService;
import com.openloom.core.service.ai.IAiModelService;
import com.openloom.core.service.ai.IAiVectorIndexService;
import com.openloom.core.service.dypage.IDynamicPageService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.mcp.IMcpToolService;
import com.openloom.core.utils.AiImageMarkUtils;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.DbUtils;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import okhttp3.Response;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import com.openloom.common.annotation.Cache;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.web.sse.SseEmitter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * AI对话服务
 * 自研SSE转发链路：对话准备阶段的校验失败经error帧下发（不向外抛异常），通过后转发上游流式增量（自定义帧协议），
 * 对话结束/被中断时将助手消息（含检索引用与配图）持久化到会话
 */
@XSlf4j
@Component
@Valid
public class AiChatService implements IAiChatService {
    /**
     * AI聊天组件的类型标识（与前端设计器物料一致）
     */
    private static final String AI_CHAT_COMPONENT_TYPE = "aiChat";
    /**
     * 组装上下文时携带的历史消息条数上限
     */
    private static final int HISTORY_MESSAGE_LIMIT = 10;
    /**
     * 检索引用摘要的最大长度
     */
    private static final int SNIPPET_MAX_LENGTH = 300;
    /**
     * 默认的检索返回条数
     */
    private static final int DEFAULT_TOP_K = 5;
    /**
     * 动态页面schema→AI应用映射的缓存时长（秒）
     */
    private static final int PAGE_APP_CACHE_SECONDS = 600;
    /**
     * 引用配图的浏览器缓存时长（秒，文件内容不可变）
     */
    private static final int IMAGE_CACHE_SECONDS = 604800;
    /**
     * 单次对话允许的工具调用轮次上限
     */
    private static final int MAX_TOOL_ROUNDS = 5;
    /**
     * 工具结果回填模型上下文的文本上限（字符数，超出截断避免上下文膨胀）
     */
    private static final int TOOL_CONTEXT_MAX_LENGTH = 100_000;
    /**
     * 对话生成任务（run）的场景键与业务类型（平台内置对话场景）
     */
    private static final String RUN_SCENE_KEY = "aiChat";
    private static final String RUN_BIZ_TYPE = "aiChat";

    @Inject
    protected EasyEntityQuery db;
    @Inject
    protected IAiChatSessionService chatSessionService;
    @Inject
    protected IAiModelService aiModelService;
    @Inject
    protected IAiVectorIndexService aiVectorIndexService;
    @Inject
    protected IAiDocProcessService aiDocProcessService;
    @Inject
    protected AiUpstreamService upstreamService;
    @Inject
    protected IDynamicPageService dynamicPageService;
    @Inject
    protected IFileService fileService;
    @Inject
    protected IMcpToolService mcpToolService;
    @Inject
    protected IAiChatService self;

    @Override
    public SseEmitter send(AiChatSendDTO dto) {
        try {
            return doSend(dto);
        } catch (Throwable e) {
            return errorStream(e);
        }
    }

    /**
     * 对话准备并通过SSE流开始推流（异常由包装方法统一转为error帧，不外抛）
     *
     * @param dto 对话入参
     * @return SSE事件发送器
     */
    private SseEmitter doSend(AiChatSendDTO dto) {
        AuthSupport.checkReadOnlyLoginType();
        var userId = AuthSupport.getLoginIdNotNull();
        // 权限链：应用已发布、当前用户有页面访问权限、页面绑定了该应用（校验失败经error帧提示）
        var app = assertCanChat(dto.getPageId(), dto.getAppId());
        var model = getDialogModel(app);
        // 会话：已有会话校验归属；历史消息在写入当前提问之前取
        var session = dto.getSessionId() == null ? null : chatSessionService.getOwnSession(dto.getSessionId(), userId);
        var history = session == null ? List.<SysAiChatMessageEntity>of()
                : chatSessionService.getHistoryMessages(session.getId(), HISTORY_MESSAGE_LIMIT);
        // 检索：失败时不产生任何会话与消息数据
        var references = retrieve(app, dto.getContent());
        if (session == null) {
            session = chatSessionService.createSession(app.getId(), dto.getPageId(), userId, dto.getContent());
        }
        var userSeq = chatSessionService.addUserMessage(session.getId(), dto.getContent());
        var aiTools = loadAiTools(model);
        var request = buildChatRequest(app, model, history, dto.getContent(), references, aiTools);
        return openStream(session.getId(), userSeq + 1, model, request, references, aiTools, dto.getContent());
    }

    @Override
    public SseEmitter test(AiChatTestDTO dto) {
        try {
            return doTest(dto);
        } catch (Throwable e) {
            return errorStream(e);
        }
    }

    /**
     * 试聊准备并通过SSE流开始推流（异常由包装方法统一转为error帧，不外抛）
     *
     * @param dto 试聊入参
     * @return SSE事件发送器
     */
    private SseEmitter doTest(AiChatTestDTO dto) {
        var app = db.queryable(SysAiAppEntity.class).whereById(dto.getAppId()).firstOrNull();
        AssertUtils.notNull(app, "AI应用不存在");
        var model = getDialogModel(app);
        var references = retrieve(app, dto.getContent());
        var aiTools = loadAiTools(model);
        var request = buildChatRequest(app, model, List.of(), dto.getContent(), references, aiTools);
        return openStream(null, null, model, request, references, aiTools, null);
    }

    @Override
    public void writeReferenceImage(Long imageId, Long pageId) {
        AuthSupport.getLoginIdNotNull();
        // 页面访问权限链（与聊天同口径）
        dynamicPageService.getSchema(pageId, true);
        writeEmbedImage(imageId);
    }

    @Override
    public void writeRecordImage(Long imageId) {
        AuthSupport.getLoginIdNotNull();
        writeEmbedImage(imageId);
    }

    /**
     * 输出内嵌托管图片的文件流（按imageId列校验存在与来源，浏览器长效缓存）
     *
     * @param imageId 图片文件id
     */
    private void writeEmbedImage(Long imageId) {
        // imageId参数是图片文件id（非记录主键id），须按imageId列查询
        var image = db.queryable(SysAiKbChunkImageEntity.class)
                .where(entity -> entity.imageId().eq(imageId))
                .firstOrNull();
        AssertUtils.notNull(image, "图片不存在或已删除");
        AssertUtils.isTrue(image.getSource() == AiImageSourceEnum.EMBED, "外链图片请直接访问原始地址");
        // 文件内容不可变（fileId即内容标识），允许浏览器长效缓存
        Context.current().headerAdd("Cache-Control", "private, max-age=" + IMAGE_CACHE_SECONDS);
        fileService.readToResponse(image.getImageId(), Context.current(), false);
    }

    /**
     * 聊天权限链校验
     * 应用存在且已发布 → 页面访问权限（校验口径同页面schema接口：分享/菜单/租户管理员豁免/菜单权限）
     * → 页面schema中确认绑定了该应用（防篡改appId越权使用未配置的应用）
     *
     * @param pageId 动态页面id
     * @param appId  AI应用id
     * @return 应用实体
     */
    private SysAiAppEntity assertCanChat(Long pageId, Long appId) {
        var app = db.queryable(SysAiAppEntity.class).whereById(appId).firstOrNull();
        AssertUtils.notNull(app, "AI应用不存在");
        AssertUtils.isTrue(app.getStatus() == AiAppStatusEnum.PUBLISHED, "当前应用已停用，请联系管理员");
        dynamicPageService.getSchema(pageId, true);
        AssertUtils.isTrue(self.getPageAppIds(pageId).contains(appId), "该动态页面未配置此AI应用");
        return app;
    }

    /**
     * 获取动态页面绑定的AI应用id列表（schema扫描结果与用户无关，可缓存；页面变更时按tag失效）
     *
     * @param pageId 动态页面id
     * @return AI应用id列表
     */
    @Override
    @Cache(key = CacheKey.AI_PAGE_APP + "${pageId}", seconds = PAGE_APP_CACHE_SECONDS, tags = CacheKey.AI_PAGE_APP_TAG)
    public @NonNull List<Long> getPageAppIds(Long pageId) {
        var schema = dynamicPageService.getSchema(pageId, false);
        if (StringUtils.isEmpty(schema)) {
            return List.of();
        }
        try {
            var appIds = new LinkedHashSet<Long>();
            collectAiChatAppIds(JsonUtils.deserialize(schema), appIds);
            return new ArrayList<>(appIds);
        } catch (Exception e) {
            log.warn("动态页面[{}]的schema解析失败，无法提取AI组件绑定的应用：{}", pageId, e.getMessage());
            return List.of();
        }
    }

    /**
     * 递归收集schema中AI聊天组件绑定的应用id
     *
     * @param node   schema节点（对象/数组/标量）
     * @param appIds 收集结果
     */
    private void collectAiChatAppIds(Object node, Set<Long> appIds) {
        if (node instanceof Map<?, ?> map) {
            if (AI_CHAT_COMPONENT_TYPE.equals(map.get("type")) && map.get("props") instanceof Map<?, ?> props) {
                var appId = toLong(props.get("appId"));
                if (appId != null) {
                    appIds.add(appId);
                }
            }
            for (var value : map.values()) {
                collectAiChatAppIds(value, appIds);
            }
        } else if (node instanceof List<?> list) {
            for (var item : list) {
                collectAiChatAppIds(item, appIds);
            }
        }
    }

    /**
     * 宽松转换应用id（设计器属性可能存为数字或字符串）
     *
     * @param value 原始值
     * @return 应用id，无法转换时返回null
     */
    private Long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String str) {
            try {
                return Long.parseLong(str.strip());
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        return null;
    }

    /**
     * 获取应用配置的对话模型（须为启用状态的对话模型）
     *
     * @param app 应用实体
     * @return 模型实体
     */
    private SysAiModelEntity getDialogModel(SysAiAppEntity app) {
        var model = aiModelService.getById(app.getModelId());
        AssertUtils.notNull(model, "AI应用配置的对话模型不存在");
        AssertUtils.isTrue(model.getType() == AiModelTypeEnum.DIALOG, "AI应用配置的模型不是对话模型");
        AssertUtils.isTrue(Boolean.TRUE.equals(model.getEnabled()), "对话模型[" + model.getName() + "]已停用");
        return model;
    }

    /**
     * 检索应用关联知识库中与问题相关的知识块（含配图）
     * 问题向量按向量化模型缓存，多库共用同一模型时仅调用一次
     *
     * @param app      应用实体
     * @param question 用户提问
     * @return 检索引用列表（按相似度降序）
     */
    private List<SysAiChatReference> retrieve(SysAiAppEntity app, String question) {
        var kbIds = db.queryable(SysAiAppKbEntity.class)
                .where(ref -> ref.appId().eq(app.getId()))
                .orderBy(ref -> ref.seq().asc())
                .selectColumn(ref -> ref.kbId())
                .toList();
        if (kbIds.isEmpty()) {
            return List.of();
        }
        var topK = app.getTopK() == null ? DEFAULT_TOP_K : app.getTopK();
        var minScore = app.getScoreThreshold() == null ? 0d : app.getScoreThreshold().doubleValue();
        var hits = new ArrayList<VectorHit>();
        var queryVectors = new HashMap<Long, float[]>();
        for (var kbId : kbIds) {
            var kb = db.queryable(SysAiKbEntity.class).whereById(kbId).firstOrNull();
            if (kb == null || kb.getDim() == null || kb.getEmbeddingModelId() == null) {
                continue;
            }
            var vector = queryVectors.computeIfAbsent(kb.getEmbeddingModelId(), modelId -> {
                var model = aiModelService.getById(modelId);
                AssertUtils.notNull(model, "知识库[" + kb.getName() + "]配置的向量化模型不存在");
                var embedded = aiDocProcessService.embedText(model, question);
                AssertUtils.isTrue(embedded.length == kb.getDim(),
                        "知识库[" + kb.getName() + "]的向量维度与向量化模型返回不一致，请检查模型配置");
                return embedded;
            });
            hits.addAll(aiVectorIndexService.search(kbId, vector, topK, minScore));
        }
        if (hits.isEmpty()) {
            return List.of();
        }
        hits.sort(Comparator.comparingDouble(VectorHit::score).reversed());
        return buildReferences(hits.subList(0, Math.min(topK, hits.size())));
    }

    /**
     * 组装检索引用（知识块摘要、所属文档名与配图）
     *
     * @param hits 命中的知识块（按相似度降序）
     * @return 检索引用列表
     */
    private List<SysAiChatReference> buildReferences(List<VectorHit> hits) {
        var chunkIds = hits.stream().map(VectorHit::chunkId).toList();
        // 投影查询不加载向量列（向量列仅索引构建路径读取）
        var chunks = db.queryable(SysAiKbChunkEntity.class)
                .where(chunk -> chunk.id().in(chunkIds))
                .select(chunk -> chunk.FETCHER.id().docId().seq().content())
                .toList();
        var chunkMap = chunks.stream()
                .collect(Collectors.toMap(SysAiKbChunkEntity::getId, chunk -> chunk, (a, _) -> a));
        var docIds = chunks.stream().map(SysAiKbChunkEntity::getDocId).distinct().toList();
        var docMap = docIds.isEmpty() ? Map.<Long, String>of() : db.queryable(SysAiKbDocEntity.class)
                .where(doc -> doc.id().in(docIds))
                .select(doc -> doc.FETCHER.id().fileName())
                .toList()
                .stream()
                .collect(Collectors.toMap(SysAiKbDocEntity::getId, SysAiKbDocEntity::getFileName, (a, _) -> a));
        var images = db.queryable(SysAiKbChunkImageEntity.class)
                .where(image -> image.chunkId().in(chunkIds))
                .orderBy(image -> image.seq().asc())
                .toList();
        var imageMap = images.stream()
                .collect(Collectors.groupingBy(SysAiKbChunkImageEntity::getChunkId, LinkedHashMap::new, Collectors.toList()));
        var references = new ArrayList<SysAiChatReference>(hits.size());
        for (var hit : hits) {
            var reference = new SysAiChatReference();
            reference.setChunkId(hit.chunkId());
            reference.setScore(hit.score());
            var chunk = chunkMap.get(hit.chunkId());
            if (chunk != null) {
                reference.setDocId(chunk.getDocId());
                reference.setSeq(chunk.getSeq());
                reference.setSnippet(abbreviate(chunk.getContent(), SNIPPET_MAX_LENGTH));
                reference.setDocName(docMap.get(chunk.getDocId()));
            }
            var chunkImages = imageMap.get(hit.chunkId());
            reference.setImages(chunkImages == null ? List.of() : chunkImages.stream().map(this::toReferenceImage).toList());
            references.add(reference);
        }
        return references;
    }

    /**
     * 知识块图片实体转引用配图
     *
     * @param entity 图片实体
     * @return 引用配图
     */
    private SysAiChatReferenceImage toReferenceImage(SysAiKbChunkImageEntity entity) {
        var image = new SysAiChatReferenceImage();
        image.setImageId(entity.getImageId());
        image.setName(entity.getName());
        image.setExt(entity.getExt());
        image.setSource(entity.getSource());
        image.setUrl(entity.getUrl());
        return image;
    }

    /**
     * 组装上游对话请求（系统提示词+知识片段、历史消息、当前提问）
     *
     * @param app        应用实体
     * @param model      对话模型
     * @param history    历史消息（时间升序）
     * @param question   当前提问
     * @param references 检索引用
     * @param aiTools    对内可见的MCP工具（模型未开启工具能力时为空）
     * @return 请求体
     */
    private ModelRequest buildChatRequest(SysAiAppEntity app, SysAiModelEntity model, List<SysAiChatMessageEntity> history,
                                          String question, List<SysAiChatReference> references, List<McpToolViewDTO> aiTools) {
        var request = new ModelRequest();
        request.setModel(model.getModelName());
        request.setStream(true);
        // 开启用量回传：上游在流末尾回usage分片（供前端展示平均生成速率；不支持的上游忽略该参数）
        var streamOptions = new StreamOptions();
        streamOptions.setIncludeUsage(true);
        request.setStreamOptions(streamOptions);
        // 采样参数：应用级温度优先，其余取模型配置（为空时序列化不输出该字段）
        request.setTemperature(app.getTemperature() != null ? app.getTemperature() : model.getTemperature());
        request.setTopP(model.getTopP());
        request.setMaxTokens(model.getMaxTokens());
        var messages = new ArrayList<Message>(history.size() + 2);
        var systemPrompt = buildSystemPrompt(app.getSystemPrompt(), references);
        if (StringUtils.isNotEmpty(systemPrompt)) {
            messages.add(buildMessage("system", systemPrompt));
        }
        for (var item : history) {
            if (StringUtils.isEmpty(item.getContent())) {
                continue;
            }
            messages.add(buildMessage(item.getRole() == AiChatRoleEnum.USER ? "user" : "assistant", item.getContent()));
        }
        messages.add(buildMessage("user", question));
        request.setMessages(messages);
        if (!aiTools.isEmpty()) {
            // 仅模型开启工具能力且存在可用工具时携带tools，其余场景与历史行为一致
            request.setTools(aiTools.stream()
                    .map(tool -> ToolDef.of(tool.getName(), tool.getDescription(), tool.getInputSchema()))
                    .toList());
        }
        return request;
    }

    /**
     * 加载模型可用的平台内MCP工具（模型未开启工具能力、或加载失败时返回空清单，不影响对话主链路）
     *
     * @param model 对话模型
     * @return 工具清单
     */
    private List<McpToolViewDTO> loadAiTools(SysAiModelEntity model) {
        if (!Boolean.TRUE.equals(model.getSupportTools())) {
            return List.of();
        }
        try {
            return mcpToolService.listAiTools();
        } catch (Exception e) {
            log.warn("加载平台内MCP工具失败，本次对话不启用工具调用", e);
            return List.of();
        }
    }

    /**
     * 组装系统提示词（应用提示词+检索命中的知识片段）
     *
     * @param systemPrompt 应用系统提示词
     * @param references   检索引用
     * @return 系统提示词，均为空时返回null
     */
    private String buildSystemPrompt(String systemPrompt, List<SysAiChatReference> references) {
        var builder = new StringBuilder();
        if (StringUtils.isNotEmpty(systemPrompt)) {
            builder.append(systemPrompt);
        }
        if (references != null && !references.isEmpty()) {
            if (!builder.isEmpty()) {
                builder.append("\n\n");
            }
            builder.append("以下是与用户问题相关的知识库内容，请结合这些内容回答：\n");
            builder.append("文中形如 [img:1] 的标记是配图占位符，回答时若引用了相关内容，请在相应位置原样保留该标记（编号不变、勿翻译/改写）。\n");
            var index = 1;
            // 片段内的标记序号为块内序，需按引用顺序重编号为全部引用配图的平铺序（前端按该序号还原图片）
            var imageOffset = 0;
            for (var reference : references) {
                builder.append("[").append(index++).append("] ");
                if (StringUtils.isNotEmpty(reference.getDocName())) {
                    builder.append("（来源：").append(reference.getDocName()).append("）");
                }
                var images = reference.getImages();
                var imageCount = images == null ? 0 : images.size();
                builder.append(AiImageMarkUtils.reindex(reference.getSnippet(), imageOffset, imageCount)).append("\n");
                imageOffset += imageCount;
            }
        }
        return builder.isEmpty() ? null : builder.toString();
    }

    /**
     * 构建对话消息
     *
     * @param role    角色（system/user/assistant）
     * @param content 文本内容
     * @return 消息对象
     */
    private Message buildMessage(String role, String content) {
        var message = new Message();
        message.setRole(role);
        message.setContent(content);
        return message;
    }

    /**
     * 构建仅下发一帧错误后即关闭的SSE流
     * 对话准备阶段的异常在此转为error帧下发而非外抛：外抛的异常会被全局过滤器按请求Accept
     * （text/event-stream）渲染为SSE格式的错误体，前端onopen按JSON协议解析不到该形态，表现为对话无响应
     *
     * @param e 对话准备阶段捕获的异常
     * @return SSE事件发送器
     */
    private SseEmitter errorStream(Throwable e) {
        String message;
        if (e instanceof BusinessException businessException) {
            message = StringUtils.isEmpty(businessException.getMsg()) ? "对话请求失败" : businessException.getMsg();
            // 异常就地捕获后不再经全局过滤器写访问日志，此处落地消息便于排查
            log.warn("AI对话请求被拦截：{}", message);
        } else {
            message = "系统异常，请稍后重试";
            log.error("AI对话处理异常", e);
        }
        var frameJson = JsonUtils.serializeApi(AiChatFrame.error(message));
        return new SseEmitter(-1L // 超时时间-1表示不超时，但仍有闲置超时限制（server.http.idleTimeout）
        ).onError(err -> log.error("AI对话错误流连接异常", err))
                .onInited(s -> {
                    try {
                        s.send(frameJson);
                    } catch (Throwable err) {
                        log.warn("AI对话错误帧发送失败（前端可能已断开）：{}", err.getMessage());
                    } finally {
                        s.complete();
                    }
                });
    }

    /**
     * 打开SSE流：首帧meta（携带会话id）→ 检索引用帧 → 转发上游增量 → done/error帧
     * 上游异常/前端断开时将已生成内容落库（INTERRUPTED），全部回调以finished标志保证落库与收尾仅执行一次
     *
     * @param sessionId    会话id（试聊时为null，不落库）
     * @param assistantSeq 助手消息序号（试聊时为null）
     * @param model        对话模型
     * @param request      上游请求体
     * @param references   检索引用
     * @param aiTools      对内可见的MCP工具（模型未开启工具能力时为空）
     * @param prompt       用户提问原文（写对话生成任务用，试聊时为null）
     * @return SSE事件发送器
     */
    private SseEmitter openStream(Long sessionId, Integer assistantSeq, SysAiModelEntity model, ModelRequest request,
                                  List<SysAiChatReference> references, List<McpToolViewDTO> aiTools,
                                  @Nullable String prompt) {
        var state = new StreamState();
        state.sessionId = sessionId;
        state.assistantSeq = assistantSeq;
        state.model = model;
        state.modelName = model.getModelName();
        state.referencesJson = references.isEmpty() ? null : JsonUtils.serialize(references);
        state.compId = AuthSupport.getCompId();
        // 请求线程捕获登录身份：工具执行发生在上游回调线程，需恢复身份才能做权限过滤与租户写库
        state.userInfo = AuthSupport.getUserInfo();
        state.userId = state.userInfo != null ? state.userInfo.getUserId() : AuthSupport.getLoginId();
        state.messages = request.getMessages();
        state.toolByName = aiTools.stream()
                .collect(Collectors.toMap(McpToolViewDTO::getName, tool -> tool, (a, _) -> a));
        if (sessionId != null) {
            state.runId = createRun(model, sessionId, prompt);
        }
        return new SseEmitter(-1L // 超时时间-1表示不超时，但仍有闲置超时限制（server.http.idleTimeout）
        ).onError(e -> {
                    log.error("AI对话SSE连接异常，sessionId={}", sessionId, e);
                    finishAndSave(state, AiChatMessageStatusEnum.INTERRUPTED);
                    cancelQuietly(state);
                })
                .onCompletion(() -> {
                    // 连接关闭兜底：停掉空闲看护；未收尾时取消上游调用，释放读线程
                    cancelHeartbeat(state);
                    if (!state.finished.get()) {
                        cancelQuietly(state);
                    }
                })
                .onInited(s -> {// SSE连接初始化完成后开始转发上游流
                    if (!sendFrame(s, state, AiChatFrame.meta(sessionId))
                            || (!references.isEmpty() && !sendFrame(s, state, AiChatFrame.references(references)))) {
                        finishAndSave(state, AiChatMessageStatusEnum.INTERRUPTED);
                        return;
                    }
                    // 空闲看护：上游长时间无事件即判定模型无响应并主动收尾，避免挂起的上游长期占用读线程
                    state.lastEventAt = System.currentTimeMillis();
                    state.heartbeat = ThreadUtils.runDelayAndRepeat(() -> heartbeat(s, state), AiProxyService.HEARTBEAT_INTERVAL_MS);
                    startRound(s, state, request);
                }).onSendPost(sseEvent -> sseEvent);
    }

    /**
     * 心跳任务：按上游最后事件时间判定空闲超时（与模型代理链路同构），超时即中断收尾并取消上游调用
     *
     * @param s     SSE事件发送器
     * @param state 流式状态
     */
    private void heartbeat(SseEmitter s, StreamState state) {
        if (state.finished.get() || state.toolBusy) {
            return;
        }
        var idleTimeout = upstreamService.getStreamIdleTimeoutMs();
        if (System.currentTimeMillis() - state.lastEventAt <= idleTimeout) {
            return;
        }
        log.warn("AI对话上游响应超时（{}毫秒无事件），sessionId={}", idleTimeout, state.sessionId);
        if (!abortStream(state)) {
            // 已被其他线程收尾（正常结束/前端断开），无需重复下发错误帧
            return;
        }
        sendFrame(s, state, AiChatFrame.error("模型响应超时，请稍后重试"));
        s.complete();
    }

    /**
     * 取消空闲看护任务（收尾时调用）
     *
     * @param state 流式状态
     */
    private void cancelHeartbeat(StreamState state) {
        var heartbeat = state.heartbeat;
        if (heartbeat != null) {
            heartbeat.cancel(false);
        }
    }

    /**
     * 发起一轮上游流式请求（首轮或工具调用后的续轮）
     *
     * @param s       SSE事件发送器
     * @param state   流式状态
     * @param request 上游请求体（续轮时已追加工具调用消息）
     */
    private void startRound(SseEmitter s, StreamState state, ModelRequest request) {
        // 每轮开始刷新空闲基准：首字节前的等待也纳入空闲超时判定
        state.lastEventAt = System.currentTimeMillis();
        var eventSource = upstreamService.chatStream(state.model, request, createListener(s, state, request));
        state.eventSource = eventSource;
        if (state.finished.get()) {
            // 收尾早于事件源建立（前端已断开或心跳已判超时）：立即取消，避免上游调用继续占用读线程
            eventSource.cancel();
        }
    }

    /**
     * 创建单轮上游流的监听器：累计增量（正文/推理/工具调用分片），结束时进入工具循环或收尾
     *
     * @param s       SSE事件发送器
     * @param state   流式状态
     * @param request 上游请求体
     * @return 监听器
     */
    private EventSourceListener createListener(SseEmitter s, StreamState state, ModelRequest request) {
        return new EventSourceListener() {
            @Override
            public void onOpen(@NonNull EventSource eventSource, @NonNull Response response) {
            }

            @Override
            public void onEvent(@NonNull EventSource eventSource, @Nullable String id, @Nullable String type, @NonNull String data) {
                if (state.finished.get() || StringUtils.isEmpty(data) || "[DONE]".equals(data.strip())) {
                    return;
                }
                // 刷新空闲基准：上游仍在出事件即说明链路存活
                state.lastEventAt = System.currentTimeMillis();
                ChatStreamChunk chunk;
                try {
                    chunk = JsonUtils.deserialize(data, ChatStreamChunk.class);
                } catch (Exception e) {
                    log.warn("上游流式分片解析失败：{}", abbreviate(data, 200));
                    return;
                }
                if (chunk == null) {
                    return;
                }
                if (chunk.getUsage() != null) {
                    state.usage = chunk.getUsage();
                }
                if (chunk.getChoices() == null || chunk.getChoices().isEmpty()) {
                    return;
                }
                var choice = chunk.getChoices().getFirst();
                if (StringUtils.isNotEmpty(choice.getFinish_reason())) {
                    state.finishReason = choice.getFinish_reason();
                }
                var delta = choice.getDelta();
                if (delta == null) {
                    return;
                }
                if (delta.getToolCalls() != null) {
                    accumulateToolCalls(state, delta.getToolCalls());
                }
                if (StringUtils.isNotEmpty(delta.getReasoning_content())) {
                    state.reasoning.append(delta.getReasoning_content());
                    if (!sendFrame(s, state, AiChatFrame.reasoning(delta.getReasoning_content()))) {
                        abortStream(state);
                        return;
                    }
                }
                if (StringUtils.isNotEmpty(delta.getContent())) {
                    state.content.append(delta.getContent());
                    state.roundContent.append(delta.getContent());
                    if (!sendFrame(s, state, AiChatFrame.delta(delta.getContent()))) {
                        abortStream(state);
                    }
                }
            }

            @Override
            public void onClosed(@NonNull EventSource eventSource) {
                if (state.finished.get()) {
                    return;
                }
                if (hasToolCalls(state)) {
                    if (state.toolRound >= MAX_TOOL_ROUNDS) {
                        finishAndSave(state, AiChatMessageStatusEnum.OK);
                        sendFrame(s, state, AiChatFrame.error("工具调用轮次已达上限（" + MAX_TOOL_ROUNDS + "轮），已停止继续调用工具"));
                        s.complete();
                        return;
                    }
                    runTools(s, state, request);
                    return;
                }
                finishAndSave(state, AiChatMessageStatusEnum.OK);
                sendFrame(s, state, AiChatFrame.done(state.finishReason, state.usage));
                s.complete();
            }

            @Override
            public void onFailure(@NonNull EventSource eventSource, @Nullable Throwable t, @Nullable Response response) {
                if (state.finished.get()) {
                    return;
                }
                var message = buildFailureMessage(t, response);
                log.error("AI对话上游调用失败，sessionId={}：{}", state.sessionId, message);
                finishAndSave(state, !state.content.isEmpty()
                        ? AiChatMessageStatusEnum.INTERRUPTED : AiChatMessageStatusEnum.ERROR);
                sendFrame(s, state, AiChatFrame.error(message));
                s.complete();
            }
        };
    }

    /**
     * 按index累计工具调用分片（函数名与参数JSON均为增量片段，需拼接）
     *
     * @param state 流式状态
     * @param calls 本分片携带的工具调用增量
     */
    private void accumulateToolCalls(StreamState state, List<ToolCall> calls) {
        for (var part : calls) {
            if (part == null) {
                continue;
            }
            var index = part.getIndex() == null ? 0 : part.getIndex();
            var acc = state.toolCalls.computeIfAbsent(index, _ -> {
                var call = new ToolCall();
                call.setType("function");
                call.setFunction(new ToolCall.Function());
                return call;
            });
            if (StringUtils.isNotEmpty(part.getId())) {
                acc.setId(part.getId());
            }
            if (StringUtils.isNotEmpty(part.getType())) {
                acc.setType(part.getType());
            }
            var function = part.getFunction();
            if (function == null) {
                continue;
            }
            if (StringUtils.isNotEmpty(function.getName())) {
                acc.getFunction().setName(function.getName());
            }
            if (StringUtils.isNotEmpty(function.getArguments())) {
                var arguments = acc.getFunction().getArguments();
                acc.getFunction().setArguments((arguments == null ? "" : arguments) + function.getArguments());
            }
        }
    }

    /**
     * 判断本轮是否需要执行工具：上游以tool_calls结束且已累计到工具调用
     *
     * @param state 流式状态
     * @return 需要执行返回true
     */
    private boolean hasToolCalls(StreamState state) {
        return "tool_calls".equals(state.finishReason) && !state.toolCalls.isEmpty();
    }

    /**
     * 执行本轮工具调用并续轮：回填assistant(tool_calls)与role=tool消息、写TOOL步骤、再次请求上游
     *
     * @param s       SSE事件发送器
     * @param state   流式状态
     * @param request 上游请求体
     */
    private void runTools(SseEmitter s, StreamState state, ModelRequest request) {
        var assistant = new Message();
        assistant.setRole("assistant");
        assistant.setContent(state.roundContent.isEmpty() ? null : state.roundContent.toString());
        var calls = new ArrayList<>(state.toolCalls.values());
        for (var call : calls) {
            // 流式回填消息不携带index；上游未给调用ID时生成，保证tool消息可按ID关联
            call.setIndex(null);
            if (StringUtils.isEmpty(call.getId())) {
                call.setId("call_" + IdUtils.getSimpleUUID());
            }
        }
        assistant.setToolCalls(calls);
        state.messages.add(assistant);
        runWithIdentity(state, () -> {
            // 工具执行期间没有上游事件属正常情况，暂停空闲判定，避免长耗时工具被误判超时
            state.toolBusy = true;
            try {
                var traceId = IdUtils.getUUID();
                for (var call : calls) {
                    var argumentsJson = call.getFunction() == null ? null : call.getFunction().getArguments();
                    var toolName = call.getFunction() == null ? null : call.getFunction().getName();
                    var view = toolName == null ? null : state.toolByName.get(toolName);
                    var startedAt = LocalDateTime.now();
                    var start = System.currentTimeMillis();
                    String content;
                    McpToolCallResult result = null;
                    if (view == null) {
                        content = "工具[" + toolName + "]不存在或当前用户无权调用";
                    } else {
                        var arguments = parseToolArguments(argumentsJson);
                        if (arguments == null) {
                            content = "工具参数不是合法的JSON对象：" + abbreviate(argumentsJson, 200);
                        } else {
                            result = mcpToolService.call(view.getServerKey(), toolName, arguments,
                                    new McpCaller(null, state.userId, null, traceId));
                            content = result.ok() ? result.text()
                                    : "工具执行失败（错误码" + result.errorCode() + "）：" + result.text();
                        }
                    }
                    var durationMs = (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - start);
                    state.messages.add(toolMessage(call.getId(), abbreviate(content, TOOL_CONTEXT_MAX_LENGTH)));
                    saveToolStep(state, toolName, view, argumentsJson, content, result, startedAt, durationMs);
                }
                state.toolRound++;
                state.toolCalls.clear();
                state.roundContent.setLength(0);
                state.finishReason = null;
                touchRun(state.runId);
                startRound(s, state, request);
            } finally {
                state.toolBusy = false;
            }
        });
    }

    /**
     * 解析工具参数JSON（不是JSON对象或解析失败时返回null）
     *
     * @param json 参数JSON文本
     * @return 参数Map，非法时返回null
     */
    @Nullable
    private Map<String, Object> parseToolArguments(@Nullable String json) {
        if (StringUtils.isEmpty(json)) {
            return Map.of();
        }
        try {
            var parsed = JsonUtils.deserialize(json, Map.class);
            if (parsed instanceof Map<?, ?> map) {
                var result = new LinkedHashMap<String, Object>();
                map.forEach((key, value) -> result.put(String.valueOf(key), value));
                return result;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 构建工具结果消息（role=tool，按调用ID回填）
     *
     * @param toolCallId 工具调用ID
     * @param content    结果文本
     * @return 消息
     */
    private Message toolMessage(String toolCallId, String content) {
        var message = new Message();
        message.setRole("tool");
        message.setContent(content);
        message.setToolCallId(toolCallId);
        return message;
    }

    /**
     * 以捕获的登录身份执行一段逻辑（仅供无登录上下文的上游回调线程使用）
     *
     * @param state  流式状态
     * @param action 待执行逻辑
     */
    private void runWithIdentity(StreamState state, Runnable action) {
        var userInfo = state.userInfo;
        if (userInfo != null && userInfo.getUserId() != null) {
            AuthSupport.runAs(userInfo.getUserId(), () -> {
                AuthSupport.setUserInfo(userInfo, false);
                if (AuthSupport.getCompId() == null && state.compId != null) {
                    AuthSupport.setCompId(state.compId);
                }
                try {
                    action.run();
                } finally {
                    AuthSupport.clear();
                }
                return null;
            });
            return;
        }
        var needContext = AuthSupport.getCompId() == null && state.compId != null;
        if (needContext) {
            AuthSupport.setCompId(state.compId);
        }
        try {
            action.run();
        } finally {
            if (needContext) {
                AuthSupport.clear();
            }
        }
    }

    /**
     * 写入对话生成任务（失败不影响对话）
     *
     * @param model     对话模型
     * @param sessionId 会话id
     * @param prompt    用户提问原文
     * @return 任务id，写入失败返回null
     */
    @Nullable
    private Long createRun(SysAiModelEntity model, Long sessionId, @Nullable String prompt) {
        try {
            var run = new SysAiRunEntity();
            run.setId(IdUtils.getId());
            run.setSceneKey(RUN_SCENE_KEY);
            run.setBizType(RUN_BIZ_TYPE);
            run.setBizId(sessionId);
            run.setPrompt(prompt);
            run.setModelId(model.getId());
            run.setModelName(model.getModelName());
            run.setStatus(AiRunStatusEnum.RUNNING);
            run.setStepCount(0);
            run.setInputTokens(0);
            run.setOutputTokens(0);
            var startedAt = LocalDateTime.now();
            run.setStartedAt(startedAt);
            run.setLastActiveAt(startedAt);
            db.insertable(run).executeRows();
            return run.getId();
        } catch (Exception e) {
            log.warn("对话生成任务写入失败，sessionId={}", sessionId, e);
            return null;
        }
    }

    /**
     * 刷新生成任务最后活动时间（仅供已建立身份的线程调用）
     *
     * @param runId 任务id
     */
    private void touchRun(@Nullable Long runId) {
        if (runId == null) {
            return;
        }
        try {
            db.updatable(SysAiRunEntity.class)
                    .where(run -> run.id().eq(runId))
                    .setColumns(run -> run.lastActiveAt().set(LocalDateTime.now()))
                    .executeRows();
        } catch (Exception e) {
            log.warn("对话生成任务心跳刷新失败，runId={}", runId, e);
        }
    }

    /**
     * 写入工具执行步骤（kind=TOOL，供AiStepTimeline展示）
     *
     * @param state         流式状态
     * @param toolName      工具名
     * @param view          工具视图（未命中时为null）
     * @param argumentsJson 参数JSON原文
     * @param content       结果文本
     * @param result        调用结果（未执行时为null）
     * @param startedAt     开始时间
     * @param durationMs    耗时毫秒
     */
    private void saveToolStep(StreamState state, @Nullable String toolName, @Nullable McpToolViewDTO view,
                              @Nullable String argumentsJson, String content, @Nullable McpToolCallResult result,
                              LocalDateTime startedAt, int durationMs) {
        if (state.runId == null) {
            return;
        }
        try {
            var step = new SysAiRunStepEntity();
            step.setId(IdUtils.getId());
            step.setRunId(state.runId);
            step.setSeq(state.toolStepCount + 1);
            step.setKind(AiRunStepKindEnum.TOOL);
            step.setName(abbreviate(toolName == null ? "unknown" : toolName, 100));
            step.setTitle(abbreviate(view == null ? String.valueOf(toolName) : view.getTitle(), 200));
            step.setSummary(abbreviate(content, 500));
            step.setStatus(result != null && result.ok() ? AiRunStepStatusEnum.SUCCEEDED : AiRunStepStatusEnum.FAILED);
            step.setStartedAt(startedAt);
            step.setEndedAt(LocalDateTime.now());
            step.setDurationMs(durationMs);
            step.setInputPayload(abbreviate(argumentsJson, 10_000));
            if (result != null && !result.ok()) {
                step.setErrorMessage(abbreviate(content, 2_000));
            }
            db.insertable(step).executeRows();
            state.toolStepCount++;
        } catch (Exception e) {
            log.warn("对话工具步骤写入失败，runId={}，tool={}", state.runId, toolName, e);
        }
    }

    /**
     * 结束生成任务（状态映射：正常完成=SUCCEEDED，出错=FAILED，中断=INTERRUPTED）
     *
     * @param state  流式状态
     * @param status 消息状态
     */
    private void finishRun(StreamState state, AiChatMessageStatusEnum status) {
        if (state.runId == null) {
            return;
        }
        var runStatus = switch (status) {
            case OK -> AiRunStatusEnum.SUCCEEDED;
            case ERROR -> AiRunStatusEnum.FAILED;
            case INTERRUPTED -> AiRunStatusEnum.INTERRUPTED;
        };
        try {
            var endedAt = LocalDateTime.now();
            db.updatable(SysAiRunEntity.class)
                    .where(run -> {
                        run.id().eq(state.runId);
                        run.status().eq(AiRunStatusEnum.RUNNING);
                    })
                    .setColumns(run -> {
                        run.status().set(runStatus);
                        run.endedAt().set(endedAt);
                        run.lastActiveAt().set(endedAt);
                        run.stepCount().set(state.toolStepCount);
                    })
                    .executeRows();
        } catch (Exception e) {
            log.warn("对话生成任务收尾失败，runId={}", state.runId, e);
        }
    }

    /**
     * 中断流式对话（前端断开/上游空闲超时）：落库已生成内容并取消上游调用
     *
     * @param state 流式状态
     * @return 是否是本次调用完成收尾
     */
    private boolean abortStream(StreamState state) {
        if (!finishAndSave(state, AiChatMessageStatusEnum.INTERRUPTED)) {
            return false;
        }
        cancelQuietly(state);
        return true;
    }

    /**
     * 取消上游调用（忽略取消失败）
     *
     * @param state 流式状态
     */
    private void cancelQuietly(StreamState state) {
        var eventSource = state.eventSource;
        if (eventSource != null) {
            try {
                eventSource.cancel();
            } catch (Throwable ignore) {
            }
        }
    }

    /**
     * 以finished标志保证仅执行一次的收尾：将助手消息（含已生成的部分内容）落库
     *
     * @param state  流式状态
     * @param status 消息状态
     * @return 是否是本次调用完成收尾
     */
    private boolean finishAndSave(StreamState state, AiChatMessageStatusEnum status) {
        if (!state.finished.compareAndSet(false, true)) {
            return false;
        }
        // 收尾统一停掉空闲看护，避免连接结束后继续堆积心跳任务
        cancelHeartbeat(state);
        if (state.sessionId == null) {
            return true;// 试聊不落库
        }
        // 落库发生在上游SSE回调线程（无登录上下文），先恢复请求线程捕获的身份与租户，保证多租户写入与审计字段正确
        runWithIdentity(state, () -> {
            finishRun(state, status);
            if (status != AiChatMessageStatusEnum.OK && state.content.isEmpty() && state.reasoning.isEmpty()) {
                return;// 无任何生成内容的失败不留消息
            }
            try {
                try (var transaction = DbUtils.beginTransaction()) {
                    var message = new SysAiChatMessageEntity();
                    message.setId(IdUtils.getId());
                    message.setSessionId(state.sessionId);
                    message.setSeq(state.assistantSeq);
                    message.setRole(AiChatRoleEnum.ASSISTANT);
                    message.setContent(state.content.isEmpty() ? null : state.content.toString());
                    message.setReferences(state.referencesJson);
                    message.setReasoning(state.reasoning.isEmpty() ? null : state.reasoning.toString());
                    message.setUsage(state.usage == null ? null : JsonUtils.serialize(state.usage));
                    message.setModelName(state.modelName);
                    message.setStatus(status);
                    chatSessionService.saveAssistantMessage(message);
                    transaction.commit();
                }
            } catch (Exception e) {
                log.error("AI对话消息落库失败，sessionId={}", state.sessionId, e);
            }
        });
        return true;
    }

    /**
     * 发送SSE帧（序列化为JSON文本，空字段不输出）
     *
     * @param emitter SSE事件发送器
     * @param state   流式状态
     * @param frame   帧对象
     * @return 是否发送成功（前端断开时返回false）
     */
    private boolean sendFrame(SseEmitter emitter, StreamState state, AiChatFrame frame) {
        try {
            // 帧内Long（sessionId/引用id）须按协议以字符串下发，数字形态前端解析会丢失精度
            emitter.send(JsonUtils.serializeApi(frame));
            return true;
        } catch (Throwable e) {
            log.warn("AI对话SSE发送失败（前端可能已断开），sessionId={}：{}", state.sessionId, e.getMessage());
            return false;
        }
    }

    /**
     * 组装上游失败的提示信息（优先HTTP状态码，其次异常信息）
     *
     * @param t        上游异常
     * @param response 上游响应
     * @return 提示信息
     */
    private String buildFailureMessage(@Nullable Throwable t, @Nullable Response response) {
        if (response != null) {
            return "模型调用失败：HTTP " + response.code();
        }
        var message = t == null ? null : t.getMessage();
        return StringUtils.isEmpty(message) ? "模型调用失败，请稍后重试" : message;
    }

    /**
     * 截断过长的文本（附加省略号；截断点落在图片标记内部时回退到该标记起点，避免产生无效半截标记）
     *
     * @param str       原文本
     * @param maxLength 最大长度
     * @return 截断后的文本
     */
    private String abbreviate(String str, int maxLength) {
        if (str == null) {
            return null;
        }
        return str.length() > maxLength ? AiImageMarkUtils.cutBeforeBrokenMark(str, maxLength) + "..." : str;
    }

    /**
     * 单次流式对话的可变状态（上游回调线程与SSE回调线程共享）
     */
    private static class StreamState {
        /**
         * 收尾标志（落库与取消仅执行一次）
         */
        final AtomicBoolean finished = new AtomicBoolean(false);
        /**
         * 已生成的正文增量（全部轮次累计，落库与前端一致）
         */
        final StringBuilder content = new StringBuilder();
        /**
         * 本轮已生成的正文（工具调用时回填assistant消息）
         */
        final StringBuilder roundContent = new StringBuilder();
        /**
         * 已生成的推理增量
         */
        final StringBuilder reasoning = new StringBuilder();
        /**
         * 本轮工具调用累计（按index排序，续轮前清空）
         */
        final Map<Integer, ToolCall> toolCalls = new TreeMap<>();
        /**
         * 会话id（试聊时为null）
         */
        Long sessionId;
        /**
         * 助手消息序号
         */
        Integer assistantSeq;
        /**
         * 对话模型
         */
        SysAiModelEntity model;
        /**
         * 生成该消息的模型标识
         */
        String modelName;
        /**
         * 对话消息列表（续轮时追加assistant与tool消息）
         */
        List<Message> messages;
        /**
         * 工具名到工具视图的映射
         */
        Map<String, McpToolViewDTO> toolByName = Map.of();
        /**
         * 已执行的工具调用轮次
         */
        int toolRound;
        /**
         * 已落库的工具步骤数（同时作为步骤序号基数）
         */
        int toolStepCount;
        /**
         * 对话生成任务id（试聊或写入失败时为null）
         */
        Long runId;
        /**
         * 请求线程捕获的登录用户（上游回调线程恢复身份用）
         */
        UserInfo userInfo;
        /**
         * 请求线程捕获的登录者id
         */
        Long userId;
        /**
         * 检索引用的JSON文本
         */
        String referencesJson;
        /**
         * 上游结束原因
         */
        String finishReason;
        /**
         * 上游token用量
         */
        Usage usage;
        /**
         * 租户id（请求线程捕获，上游回调线程落库时透传）
         */
        Long compId;
        /**
         * 上游事件源（用于取消）
         */
        volatile EventSource eventSource;
        /**
         * 空闲看护任务（用于取消）
         */
        volatile ScheduledFuture<?> heartbeat;
        /**
         * 上游最后事件时间（用于空闲超时判定）
         */
        volatile long lastEventAt = System.currentTimeMillis();
        /**
         * 是否正在本地执行工具（工具执行期间无上游事件属正常，暂停空闲判定）
         */
        volatile boolean toolBusy;
    }
}
