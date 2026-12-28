// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.gitucc.edgenewbing;

import android.content.Context;
import android.util.ArrayMap;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedModule;

public class EdgeNewBingModule extends XposedModule {

    private static final String TAG = "EdgeNewBing";

    private static final String HOOK_ID_COMMAND_LINE_INIT = "command_line_init";
    private static final String HOOK_ID_LOCALE_COUNTRY = "locale_country";
    private static final String HOOK_ID_PREFS_READ_BOOL = "prefs_read_boolean";
    private static final String HOOK_ID_GURL_CTOR = "gurl_string_ctor";
    private static final String HOOK_ID_SPLIT_CONTEXT = "bundle_split_context";
    private static final String HOOK_ID_TAB_LOAD_URL = "tab_impl_load_url";

    private static final String CLASS_COMMAND_LINE = "org.chromium.base.CommandLine";
    private static final String CLASS_LOCALE_UTILS = "org.chromium.base.LocaleUtils";
    private static final String CLASS_SHARED_PREFS_MANAGER =
            "org.chromium.base.shared_preferences.SharedPreferencesManager";
    private static final String CLASS_GURL = "org.chromium.url.GURL";
    private static final String CLASS_BUNDLE_UTILS = "org.chromium.base.BundleUtils";
    private static final String CLASS_TAB = "org.chromium.chrome.browser.tab.Tab";
    private static final String CLASS_TAB_IMPL = "org.chromium.chrome.browser.tab.TabImpl";
    private static final String CLASS_LOAD_URL_PARAMS =
            "org.chromium.content_public.browser.LoadUrlParams";

    private static final String STATE_PROCESS_NAME = "processName";
    private static final String STATE_CLASS_LOADER = "classLoader";
    private static final String STATE_CHROME_CLASS_LOADER = "chromeClassLoader";

    private volatile String processName;
    private volatile ClassLoader appClassLoader;
    private volatile ClassLoader chromeClassLoader;
    private final Object tabHookLock = new Object();
    private volatile boolean tabLoadUrlInstalled;
    private final ThreadLocal<Boolean> sawWwwBingInLoadUrl = new ThreadLocal<>();
    private final AtomicBoolean switchesAppliedLogged = new AtomicBoolean(false);

    public EdgeNewBingModule() {
    }

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        processName = param.getProcessName();
        if (EdgePatchPolicy.isMainEdgeProcess(processName)) {
            log(Log.INFO, TAG, "Loaded in process: " + processName);
        }
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage()
                || !EdgePatchPolicy.isMainEdgeProcess(processName)
                || !processName.equals(param.getPackageName())) {
            return;
        }
        appClassLoader = param.getClassLoader();
        installOrUpdateHooks(appClassLoader, Collections.emptyMap(), false);
    }

    @Override
    public boolean onHotReloading(HotReloadingParam param) {
        HashMap<String, Object> state = new HashMap<>(3);
        state.put(STATE_PROCESS_NAME, processName);
        state.put(STATE_CLASS_LOADER, appClassLoader);
        state.put(STATE_CHROME_CLASS_LOADER, chromeClassLoader);
        param.setSavedInstanceState(state);
        if (EdgePatchPolicy.isMainEdgeProcess(processName)) {
            log(Log.INFO, TAG, "onHotReloading in process: " + processName);
        }
        return true;
    }

    @Override
    public void onHotReloaded(HotReloadedParam param) {
        String restoredProcess = param.getProcessName();
        ClassLoader restoredClassLoader = null;
        ClassLoader restoredChromeClassLoader = null;

        Object saved = param.getSavedInstanceState();
        if (saved instanceof Map<?, ?> map) {
            if (restoredProcess == null && map.get(STATE_PROCESS_NAME) instanceof String p) {
                restoredProcess = p;
            }
            if (map.get(STATE_CLASS_LOADER) instanceof ClassLoader cl) {
                restoredClassLoader = cl;
            }
            if (map.get(STATE_CHROME_CLASS_LOADER) instanceof ClassLoader ccl) {
                restoredChromeClassLoader = ccl;
            }
        }

        processName = restoredProcess;
        appClassLoader = restoredClassLoader;
        chromeClassLoader = restoredChromeClassLoader;

        if (!EdgePatchPolicy.isMainEdgeProcess(processName)) {
            for (HookHandle handle : param.getOldHookHandles()) {
                safeUnhook(handle);
            }
            return;
        }

        Map<String, HookHandle> oldById = new HashMap<>();
        for (HookHandle handle : param.getOldHookHandles()) {
            String id = handle.getId();
            if (id != null && !oldById.containsKey(id)) {
                oldById.put(id, handle);
            } else {
                safeUnhook(handle);
            }
        }

        installOrUpdateHooks(appClassLoader, oldById, true);
    }

    private void installOrUpdateHooks(
            ClassLoader classLoader,
            Map<String, HookHandle> oldHandles,
            boolean isHotReload
    ) {
        Map<String, HookHandle> remaining = new HashMap<>(oldHandles);
        int active = 0;

        if (classLoader != null) {
            // 1. CommandLine init hook (+ immediate catch-up if already initialized)
            CommandLineHandles clHandles = resolveCommandLine(classLoader);
            if (clHandles != null) {
                Hooker clHooker = chain -> {
                    Object result = chain.proceed();
                    applyCommandLineSwitches(clHandles);
                    return result;
                };
                if (installHook(HOOK_ID_COMMAND_LINE_INIT, clHandles.initMethod(), clHooker, remaining)) {
                    active++;
                }
                if (isCommandLineInitialized(clHandles)) {
                    applyCommandLineSwitches(clHandles);
                }
            }

            // 2. LocaleUtils.getDefaultCountryCode()
            Method localeMethod = findMethod(classLoader, CLASS_LOCALE_UTILS, "getDefaultCountryCode");
            Hooker localeHooker = chain -> {
                Object result = chain.proceed();
                if (result instanceof String country) {
                    return EdgePatchPolicy.normalizeCountryCode(country);
                }
                return result;
            };
            if (installHook(HOOK_ID_LOCALE_COUNTRY, localeMethod, localeHooker, remaining)) {
                active++;
            }

            // 3. SharedPreferencesManager.readBoolean(String, boolean)
            Method readBoolMethod = findMethod(
                    classLoader, CLASS_SHARED_PREFS_MANAGER, "readBoolean", String.class, boolean.class);
            Hooker prefsHooker = chain -> {
                if (EdgePatchPolicy.shouldForceTruePreference(chain.getArg(0))) {
                    return Boolean.TRUE;
                }
                return chain.proceed();
            };
            if (installHook(HOOK_ID_PREFS_READ_BOOL, readBoolMethod, prefsHooker, remaining)) {
                active++;
            }

            // 4. GURL(String) constructor: revert www.bing.com -> cn.bing.com inside TabImpl.loadUrl
            Constructor<?> gurlCtor = findConstructor(classLoader, CLASS_GURL, String.class);
            Hooker gurlHooker = chain -> {
                Boolean saw = sawWwwBingInLoadUrl.get();
                if (saw == null) {
                    return chain.proceed();
                }
                if (chain.getArg(0) instanceof String spec) {
                    if (EdgePatchPolicy.isWwwBingHttpUrl(spec)) {
                        sawWwwBingInLoadUrl.set(Boolean.TRUE);
                        return chain.proceed();
                    }
                    if (Boolean.TRUE.equals(saw)) {
                        String reverted = EdgePatchPolicy.rewriteCnBingToWww(spec);
                        if (reverted != null) {
                            sawWwwBingInLoadUrl.set(Boolean.FALSE);
                            return chain.proceed(new Object[]{reverted});
                        }
                    }
                }
                return chain.proceed();
            };
            if (installHook(HOOK_ID_GURL_CTOR, gurlCtor, gurlHooker, remaining)) {
                active++;
            }

            // 5. TabImpl.<loadUrl>(LoadUrlParams) (in "chrome" isolated split or base ClassLoader)
            if (installTabLoadUrlOrSplitBridge(classLoader, remaining)) {
                active++;
            }
        }

        int unhooked = 0;
        for (HookHandle handle : remaining.values()) {
            safeUnhook(handle);
            unhooked++;
        }

        if (isHotReload) {
            log(Log.INFO, TAG, "onHotReloaded: active=" + active + ", unhooked=" + unhooked);
        } else {
            log(Log.INFO, TAG, "Hooks installed: active=" + active);
        }
    }

    private boolean installTabLoadUrlOrSplitBridge(
            ClassLoader baseClassLoader,
            Map<String, HookHandle> remaining
    ) {
        ClassLoader candidateCl = resolveExistingChromeClassLoader(baseClassLoader);
        Method tabLoadUrlMethod = candidateCl != null
                ? resolveTabLoadUrlMethod(candidateCl, baseClassLoader)
                : null;

        if (tabLoadUrlMethod != null) {
            synchronized (tabHookLock) {
                boolean ok = installHook(
                        HOOK_ID_TAB_LOAD_URL,
                        tabLoadUrlMethod,
                        createTabLoadUrlHooker(),
                        remaining
                );
                if (ok) {
                    chromeClassLoader = candidateCl;
                    tabLoadUrlInstalled = true;
                }
                return ok;
            }
        }

        // "chrome" split is not loaded yet; hook BundleUtils.b(String) to catch its ClassLoader.
        Method splitContextMethod = resolveBundleCreateSplitContext(baseClassLoader);
        Hooker splitHooker = chain -> {
            Object result = chain.proceed();
            if (!tabLoadUrlInstalled
                    && EdgePatchPolicy.CHROME_SPLIT_NAME.equals(chain.getArg(0))
                    && result instanceof Context ctx) {
                tryInstallLazyTabLoadUrlHook(ctx.getClassLoader(), baseClassLoader);
            }
            return result;
        };
        return installHook(HOOK_ID_SPLIT_CONTEXT, splitContextMethod, splitHooker, remaining);
    }

    private void tryInstallLazyTabLoadUrlHook(ClassLoader splitCl, ClassLoader baseClassLoader) {
        if (splitCl == null) {
            return;
        }
        synchronized (tabHookLock) {
            if (tabLoadUrlInstalled) {
                return;
            }
            Method target = resolveTabLoadUrlMethod(splitCl, baseClassLoader);
            if (target == null) {
                return;
            }
            if (installHook(
                    HOOK_ID_TAB_LOAD_URL,
                    target,
                    createTabLoadUrlHooker(),
                    Collections.emptyMap()
            )) {
                chromeClassLoader = splitCl;
                tabLoadUrlInstalled = true;
                log(Log.INFO, TAG, "Installed " + HOOK_ID_TAB_LOAD_URL + " on " + target.getName());
            }
        }
    }

    private Hooker createTabLoadUrlHooker() {
        return chain -> {
            Boolean prev = sawWwwBingInLoadUrl.get();
            sawWwwBingInLoadUrl.set(Boolean.FALSE);
            try {
                return chain.proceed();
            } finally {
                if (prev == null) {
                    sawWwwBingInLoadUrl.remove();
                } else {
                    sawWwwBingInLoadUrl.set(prev);
                }
            }
        };
    }

    private void safeUnhook(HookHandle handle) {
        try {
            handle.unhook();
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to unhook " + handle.getId(), t);
        }
    }

    private boolean installHook(
            String id,
            Executable target,
            Hooker hooker,
            Map<String, HookHandle> remaining
    ) {
        if (target == null) {
            return false;
        }
        HookHandle old = remaining.isEmpty() ? null : remaining.remove(id);
        if (old != null) {
            try {
                old.replaceHook(hooker);
                return true;
            } catch (Throwable t) {
                log(Log.ERROR, TAG, "Failed to replace hook " + id + "; reinstalling", t);
                safeUnhook(old);
            }
        }
        try {
            hook(target)
                    .setId(id)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(hooker);
            return true;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to install hook " + id + " on " + target, t);
            return false;
        }
    }

    private CommandLineHandles resolveCommandLine(ClassLoader classLoader) {
        try {
            Class<?> cls = Class.forName(CLASS_COMMAND_LINE, false, classLoader);

            Field singletonField = null;
            for (Field f : cls.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == cls) {
                    if (singletonField != null) {
                        log(Log.WARN, TAG, "Multiple CommandLine singleton candidates found");
                        return null;
                    }
                    singletonField = f;
                }
            }

            Method initMethod = null;
            Method appendSwitchMethod = null;
            Method isInitializedMethod = null;
            boolean ambiguousIsInitialized = false;

            for (Method m : cls.getDeclaredMethods()) {
                if (m.isSynthetic() || m.isBridge()) {
                    continue;
                }
                int mods = m.getModifiers();
                Class<?>[] params = m.getParameterTypes();
                Class<?> ret = m.getReturnType();

                if (Modifier.isStatic(mods)
                        && ret == void.class
                        && params.length == 1
                        && params[0] == String[].class) {
                    if (initMethod != null) {
                        log(Log.WARN, TAG, "Multiple CommandLine init candidates found");
                        return null;
                    }
                    initMethod = m;
                } else if (!Modifier.isStatic(mods)
                        && ret == void.class
                        && params.length == 2
                        && params[0] == String.class
                        && params[1] == String.class) {
                    if (appendSwitchMethod != null) {
                        log(Log.WARN, TAG, "Multiple CommandLine appendSwitch candidates found");
                        return null;
                    }
                    appendSwitchMethod = m;
                } else if (Modifier.isStatic(mods)
                        && ret == boolean.class
                        && params.length == 0
                        && !"wasFlagsLoadedFromFile".equals(m.getName())) {
                    if (isInitializedMethod != null || ambiguousIsInitialized) {
                        if (!ambiguousIsInitialized) {
                            log(Log.WARN, TAG, "Multiple CommandLine isInitialized candidates found");
                        }
                        isInitializedMethod = null;
                        ambiguousIsInitialized = true;
                    } else {
                        isInitializedMethod = m;
                    }
                }
            }

            if (singletonField == null || initMethod == null || appendSwitchMethod == null) {
                log(Log.WARN, TAG, "Incomplete CommandLine reflection match: singleton="
                        + (singletonField != null) + ", init=" + (initMethod != null)
                        + ", append=" + (appendSwitchMethod != null));
                return null;
            }

            singletonField.setAccessible(true);
            appendSwitchMethod.setAccessible(true);
            if (isInitializedMethod != null) {
                isInitializedMethod.setAccessible(true);
            }
            return new CommandLineHandles(singletonField, initMethod, appendSwitchMethod, isInitializedMethod);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to resolve " + CLASS_COMMAND_LINE, t);
            return null;
        }
    }

    private boolean isCommandLineInitialized(CommandLineHandles handles) {
        if (handles.isInitializedMethod() == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(handles.isInitializedMethod().invoke(null));
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to query CommandLine initialization state", t);
            return false;
        }
    }

    private void applyCommandLineSwitches(CommandLineHandles handles) {
        try {
            Object instance = handles.singletonField().get(null);
            if (instance == null) {
                return;
            }
            handles.appendSwitchMethod().invoke(
                    instance,
                    EdgePatchPolicy.BING_BASE_URL_SWITCH,
                    EdgePatchPolicy.BING_INTERNATIONAL_BASE_URL
            );

            if (switchesAppliedLogged.compareAndSet(false, true)) {
                log(Log.INFO, TAG, "Applied --" + EdgePatchPolicy.BING_BASE_URL_SWITCH
                        + "=" + EdgePatchPolicy.BING_INTERNATIONAL_BASE_URL);
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to apply CommandLine switches", t);
        }
    }

    private ClassLoader resolveExistingChromeClassLoader(ClassLoader baseClassLoader) {
        ClassLoader restored = chromeClassLoader;
        if (restored != null && canLoadClass(restored, CLASS_TAB_IMPL)) {
            return restored;
        }
        ClassLoader fromBundle = lookupChromeClassLoaderFromBundleUtils(baseClassLoader);
        if (fromBundle != null && canLoadClass(fromBundle, CLASS_TAB_IMPL)) {
            return fromBundle;
        }
        if (canLoadClass(baseClassLoader, CLASS_TAB_IMPL)) {
            return baseClassLoader;
        }
        return null;
    }

    private ClassLoader lookupChromeClassLoaderFromBundleUtils(ClassLoader baseClassLoader) {
        try {
            Class<?> bundleUtilsCls = Class.forName(CLASS_BUNDLE_UTILS, false, baseClassLoader);
            Field arrayMapField = null;
            for (Field f : bundleUtilsCls.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == ArrayMap.class) {
                    if (arrayMapField != null) {
                        log(Log.WARN, TAG, "Multiple BundleUtils ArrayMap fields found");
                        return null;
                    }
                    arrayMapField = f;
                }
            }
            if (arrayMapField == null) {
                return null;
            }
            arrayMapField.setAccessible(true);
            Object mapObj = arrayMapField.get(null);
            if (!(mapObj instanceof ArrayMap<?, ?> map)) {
                return null;
            }
            synchronized (map) {
                Object value = map.get(EdgePatchPolicy.CHROME_SPLIT_NAME);
                return value instanceof ClassLoader cl ? cl : null;
            }
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to inspect " + CLASS_BUNDLE_UTILS + " split cache", t);
            return null;
        }
    }

    private Method resolveBundleCreateSplitContext(ClassLoader baseClassLoader) {
        try {
            Class<?> bundleUtilsCls = Class.forName(CLASS_BUNDLE_UTILS, false, baseClassLoader);
            Method match = null;
            for (Method m : bundleUtilsCls.getDeclaredMethods()) {
                if (m.isSynthetic() || m.isBridge()) {
                    continue;
                }
                int mods = m.getModifiers();
                Class<?>[] params = m.getParameterTypes();
                if (Modifier.isStatic(mods)
                        && m.getReturnType() == Context.class
                        && params.length == 1
                        && params[0] == String.class) {
                    if (match != null) {
                        log(Log.WARN, TAG, "Multiple BundleUtils (String)->Context candidates found");
                        return null;
                    }
                    match = m;
                }
            }
            if (match == null) {
                log(Log.WARN, TAG, "No BundleUtils (String)->Context method found");
            }
            return match;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to resolve " + CLASS_BUNDLE_UTILS, t);
            return null;
        }
    }

    private Method resolveTabLoadUrlMethod(ClassLoader splitClassLoader, ClassLoader baseClassLoader) {
        try {
            Class<?> loadUrlParamsCls = loadClassWithFallback(
                    CLASS_LOAD_URL_PARAMS, splitClassLoader, baseClassLoader);
            Class<?> tabCls = Class.forName(CLASS_TAB, false, splitClassLoader);
            Class<?> tabImplCls = Class.forName(CLASS_TAB_IMPL, false, splitClassLoader);

            Method tabMethod = null;
            for (Method m : tabCls.getDeclaredMethods()) {
                if (m.isSynthetic() || m.isBridge()) {
                    continue;
                }
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 1
                        && params[0] == loadUrlParamsCls
                        && m.getReturnType() != void.class) {
                    if (tabMethod != null) {
                        log(Log.WARN, TAG, "Multiple Tab non-void (LoadUrlParams) candidates found");
                        return null;
                    }
                    tabMethod = m;
                }
            }
            if (tabMethod == null) {
                log(Log.WARN, TAG, "No Tab non-void (LoadUrlParams) method found");
                return null;
            }
            return tabImplCls.getDeclaredMethod(tabMethod.getName(), loadUrlParamsCls);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to resolve " + CLASS_TAB_IMPL + " loadUrl", t);
            return null;
        }
    }

    private static boolean canLoadClass(ClassLoader classLoader, String className) {
        try {
            Class.forName(className, false, classLoader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Class<?> loadClassWithFallback(
            String className,
            ClassLoader primary,
            ClassLoader fallback
    ) throws ClassNotFoundException {
        try {
            return Class.forName(className, false, primary);
        } catch (ClassNotFoundException e) {
            return Class.forName(className, false, fallback);
        }
    }

    private Constructor<?> findConstructor(
            ClassLoader classLoader,
            String className,
            Class<?>... parameterTypes
    ) {
        try {
            Class<?> cls = Class.forName(className, false, classLoader);
            return cls.getDeclaredConstructor(parameterTypes);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to resolve " + className + ".<init>", t);
            return null;
        }
    }

    private Method findMethod(
            ClassLoader classLoader,
            String className,
            String methodName,
            Class<?>... parameterTypes
    ) {
        try {
            Class<?> cls = Class.forName(className, false, classLoader);
            return cls.getDeclaredMethod(methodName, parameterTypes);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to resolve " + className + "." + methodName, t);
            return null;
        }
    }

    private record CommandLineHandles(
            Field singletonField,
            Method initMethod,
            Method appendSwitchMethod,
            Method isInitializedMethod
    ) {
    }
}
