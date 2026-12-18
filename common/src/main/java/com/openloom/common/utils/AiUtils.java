package com.openloom.common.utils;

import cn.hutool.core.io.FileUtil;
import com.openloom.common.domain.ai.*;
import com.openloom.common.exception.ArgumentException;
import lombok.Getter;
import org.jspecify.annotations.NonNull;
import org.noear.solon.core.handle.UploadedFile;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class AiUtils {
    @Getter
    private static final Set<String> imageExtensions = Set.of("bmp", "jpg", "jpeg", "png", "ico", "webp", "apng");
    @Getter
    private static final Set<String> videoExtensions = Set.of("mp4", "avi", "mkv", "mov", "flv", "wmv");
    /**
     * 扩展名→标准MIME子类型的映射（其余扩展名按ext处理，如image/png、video/mp4）
     */
    private static final Map<String, String> MIME_SPECIAL_MAP = Map.of(
            "jpg", "jpeg",
            "ico", "x-icon",
            "avi", "x-msvideo",
            "mkv", "x-matroska",
            "wmv", "x-ms-wmv"
    );

    /**
     * 拼接data URL的MIME类型部分（如image/jpeg、video/x-matroska）
     *
     * @param type 媒体大类（image或video）
     * @param ext  文件扩展名（小写）
     * @return 完整的MIME类型
     */
    @NonNull
    private static String mimeType(@NonNull String type, @NonNull String ext) {
        return type + "/" + MIME_SPECIAL_MAP.getOrDefault(ext, ext);
    }

    /**
     * 创建图片理解请求的内容（不包含多轮对话）
     *
     * @param files  前端上传的文件
     * @param prompt 提示词
     * @param model  模型名称
     * @return 请求内容
     * @throws IOException 读取文件时的IO异常
     */
    @NonNull
    public static ModelRequest buildImageRequest(@NonNull UploadedFile[] files, @NonNull String prompt,
                                                 @NonNull String model) throws IOException {
        return buildImageRequest(files, prompt, model, false);
    }

    /**
     * 创建图片理解请求的内容（不包含多轮对话）
     *
     * @param files  前端上传的文件
     * @param prompt 提示词
     * @param model  模型名称
     * @param stream 是否流式请求
     * @return 请求内容
     * @throws IOException 读取文件时的IO异常
     */
    @NonNull
    public static ModelRequest buildImageRequest(@NonNull UploadedFile[] files, @NonNull String prompt,
                                                 @NonNull String model, boolean stream) throws IOException {
        return buildImageRequest(toBytesExtensionList(files), prompt, model, stream);
    }

    /**
     * 创建图片理解请求的内容（不包含多轮对话）
     *
     * @param files  本地文件列表
     * @param prompt 提示词
     * @param model  模型名称
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildImageRequest(@NonNull File[] files,
                                                 @NonNull String prompt, @NonNull String model) {
        return buildImageRequest(files, prompt, model, false);
    }

    /**
     * 创建图片理解请求的内容（不包含多轮对话）
     *
     * @param files  本地文件列表
     * @param prompt 提示词
     * @param model  模型名称
     * @param stream 是否流式请求
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildImageRequest(@NonNull File[] files, @NonNull String prompt,
                                                 @NonNull String model, boolean stream) {
        return buildImageRequest(toBytesExtensionList(files), prompt, model, stream);
    }

    /**
     * 创建图片理解请求的内容（不包含多轮对话）
     *
     * @param files  bytes及对应扩展名组成的数组
     * @param prompt 提示词
     * @param model  模型名称
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildImageRequest(@NonNull List<BytesExtension> files,
                                                 @NonNull String prompt, @NonNull String model) {
        return buildImageRequest(files, prompt, model, false);
    }

    /**
     * 创建图片理解请求的内容（不包含多轮对话）
     *
     * @param files  bytes及对应扩展名组成的数组
     * @param prompt 提示词
     * @param model  模型名称
     * @param stream 是否流式请求
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildImageRequest(@NonNull List<BytesExtension> files, @NonNull String prompt,
                                                 @NonNull String model, boolean stream) {
        AssertUtils.notEmpty(files, "图片不能为空");
        AssertUtils.notEmpty(prompt, "提示词不能为空");
        AssertUtils.notEmpty(model, "模型名称不能为空");
        ModelRequest request = new ModelRequest();
        request.setModel(model);
        request.setStream(stream);
        List<Message> messages = new ArrayList<>();
        request.setMessages(messages);
        Message message = new Message();
        messages.add(message);
        message.setRole("user");
        TextMessage promptMsg = new TextMessage();
        promptMsg.setText(prompt);
        List<Object> contentMsgList = new ArrayList<>();
        for (var file : files) {
            AssertUtils.notEmpty(file.getExtension(), "文件扩展名不能为空");
            AssertUtils.isTrue(imageExtensions.contains(file.getExtension().toLowerCase()),
                    "图片格式不支持扩展名[" + file.getExtension() + "]");
            ImageMessage msg = new ImageMessage();
            var imageUrl = new ImageMessage.ImageUrl();
            imageUrl.url = "data:" + mimeType("image", file.getExtension().toLowerCase())
                    + ";base64," + Base64.getEncoder().encodeToString(file.getBytes());
            if (imageUrl.url.length() > 10 * 1024 * 1024) {
                throw new ArgumentException("文件过大");
            }
            msg.setImage_url(imageUrl);
            contentMsgList.add(msg);
        }
        contentMsgList.add(promptMsg);
        message.setContent(contentMsgList);
        return request;
    }

    /**
     * 创建文本理解请求的内容（可包含多轮对话）
     *
     * @param prompt   提示词
     * @param model    模型名称
     * @param messages 之前的对话消息
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildTextRequest(@NonNull String prompt, @NonNull String model, Message... messages) {
        return buildTextRequest(prompt, model, false, messages);
    }

    /**
     * 创建文本理解请求的内容（可包含多轮对话）
     *
     * @param prompt   提示词
     * @param model    模型名称
     * @param stream   是否流式请求
     * @param messages 之前的对话消息
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildTextRequest(@NonNull String prompt, @NonNull String model,
                                                boolean stream, Message... messages) {
        AssertUtils.notEmpty(prompt, "提示词不能为空");
        AssertUtils.notEmpty(model, "模型名称不能为空");
        ModelRequest request = new ModelRequest();
        request.setModel(model);
        request.setStream(stream);
        request.setMessages(new ArrayList<>());
        if (messages != null) {
            for (var msg : messages) {
                request.getMessages().add(msg);
            }
        }
        var msg = new Message();
        msg.setRole("user");
        msg.setContent(prompt);
        request.getMessages().add(msg);
        return request;
    }

    /**
     * 创建视频理解请求的内容（不包含多轮对话），可以是视频也可以是图片列表
     * 如果包含图片，则所有图片会被合并成图片列表放在附件的最后
     *
     * @param files  前端上传的文件
     * @param prompt 提示词
     * @param model  模型名称
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildVideoRequest(@NonNull UploadedFile[] files, @NonNull String prompt,
                                                 @NonNull String model) throws IOException {
        return buildVideoRequest(files, prompt, model, false);
    }

    /**
     * 创建视频理解请求的内容（不包含多轮对话），可以是视频也可以是图片列表
     * 如果包含图片，则所有图片会被合并成图片列表放在附件的最后
     *
     * @param files  前端上传的文件
     * @param prompt 提示词
     * @param model  模型名称
     * @param stream 是否流式请求
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildVideoRequest(@NonNull UploadedFile[] files, @NonNull String prompt,
                                                 @NonNull String model, boolean stream) throws IOException {
        return buildVideoRequest(toBytesExtensionList(files), prompt, model, stream);
    }

    /**
     * 创建视频理解请求的内容（不包含多轮对话），可以是视频也可以是图片列表
     * 如果包含图片，则所有图片会被合并成图片列表放在附件的最后
     *
     * @param files  本地文件列表
     * @param prompt 提示词
     * @param model  模型名称
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildVideoRequest(@NonNull File[] files, @NonNull String prompt, @NonNull String model) {
        return buildVideoRequest(files, prompt, model, false);
    }

    /**
     * 创建视频理解请求的内容（不包含多轮对话），可以是视频也可以是图片列表
     * 如果包含图片，则所有图片会被合并成图片列表放在附件的最后
     *
     * @param files  本地文件列表
     * @param prompt 提示词
     * @param model  模型名称
     * @param stream 是否流式请求
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildVideoRequest(@NonNull File[] files, @NonNull String prompt,
                                                 @NonNull String model, boolean stream) {
        return buildVideoRequest(toBytesExtensionList(files), prompt, model, stream);
    }

    /**
     * 创建视频理解请求的内容（不包含多轮对话），可以是视频也可以是图片列表
     * 如果包含图片，则所有图片会被合并成图片列表放在附件的最后
     *
     * @param files  视频（或图片）文件内容列表（包含后缀名）
     * @param prompt 提示词
     * @param model  模型名称
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildVideoRequest(@NonNull List<BytesExtension> files,
                                                 @NonNull String prompt, @NonNull String model) {
        return buildVideoRequest(files, prompt, model, false);
    }

    /**
     * 创建视频理解请求的内容（不包含多轮对话），可以是视频也可以是图片列表
     * 如果包含图片，则所有图片会被合并成图片列表放在附件的最后
     *
     * @param files  视频（或图片）文件内容列表（包含后缀名）
     * @param prompt 提示词
     * @param model  模型名称
     * @param stream 是否流式请求
     * @return 请求内容
     */
    @NonNull
    public static ModelRequest buildVideoRequest(@NonNull List<BytesExtension> files, @NonNull String prompt,
                                                 @NonNull String model, boolean stream) {
        AssertUtils.notEmpty(files, "视频不能为空");
        AssertUtils.notEmpty(prompt, "提示词不能为空");
        AssertUtils.notEmpty(model, "模型名称不能为空");
        ModelRequest request = new ModelRequest();
        request.setModel(model);
        request.setStream(stream);
        List<Message> messages = new ArrayList<>();
        request.setMessages(messages);
        Message message = new Message();
        messages.add(message);
        message.setRole("user");
        TextMessage promptMsg = new TextMessage();
        promptMsg.setText(prompt);
        List<Object> contentMsgList = new ArrayList<>();
        var imageListMsg = new ImageListMessage();
        imageListMsg.setVideo(new ArrayList<>());
        for (var file : files) {
            AssertUtils.notEmpty(file.getExtension(), "文件扩展名不能为空");
            var ext = file.getExtension().toLowerCase();
            //视频文件
            if (videoExtensions.contains(ext)) {
                var msg = new VideoMessage();
                var videoUrl = new VideoMessage.VideoUrl();
                videoUrl.url = "data:" + mimeType("video", ext) + ";base64," + Base64.getEncoder().encodeToString(file.getBytes());
                if (videoUrl.url.length() > 10 * 1024 * 1024) {
                    throw new ArgumentException("文件过大");
                }
                msg.setVideo_url(videoUrl);
                contentMsgList.add(msg);
            } else if (imageExtensions.contains(ext)) {//图片列表
                imageListMsg.getVideo().add("data:" + mimeType("image", ext) + ";base64,"
                        + Base64.getEncoder().encodeToString(file.getBytes()));
            } else {
                throw new ArgumentException("不支持的文件格式[" + file.getExtension() + "]");
            }
        }
        if (!imageListMsg.getVideo().isEmpty()) {
            contentMsgList.add(imageListMsg);
        }
        contentMsgList.add(promptMsg);
        message.setContent(contentMsgList);
        return request;
    }

    /**
     * 将File[]转换为List<BytesExtension>
     */
    @NonNull
    private static List<BytesExtension> toBytesExtensionList(@NonNull File[] files) {
        var list = new ArrayList<BytesExtension>();
        for (var file : files) {
            var bytesExtension = new BytesExtension();
            bytesExtension.setBytes(FileUtil.readBytes(file));
            bytesExtension.setExtension(FileUtil.extName(file));
            list.add(bytesExtension);
        }
        return list;
    }

    /**
     * 将UploadedFile[]转换为List<BytesExtension>
     */
    @NonNull
    private static List<BytesExtension> toBytesExtensionList(@NonNull UploadedFile[] files) throws IOException {
        var list = new ArrayList<BytesExtension>();
        for (var file : files) {
            var bytesExtension = new BytesExtension();
            bytesExtension.setBytes(file.getContentAsBytes());
            bytesExtension.setExtension(file.getExtension());
            list.add(bytesExtension);
        }
        return list;
    }
}
