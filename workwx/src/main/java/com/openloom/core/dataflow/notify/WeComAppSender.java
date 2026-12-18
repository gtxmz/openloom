package com.openloom.core.dataflow.notify;

import com.openloom.common.utils.AssertUtils;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.domain.msg.MsgPushResult;
import com.openloom.core.domain.msg.MsgTarget;
import com.openloom.core.domain.msg.MsgType;
import com.openloom.core.domain.msg.workwechat.appinfo.SysWorkWechatAppInfoDTO;
import com.openloom.core.service.impl.msg.WorkWeChatPushService;
import com.openloom.core.service.msg.IMsgPushService;
import com.openloom.core.service.msg.IWorkWeChatAppService;
import com.openloom.core.service.msg.MsgPushServiceManager;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.List;

/**
 * 企业微信应用渠道：复用平台消息推送能力（{@link IMsgPushService}，厂商 work_wechat），
 * 可选择具体应用（{@code sys_workwx_appinfo} 中的应用名称），接收账号按企业微信 userId 解释。
 *
 * @since 0.0.1
 */
@Component
public class WeComAppSender implements NotifyChannelSender {
    /**
     * 类型编码
     */
    public static final String TYPE_CODE = "WORK_WECHAT_APP";
    /**
     * 消息推送路由
     */
    @Inject
    private MsgPushServiceManager pushServiceManager;
    /**
     * 企业微信应用配置服务（提供下拉候选）
     */
    @Inject
    private IWorkWeChatAppService appService;

    @Override
    public String typeCode() {
        return TYPE_CODE;
    }

    @Override
    public String displayName() {
        return "企业微信应用";
    }

    @Override
    public List<PropertyField> paramSchema() {
        List<PropertyField.PropertyOption> appOptions = new ArrayList<>();
        appOptions.add(new PropertyField.PropertyOption("", "默认应用（留空）"));
        for (SysWorkWechatAppInfoDTO app : appService.getList()) {
            appOptions.add(new PropertyField.PropertyOption(app.getName(), app.getName()));
        }
        return List.of(
                new PropertyField("appName", "企业微信应用", "select", false, appOptions, "", "默认应用（留空）",
                        "下拉选项来自「系统管理 → 企业微信应用」中已配置的应用，留空使用默认应用"
                                + "；接收账号按企业微信通讯录账号（userId）解释"),
                PropertyField.select("msgType", "消息类型", List.of(
                        new PropertyField.PropertyOption("TEXT", "文本"),
                        new PropertyField.PropertyOption("MARKDOWN", "Markdown")
                ), "TEXT")
        );
    }

    @Override
    public void send(NotifySendContext ctx) {
        AssertUtils.isTrue(!ctx.accounts().isEmpty(), "未解析到有效接收人");
        IMsgPushService service = pushServiceManager.get(WorkWeChatPushService.PROVIDER);
        AssertUtils.isTrue(service instanceof WorkWeChatPushService,
                "企业微信应用渠道需要 work_wechat 推送实现，当前为：" + service.getClass().getName());
        MsgType msgType = ctx.resolveMsgType();
        MsgPushResult result = ((WorkWeChatPushService) service).pushTextMsg(ctx.str("appName"),
                MsgTarget.users(ctx.accounts()), msgType, ctx.body());
        AssertUtils.isTrue(result.success(), "企业微信应用推送失败：" + result.errorMessage());
    }
}
