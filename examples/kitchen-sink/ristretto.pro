# Ristretto configuration for the kitchen-sink example (ProGuard syntax).

# Entry point. Main-Class in the manifest is kept automatically too; this is explicit.
-keep public class com.example.shop.Main {
    public static void main(java.lang.String[]);
}

# Logging calls have no side effects we care about in production builds.
-assumenosideeffects class com.example.shop.util.Log {
    public static void debug(java.lang.String);
}

# Keep source file and line numbers so stack traces stay useful (retrace with the mapping).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Let optimizations widen field access so accessors can be inlined across classes.
-allowaccessmodification
