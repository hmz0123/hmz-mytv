# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# TVBox/FongMi 解析内核（catvod）：第三方 jar 的站点类继承 com.github.catvod.crawler.Spider，
# 并由类加载器按类名反射实例化，运行库名称被混淆会直接导致站点加载失败
-keep class com.github.catvod.** { *; }
-keep class com.fongmi.quickjs.** { *; }

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile