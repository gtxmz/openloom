package com.openloom.common.utils;

import com.openloom.common.json.JsonMapperFactory;
import com.openloom.common.json.OpenloomTypeReference;
import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.JsonPaths;
import lombok.extern.slf4j.XSlf4j;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.JavaType;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Json工具类：内部 JSON 读写唯一门面。
 *
 * <p>实现基于 Jackson 3，方法签名不暴露任何 JSON 库类型；换库只需替换 {@link JsonMapperFactory}
 * 与 {@link com.openloom.common.jsonpath.JsonPaths}。</p>
 *
 */
@XSlf4j
public class JsonUtils {

    /**
     * 对象转Json字符串
     *
     * @param obj 对象
     * @return json字符串
     */
    @NonNull
    public static String serialize(@Nullable Object obj) {
        return JsonMapperFactory.mapper().writeValueAsString(obj);
    }

    /**
     * 对象转Json字符串
     *
     * @param obj          对象
     * @param prettyFormat 是否漂亮格式化
     * @return json字符串
     */
    @NonNull
    public static String serialize(@Nullable Object obj, boolean prettyFormat) {
        if (prettyFormat) {
            return JsonMapperFactory.prettyMapper().writeValueAsString(obj);
        }
        return serialize(obj);
    }

    /**
     * 对外协议序列化：Long 输出字符串（避免前端精度丢失），其余同内部默认。
     *
     * @param obj 对象
     * @return json字符串
     */
    @NonNull
    public static String serializeApi(@Nullable Object obj) {
        return JsonMapperFactory.apiMapper().writeValueAsString(obj);
    }

    /**
     * 限长序列化：流式写出并限制 UTF-8 字节数，写满上限即中止，避免先生成完整 JSON 再截断而同时持有两份副本。
     *
     * <p>字节上限取 {@code maxChars}：UTF-8 下字符数不会超过字节数，故返回文本长度必然不超过 {@code maxChars}。
     * 超限时返回已写出的前缀（尾部回退到合法 UTF-8 字符边界）并标记截断；序列化本身失败时照常抛出。</p>
     *
     * @param obj      待序列化对象（null 序列化为 null）
     * @param maxChars 字符数上限（同时作为字节数上限）
     * @return 限长序列化结果
     */
    @NonNull
    public static LimitedJson serializeLimited(@Nullable Object obj, int maxChars) {
        var out = new LimitedOutputStream(Math.max(maxChars, 1));
        try {
            JsonMapperFactory.mapper().writeValue(out, obj);
            return new LimitedJson(out.text(), false);
        } catch (RuntimeException e) {
            //仅溢出属于预期中止，其余序列化异常照常上抛
            if (!out.overflow()) {
                throw e;
            }
            return new LimitedJson(out.prefix(), true);
        }
    }

    /**
     * 限长序列化结果
     *
     * @param text      序列化文本（未超限为完整 JSON；超限为已写出的前缀）
     * @param truncated 是否因超过长度上限被中止截断
     */
    public record LimitedJson(String text, boolean truncated) {
    }

    /**
     * 限长输出流：写满上限后再写入即标记溢出并抛出，迫使序列化中止
     */
    private static final class LimitedOutputStream extends OutputStream {
        /**
         * 已写出的字节
         */
        private final ByteArrayOutputStream buffer;
        /**
         * 字节上限
         */
        private final int limit;
        /**
         * 是否已因超限中止
         */
        private boolean overflow;

        private LimitedOutputStream(int limit) {
            this.limit = limit;
            this.buffer = new ByteArrayOutputStream(Math.min(limit, 64 * 1024));
        }

        @Override
        public void write(int b) throws IOException {
            if (buffer.size() >= limit) {
                overflow = true;
                throw new IOException("JSON 输出超过长度上限");
            }
            buffer.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            var room = limit - buffer.size();
            if (len > room) {
                if (room > 0) {
                    buffer.write(b, off, room);
                }
                overflow = true;
                throw new IOException("JSON 输出超过长度上限");
            }
            buffer.write(b, off, len);
        }

        private boolean overflow() {
            return overflow;
        }

        private String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }

        /**
         * 已写出前缀：尾部回退到合法 UTF-8 字符边界，避免解码出半个字符
         *
         * @return 前缀文本
         */
        private String prefix() {
            var bytes = buffer.toByteArray();
            var end = bytes.length;
            var start = end;
            //跳过多字节字符的续字节，定位最后一个字符的首字节
            while (start > 0 && (bytes[start - 1] & 0xC0) == 0x80) {
                start--;
            }
            if (start > 0) {
                var lead = bytes[start - 1] & 0xFF;
                var need = lead < 0x80 ? 1 : (lead >> 5) == 0x6 ? 2 : (lead >> 4) == 0xE ? 3 : (lead >> 3) == 0x1E ? 4 : 1;
                if (start - 1 + need > end) {
                    //末字符被截断，整字符丢弃
                    end = start - 1;
                }
            }
            return new String(bytes, 0, end, StandardCharsets.UTF_8);
        }
    }

    /**
     * Json字符串转对象
     *
     * @param json json字符串
     * @return 转换后生成的对象（Map/List/标量）
     */
    @SuppressWarnings("unchecked")
    @Nullable
    @Contract(value = "null->null", pure = true)
    public static <T> T deserialize(@Nullable String json) {
        if (StringUtils.isEmpty(json)) {
            return null;
        }
        return (T) JsonMapperFactory.mapper().readValue(json, Object.class);
    }

    /**
     * Json字符串转对象
     *
     * @param json json字符串
     * @param type 对象的类型
     * @return 转换后生成的对象
     */
    @SuppressWarnings("unchecked")
    @Nullable
    @Contract(value = "null,_->null", pure = true)
    public static <T> T deserialize(@Nullable String json, @NonNull Type type) {
        try {
            if (StringUtils.isEmpty(json)) {
                return null;
            }
            // 枚举类型对应的name如果不以单引号或双引号包裹则不能直接通过Json库转换，因为不是标准的Json格式字符串，直接通过Enum.valueOf进行转换
            if (type instanceof Class && ((Class<?>) type).isEnum() && !json.startsWith("\"") && !json.startsWith("'")) {
                return (T) EnumTools.valueOfIgnoreCase((Class<? extends Enum>) type, json);
            } else if (type instanceof Class && String.class.equals(type)) {// 字符串类型直接返回
                return (T) json;
            } else {
                JavaType javaType = JsonMapperFactory.mapper().constructType(type);
                return JsonMapperFactory.mapper().readValue(json, javaType);
            }
        } catch (Exception ex) {
            log.error("json:{}", json);
            log.error("type:{}", type);
            throw ex;
        }
    }

    /**
     * Json字符串转对象
     *
     * @param json    json字符串
     * @param typeRef 对象的类型引用
     * @return 转换后生成的对象
     */
    @Nullable
    @Contract(value = "null,_->null", pure = true)
    public static <T> T deserialize(@Nullable String json, @NonNull TypeReference<T> typeRef) {
        try {
            if (StringUtils.isEmpty(json)) {
                return null;
            }
            return JsonMapperFactory.mapper().readValue(json, typeRef);
        } catch (Exception ex) {
            log.error("json:{}", json);
            log.error("type:{}", typeRef.getType());
            throw ex;
        }
    }

    /**
     * Json字符串还原为字符串（剥离 JSON 字符串字面量的引号与转义）
     *
     * @param json json字符串
     * @return 字符串
     */
    @Nullable
    @Contract(value = "null->null", pure = true)
    public static String jsonToString(@Nullable String json) {
        if (StringUtils.isEmpty(json)) {
            return null;
        }
        return JsonMapperFactory.mapper().readValue(json, String.class);
    }

    /**
     * 构造列表类型引用
     *
     * @param clazz 列表元素类型
     * @param <T>   元素类型
     * @return 类型引用
     */
    @NonNull
    public static <T> TypeReference<List<T>> listType(@NonNull Class<T> clazz) {
        JavaType javaType = JsonMapperFactory.mapper().getTypeFactory().constructCollectionType(List.class, clazz);
        return new OpenloomTypeReference<>(javaType);
    }

    /**
     * 是否有效的json字符串
     *
     * @param json json字符串
     * @return 是否有效
     */
    @Contract(value = "null->false", pure = true)
    public static boolean isEffective(@Nullable String json) {
        if (StringUtils.isEmpty(json)) {
            return false;
        }
        try {
            JsonNode node = JsonMapperFactory.mapper().readTree(json);
            return node != null && !node.isString();
        } catch (Throwable ignore) {
            return false;
        }
    }

    /**
     * 根据jsonPath获取json字符串中的内容（转成json字符串）
     *
     * @param json     json字符串
     * @param jsonPath jsonPath表达式
     * @return jsonPath对应的内容（字符串格式）；路径不存在或命中 null 值时返回 null
     */
    @Nullable
    public static String selectStr(@Nullable String json, @NonNull String jsonPath) {
        JsonNode node = selectNode(json, jsonPath);
        if (node == null) {
            return null;
        }
        return JsonNodes.toJson(node);
    }

    /**
     * 根据jsonPath获取json字符串中的内容（转成对象）
     *
     * @param json     json字符串
     * @param jsonPath jsonPath表达式
     * @return jsonPath对应的内容（Map/List/标量）
     */
    @SuppressWarnings("unchecked")
    @Nullable
    public static <T> T selectObj(@Nullable String json, @NonNull String jsonPath) {
        JsonNode node = selectNode(json, jsonPath);
        if (node == null) {
            return null;
        }
        return (T) JsonMapperFactory.mapper().treeToValue(node, Object.class);
    }

    /**
     * 根据jsonPath获取json字符串中的内容（转成指定格式的对象）
     *
     * @param json     json字符串
     * @param jsonPath jsonPath表达式
     * @param clazz    目标对象类型
     * @return jsonPath对应的内容（指定的对象格式）
     */
    @Nullable
    public static <T> T selectObj(@Nullable String json, @NonNull String jsonPath, @NonNull Class<T> clazz) {
        JsonNode node = selectNode(json, jsonPath);
        if (node == null) {
            return null;
        }
        return JsonMapperFactory.mapper().treeToValue(node, clazz);
    }

    /**
     * 根据jsonPath获取json字符串中的内容（转成指定格式的List对象）
     *
     * @param json     json字符串
     * @param jsonPath jsonPath表达式
     * @param clazz    List中的对象类型
     * @return jsonPath对应的内容（指定格式的List对象）
     */
    @Nullable
    public static <T> List<T> selectObjList(@Nullable String json, @NonNull String jsonPath, @NonNull Class<T> clazz) {
        JsonNode node = selectNode(json, jsonPath);
        if (node == null) {
            return null;
        }
        JavaType javaType = JsonMapperFactory.mapper().getTypeFactory().constructCollectionType(List.class, clazz);
        return JsonMapperFactory.mapper().readValue(JsonMapperFactory.mapper().treeAsTokens(node), javaType);
    }

    @Nullable
    private static JsonNode selectNode(@Nullable String json, @NonNull String jsonPath) {
        JsonNode node = JsonPaths.select(json, jsonPath);
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        return node;
    }
}