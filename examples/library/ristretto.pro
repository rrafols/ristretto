# Ristretto configuration for a library: there is no main method, so the public API is the entry
# point. Everything else may be removed, optimized and renamed.

-keep public class com.example.textkit.TextKit {
    public static *;
}

# Keep generic signatures and parameter names so the API stays pleasant in IDEs,
# and line numbers for stack traces.
-keepattributes Signature,MethodParameters,SourceFile,LineNumberTable,*Annotation*

# Move the internal classes into one short package.
-repackageclasses 'com.example.textkit.x'
