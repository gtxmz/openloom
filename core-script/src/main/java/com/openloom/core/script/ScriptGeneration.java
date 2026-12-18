package com.openloom.core.script;

import org.noear.liquor.eval.Execable;

import java.util.Objects;

/**
 * 脚本编译产物的一代：一个记录版本独占一个沙箱类加载器。
 * <p>
 * 同一记录换代即整体替换本对象，旧代失去引用后其类可随类加载器被 GC 卸载。
 * 版本命中要求版本标识与内容指纹同时一致，防止版本号未变但执行内容已变的情况。
 */
public final class ScriptGeneration {
    private final ScriptIdentity identity;
    private final String versionToken;
    private final String fingerprint;
    private final SandboxClassLoader loader;
    private final Execable execable;
    private volatile long lastAccessNanos;

    ScriptGeneration(ScriptIdentity identity, String versionToken, String fingerprint,
                     SandboxClassLoader loader, Execable execable) {
        this.identity = identity;
        this.versionToken = versionToken;
        this.fingerprint = fingerprint;
        this.loader = loader;
        this.execable = execable;
        this.lastAccessNanos = System.nanoTime();
    }

    /**
     * 判定是否与给定版本标识和内容指纹同代
     *
     * @param versionToken 版本标识
     * @param fingerprint  内容指纹
     * @return 是否命中
     */
    public boolean matches(String versionToken, String fingerprint) {
        return Objects.equals(this.versionToken, versionToken) && Objects.equals(this.fingerprint, fingerprint);
    }

    /**
     * 记录访问时间并返回可执行实例
     *
     * @return 本代的可执行实例
     */
    public Execable touch() {
        lastAccessNanos = System.nanoTime();
        return execable;
    }

    public ScriptIdentity identity() {
        return identity;
    }

    public String versionToken() {
        return versionToken;
    }

    public String fingerprint() {
        return fingerprint;
    }

    public SandboxClassLoader loader() {
        return loader;
    }

    public Execable execable() {
        return execable;
    }

    long lastAccessNanos() {
        return lastAccessNanos;
    }
}