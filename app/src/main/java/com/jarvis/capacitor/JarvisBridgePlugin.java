package com.jarvis.capacitor;

import android.content.Context;
import android.content.SharedPreferences;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.jarvis.android.ProviderConfigStore;
import kotlin.Pair;

/**
 * Encrypted Capacitor bridge store backed by Android Keystore AES-256-GCM
 * via {@link ProviderConfigStore}, ensuring bridge state is never stored in plaintext.
 */
@CapacitorPlugin(name = "JarvisBridge")
public class JarvisBridgePlugin extends Plugin {
    private static final String PREFS = "jarvis_capacitor_vault";

    @PluginMethod
    public void saveState(PluginCall call) {
        String key = call.getString("key", "default");
        String value = call.getString("value", "");
        if (key == null || key.isBlank()) {
            call.reject("Key must not be empty.");
            return;
        }
        try {
            Pair<String, String> sealed = ProviderConfigStore.INSTANCE.encryptLocal(value != null ? value : "");
            SharedPreferences prefs = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            prefs.edit()
                .putString("ct_" + key, sealed.getFirst())
                .putString("iv_" + key, sealed.getSecond())
                .remove(key)
                .apply();
            JSObject ret = new JSObject();
            ret.put("ok", true);
            call.resolve(ret);
        } catch (Exception err) {
            call.reject("Failed to encrypt state.");
        }
    }

    @PluginMethod
    public void loadState(PluginCall call) {
        String key = call.getString("key", "default");
        if (key == null || key.isBlank()) {
            call.reject("Key must not be empty.");
            return;
        }
        SharedPreferences prefs = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String ct = prefs.getString("ct_" + key, null);
        String iv = prefs.getString("iv_" + key, null);
        String decrypted = (ct != null && iv != null)
            ? ProviderConfigStore.INSTANCE.decryptLocal(ct, iv)
            : null;
        JSObject ret = new JSObject();
        ret.put("value", decrypted != null ? decrypted : "");
        call.resolve(ret);
    }
}
