package com.openloom.core.script.analysis;

import org.noear.liquor.CustomJavaFileObject;
import org.noear.liquor.PackageInternalsFinder;

import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 分析用类路径文件管理器：复用 liquor 已在 fat jar 下验证可用的 {@link PackageInternalsFinder}
 * 按包枚举类文件，并与标准文件管理器（JDK 平台类）合并结果。
 */
public class AnalysisFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {
    /**
     * 按包枚举类文件的查找器
     */
    private final PackageInternalsFinder finder;

    /**
     * @param fileManager 标准文件管理器
     * @param classLoader 应用类加载器（与脚本运行时保持一致）
     */
    public AnalysisFileManager(StandardJavaFileManager fileManager, ClassLoader classLoader) {
        super(fileManager);
        this.finder = new PackageInternalsFinder(classLoader);
    }

    /**
     * 枚举指定包下的类文件：平台类走标准文件管理器，应用类走类加载器
     *
     * @param location    位置
     * @param packageName 包名
     * @param kinds       期望的文件类型
     * @param recurse     是否递归
     * @return 类文件集合
     */
    @Override
    public Iterable<JavaFileObject> list(Location location, String packageName,
                                         Set<JavaFileObject.Kind> kinds, boolean recurse) throws IOException {
        Iterable<JavaFileObject> base = super.list(location, packageName, kinds, recurse);
        if (location != StandardLocation.CLASS_PATH && location != StandardLocation.SOURCE_PATH) {
            return base;
        }
        List<JavaFileObject> merged = new ArrayList<>();
        Set<String> names = new HashSet<>();
        if (base != null) {
            for (JavaFileObject file : base) {
                merged.add(file);
                names.add(file.toUri().toString());
            }
        }
        try {
            for (JavaFileObject file : finder.find(packageName)) {
                if (!kinds.contains(file.getKind())) {
                    continue;
                }
                if (names.add(file.toUri().toString())) {
                    merged.add(file);
                }
            }
        } catch (IOException ignored) {
            // 包不存在或类加载器无法枚举时保持标准结果
        }
        return merged;
    }

    /**
     * 识别 liquor 自定义类文件对象的二进制名，避免底层标准文件管理器抛出非法参数
     *
     * @param location 位置
     * @param file     类文件对象
     * @return 二进制类名
     */
    @Override
    public String inferBinaryName(Location location, JavaFileObject file) {
        if (file instanceof CustomJavaFileObject custom) {
            return custom.getClassName();
        }
        return super.inferBinaryName(location, file);
    }
}
