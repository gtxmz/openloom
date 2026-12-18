package com.openloom.core.utils;

public class FileUtils {
    private static final ThreadLocal<Boolean> doNotDelTempFile = new ThreadLocal<>();

    /**
     * 获取是否不删除临时文件
     *
     * @return 是或否
     */
    public static boolean isDoNotDelTempFile() {
        return doNotDelTempFile.get() != null && doNotDelTempFile.get();
    }

    /**
     * 设定不删除临时文件，主要用于异步处理上传文件的情况，默认在Controller中的action执行结束后会删除临时文件，此时若异步处理会发现文件不存在
     * 设定不删除临时文件则需要自行删除，否则临时目录文件夹会持续增长
     */
    public static void setDoNotDelTempFile() {
        doNotDelTempFile.set(true);
    }

    /**
     * 重置ThreadLocal
     */
    public static void resetDoNotDelTempFile() {
        doNotDelTempFile.remove();
    }
}
