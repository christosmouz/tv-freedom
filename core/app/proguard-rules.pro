# The phone remote's key presser is started from the debugging shell by name, not from the app.
-keep class org.tvfreedom.core.remote.Injector { *; }
-keep class org.tvfreedom.core.remote.Injector$Companion { *; }
# Same for the helper that takes pictures of the screen for the phone remote.
-keep class org.tvfreedom.core.remote.ScreenGrab { *; }
-keep class org.tvfreedom.core.remote.ScreenGrab$Companion { *; }
