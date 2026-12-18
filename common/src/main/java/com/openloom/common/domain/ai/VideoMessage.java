package com.openloom.common.domain.ai;

import lombok.Data;

@Data
public class VideoMessage {
    public static class VideoUrl {
        /**
         * 视频地址，如果是本地文件，则需要编码成Base64
         * 格式：data:video/mp4;base64,xxxxxxxxxxxxxxxxxxxxxxxxxxx
         */
        public String url;
    }
    private final String type = "video_url";
    private VideoUrl video_url;
}
