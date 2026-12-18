package test.hook.debug.xp;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.Toast;

import com.github.kyuubiran.ezxhelper.ClassUtils;
import com.github.kyuubiran.ezxhelper.EzXHelper;
import com.github.kyuubiran.ezxhelper.HookFactory;
import com.github.kyuubiran.ezxhelper.Log;
import com.github.kyuubiran.ezxhelper.finders.MethodFinder;

import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookInitPackageResources;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_InitPackageResources;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import test.hook.debug.xp.ui.DialogView;
import test.hook.debug.xp.ui.ZenSyncModeView;
import test.hook.debug.xp.utils.DexKit;
import test.hook.debug.xp.utils.Save;

public class MainHook implements IXposedHookLoadPackage, IXposedHookInitPackageResources, IXposedHookZygoteInit {
    /**
     * 模块内部文件选择请求码
     */
    private static final int REQUEST_PICK_FILE = 0x5A11;
    /**
     * 已 Hook 的 onActivityResult 方法，避免重复 Hook
     */
    private static final Set<Method> HOOKED_ACTIVITY_RESULT = Collections.newSetFromMap(new WeakHashMap<Method, Boolean>());

    public MainHook() {
    }

    private static AlertDialog.Builder createWarningDialog(Context context) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(context.getString(Res.firmware_warning_title));
        builder.setMessage(context.getString(Res.firmware_warning));
        builder.setCancelable(false);
        return builder;
    }

    private static Dialog createSelectDialog(ClassLoader loader, Context context) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        DialogView view = DialogView.create(context);

        builder.setView(view.getView());
        AlertDialog result = builder.create();

        view.addNode(Save.Type.APP.getText(), v -> {
            result.dismiss();
            showAppDialog(loader, context);
        });

        view.addNode(Save.Type.WATCHFACE.getText(), v -> {
            AlertDialog.Builder dialog = new AlertDialog.Builder(context);
            dialog.setTitle("表盘安装方案");
            dialog.setPositiveButton("方案1", (dialog1, which) -> {
                Save.status = Save.Type.WATCHFACE;
                startPickFile(context);
            });
            dialog.setNegativeButton("方案2", (dialog1, which) -> {
                try {
                    Class<?> faceClz = loader.loadClass(
                            "com.xiaomi.fitness.watch.face.debug.designer.FaceDesignerFragment");
                    XposedHelpers.callStaticMethod(
                            loader.loadClass(
                                    "com.xiaomi.fitness.watch.face.ext.FaceExtKt"),
                            "gotoPage",
                            context,
                            faceClz,
                            null       // Bundle = null
                    );
                } catch (Throwable t) {
                    Log.ex("gotoPage FaceDesignerFragment failed", t);
                }
            });
            dialog.setNeutralButton("Cancel", null);
            dialog.show();
            result.dismiss();
        });

        view.addNode(Save.Type.FIRMWARE.getText(), v -> {
            AlertDialog.Builder warningDialog = createWarningDialog(context);
            warningDialog.setPositiveButton("OK", (dialog, which) -> {
                Save.status = Save.Type.FIRMWARE;
                startPickFile(context);
            });
            warningDialog.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());
            warningDialog.show();
            result.dismiss();
        });

        view.addNode(Save.Type.PULL_LOG.getText(), v -> {
            DeviceLog.pullLog(loader, new Callback<String>() {
                @Override
                public void onError(String msg, @Nullable Throwable e) {
                    Toast.makeText(context, String.format(Locale.getDefault(), "%s: %s\n%s",
                                    context.getString(Res.fail_log), msg, android.util.Log.getStackTraceString(e)),
                            Toast.LENGTH_LONG).show();
                }

                @Override
                public void onSuccess(String path) {
                    Toast.makeText(context, String.format(Locale.getDefault(), "%s: %s", context.getString(Res.success_log), path),
                            Toast.LENGTH_LONG).show();
                }
            });
            result.dismiss();
        });

        view.addNode(Save.Type.ENCRYPT_KEY.getText(), v -> {
            EncryptKey.showEncryptKey(loader, new Callback<Map<String, String[]>>() {
                @Override
                public void onError(String msg, @Nullable Throwable e) {
                    Toast.makeText(context, String.format(Locale.getDefault(), "%s: %s\n%s",
                                    context.getString(Res.fail_log), msg, android.util.Log.getStackTraceString(e)),
                            Toast.LENGTH_LONG).show();
                }

                @Override
                public void onSuccess(Map<String, String[]> obj) {
                    AlertDialog.Builder builder = new AlertDialog.Builder(context);
                    EditText text = new EditText(context);
                    text.setTextColor(context.getColor(android.R.color.primary_text_light));
                    text.setBackground(context.getDrawable(android.R.drawable.edit_text));
                    text.setHintTextColor(context.getColor(android.R.color.darker_gray));
                    text.setInputType(InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                    text.setGravity(Gravity.TOP);
                    text.setSingleLine(false);
                    text.setHorizontallyScrolling(false);

                    StringBuilder sb = new StringBuilder();
                    for (Map.Entry<String, String[]> entry : obj.entrySet()) {
                        sb.append(entry.getKey()).append(": ").append(Arrays.toString(entry.getValue())).append("\n");
                    }
                    text.setText(sb.toString());
                    builder.setView(text);
                    builder.show();
                }
            });
            result.dismiss();
        });

        view.addNode(Save.Type.ZEN_SYNC.getText(), v -> {
            AlertDialog.Builder dialog = new AlertDialog.Builder(context);
            ZenSyncModeView modeView = ZenSyncModeView.create(context);

            int mode = context.getSharedPreferences("wearable_debug_preferences", Context.MODE_PRIVATE).getInt("zen_sync_mode", 0);
            modeView.putZenSyncMode(mode);

            dialog.setTitle("勿扰模式同步方案");
            dialog.setView(modeView.getView());
            dialog.setPositiveButton("Save", (dialog1, which) -> {
                context.getSharedPreferences("wearable_debug_preferences", Context.MODE_PRIVATE).edit()
                        .putInt("zen_sync_mode", modeView.getSelectedMode()).apply();
                Toast.makeText(context, "重启小米运动健康后生效", Toast.LENGTH_SHORT).show();
            });
            dialog.setNegativeButton("Cancel", (dialog1, which) -> dialog1.cancel());
            dialog.show();
            result.dismiss();


        });

        view.addNode(Save.Type.ABOUT.getText(), v -> {
            String url = "https://github.com/klxiaoniu/Wearable-Debug";
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            context.startActivity(intent);
            result.dismiss();
        });


        return result;
    }

    /**
     * 应用安装/卸载对话框
     * <p>
     * 安装直接选择应用文件，包名从文件中读取；卸载需要输入包名。
     */
    private static void showAppDialog(ClassLoader loader, Context context) {
        EditText input = new EditText(context);
        input.setTextColor(context.getColor(android.R.color.primary_text_light));
        input.setBackground(context.getDrawable(android.R.drawable.edit_text));
        input.setHintTextColor(context.getColor(android.R.color.darker_gray));
        input.setSingleLine(true);
        input.setHint("com.example.app");

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("App");
        builder.setMessage("请输入应用包名（安装时无需输入）");
        builder.setView(input);
        builder.setPositiveButton("安装", (dialog, which) -> {
            Save.status = Save.Type.APP;
            startPickFile(context);
        });
        builder.setNegativeButton("卸载", (dialog, which) -> {
            String pkgName = input.getText().toString().trim();
            if (pkgName.isEmpty()) {
                Toast.makeText(context, "请先输入包名", Toast.LENGTH_SHORT).show();
                return;
            }
            Install.unInstallApp(loader, context, pkgName);
        });
        builder.setNeutralButton("Cancel", null);
        builder.show();
    }

    /**
     * 调起系统文件选择器，结果在 onActivityResult 中处理
     */
    private static void startPickFile(Context context) {
        Activity activity = resolveActivity(context);
        if (activity == null) {
            Toast.makeText(context, "无法打开文件选择器", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            hookOnActivityResult(activity.getClass());
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            activity.startActivityForResult(Intent.createChooser(intent, "选择文件"), REQUEST_PICK_FILE);
        } catch (Throwable e) {
            Log.ex(e, "startPickFile");
            Toast.makeText(context, "无法打开文件选择器: " + e, Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 从上下文链中取出 Activity，取不到时回退到栈顶 Activity
     */
    private static Activity resolveActivity(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            if (current instanceof Activity) {
                Activity activity = (Activity) current;
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    return activity;
                }
                break;
            }
            current = ((ContextWrapper) current).getBaseContext();
        }
        return getTopActivity();
    }

    /**
     * 通过 ActivityThread 获取栈顶 Activity
     */
    private static Activity getTopActivity() {
        try {
            @SuppressLint("PrivateApi") Class<?> activityThreadClass = Class.forName("android.app.ActivityThread");
            Object activityThread = XposedHelpers.callStaticMethod(activityThreadClass, "currentActivityThread");
            Map<?, ?> activities = (Map<?, ?>) XposedHelpers.getObjectField(activityThread, "mActivities");
            for (Object record : activities.values()) {
                if (XposedHelpers.getBooleanField(record, "paused")) {
                    continue;
                }
                Object activity = XposedHelpers.getObjectField(record, "activity");
                if (activity instanceof Activity) {
                    return (Activity) activity;
                }
            }
        } catch (Throwable e) {
            Log.ex(e, "getTopActivity");
        }
        return null;
    }

    /**
     * Hook 目标 Activity 的 onActivityResult（取继承链上最先声明的方法，避免重复回调）
     */
    private static synchronized void hookOnActivityResult(Class<?> activityClass) {
        for (Class<?> clazz = activityClass; clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            Method method;
            try {
                method = clazz.getDeclaredMethod("onActivityResult", int.class, int.class, Intent.class);
            } catch (NoSuchMethodException e) {
                continue;
            }
            if (!HOOKED_ACTIVITY_RESULT.add(method)) {
                return;
            }
            XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if ((int) param.args[0] != REQUEST_PICK_FILE) {
                        return;
                    }
                    onPickedActivityResult((Activity) param.thisObject, (int) param.args[1], (Intent) param.args[2]);
                }
            });
            return;
        }
    }

    /**
     * 处理文件选择结果，按当前安装模式分发
     */
    private static void onPickedActivityResult(Activity activity, int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        try {
            Uri uri = data.getData();
            ClassLoader loader = EzXHelper.getSafeClassLoader();
            File file = Install.saveTmpFile(activity, uri, queryDisplayName(activity, uri));
            if (file == null) {
                Toast.makeText(activity, "读取文件失败", Toast.LENGTH_LONG).show();
                return;
            }
            switch (Save.status) {
                case APP:
                    Install.installApp(loader, activity, file);
                    break;
                case WATCHFACE:
                    Install.installWatchFace(loader, file, activity);
                    break;
                case FIRMWARE:
                    Install.invokeUpdate(loader, activity, file.getAbsolutePath());
                    break;
                default:
                    break;
            }
        } catch (Throwable e) {
            Log.ex(e, "onPickedActivityResult");
            Toast.makeText(activity, "处理文件失败: " + e, Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 查询文件选择结果的文件名
     */
    private static String queryDisplayName(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getString(0);
            }
        } catch (Throwable e) {
            Log.ex(e, "queryDisplayName");
        }
        return null;
    }

    @SuppressLint("DiscouragedApi")
    private static void loadHook(ClassLoader classLoader) throws ClassNotFoundException {
        // 使用关于页的 Activity 初始化 EzXHelper 的 context
        Class<?> clazzAboutActivity = ClassUtils.loadClass("com.xiaomi.fitness.about.AboutActivity", null);
        Method methodOnCreate = MethodFinder.fromClass(clazzAboutActivity).filterByName("onCreate").first();
        HookFactory.createMethodHook(methodOnCreate, hookFactory -> hookFactory.before(param -> EzXHelper.initAppContext((Activity) param.thisObject, false)));

        Method methodStartWebView = EntryPoint.findEntryPoint();
        if (methodStartWebView == null) {
            Log.ex("Current version is not supported", null);
            return;
        }

        Log.ix("Entry point " + methodStartWebView.toString(), null);

        HookFactory.createMethodHook(methodStartWebView, hookFactory -> hookFactory.before(param -> {
            // 获取用户协议字符串
            Context appContext = EzXHelper.getAppContext();
            Resources appResources = appContext.getResources();
            int identifierAboutPrivacyLicenseAgreement = appResources.getIdentifier("about_privacy_license_agreement", "string", EzXHelper.hostPackageName);
            String stringAboutPrivacyLicenseAgreement = appResources.getString(identifierAboutPrivacyLicenseAgreement);

            // 若匹配，则拦截跳转
            if (!stringAboutPrivacyLicenseAgreement.equals(param.args[1])) {
                return;
            }

            ClassLoader loader = EzXHelper.getSafeClassLoader();

            // 弹出选择当前安装模式
            Dialog dialog = createSelectDialog(loader, appContext);
            dialog.show();
            param.setResult(null);
        }));

        // 微信通话6s强提醒
        XposedHelpers.findAndHookMethod("com.xiaomi.fitness.notify.util.NotificationFilterHelper", classLoader, "isWeChatIncomingCall", "android.service.notification.StatusBarNotification", "java.lang.String", "java.lang.String", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                super.afterHookedMethod(param);
//                StatusBarNotification sbn = (StatusBarNotification) param.args[0];
                String title = (String) param.args[1];
                String text = (String) param.args[2];
                boolean isWeChatIncomingCall = (boolean) param.getResult();
//                XposedBridge.log(title + text + isWeChatIncomingCall);
                if (isWeChatIncomingCall && title != null && text != null) {
                    Class<?> BleNotifyModelClass = classLoader.loadClass("com.xiaomi.fitness.notify.BleNotifyModel");
                    Object bleNotifyModel = XposedHelpers.getStaticObjectField(BleNotifyModelClass, "INSTANCE");
                    XposedHelpers.callMethod(bleNotifyModel, "updatePhoneStatus", 1);
                    Class<?> InCallClass = classLoader.loadClass("com.xiaomi.fitness.settingitem.settingitem.InCall");
                    XposedHelpers.callMethod(bleNotifyModel, "addCallNotification", new Class<?>[]{String.class, String.class, int.class, InCallClass}, text, null, 1, null);

                    new Thread(() -> {
                        try {
                            Thread.sleep(6000);
                        } catch (InterruptedException ignored) {
                        }
                        XposedHelpers.callMethod(bleNotifyModel, "updatePhoneStatus", 0);
                        XposedHelpers.callMethod(bleNotifyModel, "alertInCallStop");
                    }).start();
                }
            }
        });

        // 补充通话提醒的过滤条件
        XposedHelpers.findAndHookMethod("com.xiaomi.fitness.notify.util.NotificationFilterHelper", classLoader, "isWechatNeedFilter", String.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                super.afterHookedMethod(param);
                if ((boolean) param.getResult()) return;
                String text = (String) param.args[0];
                // 登录 XX 电脑 （Windows，Mac，Linux）
                List<String> filter = Arrays.asList("登录 Windows 电脑", "登录 Mac 电脑", "登录 Linux 电脑", "更新准备中...");
                if (filter.contains(text)) {
                    param.setResult(true);
                }
                // 下载进度：X%
                if (text.matches("^下载进度：(100|[1-9]?\\d)%$")) {
                    param.setResult(true);
                }
            }
        });

        try {
            // 修复：新版本日程导入适配了ColorOS，但是启用条件为厂商是oppo，导致一加无开关
            // Lcom/xiaomi/fitness/sync/util/CalendarUtils;->getNormalReminder(Landroid/content/Context;Landroid/database/Cursor;)I
            XposedHelpers.findAndHookMethod("com.xiaomi.fitness.common.utils.RomUtils", classLoader, "isOppo", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    super.beforeHookedMethod(param);
                    if (Build.BRAND.toLowerCase().contains("oneplus") || Build.MANUFACTURER.toLowerCase().contains("oneplus")) {
                        param.setResult(true);
                    }
                }
            });
        } catch (NoSuchMethodError e) {
            Log.ex("OnePlus calendar import fix failed", e);
        }

        // FaceDesigner开关启用
        try {
            XposedHelpers.findAndHookMethod("com.xiaomi.fitness.watch.face.debug.designer.FaceDesignerFragment", classLoader, "onViewCreated", android.view.View.class, android.os.Bundle.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    super.afterHookedMethod(param);
                    Object binding = XposedHelpers.callMethod(param.thisObject, "getMBinding");

                    Class<?> targetClz = XposedHelpers.findClass("com.xiaomi.fitness.widget.SwitchButtonBindingTwoLineTextView", classLoader);
                    for (Field field : binding.getClass().getFields()) {
                        field.setAccessible(true);
                        if (targetClz.isAssignableFrom(field.getType())) {
                            field.setAccessible(true);
                            Object view = field.get(binding);
                            XposedHelpers.callMethod(view, "setEnable", true);
                        }
                    }
                }
            });
        } catch (NoSuchMethodError | Exception e) {
            Log.ex("FaceDesigner switch hook failed", e);
        }
    }

    private static final AtomicBoolean sHooked = new AtomicBoolean(false);

    /**
     * setInterruptionFilter调用方为小米运动健康时，伪装为系统，实现全局开关
     * 通知栏可能会显示为 “Android 系统”已开启免打扰
     * 如果不做此处理，当手机开免打扰+手环关免打扰时，手机上的免打扰会无法关闭，因为走的是规则模式，而手机打开的是全局开关
     * HyperOS高版本有做相关功能（ZenModeSyncHelper），不走这里，理论上hook了也没事
     * 手机上监听系统免打扰变化相关代码在API35仍旧生效，不需要做处理
     *
     * @param classLoader
     */
    private static void loadHookForApi35Zen(ClassLoader classLoader) {
        if (Build.VERSION.SDK_INT < 35) return;
        // 小米运动健康理论上也要判断一下版本是否大于3.45.0(345000)，暂时不管了
        // 如果要判断是不是支持小米专属勿扰同步的系统版本，可调用：
        // Lcom/xiaomi/fitness/devicesettings/common/zenmode/ZenModeSyncHelper;->isSupportZenRuleSync(Landroid/content/Context;)Z
        try {
            Log.ix("搜索 setInterruptionFilter...", null);

            Class<?> nmsClass = XposedHelpers.findClass("com.android.server.notification.NotificationManagerService", classLoader);

            XposedBridge.hookAllConstructors(nmsClass, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (sHooked.get()) return;

                    Object nmsInstance = param.thisObject;
                    if (nmsInstance == null) return;

                    Object mService;
                    try {
                        mService = XposedHelpers.getObjectField(nmsInstance, "mService");
                    } catch (Throwable t) {
                        return;
                    }

                    if (mService == null) {
                        return;
                    }

                    if (!sHooked.compareAndSet(false, true)) {
                        return;
                    }

                    Log.ix("mService 实例: " + mService.getClass().getName(), null);

                    try {
                        java.lang.reflect.Method method = mService.getClass().getDeclaredMethod(
                                "setInterruptionFilter",
                                String.class,
                                int.class,
                                boolean.class
                        );

                        // 找到后直接Hook
                        XposedBridge.hookMethod(method, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                String pkg = (String) param.args[0];

                                if ("com.xiaomi.wearable".equals(pkg) || "com.mi.health".equals(pkg)) {
                                    // 提权：切换为 System UID (1000)
                                    long token = android.os.Binder.clearCallingIdentity();
                                    param.setObjectExtra("binder_token", token);

                                    // 伪装：将包名强制篡改为 android
                                    param.args[0] = "android";
                                    Log.ix("SystemServer: 匹配到小米运动健康，已执行UID提权并伪装包名", null);
                                }
                            }

                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                Object tokenObj = param.getObjectExtra("binder_token");
                                if (tokenObj != null) {
                                    // 恢复UID身份
                                    android.os.Binder.restoreCallingIdentity((long) tokenObj);
                                }
                            }
                        });

                        Log.ix("SystemServer Hook 注入成功", null);

                    } catch (NoSuchMethodException t) {
                        Log.ex("setInterruptionFilter函数查找失败", t);
                        // 失败时允许下次重试
                        sHooked.set(false);
                    }
                }
            });

        } catch (Throwable t) {
            Log.ex("SystemServer Hook异常: ", t);
        }
    }

    private static void loadZenModeHook(XC_LoadPackage.LoadPackageParam loadPackageParam) {
        XSharedPreferences xsp = new XSharedPreferences(loadPackageParam.packageName, "wearable_debug_preferences");
        int mode = xsp.getInt("zen_sync_mode", 0);
        if (mode == 0) return;
        if (mode == 1) {
            // 显示系统设置-勿扰模式同步入口，并执行相关逻辑（旧版同步）
            try {
                XposedHelpers.findAndHookMethod("com.xiaomi.fitness.devicesettings.utils.ZenUtils", loadPackageParam.classLoader, "isSupportZenMode", loadPackageParam.classLoader.loadClass("com.xiaomi.fitness.device.manager.export.WearableDeviceModel"), new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                        super.beforeHookedMethod(param);
                        param.setResult(true);
                    }
                });
            } catch (NoSuchMethodError | Exception e) {
                Log.ex("Zen mode hook mode 1 failed", e);
            }
        } else if (mode == 2) {
            ZenSync.INSTANCE.hook(loadPackageParam);
        }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam loadPackageParam) throws ClassNotFoundException {
        String packageName = loadPackageParam.packageName;
        EzXHelper.setLogTag("WearableDebug");
        EzXHelper.setToastTag("WearableDebug");
        if ("android".equals(packageName) || "android".equals(loadPackageParam.processName)) {
            loadHookForApi35Zen(loadPackageParam.classLoader);
            return;
        }
        if (!"com.xiaomi.wearable".equals(packageName) && !"com.mi.health".equals(packageName)) {
            return;
        }
        EzXHelper.initHandleLoadPackage(loadPackageParam);
        DexKit.INSTANCE.initDexKit(loadPackageParam);
        DisableAd.interceptAd(loadPackageParam.classLoader);
        DisableAd.disableReport(loadPackageParam.classLoader);
        RnHealthCards.hook(loadPackageParam.classLoader);
        DisableAd.hideAqView(loadPackageParam.classLoader);
        DisableAd.disableFaceEntranceConfig(loadPackageParam.classLoader);

        DisableKeepLinkNotify.disableDeviceSystemRedDot(loadPackageParam.classLoader);
        DisableKeepLinkNotify.disableTabRedDot(loadPackageParam.classLoader);
        DisableKeepLinkNotify.disableDialog(loadPackageParam.classLoader);
        DisableKeepLinkNotify.disableUnlimitBanner(loadPackageParam.classLoader);

        loadZenModeHook(loadPackageParam);

        loadHook(loadPackageParam.classLoader);
        DexKit.INSTANCE.closeDexKit();
    }

    @Override
    public void handleInitPackageResources(XC_InitPackageResources.InitPackageResourcesParam resparam) throws Throwable {
        String packageName = resparam.packageName;
        if (!"com.xiaomi.wearable".equals(packageName) && !"com.mi.health".equals(packageName)) {
            return;
        }
        Res.init(resparam);
    }

    @Override
    public void initZygote(StartupParam startupParam) throws Throwable {
        EzXHelper.initZygote(startupParam);
    }
}
