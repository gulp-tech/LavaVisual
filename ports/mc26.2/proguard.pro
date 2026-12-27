# Protected jar: rename only. Shrinking would drop entrypoints/config fields, optimizing is not needed here.
-dontshrink
-dontoptimize
-dontwarn
-ignorewarnings
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-repackageclasses 'v'

# Loaded by name from fabric.mod.json.
-keep class tech.gulp.lavavisual.LavaVisual { *; }
-keep class tech.gulp.lavavisual.LavaVisualClient { *; }

# Names come from lavavisual.mixins.json; members include @Shadow and @Accessor targets.
-keep class tech.gulp.lavavisual.mixin.** { *; }

# Gson reads and writes these fields by name; the json files on disk are the format.
-keepclassmembers class tech.gulp.lavavisual.config.HudConfig { <fields>; }
-keepclassmembers class tech.gulp.lavavisual.config.HudConfig$* { <fields>; }
-keepclassmembers class tech.gulp.lavavisual.map.Waypoints$Point { <fields>; }
-keepclassmembers class tech.gulp.lavavisual.map.Waypoints$Store { <fields>; }

# Enum constants are stored by name in configs.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    <fields>;
}

# Bundled third-party decoders keep their names.
-keep class fr.delthas.** { *; }
-keep class io.github.jaredmdobson.** { *; }
