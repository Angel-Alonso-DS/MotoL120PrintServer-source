# SPDX-License-Identifier: GPL-3.0-or-later
# Activity is instantiated by Android, including lifecycle callbacks.
-keep public class org.motoprint.e3a.MainActivity { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontobfuscate
# Compile-time nullability annotations are not packaged as runtime code.
-dontwarn org.jetbrains.annotations.**
