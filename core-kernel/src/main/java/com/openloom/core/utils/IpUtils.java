package com.openloom.core.utils;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import lombok.Setter;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.core.handle.Context;

import java.net.*;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.regex.Pattern;

@XSlf4j
public class IpUtils {
    /**
     * 回环地址精确集合：不使用 contains/startsWith 判断，避免 127.0.0.1 被拼进伪造串而命中
     */
    private static final Set<String> LOOPBACK_IP_SET = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    /**
     * 内置内网/保留网段清单：私网（RFC1918）之外补齐运营商级NAT、链路本地、保留与IPv6特殊段，
     * 避免企业内网经CGNAT/链路本地地址访问时被误判为外网
     */
    private static final String[] BUILTIN_INTERNAL_CIDRS = {
            //本网络（0.0.0.0/8）：未配置地址的主机与部分容器网络常见来源
            "0.0.0.0/8",
            //RFC1918 私网
            "10.0.0.0/8",
            //RFC6598 运营商级NAT：云厂商内网互联、容器网络与运营商专线常用
            "100.64.0.0/10",
            //回环
            "127.0.0.0/8",
            //RFC3927 链路本地：多网卡主机、云负载均衡回源
            "169.254.0.0/16",
            //RFC1918 私网
            "172.16.0.0/12",
            //RFC6890 IETF协议分配段
            "192.0.0.0/24",
            //RFC1918 私网
            "192.168.0.0/16",
            //RFC2544 基准测试保留段
            "198.18.0.0/15",
            //IPv6 未指定地址
            "::/128",
            //IPv6 回环
            "::1/128",
            //IPv4-mapped IPv6（::ffff:0:0/96）：命中后按内嵌IPv4再判一次
            "::ffff:0:0/96",
            //IPv6 ULA（fc00::/7）
            "fc00::/7",
            //IPv6 链路本地（fe80::/10）
            "fe80::/10"
    };
    /**
     * 配置网段的进程内缓存有效期（毫秒）：配置变更最多延迟该时长生效
     */
    private static final long CIDR_CACHE_TTL_MS = 30_000L;
    /**
     * IPv4 字面量：点分四段十进制，禁止前导零与域名
     */
    private static final Pattern IPV4_LITERAL = Pattern.compile(
            "^(?:25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)){3}$");
    /**
     * IPv6 字面量粗筛：只允许十六进制、冒号与内嵌IPv4的点号，且必须含冒号；合法性由 InetAddress 按字面量确认
     */
    private static final Pattern IPV6_LITERAL = Pattern.compile("^[0-9a-fA-F:.]+$");
    /**
     * 内置网段解析结果（解析失败的条目在类初始化时被剔除；须在字面量正则之后初始化）
     */
    private static final List<Cidr> BUILTIN_CIDR_LIST = parseBuiltinCidrs();
    private static final String HEADER_X_FORWARDED_FOR = "X-Forwarded-For";
    private static final String HEADER_FORWARDED = "Forwarded";
    private static final String FORWARDED_FOR_KEY = "for=";
    /**
     * 可信代理/IP 判定偏差告警的采样间隔（毫秒），避免异常请求刷屏
     */
    private static final long PROXY_MISMATCH_WARN_INTERVAL_MS = 60_000L;
    private static final java.util.concurrent.atomic.AtomicLong LAST_TRUSTED_NO_FORWARDED_WARN_AT = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong LAST_UNTRUSTED_FORWARDED_WARN_AT = new java.util.concurrent.atomic.AtomicLong();

    /**
     * 可信代理IP列表供应器：由服务层启动时注册，避免工具类反向依赖配置服务
     * -- SETTER --
     *  注册可信代理IP列表供应器
     */
    @Setter
    private static Supplier<List<String>> proxyIpListSupplier;

    /**
     * 追加可信代理来源：集群节点地址等运行时动态来源，与配置列表合并判定。
     * <p>来源自身负责缓存与异常兜底，本类不做请求级远程查询。</p>
     */
    private static final List<Supplier<List<String>>> TRUSTED_PROXY_EXTRA_SUPPLIERS = new CopyOnWriteArrayList<>();

    /**
     * 注册追加的可信代理来源
     *
     * @param supplier 可信代理IP列表供应器
     */
    public static void addTrustedProxySource(Supplier<List<String>> supplier) {
        if (supplier != null) {
            TRUSTED_PROXY_EXTRA_SUPPLIERS.add(supplier);
        }
    }

    /**
     * 追加内网网段供应器（配置键 open-loom.security.internal-cidrs）：由服务层启动时注册
     * -- SETTER --
     *  注册追加内网网段供应器
     */
    @Setter
    private static Supplier<List<String>> internalCidrSupplier;

    /**
     * 生效网段快照（内置段 + 配置追加段）
     */
    private static volatile CidrSnapshot internalCidrSnapshot;

    /**
     * 一个网段：展示用文本、网络号字节与前缀长度
     *
     * @param label   网段文本（如 10.0.0.0/8）
     * @param network 网络号字节（4或16字节）
     * @param prefix  前缀长度（位）
     */
    private record Cidr(String label, byte[] network, int prefix) {
    }

    /**
     * 网段快照
     *
     * @param cidrs    生效网段
     * @param expireAt 过期时刻（epoch 毫秒）
     */
    private record CidrSnapshot(List<Cidr> cidrs, long expireAt) {
    }

    /**
     * 获取客户端IP：仅当直连对端（remoteIp）命中可信代理列表时才解析 X-Forwarded-For / Forwarded，
     * 并从右向左跳过可信代理取第一个非可信IP；未配置可信代理或对端不可信时一律返回 remoteIp 且完全忽略请求头
     *
     * @param context http上下文
     * @return 客户端IP（字面量，解析不到时为 remoteIp）
     */
    @NonNull
    public static String getIp(@NonNull Context context) {
        var remoteIp = trimIp(context.remoteIp());
        var trustedList = trustedProxyList();
        if (!trustedList.contains(remoteIp)) {
            if (hasForwardedHeader(context) && shouldWarnProxyMismatch(LAST_UNTRUSTED_FORWARDED_WARN_AT)) {
                log.warn("直连地址[{}]不在可信代理列表但请求携带转发头，已忽略转发头按直连地址判定客户端IP；请检查可信代理配置", remoteIp);
            }
            return remoteIp;
        }
        var chain = forwardedChain(context);
        if (chain.isEmpty()) {
            if (shouldWarnProxyMismatch(LAST_TRUSTED_NO_FORWARDED_WARN_AT)) {
                log.warn("直连地址[{}]命中可信代理但未携带有效 X-Forwarded-For/Forwarded 头，按直连地址判定客户端IP；请检查代理转发配置", remoteIp);
            }
            return remoteIp;
        }
        // 从右向左扫描：右侧是离服务端最近的一跳，左侧可被客户端任意伪造
        for (int i = chain.size() - 1; i >= 0; i--) {
            var ip = chain.get(i);
            if (!trustedList.contains(ip)) {
                return ip;
            }
        }
        return remoteIp;
    }

    /**
     * 可信代理集合：精确地址匹配，且支持 CIDR 网段项
     *
     * @param exact 精确地址集合
     * @param cidrs 网段列表
     */
    private record TrustedProxy(Set<String> exact, List<Cidr> cidrs) {
        boolean contains(String ip) {
            if (exact.contains(ip)) {
                return true;
            }
            if (cidrs.isEmpty() || !isIpLiteral(ip)) {
                return false;
            }
            try {
                var address = InetAddress.getByName(ip).getAddress();
                for (var cidr : cidrs) {
                    if (matches(cidr, address)) {
                        return true;
                    }
                }
            } catch (UnknownHostException e) {
                return false;
            }
            return false;
        }
    }

    /**
     * 读取可信代理列表（去空白、去空项；含 CIDR 的项按网段匹配）
     *
     * @return 可信代理集合
     */
    @NonNull
    private static TrustedProxy trustedProxyList() {
        var exact = new HashSet<String>();
        var cidrs = new ArrayList<Cidr>();
        collectTrustedProxy(exact, cidrs, proxyIpListSupplier);
        for (var supplier : TRUSTED_PROXY_EXTRA_SUPPLIERS) {
            collectTrustedProxy(exact, cidrs, supplier);
        }
        return new TrustedProxy(exact, cidrs);
    }

    /**
     * 把单个来源的代理地址并入结果集
     *
     * @param exact    精确地址结果集
     * @param cidrs    网段结果集
     * @param supplier 来源（可为空）
     */
    private static void collectTrustedProxy(Set<String> exact, List<Cidr> cidrs, Supplier<List<String>> supplier) {
        if (supplier == null) {
            return;
        }
        List<String> list;
        try {
            list = supplier.get();
        } catch (RuntimeException e) {
            // 动态来源（配置服务、节点表）短暂不可用时不能让IP判定直接失败
            log.warn("读取可信代理列表失败：{}", e.getMessage());
            return;
        }
        if (ListUtils.isEmpty(list)) {
            return;
        }
        for (var item : list) {
            var ip = trimIp(item);
            if (StringUtils.isEmpty(ip)) {
                continue;
            }
            if (ip.indexOf('/') >= 0) {
                var cidr = parseCidr(ip);
                if (cidr == null) {
                    log.warn("可信代理配置项[{}]非法（应为 IP 或 CIDR，如 10.0.0.0/8），已忽略", ip);
                } else {
                    cidrs.add(cidr);
                }
            } else {
                exact.add(ip);
            }
        }
    }

    /**
     * 请求是否携带转发头
     *
     * @param context http上下文
     * @return 任一转发头非空返回true
     */
    private static boolean hasForwardedHeader(@NonNull Context context) {
        return StringUtils.isNotEmpty(context.header(HEADER_X_FORWARDED_FOR))
                || StringUtils.isNotEmpty(context.header(HEADER_FORWARDED));
    }

    /**
     * 采样判定：同一类告警在采样间隔内只打一次
     *
     * @param lastWarnAt 上次告警时刻
     * @return 允许告警返回true
     */
    private static boolean shouldWarnProxyMismatch(java.util.concurrent.atomic.AtomicLong lastWarnAt) {
        var now = System.currentTimeMillis();
        var prev = lastWarnAt.get();
        if (now - prev < PROXY_MISMATCH_WARN_INTERVAL_MS) {
            return false;
        }
        return lastWarnAt.compareAndSet(prev, now);
    }

    /**
     * 解析代理链：优先 X-Forwarded-For，缺失时退回 RFC 7239 的 Forwarded 头；非法项直接跳过
     *
     * @param context http上下文
     * @return 按请求头顺序排列的IP字面量列表
     */
    @NonNull
    private static List<String> forwardedChain(@NonNull Context context) {
        var chain = new ArrayList<String>();
        var forwardedFor = context.header(HEADER_X_FORWARDED_FOR);
        if (StringUtils.isNotEmpty(forwardedFor)) {
            for (var item : forwardedFor.split(",")) {
                var ip = trimIp(item);
                if (isIpLiteral(ip)) {
                    chain.add(ip);
                }
            }
        }
        if (chain.isEmpty()) {
            var forwarded = context.header(HEADER_FORWARDED);
            if (StringUtils.isNotEmpty(forwarded)) {
                for (var item : forwarded.split(",")) {
                    for (var part : item.split(";")) {
                        var kv = part.trim();
                        if (kv.length() <= FORWARDED_FOR_KEY.length()
                                || !kv.regionMatches(true, 0, FORWARDED_FOR_KEY, 0, FORWARDED_FOR_KEY.length())) {
                            continue;
                        }
                        var ip = trimIp(kv.substring(FORWARDED_FOR_KEY.length()));
                        if (isIpLiteral(ip)) {
                            chain.add(ip);
                        }
                    }
                }
            }
        }
        return chain;
    }

    /**
     * 清洗IP文本：去引号、去IPv6方括号、去Zone Index
     *
     * @param ip 原始文本
     * @return 清洗后的文本（原值为null时返回空串）
     */
    @NonNull
    private static String trimIp(String ip) {
        if (ip == null) {
            return "";
        }
        var value = ip.trim();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1).trim();
        }
        if (value.startsWith("[")) {
            int end = value.indexOf(']');
            value = end > 0 ? value.substring(1, end) : value.substring(1);
        }
        int zoneIndex = value.indexOf('%');
        if (zoneIndex > 0) {
            value = value.substring(0, zoneIndex);
        }
        return value;
    }

    /**
     * 判断是否为IP字面量（先用正则限制字符集，避免 InetAddress 把域名当主机名解析）
     *
     * @param ip 待判断文本
     * @return 是IP字面量返回true
     */
    public static boolean isIpLiteral(String ip) {
        if (StringUtils.isEmpty(ip)) {
            return false;
        }
        if (IPV4_LITERAL.matcher(ip).matches()) {
            return true;
        }
        if (ip.indexOf(':') < 0 || !IPV6_LITERAL.matcher(ip).matches()) {
            return false;
        }
        try {
            //字符集已排除域名，此处只会做字面量解析
            InetAddress.getByName(ip);
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /**
     * 判断是否为回环地址（精确匹配 127.0.0.1、::1、0:0:0:0:0:0:0:1）
     *
     * @param ip ip
     * @return 是回环地址返回true
     */
    public static boolean isLoopback(String ip) {
        return StringUtils.isNotEmpty(ip) && LOOPBACK_IP_SET.contains(ip.trim());
    }

    /**
     * 纯IPv4字面量转Long：不接受域名与IPv6，解析失败直接抛错（不做域名回退解析）
     *
     * @param ip IPv4字面量
     * @return Long
     */
    @NonNull
    public static Long ipv4ToLong(@NonNull String ip) {
        var value = ip.trim();
        if (!IPV4_LITERAL.matcher(value).matches()) {
            throw new ArgumentException("ip[" + ip + "]不是合法的IPv4地址");
        }
        long result = 0;
        for (var part : value.split("\\.")) {
            result = result << 8 | Integer.parseInt(part);
        }
        return result;
    }

    /**
     * 将long转成ip字符串
     *
     * @param longIp ip地址对应的long
     * @return Ip字符串
     */
    @NonNull
    public static String longToIpv4(long longIp) {
        // 使用位运算转换
        int part1 = (int) (longIp >>> 24);
        int part2 = (int) ((longIp >>> 16) & 0xFF);
        int part3 = (int) ((longIp >>> 8) & 0xFF);
        int part4 = (int) (longIp & 0xFF);
        // 将转换后的部分组合成IP地址字符串
        return part1 + "." + part2 + "." + part3 + "." + part4;
    }

    /**
     * 判断IP是否是内网IP（内置保留段 + 配置追加段，含 IPv4-mapped IPv6 归一）
     *
     * @param ipStr ip
     * @return 是否是内网IP
     */
    public static boolean isInternalIP(@NonNull String ipStr) {
        return matchInternalCidr(ipStr) != null;
    }

    /**
     * 判定IP命中的内网网段（用于拒绝日志定位：哪一段被判定为内网/未命中任何段）
     *
     * @param ipStr ip
     * @return 命中的网段文本（如 10.0.0.0/8 或配置项原文），未命中返回null
     */
    @Nullable
    public static String matchInternalCidr(@NonNull String ipStr) {
        var ip = trimIp(ipStr);
        //只接受IP字面量：避免把域名交给 InetAddress 解析（DNS 可返回内网地址而被误判为内网）
        if (!isIpLiteral(ip)) {
            return null;
        }
        try {
            var bytes = InetAddress.getByName(ip).getAddress();
            for (var cidr : effectiveCidrs()) {
                if (matches(cidr, bytes)) {
                    return cidr.label();
                }
            }
            return null;
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /**
     * 当前生效的内网网段文本清单（内置段 + 配置追加段），供拒绝日志与运维核对
     *
     * @return 网段文本清单
     */
    @NonNull
    public static List<String> internalCidrLabels() {
        var labels = new ArrayList<String>();
        for (var cidr : effectiveCidrs()) {
            labels.add(cidr.label());
        }
        return labels;
    }

    /**
     * 生效网段（内置段 + 配置追加段，带短缓存与去重）
     *
     * @return 网段快照
     */
    @NonNull
    private static List<Cidr> effectiveCidrs() {
        var snapshot = internalCidrSnapshot;
        long now = System.currentTimeMillis();
        if (snapshot != null && snapshot.expireAt() > now) {
            return snapshot.cidrs();
        }
        var list = new ArrayList<>(BUILTIN_CIDR_LIST);
        var labels = new HashSet<String>();
        for (var cidr : list) {
            labels.add(cidr.label());
        }
        var supplier = internalCidrSupplier;
        if (supplier != null) {
            try {
                var extra = supplier.get();
                if (ListUtils.isNotEmpty(extra)) {
                    for (var item : extra) {
                        var text = item == null ? "" : item.trim();
                        if (text.isEmpty() || labels.contains(text)) {
                            continue;
                        }
                        var parsed = parseCidr(text);
                        if (parsed == null) {
                            log.warn("内网网段配置项[{}]非法（应为 CIDR 形式，如 10.0.0.0/8），已忽略", text);
                            continue;
                        }
                        labels.add(text);
                        list.add(parsed);
                    }
                }
            } catch (Throwable e) {
                log.warn("读取内网网段配置失败，本次仅使用内置保留段", e);
            }
        }
        var result = List.copyOf(list);
        internalCidrSnapshot = new CidrSnapshot(result, now + CIDR_CACHE_TTL_MS);
        return result;
    }

    /**
     * 解析内置网段（非法条目剔除并告警，避免类初始化失败）
     *
     * @return 网段清单
     */
    @NonNull
    private static List<Cidr> parseBuiltinCidrs() {
        var list = new ArrayList<Cidr>(BUILTIN_INTERNAL_CIDRS.length);
        for (var text : BUILTIN_INTERNAL_CIDRS) {
            var parsed = parseCidr(text);
            if (parsed == null) {
                log.warn("内置内网网段[{}]解析失败，已忽略", text);
            } else {
                list.add(parsed);
            }
        }
        return List.copyOf(list);
    }

    /**
     * 解析 CIDR 文本（IPv4 与 IPv6 均支持；主机位不强制为0，按前缀比较）
     *
     * @param text CIDR 文本，如 10.0.0.0/8
     * @return 网段，非法返回null
     */
    @Nullable
    private static Cidr parseCidr(String text) {
        var value = text.trim();
        int slash = value.indexOf('/');
        if (slash <= 0 || slash == value.length() - 1) {
            return null;
        }
        var host = value.substring(0, slash).trim();
        if (!isIpLiteral(host)) {
            return null;
        }
        int prefix;
        try {
            prefix = Integer.parseInt(value.substring(slash + 1).trim());
        } catch (NumberFormatException e) {
            return null;
        }
        try {
            var network = InetAddress.getByName(host).getAddress();
            if (prefix < 0 || prefix > network.length * 8) {
                return null;
            }
            return new Cidr(value, network, prefix);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /**
     * 判定地址是否落在网段内（IPv4-mapped IPv6 地址按内嵌 IPv4 与该网段比较）
     *
     * @param cidr    网段
     * @param address 地址字节
     * @return 命中返回true
     */
    private static boolean matches(Cidr cidr, byte[] address) {
        var network = cidr.network();
        if (network.length == address.length) {
            return prefixMatch(network, address, cidr.prefix());
        }
        if (address.length == 16 && network.length == 4) {
            var mapped = mappedIpv4(address);
            return mapped != null && prefixMatch(network, mapped, cidr.prefix());
        }
        return false;
    }

    /**
     * 取 IPv4-mapped IPv6（::ffff:0:0/96）内嵌的 IPv4 字节（非映射地址返回null）
     *
     * @param address 16字节地址
     * @return 4字节IPv4，非映射地址返回null
     */
    private static byte[] mappedIpv4(byte[] address) {
        for (int i = 0; i < 10; i++) {
            if (address[i] != 0) {
                return null;
            }
        }
        if ((address[10] & 0xFF) != 0xFF || (address[11] & 0xFF) != 0xFF) {
            return null;
        }
        return new byte[]{address[12], address[13], address[14], address[15]};
    }

    /**
     * 按前缀长度比较字节（前 prefix 位一致视为命中）
     *
     * @param network 网络号
     * @param address 地址
     * @param prefix  前缀长度（位）
     * @return 命中返回true
     */
    private static boolean prefixMatch(byte[] network, byte[] address, int prefix) {
        int fullBytes = prefix / 8;
        for (int i = 0; i < fullBytes; i++) {
            if (network[i] != address[i]) {
                return false;
            }
        }
        int remainBits = prefix % 8;
        if (remainBits == 0) {
            return true;
        }
        int mask = 0xFF << (8 - remainBits);
        return (network[fullBytes] & mask) == (address[fullBytes] & mask);
    }

    /**
     * 获取本机IP地址列表
     *
     * @return 本机IP地址列表
     */
    @NonNull
    public static List<String> getLocal() {
        List<String> list = new LinkedList<>();
        try {
            Enumeration<NetworkInterface> enumeration = NetworkInterface.getNetworkInterfaces();
            while (enumeration.hasMoreElements()) {
                NetworkInterface network = enumeration.nextElement();
                // 1. 先判断是否为 Docker 相关接口，是则直接跳过
                if (isDockerInterface(network)) {
                    continue;
                }
                // 2. 只检查已启动且非回环的网卡
                if (network.isUp() && !network.isLoopback()) {
                    Enumeration<InetAddress> addresses = network.getInetAddresses();
                    while (addresses.hasMoreElements()) {
                        InetAddress address = addresses.nextElement();
                        if (address instanceof Inet6Address) {
                            byte[] bytes = address.getAddress();
                            // 过滤链路本地地址 (fe80::/10)
                            if ((bytes[0] & 0xff) == 0xfe && (bytes[1] & 0xc0) == 0x80) {
                                continue;
                            }
                            // 仅保留全球单播地址 (2000::/3)
                            if ((bytes[0] & 0xe0) != 0x20) {
                                continue;
                            }
                            // 去掉 Zone Index (如 %ens192)
                            String hostAddress = address.getHostAddress();
                            if (hostAddress.contains("%")) {
                                hostAddress = hostAddress.substring(0, hostAddress.indexOf('%'));
                            }
                            list.add(hostAddress);
                        } else if (address instanceof Inet4Address) {
                            list.add(address.getHostAddress());
                        }
                    }
                }
            }
        } catch (Throwable e) {
            log.error("获取本机IP地址失败", e);
        }
        return list;
    }

    /**
     * 判断IP或域名是否合法
     *
     * @param ipOrHost ip或域名
     * @return 是否合法
     */
    public static boolean isValid(@NonNull String ipOrHost) {
        try {
            var address = InetAddress.getByName(ipOrHost);
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /**
     * 判断网络接口是否为 Docker 创建
     */
    private static boolean isDockerInterface(NetworkInterface network) {
        String interfaceName = network.getName();
        // 常见 Docker 网络接口命名特征
        return interfaceName.startsWith("docker0") ||
                interfaceName.startsWith("br-") ||
                interfaceName.startsWith("veth") ||
                interfaceName.startsWith("docker_gwbridge");
    }
}
