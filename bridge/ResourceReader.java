package dev.themekeep.bridge;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Extracts local theme candidate metadata from Theme Manager model instances. */
public final class ResourceReader {
    private final Method childPath;
    private final Constructor<?> childResolver;
    private final String contentRoot;
    private final Class<?> context;
    private final Method newContext;
    private final Class<?> related;
    private final Class<?> resource;
    private final Method rootPath;
    private final Constructor<?> rootResolver;
    private final Method targetPath;

    public ResourceReader(ClassLoader classLoader) throws Exception {
        this(classLoader, BridgeManifest.contentRoot());
    }

    public ResourceReader(ClassLoader classLoader, String contentRoot) throws Exception {
        if (contentRoot == null || contentRoot.isEmpty()) {
            throw new IllegalArgumentException("empty content root");
        }
        this.contentRoot = contentRoot;
        Class<?> resourceCls = Class.forName("com.android.thememanager.basemodule.resource.model.Resource", false, classLoader);
        this.resource = resourceCls;
        Class<?> contextCls = Class.forName("com.android.thememanager.ResourceContext", false, classLoader);
        this.context = contextCls;
        Class<?> relatedCls = Class.forName("com.android.thememanager.basemodule.resource.model.RelatedResource", false, classLoader);
        this.related = relatedCls;
        Class<?> newContextCls = Class.forName("com.android.thememanager.basemodule.resource.NewResourceContext", false, classLoader);
        Class<?> resolverCls = Class.forName("com.android.thememanager.model.ResourceResolver", false, classLoader);
        Class<?> relatedResolverCls = Class.forName("com.android.thememanager.basemodule.resource.RelatedResourceResolver", false, classLoader);
        this.rootResolver = resolverCls.getConstructor(resourceCls, contextCls);
        this.childResolver = relatedResolverCls.getConstructor(relatedCls, newContextCls);
        this.newContext = newContextCls.getMethod("getInstance", String.class);
        this.rootPath = resolverCls.getMethod("getContentPath");
        this.childPath = relatedResolverCls.getMethod("k");
        this.targetPath = Class.forName("com.android.thememanager.basemodule.constants.ConstantsHelper", false, classLoader).getMethod("x2", String.class);
    }

    /** Invokes a zero-argument public method on target safely for diagnostics or getters. */
    public static Object callNoArg(Object target, String methodName) throws Exception {
        if (target == null) {
            throw new IllegalArgumentException("null target for " + methodName);
        }
        return target.getClass().getMethod(methodName).invoke(target);
    }

    private static boolean empty(Object obj) {
        return obj == null || "".equals(obj);
    }

    private static String str(Object obj) {
        if (obj == null) {
            return "";
        }
        if (obj instanceof String) {
            return (String) obj;
        }
        throw new IllegalArgumentException("string");
    }

    private static void field(StringBuilder sb, Object obj) {
        String s = str(obj);
        int encodedLen = Integer.toString(s.length()).length() + s.length() + 2;
        if (s.length() > 8192 || sb.length() > 65536 - encodedLen) {
            throw new IllegalArgumentException("metadata limit");
        }
        sb.append(s.length());
        sb.append(':');
        sb.append(s);
        sb.append(';');
    }

    private static void extra(StringBuilder sb, Object obj) {
        if (obj == null) {
            field(sb, "");
            return;
        }
        if (obj instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) obj;
            if (map.size() <= 64) {
                TreeMap<String, String> sorted = new TreeMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (!(entry.getKey() instanceof String) || !(entry.getValue() instanceof String)) {
                        throw new IllegalArgumentException("extra metadata types");
                    }
                    sorted.put((String) entry.getKey(), (String) entry.getValue());
                }
                for (Map.Entry<String, String> entry : sorted.entrySet()) {
                    field(sb, entry.getKey());
                    field(sb, entry.getValue());
                }
                field(sb, "end-extra");
                return;
            }
        }
        throw new IllegalArgumentException("extra metadata");
    }

    private static boolean rawPathAllowed(Object obj, String expected) {
        return empty(obj) || expected.equals(obj);
    }

    private String expected(String kind, String code, String id) {
        String prefix = this.contentRoot.replace("/content/", "/" + kind + "/");
        return prefix + code + "/" + id + ("content".equals(kind) ? ".mrc" : ".mrm");
    }

    public BridgePolicy.Candidate read(Object contextObj, Object resourceObj) throws Exception {
        if (!this.context.isInstance(contextObj) || !this.resource.isInstance(resourceObj)) {
            return null;
        }
        String rootCode = str(callNoArg(contextObj, "getResourceCode"));
        String rootId = str(callNoArg(resourceObj, "getLocalId"));
        String hash = str(callNoArg(resourceObj, "getHash"));
        if (!BridgePolicy.validCode(rootCode) || !BridgePolicy.validId(rootId)) {
            return null;
        }
        boolean isLocal = empty(callNoArg(resourceObj, "getOnlineId")) && empty(callNoArg(resourceObj, "getProductId"));
        String resolvedRootPath = str(this.rootPath.invoke(this.rootResolver.newInstance(resourceObj, contextObj)));
        isLocal = isLocal
                && rawPathAllowed(callNoArg(resourceObj, "getContentPath"), expected("content", rootCode, rootId))
                && rawPathAllowed(callNoArg(resourceObj, "getMetaPath"), expected("meta", rootCode, rootId))
                && empty(callNoArg(resourceObj, "getRightsPath"));
        StringBuilder metadata = new StringBuilder();
        extra(metadata, callNoArg(resourceObj, "getExtraMeta"));
        Object parentsObj = callNoArg(resourceObj, "getParentResources");
        if (parentsObj != null) {
            if (!(parentsObj instanceof List)) {
                return null;
            }
            List<?> parents = (List<?>) parentsObj;
            if (parents.size() > 256) {
                return null;
            }
            for (Object parent : parents) {
                if (!this.related.isInstance(parent)) {
                    return null;
                }
                field(metadata, callNoArg(parent, "getResourceCode"));
                field(metadata, callNoArg(parent, "getLocalId"));
                field(metadata, callNoArg(parent, "getContentPath"));
                field(metadata, callNoArg(parent, "getMetaPath"));
                extra(metadata, callNoArg(parent, "getExtraMeta"));
            }
        }
        Object subObj = callNoArg(resourceObj, "getSubResources");
        if (subObj != null && !(subObj instanceof List)) {
            return null;
        }
        List<?> subResources = subObj == null ? Collections.emptyList() : (List<?>) subObj;
        ArrayList<BridgePolicy.Component> components = new ArrayList<>();
        if ("theme".equals(rootCode)) {
            if (subResources.isEmpty() || subResources.size() > 256) {
                return null;
            }
            Object childContext = this.newContext.invoke(null, rootCode);
            for (Object child : subResources) {
                if (!this.related.isInstance(child)) {
                    return null;
                }
                String childCode = str(callNoArg(child, "getResourceCode"));
                String childId = str(callNoArg(child, "getLocalId"));
                if (!BridgePolicy.validCode(childCode) || !BridgePolicy.validId(childId)) {
                    return null;
                }
                isLocal = isLocal
                        && rawPathAllowed(callNoArg(child, "getContentPath"), expected("content", childCode, childId))
                        && rawPathAllowed(callNoArg(child, "getMetaPath"), expected("meta", childCode, childId));
                extra(metadata, callNoArg(child, "getExtraMeta"));
                String childContentPath = str(this.childPath.invoke(this.childResolver.newInstance(child, childContext)));
                String targetPath = str(this.targetPath.invoke(null, childCode));
                components.add(new BridgePolicy.Component(childCode, childId, childContentPath, targetPath));
            }
        } else {
            if (!subResources.isEmpty()) {
                return null;
            }
            String targetPath = str(this.targetPath.invoke(null, rootCode));
            components.add(new BridgePolicy.Component(rootCode, rootId, resolvedRootPath, targetPath));
        }
        return new BridgePolicy.Candidate(rootId, hash, rootCode, resolvedRootPath, metadata.toString(), isLocal, components);
    }
}
