# Shrink and optimise, but keep class and method names: the size win comes from dropping unused
# AndroidX code, not from renaming, and readable stack traces matter more in a sideloaded app
# where crash reports arrive as screenshots.
-dontobfuscate

# OwnYourTV: the updater stays whole and separate from the rest, so that R8 never merges it into code a bad release
# breaks: a release whose Home fails must still be replaceable by the next one (contract section 8.1).
-keep class com.ownyourtv.update.** { *; }
-keep class com.ownyourtv.launcher.UpdateJob { *; }
-keep class com.ownyourtv.launcher.UpdateReceiver { *; }
