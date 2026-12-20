package com.jarvis.capacitor;

import android.content.Context;
import android.content.SharedPreferences;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "JarvisBridge")
public class JarvisBridgePlugin extends Plugin {
    private static final String PREFS = "jarvis_capacitor_vault";

    @PluginMethod
    public void saveState(PluginCall call) {
        String key = call.getString("key", "default");
        String value = call.getString("value", "");
        SharedPreferences prefs = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putString(key, value).apply();
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void loadState(PluginCall call) {
        String key = call.getString("key", "default");
        SharedPreferences prefs = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        JSObject ret = new JSObject();
        ret.put("value", prefs.getString(key, ""));
        call.resolve(ret);
    }
}
