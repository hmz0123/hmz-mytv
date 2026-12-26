package com.github.catvod.runtime;

/**
 * 进程内 QuickJS 运行时提供者（本工程新增，非上游代码）
 *
 * 上游通过 RuntimeModule.QUICKJS 从"外部运行时插件 APK"获取 QuickJsRuntime；
 * 本工程把 quickjs 源码模块直接打进主 APK，由应用层在启动时注册实现，
 * 使 Spider.js / Js.eval 等上游 API 无需改动即可在进程内工作。
 */
public final class QuickJsProvider {

    private static volatile QuickJsRuntime runtime;

    private QuickJsProvider() {
    }

    public static void set(QuickJsRuntime value) {
        runtime = value;
    }

    public static boolean isReady() {
        return runtime != null;
    }

    public static QuickJsRuntime get() {
        QuickJsRuntime value = runtime;
        if (value == null) throw new IllegalStateException("QuickJS 运行时未就绪");
        return value;
    }
}
