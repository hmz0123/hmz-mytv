package com.github.catvod.utils;

import android.content.Context;
import android.content.SharedPreferences;

import com.github.catvod.Runtime;

public class Prefers {

    private static final String NAME_SUFFIX = "_preferences";

    /**
     * 本工程适配：上游使用 androidx.preference.PreferenceManager.getDefaultSharedPreferences，
     * 二者指向同一个文件（包名 + "_preferences"）。这里直接取同名文件，
     * 避免为一个 API 引入 androidx.preference（连带 appcompat/fragment/recyclerview）。
     */
    public static SharedPreferences getPrefers() {
        Context context = Runtime.context();
        if (context == null) throw new IllegalStateException("Prefers 运行环境未初始化（缺少 Context）");
        return context.getSharedPreferences(context.getPackageName() + NAME_SUFFIX, Context.MODE_PRIVATE);
    }

    public static String getString(String key) {
        return getString(key, "");
    }

    public static String getString(String key, String defaultValue) {
        try {
            return getPrefers().getString(key, defaultValue);
        } catch (Exception e) {
            return defaultValue;
        }
    }

    public static int getInt(String key) {
        return getInt(key, 0);
    }

    public static int getInt(String key, int defaultValue) {
        try {
            return getPrefers().getInt(key, defaultValue);
        } catch (Exception e) {
            return defaultValue;
        }
    }

    public static long getLong(String key) {
        return getLong(key, 0L);
    }

    public static long getLong(String key, long defaultValue) {
        try {
            return getPrefers().getLong(key, defaultValue);
        } catch (Exception e) {
            return defaultValue;
        }
    }

    public static float getFloat(String key) {
        return getFloat(key, 0f);
    }

    public static float getFloat(String key, float defaultValue) {
        try {
            return getPrefers().getFloat(key, defaultValue);
        } catch (Exception e) {
            return defaultValue;
        }
    }

    public static boolean getBoolean(String key) {
        return getBoolean(key, false);
    }

    public static boolean getBoolean(String key, boolean defaultValue) {
        try {
            return getPrefers().getBoolean(key, defaultValue);
        } catch (Exception e) {
            return defaultValue;
        }
    }

    public static void put(String key, Object obj) {
        // 本工程适配：上游使用 Java 21 的 switch 类型模式，此处改写为 Java 17 可编译的等价分支
        if (obj instanceof String val) getPrefers().edit().putString(key, val).apply();
        else if (obj instanceof Boolean val) getPrefers().edit().putBoolean(key, val).apply();
        else if (obj instanceof Float val) getPrefers().edit().putFloat(key, val).apply();
        else if (obj instanceof Integer val) getPrefers().edit().putInt(key, val).apply();
        else if (obj instanceof Long val) getPrefers().edit().putLong(key, val).apply();
        else if (obj instanceof Number val) {
            if (val.toString().contains(".")) put(key, val.floatValue());
            else put(key, val.intValue());
        }
    }

    public static void remove(String key) {
        getPrefers().edit().remove(key).apply();
    }
}
