package com.openloom.core.service.impl.hotplug;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 插件版本号比较：版本格式 {@code MAJOR.MINOR.PATCH[-QUALIFIER]}。
 * <p>主三段按数值比较；主三段相等时"无后缀"视为高于任意"有后缀"版本（1.0.0 &gt; 1.0.0-beta），
 * 都有后缀时按字典序比较（1.0.0-beta1 &lt; 1.0.0-beta2）。</p>
 */
public final class VersionComparator {
    /**
     * 合法版本号：三段 1~6 位数字，可带 1~32 位字母数字点连字符后缀
     */
    private static final Pattern VERSION_PATTERN =
            Pattern.compile("^(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})(?:-([0-9A-Za-z.-]{1,32}))?$");

    private VersionComparator() {
    }

    /**
     * 版本号是否合法
     *
     * @param version 版本号
     * @return 合法返回 true
     */
    public static boolean isValid(String version) {
        return version != null && VERSION_PATTERN.matcher(version).matches();
    }

    /**
     * 比较两个合法版本号
     *
     * @param left  版本号
     * @param right 版本号
     * @return left 小于 right 返回负数，相等返回 0，大于返回正数
     * @throws IllegalArgumentException 版本号非法
     */
    public static int compare(String left, String right) {
        Matcher l = match(left);
        Matcher r = match(right);

        for (int i = 1; i <= 3; i++) {
            int cmp = Integer.compare(Integer.parseInt(l.group(i)), Integer.parseInt(r.group(i)));
            if (cmp != 0) {
                return cmp;
            }
        }

        String lq = l.group(4);
        String rq = r.group(4);
        if (lq == null && rq == null) {
            return 0;
        }
        if (lq == null) {
            return 1;
        }
        if (rq == null) {
            return -1;
        }
        return lq.compareTo(rq);
    }

    private static Matcher match(String version) {
        if (version == null) {
            throw new IllegalArgumentException("版本号不能为空");
        }
        Matcher matcher = VERSION_PATTERN.matcher(version);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("版本号格式非法（应为 MAJOR.MINOR.PATCH[-QUALIFIER]）: " + version);
        }
        return matcher;
    }
}
