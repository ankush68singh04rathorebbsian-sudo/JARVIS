window.JarvisEngine = {
  async save(key, value) {
    if (window.Capacitor?.Plugins?.JarvisBridge) {
      return window.Capacitor.Plugins.JarvisBridge.saveState({ key, value: JSON.stringify(value) });
    }
    localStorage.setItem("jarvis_" + key, JSON.stringify(value));
    return { ok: true };
  },
  async load(key, fallback = null) {
    if (window.Capacitor?.Plugins?.JarvisBridge) {
      const res = await window.Capacitor.Plugins.JarvisBridge.loadState({ key });
      return res?.value ? JSON.parse(res.value) : fallback;
    }
    const raw = localStorage.getItem("jarvis_" + key);
    return raw ? JSON.parse(raw) : fallback;
  },
  async initialize() {
    const platform = window.Capacitor?.getPlatform?.() || "web";
    await this.save("capacitor-runtime", { ready: true, platform, initializedAt: new Date().toISOString() });
    return { ready: true, platform };
  }
};
