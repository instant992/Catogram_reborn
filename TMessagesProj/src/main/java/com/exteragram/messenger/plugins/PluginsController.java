package com.exteragram.messenger.plugins;

import com.exteragram.hook.HookHandle;
import de.robv.android.xposed.XC_MethodHook;
import java.util.*;

public final class PluginsController {
    private static final PluginsController INSTANCE = new PluginsController();
    public static PluginsController getInstance() { return INSTANCE; }
    private final Map<String, Map<Object,Runnable>> hooks = new HashMap<>();
    private final Set<String> observers = java.util.concurrent.ConcurrentHashMap.newKeySet();
    public void watchUpdates(String id) { observers.add(id); }
    public boolean hasObservers() { return !observers.isEmpty(); }

    public synchronized boolean isPluginActive(String id) { return hooks.containsKey(id); }
    public synchronized void begin(String id) { hooks.put(id, new LinkedHashMap<>()); }
    private synchronized void put(String id, Object handle, Runnable close) {
        if (isPluginActive(id)) hooks.get(id).put(handle, close);
        else close.run();
    }
    private synchronized void remove(String id, Object handle) {
        if (!isPluginActive(id)) return;
        Runnable close = hooks.get(id).remove(handle);
        if (close != null) close.run();
    }
    public void stop(String id) {
        observers.remove(id);
        Map<Object,Runnable> removed;
        synchronized (this) { removed = hooks.remove(id); }
        if (removed != null) for (Runnable close : removed.values()) {
            try { close.run(); } catch (Throwable ignored) {}
        }
    }
    public void addXposedHook(String id, XC_MethodHook.Unhook hook) { put(id, hook, hook::unhook); }
    public void addXposedHooks(String id, List<XC_MethodHook.Unhook> list) {
        for (XC_MethodHook.Unhook hook : list) addXposedHook(id, hook);
    }
    public void removeXposedHook(String id, XC_MethodHook.Unhook hook) { remove(id, hook); }
    public void addPartialHook(String id, HookHandle hook) { put(id, hook, hook::unhook); }
    public void removePartialHook(String id, HookHandle hook) { remove(id, hook); }
}
