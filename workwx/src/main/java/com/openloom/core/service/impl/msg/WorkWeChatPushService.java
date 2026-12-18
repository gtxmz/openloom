package com.openloom.core.service.impl.msg;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.constant.ApiConfigCode;
import com.openloom.core.domain.log.SysWorkWechatSendLogEntity;
import com.openloom.core.domain.msg.MediaHandle;
import com.openloom.core.domain.msg.MediaType;
import com.openloom.core.domain.msg.MsgPushResult;
import com.openloom.core.domain.msg.MsgTarget;
import com.openloom.core.domain.msg.MsgType;
import com.openloom.core.domain.msg.OutputChannel;
import com.openloom.core.utils.FormDataPart;
import com.openloom.core.domain.msg.PushCapability;
import com.openloom.core.domain.msg.workwechat.BaseResult;
import com.openloom.core.domain.msg.workwechat.appinfo.SysWorkWechatAppInfoDTO;
import com.openloom.core.domain.msg.workwechat.pushmsg.MpNews;
import com.openloom.core.domain.msg.workwechat.pushmsg.News;
import com.openloom.core.domain.msg.workwechat.pushmsg.Target;
import com.openloom.core.domain.msg.workwechat.pushmsg.TokenResult;
import com.openloom.core.domain.msg.workwechat.pushmsg.UploadImageResult;
import com.openloom.core.domain.msg.workwechat.pushmsg.UploadTempMediaResult;
import com.openloom.core.domain.msg.workwechat.pushmsg.WorkwechatSendResult;
import com.openloom.core.domain.msg.workwechat.sso.SsoResult;
import com.openloom.core.service.msg.IMsgPushService;
import com.openloom.core.service.msg.IWorkWechatSendLogService;
import com.openloom.core.service.msg.IWorkWeChatSsoService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.bizDesign.IContentSanitizer;
import com.openloom.core.service.impl.http.HttpSupport;
import lombok.extern.slf4j.XSlf4j;
import org.apache.commons.io.FilenameUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.io.File;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 企业微信消息推送实现。
 * <p>实现多厂商公共能力（文本、媒体、基础卡片、撤回），并提供企业微信独有的永久图片素材、
 * 图文（news）与素材图文（mpnews）推送方法。所有通用方法使用企业微信默认应用。</p>
 */
@Component
@Valid
@XSlf4j
public class WorkWeChatPushService implements IMsgPushService, IWorkWeChatSsoService {
    /**
     * 企业微信厂商标识
     */
    public static final String PROVIDER = "work_wechat";
    /**
     * 企业微信服务
     */
    @Inject
    private WorkWeChatAppService workWeChatService;
    /**
     * 发送日志服务（写入失败不影响推送）
     */
    @Inject
    private IWorkWechatSendLogService sendLogService;
    /**
     * 内容消毒（图文正文出口净化）
     */
    @Inject
    protected IContentSanitizer contentSanitizer;
    /**
     * 表单上传使用的媒体类型
     */
    private final okhttp3.MediaType formDataMediaType = okhttp3.MediaType.parse("multipart/form-data");
    /**
     * 永久图片素材支持的扩展名与内容类型
     */
    private final Map<String, String> imageTypes = Map.of("png", "image/png", "jpg", "image/jpeg", "jpeg", "image/jpeg"
            , "webp", "image/webp", "apng", "image/apng", "bmp", "image/bmp", "gif", "image/gif");

    @Override
    public String provider() {
        return PROVIDER;
    }

    @Override
    public Set<PushCapability> capabilities() {
        return EnumSet.allOf(PushCapability.class);
    }

    @Override
    public MsgPushResult pushTextMsg(MsgTarget target, MsgType type, String content) {
        AssertUtils.notNull(type, "消息类型不能为空");
        AssertUtils.notEmpty(content, "消息内容不能为空");
        var typeName = type.name().toLowerCase();
        Map<String, String> body = new HashMap<>();
        body.put("content", content);
        Map<String, Object> map = getMsgReqObj(toWxTarget(target), typeName);
        map.put(typeName, body);
        map.put("enable_id_trans", 1);//开启id转译
        return toResult(BasePush(null, ApiConfigCode.WORK_WX_SEND_MSG, null, map, null, WorkwechatSendResult.class, true));
    }

    /**
     * 使用指定企业微信应用推送文本/文本卡片消息（数据流通知等场景由调用方选择应用）
     *
     * @param appName 应用名称，为空时使用默认应用
     * @param target  接收者（账号按企业微信 userId 解释）
     * @param type    消息类型
     * @param content 消息内容
     * @return 推送结果
     */
    public MsgPushResult pushTextMsg(String appName, MsgTarget target, MsgType type, String content) {
        AssertUtils.notNull(type, "消息类型不能为空");
        AssertUtils.notEmpty(content, "消息内容不能为空");
        var typeName = type.name().toLowerCase();
        Map<String, String> body = new HashMap<>();
        body.put("content", content);
        Map<String, Object> map = getMsgReqObj(toWxTarget(target, appName), typeName);
        map.put(typeName, body);
        map.put("enable_id_trans", 1);//开启id转译
        return toResult(BasePush(appName, ApiConfigCode.WORK_WX_SEND_MSG, null, map, null,
                WorkwechatSendResult.class, true));
    }

    @Override
    public MediaHandle uploadMedia(File file, MediaType type) {
        AssertUtils.notNull(type, "素材类型不能为空");
        AssertUtils.notNull(file, "文件不能为空");
        AssertUtils.isTrue(file.exists(), "文件不存在");
        AssertUtils.isTrue(file.isFile(), "File必须是文件，不能是文件夹");
        AssertUtils.isTrue(file.length() > 5, "文件不能小于5Byte");
        switch (type) {
            case IMAGE, VIDEO:
                AssertUtils.isTrue(file.length() < 10 * 1024 * 1024, "图片或视频大小应小于10MB");
                break;
            case VOICE:
                AssertUtils.isTrue(file.length() < 2 * 1024 * 1024, "音频大小应小于2MB");
                break;
            case FILE:
                AssertUtils.isTrue(file.length() < 20 * 1024 * 1024, "文件大小应小于20MB");
                break;
            default:
                break;
        }
        FormDataPart part = new FormDataPart("file", file.getName(), file, formDataMediaType);
        Map<String, String> params = new HashMap<>();
        params.put("type", type.name().toLowerCase());
        var result = BasePush(null, ApiConfigCode.WORK_WX_UPLOAD_MEDIA, params, null, List.of(part),
                UploadTempMediaResult.class, true);
        return new MediaHandle(PROVIDER, type, result.getMedia_id());
    }

    @Override
    public MsgPushResult pushMediaMsg(MsgTarget target, MediaHandle media) {
        AssertUtils.notNull(media, "素材句柄不能为空");
        AssertUtils.isTrue(PROVIDER.equals(media.provider()), "素材句柄与推送厂商不一致");
        AssertUtils.notNull(media.type(), "素材类型不能为空");
        AssertUtils.notEmpty(media.mediaId(), "素材id不能为空");
        var typeName = media.type().name().toLowerCase();
        Map<String, String> body = new HashMap<>();
        body.put("media_id", media.mediaId());
        Map<String, Object> map = getMsgReqObj(toWxTarget(target), typeName);
        map.put(typeName, body);
        return toResult(BasePush(null, ApiConfigCode.WORK_WX_SEND_MSG, null, map, null, WorkwechatSendResult.class, true));
    }

    @Override
    public MsgPushResult pushCardMsg(MsgTarget target, String title, String description, String url, String btnText) {
        AssertUtils.notEmpty(title, "标题不能为空");
        AssertUtils.notEmpty(description, "描述不能为空");
        AssertUtils.notEmpty(url, "跳转链接不能为空");
        Map<String, String> card = new HashMap<>();
        card.put("title", title);
        card.put("description", description);
        card.put("url", url);
        if (StringUtils.isNotEmpty(btnText)) {
            card.put("btnTxt", btnText);
        }
        Map<String, Object> map = getMsgReqObj(toWxTarget(target), "textcard");
        map.put("enable_id_trans", 1);
        map.put("textcard", card);
        return toResult(BasePush(null, ApiConfigCode.WORK_WX_SEND_MSG, null, map, null, WorkwechatSendResult.class, true));
    }

    @Override
    public MsgPushResult recallMsg(String messageId) {
        AssertUtils.notEmpty(messageId, "消息id不能为空");
        Map<String, String> map = new HashMap<>();
        map.put("msgid", messageId);
        return toResult(BasePush(null, ApiConfigCode.WORK_WX_RECALL_MSG, null, map, null, BaseResult.class, true));
    }

    /**
     * 上传永久图片素材（企业微信独有，仅图文消息可用）
     *
     * @param file 图片文件，必填，5B~2MB
     * @return 图片url，永久有效
     */
    public String uploadImage(File file) {
        AssertUtils.notNull(file, "文件不能为空");
        AssertUtils.isTrue(file.exists(), "文件不存在");
        AssertUtils.isTrue(file.isFile(), "File必须是文件，不能是文件夹");
        AssertUtils.isTrue(file.length() > 5 && file.length() < 2 * 1024 * 1024, "图片文件大小不能小于5Byte且不能大于2MB");
        String suffix = FilenameUtils.getExtension(file.getName());
        AssertUtils.notEmpty(suffix, "文件扩展名不能为空");
        AssertUtils.isTrue(imageTypes.containsKey(suffix.toLowerCase()), "图片格式不支持扩展名[" + suffix + "]");
        FormDataPart part = new FormDataPart(file.getName(), file.getName(), file,
                okhttp3.MediaType.parse(imageTypes.get(suffix.toLowerCase())));
        return BasePush(null, ApiConfigCode.WORK_WX_UPLOAD_IMAGE, null, null, List.of(part),
                UploadImageResult.class, true).getUrl();
    }

    /**
     * 推送图文消息（企业微信独有）
     *
     * @param target   企业微信接收对象，必填
     * @param articles 图文消息列表，必填
     * @return 推送结果
     */
    public MsgPushResult pushNewsMsg(Target target, List<News> articles) {
        AssertUtils.notEmpty(articles, "图文内容列表不能为空");
        articles.forEach(news -> AssertUtils.notEmpty(news.getTitle(), "标题不能为空"));
        Map<String, Object> map = getMsgReqObj(target, "news");
        map.put("enable_id_trans", 1);
        Map<String, Object> news = new HashMap<>();
        news.put("articles", articles);
        map.put("news", news);
        return toResult(BasePush(null, ApiConfigCode.WORK_WX_SEND_MSG, null, map, null, WorkwechatSendResult.class, true));
    }

    /**
     * 推送素材图文消息（企业微信独有，正文以 HTML 渲染，出口前统一白名单净化）
     *
     * @param target   企业微信接收对象，必填
     * @param articles 素材图文消息列表，必填
     * @return 推送结果
     */
    public MsgPushResult pushMpNewsMsg(Target target, List<MpNews> articles) {
        AssertUtils.notEmpty(articles, "图文内容列表不能为空");
        articles.forEach(news -> AssertUtils.notEmpty(news.getTitle(), "标题不能为空"));
        Map<String, Object> map = getMsgReqObj(target, "mpnews");
        map.put("enable_id_trans", 1);
        Map<String, Object> news = new HashMap<>();
        news.put("articles", sanitizeMpNews(articles));
        map.put("mpnews", news);
        return toResult(BasePush(null, ApiConfigCode.WORK_WX_SEND_MSG, null, map, null, WorkwechatSendResult.class, true));
    }

    /**
     * 净化素材图文正文并返回新对象（不得改写调用方入参）
     *
     * @param articles 原始素材图文列表
     * @return 净化后的新对象列表
     */
    protected List<MpNews> sanitizeMpNews(List<MpNews> articles) {
        return articles.stream().map(article -> {
            MpNews sanitized = new MpNews();
            sanitized.setTitle(article.getTitle());
            sanitized.setThumb_media_id(article.getThumb_media_id());
            sanitized.setAuthor(article.getAuthor());
            sanitized.setContent_source_url(article.getContent_source_url());
            sanitized.setContent(contentSanitizer.sanitizeForChannel(OutputChannel.MP_NEWS, article.getContent()));
            sanitized.setDigest(article.getDigest());
            return sanitized;
        }).toList();
    }

    /**
     * 获取指定企业微信应用信息，名称为空时取默认应用
     *
     * @param appName 应用名称，可为空
     * @return 应用信息
     */
    protected SysWorkWechatAppInfoDTO getAppInfo(String appName) {
        var appInfo = appName == null ? workWeChatService.getDefault() : workWeChatService.getByName(appName);
        AssertUtils.notNull(appInfo, appName == null ? "未配置企业微信默认应用" : "未找到企业微信应用[" + appName + "]的信息");
        return appInfo;
    }

    /**
     * 获取默认应用的推送 token
     *
     * @return access_token
     */
    public String getToken() {
        return getToken((String) null);
    }

    /**
     * 获取指定应用的推送 token，过期时自动刷新
     *
     * @param appName 应用名称，可为空
     * @return access_token
     */
    public String getToken(String appName) {
        return getToken(getAppInfo(appName));
    }

    /**
     * 获取指定应用的推送 token（应用信息已就绪，避免重复查库）
     *
     * @param appInfo 应用信息
     * @return access_token
     */
    private String getToken(SysWorkWechatAppInfoDTO appInfo) {
        if (appInfo.getToken() == null) {
            return getNewToken(appInfo);
        }
        if (appInfo.getExpireTime() != null && appInfo.getExpireTime().isBefore(LocalDateTime.now())) {
            return getNewToken(appInfo);
        }
        return appInfo.getToken();
    }

    /**
     * 获取默认应用的新 token
     *
     * @return 新 access_token
     */
    protected String getNewToken() {
        return getNewToken((String) null);
    }

    /**
     * 获取指定应用的新 token
     *
     * @param appName 应用名称，可为空
     * @return 新 access_token
     */
    protected String getNewToken(String appName) {
        return getNewToken(getAppInfo(appName));
    }

    /**
     * 获取指定应用的新 token（应用信息已就绪，避免重复查库）
     *
     * @param appInfo 应用信息
     * @return 新 access_token
     */
    private String getNewToken(SysWorkWechatAppInfoDTO appInfo) {
        var tokenResult = HttpSupport.of(ApiConfigCode.GET_WORK_WX_TOKEN)
                .addQueryParam("corpid", appInfo.getCorpId())
                .addQueryParam("corpsecret", appInfo.getCorpSecret())
                .execute(TokenResult.class);
        AssertUtils.notNull(tokenResult, "获取企业微信token失败，返回结果转对象后为空");
        AssertUtils.notEmpty(tokenResult.getAccess_token(),
                "获取企业微信token失败，错误码：" + tokenResult.getErrcode() + "，错误信息：" + tokenResult.getErrmsg());
        appInfo.setToken(tokenResult.getAccess_token());
        appInfo.setExpireTime(LocalDateTime.now().plusSeconds(tokenResult.getExpires_in()));
        workWeChatService.update(appInfo);
        return tokenResult.getAccess_token();
    }

    /**
     * 获取企业微信单点登录用户信息，access_token过期时自动刷新重试一次
     *
     * @param code    企业微信网页授权返回的code
     * @param appName 企业微信应用名称（为空时取默认应用）
     * @return 企业微信用户信息结果（含UserId与错误码），请求失败时为null
     */
    @Override
    public SsoResult getSsoUserInfo(String code, String appName) {
        AssertUtils.notEmpty(code, "企业微信code不能为空");
        var apiCode = ApiConfigCode.GET_WORK_WX_USER_INFO;
        var result = HttpSupport.of(apiCode)
                .addQueryParam("access_token", getToken(appName))
                .addQueryParam("code", code)
                .execute(SsoResult.class);
        if (result != null && result.getErrcode() != null && result.getErrcode() == 42001) {//token过期
            result = HttpSupport.of(apiCode)
                    .addQueryParam("access_token", getNewToken(appName))
                    .addQueryParam("code", code)
                    .execute(SsoResult.class);
        }
        return result;
    }

    /**
     * 推送消息，token过期时会自动重推
     *
     * @param appName       应用名称
     * @param apiConfigCode 在外部接口中定义的code
     * @param queryParam    查询参数
     * @param jsonObj       请求体（json）
     * @param multipartForm 请求体（multipart/form-data）
     * @param clazz         返回对象的类型
     * @param throwsExp     是否抛出异常
     * @param <T>           返回对象类型
     * @return 返回结果（指定的类型）
     */
    protected <T extends BaseResult> T BasePush(String appName, String apiConfigCode, Map<String, String> queryParam,
                                                Object jsonObj, List<FormDataPart> multipartForm, Class<T> clazz, boolean throwsExp) {
        var sendLog = new SysWorkWechatSendLogEntity();
        sendLog.setApiConfigCode(apiConfigCode);
        sendLog.setCompId(currentCompId());
        fillSendLogRequest(sendLog, jsonObj);
        var start = System.currentTimeMillis();
        T result = null;
        try {
            var appInfo = getAppInfo(appName);
            sendLog.setAppId(appInfo.getId());
            sendLog.setAppName(appInfo.getName());
            var http = HttpSupport.of(apiConfigCode)
                    .addQueryParam("access_token", getToken(appInfo));
            if (queryParam != null) {
                queryParam.forEach(http::addQueryParam);
            }
            result = (jsonObj != null ? http.jsonBody(jsonObj) : http.multipartFormBody(multipartForm))
                    .execute(clazz);
            if (result != null && result.getErrcode() != null && result.getErrcode() == 42001) {//token过期
                http = HttpSupport.of(apiConfigCode)
                        .addQueryParam("access_token", getNewToken(appInfo));
                if (queryParam != null) {
                    queryParam.forEach(http::addQueryParam);
                }
                result = http.jsonBody(jsonObj)
                        .multipartFormBody(multipartForm)
                        .execute(clazz);
            }
            if (result != null) {
                sendLog.setErrcode(result.getErrcode());
                sendLog.setErrmsg(truncate(result.getErrmsg(), 1000));
                if (result instanceof WorkwechatSendResult sendResult) {
                    sendLog.setMsgId(sendResult.getMsgid());
                }
                sendLog.setResult(truncate(JsonUtils.serialize(result), 4000));
            }
            if (throwsExp) {
                AssertUtils.notNull(result, "推送消息失败，返回结果为空");
                AssertUtils.isTrue(result.getErrcode() == null || result.getErrcode() == 0,
                        "推送消息失败，错误码：" + result.getErrcode() + "，错误信息：" + result.getErrmsg());
            }
            return result;
        } catch (RuntimeException e) {
            if (sendLog.getResult() == null) {
                sendLog.setResult(truncate(e.getMessage() == null ? e.getClass().getName() : e.getMessage(), 4000));
            }
            throw e;
        } finally {
            sendLog.setSuccess(result != null && isSuccess(result.getErrcode()));
            sendLog.setCost(System.currentTimeMillis() - start);
            sendLogService.add(sendLog);
        }
    }

    /**
     * 从请求体提取审计字段：消息类型、接收成员/部门/标签、请求体原文
     *
     * @param sendLog 发送日志
     * @param jsonObj 请求体
     */
    private static void fillSendLogRequest(SysWorkWechatSendLogEntity sendLog, Object jsonObj) {
        if (jsonObj != null) {
            sendLog.setBody(truncate(JsonUtils.serialize(jsonObj), 4000));
        }
        if (jsonObj instanceof Map<?, ?> map) {
            sendLog.setMsgType(truncate(asText(map.get("msgtype")), 30));
            sendLog.setTouser(truncate(asText(map.get("touser")), 2000));
            sendLog.setToparty(truncate(asText(map.get("toparty")), 2000));
            sendLog.setTotag(truncate(asText(map.get("totag")), 2000));
        }
        if (sendLog.getMsgType() == null) {
            var code = sendLog.getApiConfigCode();
            if (ApiConfigCode.WORK_WX_RECALL_MSG.equals(code)) {
                sendLog.setMsgType("recall");
            } else if (ApiConfigCode.WORK_WX_UPLOAD_MEDIA.equals(code) || ApiConfigCode.WORK_WX_UPLOAD_IMAGE.equals(code)) {
                sendLog.setMsgType("upload");
            }
        }
    }

    /**
     * 当前登录上下文中的公司/租户ID（无上下文时为空，不阻断日志写入）
     *
     * @return 公司/租户ID
     */
    private static Long currentCompId() {
        try {
            return AuthSupport.getCompId();
        } catch (Throwable _) {
            return null;
        }
    }

    /**
     * 对象转字符串
     *
     * @param value 对象
     * @return 字符串
     */
    private static String asText(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 截断过长文本（日志正文限长）
     *
     * @param text 原文
     * @param max  最大长度
     * @return 截断后的文本
     */
    private static String truncate(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }

    /**
     * 组装企业微信应用消息请求体公共字段
     *
     * @param target  企业微信接收对象
     * @param msgType 消息类型
     * @return 请求体
     */
    protected Map<String, Object> getMsgReqObj(Target target, String msgType) {
        AssertUtils.notEmpty(msgType, "消息类型不能为空");
        checkTarget(target);
        Map<String, Object> map = new HashMap<>();
        putIfNotEmpty(map, "touser", target.touser());
        putIfNotEmpty(map, "toparty", target.toparty());
        putIfNotEmpty(map, "totag", target.totag());
        map.put("msgtype", msgType);
        map.put("agentid", getAppInfo(target.appName()).getAgentId());
        return map;
    }

    /**
     * 校验企业微信接收对象
     *
     * @param target 接收对象
     * @throws ArgumentException 接收对象为空或接收人员、部门、标签均为空
     */
    protected void checkTarget(Target target) {
        if (target == null) {
            throw new ArgumentException("消息接收对象不能为空");
        } else if (StringUtils.isEmpty(target.touser()) && StringUtils.isEmpty(target.toparty())
                && StringUtils.isEmpty(target.totag())) {
            throw new ArgumentException("消息接收人员、部门、标签不能均为空");
        }
    }

    /**
     * 通用接收者转企业微信接收对象（使用默认应用）
     *
     * @param target 通用接收者
     * @return 企业微信接收对象
     * @throws ArgumentException 接收者为空、无投递目标或全员与明细目标同时指定
     */
    protected Target toWxTarget(MsgTarget target) {
        return toWxTarget(target, null);
    }

    /**
     * 通用接收者转企业微信接收对象（指定应用）
     *
     * @param target  通用接收者
     * @param appName 应用名称，为空时使用默认应用
     * @return 企业微信接收对象
     * @throws ArgumentException 接收者为空、无投递目标或全员与明细目标同时指定
     */
    protected Target toWxTarget(MsgTarget target, String appName) {
        AssertUtils.notNull(target, "消息接收者不能为空");
        if (target.toAll()) {
            AssertUtils.isTrue(target.accounts().isEmpty() && target.departments().isEmpty() && target.tags().isEmpty(),
                    "发送给全部成员时不能同时指定接收账号、部门或标签");
            return new Target("@all", null, null, appName);
        }
        AssertUtils.isTrue(!target.isEmpty(), "接收账号、部门、标签不能均为空");
        return new Target(join(target.accounts()), join(target.departments()), join(target.tags()), appName);
    }

    /**
     * 企业微信接口返回结果转通用推送结果
     *
     * @param result 企业微信推送响应
     * @return 通用推送结果
     */
    protected MsgPushResult toResult(WorkwechatSendResult result) {
        if (result == null) {
            return MsgPushResult.fail(null, "推送消息失败，返回结果为空", null);
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        putIfNotEmpty(raw, "invaliduser", result.getInvaliduser());
        putIfNotEmpty(raw, "invalidparty", result.getInvalidparty());
        putIfNotEmpty(raw, "invalidtag", result.getInvalidtag());
        putIfNotEmpty(raw, "unlicenseduser", result.getUnlicenseduser());
        putIfNotEmpty(raw, "response_code", result.getResponse_code());
        if (isSuccess(result.getErrcode())) {
            return MsgPushResult.ok(result.getMsgid(), raw);
        }
        return MsgPushResult.fail(result.getErrcode(), result.getErrmsg(), raw);
    }

    /**
     * 企业微信接口返回结果转通用推送结果（无消息句柄）
     *
     * @param result 企业微信响应
     * @return 通用推送结果
     */
    protected MsgPushResult toResult(BaseResult result) {
        if (result == null) {
            return MsgPushResult.fail(null, "推送消息失败，返回结果为空", null);
        }
        if (isSuccess(result.getErrcode())) {
            return MsgPushResult.ok();
        }
        return MsgPushResult.fail(result.getErrcode(), result.getErrmsg(), null);
    }

    /**
     * 是否成功（errcode 为空或 0）
     *
     * @param errcode 企业微信错误码
     * @return true=成功
     */
    private static boolean isSuccess(Integer errcode) {
        return errcode == null || errcode == 0;
    }

    /**
     * 以 | 拼接多个标识，空列表返回 null（企业微信侧字段不传）
     *
     * @param values 标识列表
     * @return 拼接结果
     */
    private static String join(List<String> values) {
        return values == null || values.isEmpty() ? null : String.join("|", values);
    }

    /**
     * 非空值写入 map
     *
     * @param map   目标 map
     * @param key   键
     * @param value 值
     */
    private static void putIfNotEmpty(Map<String, Object> map, String key, String value) {
        if (StringUtils.isNotEmpty(value)) {
            map.put(key, value);
        }
    }
}
