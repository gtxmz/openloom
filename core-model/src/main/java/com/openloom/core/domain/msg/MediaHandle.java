package com.openloom.core.domain.msg;

/**
 * 素材句柄。
 * <p>由各厂商上传接口返回，用于后续媒体消息推送；携带厂商标识，防止把一家平台的素材句柄
 * 传给另一家平台使用。</p>
 *
 * @param provider 素材所属厂商标识（与推送实现声明的标识一致）
 * @param type     素材类型
 * @param mediaId  平台素材标识（企微 media_id、飞书 image_key/file_key 等）
 */
public record MediaHandle(String provider, MediaType type, String mediaId) {
}
