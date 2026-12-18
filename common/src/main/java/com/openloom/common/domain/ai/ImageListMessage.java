package com.openloom.common.domain.ai;

import lombok.Data;

import java.util.List;

@Data
public class ImageListMessage {
    /**
     * 图像列表是当成视频类型来处理的，视频本质就是图像列表
     */
    private final String type = "video";
    /**
     * 图像列表，可以是Url也可以是Base64
     * Base64格式：data:image/jpeg;base64,xxxxxxxxxxxxxxxxxx
     */
    private List<String> video;
}
