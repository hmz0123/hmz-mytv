package com.fongmi.quickjs;

import android.content.Context;

import com.github.catvod.Runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 进程内运行适配（本工程新增，非上游代码）
 *
 * 上游 FongMi/TV 把 quickjs 作为"外部运行时插件 APK"安装，再通过 com.github.catvod.utils.RuntimeModule
 * 从该 APK 中加载 libquickjs-wrapper.so 并读取 assets/js 下的脚本。
 * 本工程把 quickjs 作为源码模块打进主 APK，因此这里提供等价的三件事：
 * 1. loadNative()：直接从本模块 jniLibs 加载 native 库；
 * 2. readAsset()：从宿主 APK 的 assets（由本模块 src/main/assets 合并而来）读取脚本；
 * 3. COMPATIBILITY_ID：字节码缓存的命名空间，替代 RuntimeModule.getCompatibilityId()。
 */
public final class InProcess {

    /** JS 字节码缓存命名空间：升版 native 绑定或脚本内置库时改动，自动失效旧缓存 */
    public static final String COMPATIBILITY_ID = "mytv-quickjs-inprocess-1";

    private static volatile boolean loaded;

    private InProcess() {
    }

    /** 加载 libquickjs-wrapper.so（arm64-v8a / armeabi-v7a 由上游提供） */
    public static synchronized void loadNative() {
        if (loaded) return;
        System.loadLibrary("quickjs-wrapper");
        loaded = true;
    }

    /** 读取内置 JS 脚本（assets/js/**），name 兼容 "assets://" 前缀 */
    public static String readAsset(String name) {
        Context context = Runtime.context();
        if (context == null) throw new IllegalStateException("QuickJS 运行环境未初始化（缺少 Context）");

        String path = name.startsWith("assets://") ? name.substring("assets://".length()) : name;
        try (InputStream input = context.getAssets().open(path)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream(Math.max(1024, input.available()));
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            return output.toString(StandardCharsets.UTF_8.name());
        } catch (IOException e) {
            throw new IllegalStateException("缺少内置 JS 资源：" + path, e);
        }
    }
}
