# JNI 原生方法所在类不混淆（方法名必须与 C++ 导出符号一致）
-keep class com.foolfox.reader.nativebridge.ReaderCore { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Room 实体/DAO 由注解处理器生成实现，保留数据类与接口签名
-keep class com.foolfox.reader.data.** { *; }

# 正式版移除调试/压测日志，仅保留 Log.e
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}
