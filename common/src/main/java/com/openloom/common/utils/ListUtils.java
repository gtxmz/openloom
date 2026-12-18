package com.openloom.common.utils;


import com.openloom.common.exception.ArgumentException;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public class ListUtils {
    /**
     * 将list分割成多个数组组成的二维数组
     */
    @NonNull
    public static <T> List<List<T>> splitList(@Nullable List<T> list, int limit) {
        if (limit <= 0) {
            throw new ArgumentException("limit必须大于0");
        }
        List<List<T>> lists = new ArrayList<>();
        if (list == null || list.isEmpty()) {
            return lists;
        }
        int total = list.size();
        int remain = total % limit;    // 确认是否有余数
        int times = total / limit;        // 要分裂的次数
        int count = remain == 0 ? times : times + 1;    // 如果有余数，则多分裂一次
        for (int i = 0; i < count; i++) {
            List<T> appList = list.stream().skip((long) i * limit).limit(limit).toList();
            lists.add(appList);
        }
        return lists;
    }

    @Contract(value = "null->true", pure = true)
    public static boolean isEmpty(@Nullable Iterable<?> iterable) {
        return iterable == null || !iterable.iterator().hasNext();
    }

    @Contract(value = "null->false", pure = true)
    public static boolean isNotEmpty(@Nullable Iterable<?> iterable) {
        return !isEmpty(iterable);
    }

    @Contract(value = "null->true", pure = true)
    public static boolean isEmpty(@Nullable Object[] objects) {
        return objects == null || objects.length == 0;
    }

    @Contract(value = "null->false", pure = true)
    public static boolean isNotEmpty(@Nullable Object[] objects) {
        return !isEmpty(objects);
    }
}
