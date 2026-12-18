package com.openloom.core.service;

import com.openloom.common.exception.NotAllowedException;
import org.jspecify.annotations.NonNull;

import java.io.File;

/**
 * 通过继承File并重写删除文件的相关方法避免文件被删除（无法完全避免，尽量减少误删除）
 */
public class ReadOnlyFile extends File {
    public ReadOnlyFile(@NonNull String pathname) {
        super(pathname);
    }
    @Override
    public boolean delete() {
        throw new NotAllowedException("当前文件不允许删除");
    }
    @Override
    public void deleteOnExit() {
        throw new NotAllowedException("当前文件不允许删除");
    }
    @Override
    public boolean renameTo(File dest) {
        throw new NotAllowedException("当前文件不允许重命名");
    }
}
