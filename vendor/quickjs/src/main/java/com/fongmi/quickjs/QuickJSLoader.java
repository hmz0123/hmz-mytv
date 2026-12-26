package com.fongmi.quickjs;

public final class QuickJSLoader {

    private QuickJSLoader() {
    }

    /** 本工程改为进程内加载：libquickjs-wrapper.so 随主 APK 一起打包（见 InProcess） */
    public static void init() {
        InProcess.loadNative();
    }
}
