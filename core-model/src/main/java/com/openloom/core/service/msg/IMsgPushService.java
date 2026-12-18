package com.openloom.core.service.msg;

import com.openloom.core.domain.msg.MediaHandle;
import com.openloom.core.domain.msg.MediaType;
import com.openloom.core.domain.msg.MsgPushResult;
import com.openloom.core.domain.msg.MsgTarget;
import com.openloom.core.domain.msg.MsgType;
import com.openloom.core.domain.msg.PushCapability;

import java.io.File;
import java.util.Set;

/**
 * 消息推送服务（厂商无关）。
 * <p>系统产生的消息使用该接口的实现推送，使用实现对应的默认应用。每类厂商一个实现，
 * 由 {@link MsgPushServiceManager} 按厂商标识路由。</p>
 * <p>接口只覆盖多厂商公共能力：文本、媒体、基础卡片、撤回。企业微信独有的图文（news）、
 * 素材图文（mpnews）与永久图片素材由 WorkWechatPushService 的专有方法提供。</p>
 */
public interface IMsgPushService {
    /**
     * 本实现对应的厂商标识。
     * <p>标识由实现自行定义（建议小写英文与下划线，如 {@code work_wechat}），配置项
     * {@code open-loom.msg.default-provider} 使用同一标识。新增厂商只需新增实现并声明标识，
     * 无需改动框架代码。</p>
     *
     * @return 厂商标识
     */
    String provider();

    /**
     * 本实现支持的能力集合
     *
     * @return 能力集合
     */
    Set<PushCapability> capabilities();

    /**
     * 是否支持指定能力
     *
     * @param capability 能力
     * @return true=支持
     */
    default boolean supports(PushCapability capability) {
        return capabilities().contains(capability);
    }

    /**
     * 推送文本类消息
     *
     * @param target  接收者，必填
     * @param type    消息类型（文本或 Markdown），必填
     * @param content 消息内容，必填
     * @return 推送结果
     */
    MsgPushResult pushTextMsg(MsgTarget target, MsgType type, String content);

    /**
     * 上传临时素材
     *
     * @param file 文件，必填
     * @param type 素材类型，必填
     * @return 素材句柄
     */
    MediaHandle uploadMedia(File file, MediaType type);

    /**
     * 推送媒体消息
     *
     * @param target 接收者，必填
     * @param media  由本厂商上传接口返回的素材句柄，必填
     * @return 推送结果
     */
    MsgPushResult pushMediaMsg(MsgTarget target, MediaHandle media);

    /**
     * 推送基础卡片消息
     *
     * @param target      接收者，必填
     * @param title       标题，必填
     * @param description 描述，必填
     * @param url         跳转链接，必填
     * @param btnText     按钮文字，非必填
     * @return 推送结果
     */
    MsgPushResult pushCardMsg(MsgTarget target, String title, String description, String url, String btnText);

    /**
     * 撤回消息
     *
     * @param messageId 推送结果中的消息句柄，必填
     * @return 撤回结果
     */
    MsgPushResult recallMsg(String messageId);
}
