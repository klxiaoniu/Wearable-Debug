package test.hook.debug.xp;

import android.app.AndroidAppHelper;
import android.app.Application;

import com.github.kyuubiran.ezxhelper.Log;

import java.io.File;
import java.io.IOException;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

final class RnHealthCards {
    private RnHealthCards() {
    }

    static void hook(ClassLoader loader) {
        Class<?> bridge = XposedHelpers.findClassIfExists(
                "com.facebook.yrn.cxx.bridge.YRNCatalystInstanceImpl", loader);
        if (bridge == null) return;
        try {
            XposedHelpers.findAndHookMethod(bridge, "loadScriptFromFile", String.class, String.class,
                    boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            String path = (String) param.args[0];
                            if (path == null) return;
                            File source = new File(path);
                            if (!HealthCardBundle.isHealthBundle(source)) return;
                            Application app = AndroidAppHelper.currentApplication();
                            if (app == null) return;
                            try {
                                // 保留第二个参数sourceURL，使YRN继续从原目录解析资源。
                                param.args[0] = HealthCardBundle.forDisplay(source, app.getCodeCacheDir()).getPath();
                            } catch (IOException | RuntimeException e) {
                                Log.ex("Failed to prepare health cards bundle", e);
                            }
                        }
                    });
        } catch (NoSuchMethodError e) {
            Log.ex("Failed to hook YRN health cards", e);
        }
    }
}
