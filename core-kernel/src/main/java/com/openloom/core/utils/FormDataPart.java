package com.openloom.core.utils;

import okhttp3.MediaType;

import java.io.File;

/**
 * 通过HttpUtils发起multipart/form-data（多媒体表单数据）类型的请求时需要用到这个类
 */
public record FormDataPart(
        //表单字段名，必填
        String name,
        //表单字段值，必填，如果是文件，此处为文件名
        String value,
        //文件，可为空
        File file,
        //文件类型，可为空，为空时默认为application/octet-stream
        MediaType type) {
}
