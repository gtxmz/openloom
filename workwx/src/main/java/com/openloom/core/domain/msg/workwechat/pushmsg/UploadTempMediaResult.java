package com.openloom.core.domain.msg.workwechat.pushmsg;

import com.openloom.core.domain.msg.workwechat.BaseResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 文件上传接口返回的内容
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class UploadTempMediaResult extends BaseResult {
    //媒体文件类型，分别有图片（image）、语音（voice）、视频（video），普通文件(file)
    private String type;
    //媒体文件上传后获取的唯一标识，3天内有效，若上传的永久图片，则无此字段，仅有url
    private String media_id;
    //媒体文件上传时间戳
    private String created_at;
}
