package com.android.thememanager.module.detail.util;

import com.android.thememanager.ResourceContext;
import com.android.thememanager.basemodule.resource.model.Resource;
import com.android.thememanager.controller.ThemeController;
import com.android.thememanager.controller.online.DrmService;
import miui.drm.DrmManager;

public class ResourceRightsHelper {
    public static class CheckRightsTask {
        public void k(Void... args) {}
        public Object doInBackground(Object... args) { return null; }
    }

    public static DrmManager.DrmResult k(ResourceContext ctx, ThemeController tc, DrmService drm, Resource r) {
        return DrmManager.DrmResult.DRM_SUCCESS;
    }
}
