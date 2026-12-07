package com.superyao.backhold;

import io.github.libxposed.api.XposedModule;

/** LSPosed 入口：只处理 SystemUI 进程。 */
public final class XposedEntry extends XposedModule {
    private boolean mainSystemUi;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        mainSystemUi = "com.android.systemui".equals(param.getProcessName());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (mainSystemUi && param.isFirstPackage() && "com.android.systemui".equals(param.getPackageName())) {
            SideGestureHook.install(this, param.getClassLoader());
        }
    }
}
