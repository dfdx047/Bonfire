# R8 no APK de release: encolhe as bibliotecas (Compose, Material, os icones estendidos) e deixa o codigo do app
# e do SDL inteiros. Os dois sao chamados por nome a partir do codigo nativo (JNI: Java_com_dfdx047_bonfire_*,
# showKeyboardDialog, onAchievementUnlocked e as classes org.libsdl.app que o libSDL3.so procura).
-keep class com.dfdx047.bonfire.** { *; }
-keep class org.libsdl.app.** { *; }
-keep class br.com.stationz.cloud.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
-dontobfuscate
