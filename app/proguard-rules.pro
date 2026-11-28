# release 开启 R8（isMinifyEnabled / isShrinkResources 在 app/build.gradle.kts 的 release 块里）。
# 没开 minify 时这个文件不起作用；开了之后这就是"哪些东西不许裁"的清单。

-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

# androidx.security:security-crypto 用的 Tink 引用了 google errorprone 的**编译期注解**，
# 运行时不存在这些类。规则来自 AGP 生成的 app/build/outputs/mapping/release/missing_rules.txt。
-dontwarn com.google.errorprone.annotations.**

# kotlinx.serialization：@Serializable 的 serializer 靠伴生对象与反射名查找，被裁掉就会运行时炸。
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keep class <1>$$serializer { *; }

# Tink（EncryptedSharedPreferences 背后）用反射注册 KeyManager，保守整包保留。
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**

# Room：`Room.databaseBuilder` 是**按名字反射**加载 `AppDatabase_Impl` 的，
# R8 不认识这条字符串引用，不 keep 就是"跑起来才炸"。Room 2.6 的 AAR 只带了部分
# consumer rules，这里显式补全（生成类名 = 数据库类名 + _Impl）。
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }
-keep class * implements androidx.room.RoomDatabase_Impl { *; }
-dontwarn androidx.room.paging.**

# WorkManager 的 Worker 也是按类名反射实例化的（定时采样电量那条链）。
-keep class * extends androidx.work.ListenableWorker { <init>(...); }
-keep class androidx.work.impl.WorkManagerInitializer { *; }

# 枚举：`WeekStartDay.valueOf("MONDAY")`、`LoginChannel.valueOf(...)`、`WeekSource` 这些
# **名字本身会被写进 DataStore**（设置持久化存的是 name()），一旦 R8 把常量名改掉，
# 老用户升级后读回来就是 IllegalArgumentException。整类成员保留，名字固定。
-keepclassmembers enum * { *; }

# 自己的包只改名、不裁：既能保留文件/类名便于看堆栈、也避免任何按类名的反射失效；
# 类里的**方法体**照样被 R8 优化、未用到的第三方代码照样被裁。
-keepnames class com.zzupocket.app.**

# Compose 里少数按 lambda 元数据工作的地方（layout inspector/工具才需要），
# 裁掉不影响运行；这条只防止 R8 把 Compose 的运行时注解一起删了导致状态恢复异常。
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault
