# MihomoTurbo Release R8 / ProGuard 规则

# 保留所有 JNI 桥接类与原生/回调方法签名，防止 C/Go 层 FindClass 或 GetMethodID 失效
-keep class com.mihomoturbo.phone.core.CoreBridge { *; }
-keepclassmembers class com.mihomoturbo.phone.core.CoreBridge {
    native <methods>;
    public static void onCoreEvent(java.lang.String, java.lang.String);
    public static boolean protectSocket(int);
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# 保留 kotlinx.serialization 模型类与伴生序列化器
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.mihomoturbo.phone.core.** {
    *** Companion;
}
-keepclasseswithmembers class com.mihomoturbo.phone.core.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.mihomoturbo.phone.core.**$$serializer { *; }
-keepclassmembers class com.mihomoturbo.phone.core.** {
    public synthetic <methods>;
}
-keepclassmembers class com.mihomoturbo.phone.update.** {
    *** Companion;
}
-keepclasseswithmembers class com.mihomoturbo.phone.update.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.mihomoturbo.phone.update.**$$serializer { *; }
-keepclassmembers class com.mihomoturbo.phone.update.** {
    public synthetic <methods>;
}

# 保留 Android 四大组件与 Application 入口
-keep public class com.mihomoturbo.phone.MihomoApplication
-keep public class com.mihomoturbo.phone.MainActivity
-keep public class com.mihomoturbo.phone.VpnPermissionActivity
-keep public class com.mihomoturbo.phone.service.MihomoVpnService
-keep public class com.mihomoturbo.phone.service.MihomoTileService
