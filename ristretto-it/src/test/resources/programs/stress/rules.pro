# The program prints shape class names (Area.name() uses getSimpleName()).
-keepnames class stress.shapes.**
# Read through reflection: Circle.class.getAnnotation(Describe.class).
-keepattributes RuntimeVisibleAnnotations,SourceFile,LineNumberTable
