package com.openloom.common.domain.ai;

import lombok.Data;

@Data
public class ImageMessage {
    public static class ImageUrl {
        /**
         * 在线图片则直接是图片URL，本地文件需编码成Base64
         * 格式：data:image/png;base64,XXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXX
         */
        public String url;
    }
    private final String type = "image_url";
    private ImageUrl image_url;
}
