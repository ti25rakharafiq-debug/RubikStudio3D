# RubikStudio3D ProGuard / R8 rules
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*
-keep class com.rubikstudio.pbr.core.** { *; }
-keepclassmembers enum com.rubikstudio.pbr.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-dontwarn kotlin.**
