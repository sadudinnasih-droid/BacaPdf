package id.bacapdf.app;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@CapacitorPlugin(name = "NativeTts")
public class NativeTtsPlugin extends Plugin {

    private static final String GOOGLE_TTS_PKG = "com.google.android.tts";
    private static final int MAX_CHUNK_LEN = 3200;

    private TextToSpeech defaultTts;
    private TextToSpeech googleTts;
    private boolean defaultReady = false;
    private boolean defaultInitDone = false;
    private boolean googleReady = false;
    private boolean googleInitDone = false;

    private final Object lock = new Object();
    private final List<Runnable> pendingActions = new ArrayList<>();
    private final List<SpeechSegment> queue = new ArrayList<>();

    private int queueIndex = 0;
    private int currentSessionId = 0;
    private float currentRate = 1.0f;
    private float currentPitch = 1.0f;
    private TextToSpeech activeEngine = null;

    private static class SpeechSegment {
        final String text;
        final String lang;
        final String voiceName;

        SpeechSegment(String text, String lang, String voiceName) {
            this.text = text;
            this.lang = lang;
            this.voiceName = voiceName;
        }
    }

    @Override
    public void load() {
        super.load();
        ensureEnginesInitialized();
    }

    private void ensureEnginesInitialized() {
        if (getActivity() == null) return;
        getActivity().runOnUiThread(() -> {
            if (defaultTts == null) {
                defaultTts = new TextToSpeech(getContext(), status -> {
                    synchronized (lock) {
                        defaultInitDone = true;
                        defaultReady = (status == TextToSpeech.SUCCESS);
                        if (defaultReady && defaultTts != null) {
                            configureEngine(defaultTts);
                            String defPkg = "";
                            try {
                                defPkg = defaultTts.getDefaultEngine();
                            } catch (Exception ignored) {}

                            if (!GOOGLE_TTS_PKG.equals(defPkg) && isPackageInstalled(GOOGLE_TTS_PKG)) {
                                initGoogleEngineLocked();
                            } else {
                                googleInitDone = true;
                            }
                        } else {
                            if (isPackageInstalled(GOOGLE_TTS_PKG)) {
                                initGoogleEngineLocked();
                            } else {
                                googleInitDone = true;
                            }
                        }
                        flushPendingIfReadyLocked();
                    }
                });
            }
        });
    }

    private void initGoogleEngineLocked() {
        if (googleTts != null) return;
        if (getActivity() == null) {
            googleInitDone = true;
            return;
        }
        getActivity().runOnUiThread(() -> {
            synchronized (lock) {
                if (googleTts != null) return;
                googleTts = new TextToSpeech(getContext(), status -> {
                    synchronized (lock) {
                        googleInitDone = true;
                        googleReady = (status == TextToSpeech.SUCCESS);
                        if (googleReady && googleTts != null) {
                            configureEngine(googleTts);
                        }
                        flushPendingIfReadyLocked();
                    }
                }, GOOGLE_TTS_PKG);
            }
        });
    }

    private void configureEngine(TextToSpeech engine) {
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
            engine.setAudioAttributes(attrs);
        } catch (Exception ignored) {}

        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
                if (!isCurrentUtterance(utteranceId)) return;
                emitState("start", null, null);
            }

            @Override
            public void onDone(String utteranceId) {
                if (!isCurrentUtterance(utteranceId)) return;
                advanceQueue(utteranceId);
            }

            @Override
            @Deprecated
            public void onError(String utteranceId) {
                if (!isCurrentUtterance(utteranceId)) return;
                handleUtteranceError(utteranceId, "Gagal memutar suara pada perangkat.");
            }

            @Override
            public void onError(String utteranceId, int errorCode) {
                if (!isCurrentUtterance(utteranceId)) return;
                handleUtteranceError(utteranceId, "Error TTS Android (kode " + errorCode + ").");
            }
        });
    }

    private boolean isCurrentUtterance(String utteranceId) {
        if (utteranceId == null) return false;
        synchronized (lock) {
            return utteranceId.startsWith(currentSessionId + ":");
        }
    }

    private void advanceQueue(String utteranceId) {
        synchronized (lock) {
            if (!utteranceId.startsWith(currentSessionId + ":")) return;
            queueIndex++;
            playCurrentSegmentLocked(currentSessionId);
        }
    }

    private void handleUtteranceError(String utteranceId, String msg) {
        synchronized (lock) {
            if (!utteranceId.startsWith(currentSessionId + ":")) return;
            currentSessionId++;
            queue.clear();
            queueIndex = 0;
        }
        emitState("error", null, msg);
    }

    private void flushPendingIfReadyLocked() {
        if (!defaultInitDone || !googleInitDone) return;
        List<Runnable> todo = new ArrayList<>(pendingActions);
        pendingActions.clear();
        for (Runnable r : todo) {
            r.run();
        }
    }

    private void runWhenReady(Runnable action) {
        ensureEnginesInitialized();
        boolean runNow = false;
        synchronized (lock) {
            if (defaultInitDone && googleInitDone) {
                runNow = true;
            } else {
                pendingActions.add(action);
            }
        }
        if (runNow) action.run();
    }

    private boolean isPackageInstalled(String pkg) {
        try {
            getContext().getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private boolean isArabicLang(String lang) {
        return lang != null && lang.toLowerCase(Locale.ROOT).startsWith("ar");
    }

    private Locale[] candidateLocalesFor(String lang) {
        if (isArabicLang(lang)) {
            return new Locale[] {
                new Locale("ar", "SA"),
                new Locale("ar", "EG"),
                new Locale("ar", "AE"),
                Locale.forLanguageTag("ar-001"),
                new Locale("ar")
            };
        }
        return new Locale[] {
            new Locale("id", "ID"),
            new Locale("in", "ID"),
            new Locale("id"),
            new Locale("in")
        };
    }

    private boolean matchesLangFamily(Locale loc, boolean wantArabic) {
        if (loc == null) return false;
        String code = loc.getLanguage() == null ? "" : loc.getLanguage().toLowerCase(Locale.ROOT);
        if (wantArabic) return code.equals("ar");
        return code.equals("id") || code.equals("in");
    }

    private boolean isVoiceInstalled(Voice v) {
        if (v == null) return false;
        Set<String> features = v.getFeatures();
        if (features != null && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) {
            return false;
        }
        return true;
    }

    private Voice findBestVoice(TextToSpeech engine, String lang, String preferredVoiceName) {
        if (engine == null) return null;
        boolean wantArabic = isArabicLang(lang);
        Set<Voice> voices;
        try {
            voices = engine.getVoices();
        } catch (Exception e) {
            return null;
        }
        if (voices == null || voices.isEmpty()) return null;

        Voice best = null;
        int bestScore = -1;

        for (Voice v : voices) {
            if (!isVoiceInstalled(v)) continue;
            Locale loc = v.getLocale();
            if (!matchesLangFamily(loc, wantArabic)) continue;

            if (preferredVoiceName != null && !preferredVoiceName.isEmpty()
                && preferredVoiceName.equals(v.getName())) {
                return v;
            }

            int score = 0;
            String country = loc.getCountry() == null ? "" : loc.getCountry().toUpperCase(Locale.ROOT);
            if (!wantArabic && country.equals("ID")) score += 40;
            if (wantArabic && country.equals("SA")) score += 40;
            else if (wantArabic && (country.equals("EG") || country.equals("AE"))) score += 25;

            if (!v.isNetworkConnectionRequired()) score += 50;
            if (v.getQuality() >= Voice.QUALITY_HIGH) score += 20;
            else if (v.getQuality() >= Voice.QUALITY_NORMAL) score += 10;

            if (score > bestScore) {
                bestScore = score;
                best = v;
            }
        }
        return best;
    }

    private TextToSpeech selectAndConfigureEngineFor(String lang, String preferredVoiceName) {
        List<TextToSpeech> engines = new ArrayList<>();
        if (defaultReady && defaultTts != null) engines.add(defaultTts);
        if (googleReady && googleTts != null) engines.add(googleTts);

        for (TextToSpeech eng : engines) {
            Voice v = findBestVoice(eng, lang, preferredVoiceName);
            if (v != null) {
                try {
                    if (eng.setVoice(v) >= TextToSpeech.SUCCESS) {
                        return eng;
                    }
                } catch (Exception ignored) {}
            }
            for (Locale loc : candidateLocalesFor(lang)) {
                try {
                    int res = eng.setLanguage(loc);
                    if (res >= TextToSpeech.LANG_AVAILABLE) {
                        return eng;
                    }
                } catch (Exception ignored) {}
            }
        }
        return null;
    }

    private int checkLangStatusOn(TextToSpeech eng, String lang) {
        if (eng == null) return TextToSpeech.LANG_NOT_SUPPORTED;
        Voice v = findBestVoice(eng, lang, null);
        if (v != null) return TextToSpeech.LANG_COUNTRY_AVAILABLE;
        int best = TextToSpeech.LANG_NOT_SUPPORTED;
        for (Locale loc : candidateLocalesFor(lang)) {
            try {
                int avail = eng.isLanguageAvailable(loc);
                if (avail > best) best = avail;
                if (avail >= TextToSpeech.LANG_AVAILABLE) return avail;
            } catch (Exception ignored) {}
        }
        return best;
    }

    private void addChunkedSegments(List<SpeechSegment> out, String raw, String lang, String voiceName) {
        if (raw == null) return;
        String text = raw.trim();
        if (text.isEmpty()) return;

        int start = 0;
        int len = text.length();
        while (start < len) {
            int end = Math.min(start + MAX_CHUNK_LEN, len);
            if (end < len) {
                int splitAt = -1;
                for (int i = end; i > start + 200; i--) {
                    char c = text.charAt(i - 1);
                    if (c == '.' || c == '!' || c == '?' || c == '؟' || c == '؛' || c == '\n') {
                        splitAt = i;
                        break;
                    }
                }
                if (splitAt == -1) {
                    int sp = text.lastIndexOf(' ', end);
                    if (sp > start + 100) splitAt = sp;
                }
                if (splitAt > start) end = splitAt;
            }
            String piece = text.substring(start, end).trim();
            if (!piece.isEmpty()) {
                out.add(new SpeechSegment(piece, lang, voiceName));
            }
            start = end;
        }
    }

    private void stopEnginesLocked() {
        try { if (defaultTts != null) defaultTts.stop(); } catch (Exception ignored) {}
        try { if (googleTts != null) googleTts.stop(); } catch (Exception ignored) {}
        activeEngine = null;
    }

    private void playCurrentSegmentLocked(int sessionId) {
        if (sessionId != currentSessionId) return;
        if (queueIndex >= queue.size()) {
            queue.clear();
            queueIndex = 0;
            emitState("done", null, null);
            return;
        }

        SpeechSegment seg = queue.get(queueIndex);
        TextToSpeech eng = selectAndConfigureEngineFor(seg.lang, seg.voiceName);
        if (eng == null) {
            String langLabel = isArabicLang(seg.lang) ? "Arab" : "Indonesia";
            currentSessionId++;
            queue.clear();
            queueIndex = 0;
            emitState(
                "missing_data",
                seg.lang,
                "Paket suara bahasa " + langLabel + " belum terpasang di HP. Ketuk Unduh Suara Gratis di Pengaturan Voice."
            );
            return;
        }

        if (activeEngine != null && activeEngine != eng) {
            try { activeEngine.stop(); } catch (Exception ignored) {}
        }
        activeEngine = eng;

        try {
            eng.setSpeechRate(currentRate);
            eng.setPitch(currentPitch);
            Bundle params = new Bundle();
            String uttId = sessionId + ":" + queueIndex;
            int res = eng.speak(seg.text, TextToSpeech.QUEUE_FLUSH, params, uttId);
            if (res == TextToSpeech.ERROR) {
                currentSessionId++;
                queue.clear();
                queueIndex = 0;
                emitState("error", seg.lang, "Engine TTS menolak memutar teks.");
            }
        } catch (Exception e) {
            currentSessionId++;
            queue.clear();
            queueIndex = 0;
            emitState("error", seg.lang, e.getMessage());
        }
    }

    private void emitState(String state, String lang, String message) {
        JSObject data = new JSObject();
        data.put("state", state);
        if (lang != null) data.put("lang", lang);
        if (message != null) data.put("message", message);
        notifyListeners("ttsState", data);
    }

    @PluginMethod
    public void speak(PluginCall call) {
        float rate = call.getFloat("rate", 1.0f);
        float pitch = call.getFloat("pitch", 1.0f);
        final float safeRate = Math.max(0.5f, Math.min(2.0f, rate));
        final float safePitch = Math.max(0.5f, Math.min(2.0f, pitch));
        final String globalVoice = call.getString("voiceName", "");
        final JSArray rawSegments = call.getArray("segments");
        final String fallbackText = call.getString("text", "");
        final String fallbackLang = call.getString("lang", "id-ID");

        runWhenReady(() -> {
            synchronized (lock) {
                if (!defaultReady && !googleReady) {
                    call.reject("Layanan Text-to-Speech Android tidak tersedia di perangkat ini.");
                    return;
                }

                stopEnginesLocked();
                currentSessionId++;
                int sessionId = currentSessionId;
                currentRate = safeRate;
                currentPitch = safePitch;
                queue.clear();
                queueIndex = 0;

                if (rawSegments != null && rawSegments.length() > 0) {
                    for (int i = 0; i < rawSegments.length(); i++) {
                        try {
                            JSONObject obj = rawSegments.getJSONObject(i);
                            String t = obj.optString("text", "");
                            String l = obj.optString("lang", fallbackLang);
                            String v = obj.optString("voiceName", globalVoice);
                            addChunkedSegments(queue, t, l, v);
                        } catch (JSONException ignored) {}
                    }
                } else {
                    addChunkedSegments(queue, fallbackText, fallbackLang, globalVoice);
                }

                if (queue.isEmpty()) {
                    JSObject emptyRes = new JSObject();
                    emptyRes.put("started", false);
                    call.resolve(emptyRes);
                    return;
                }

                playCurrentSegmentLocked(sessionId);
                JSObject okRes = new JSObject();
                okRes.put("started", true);
                okRes.put("segments", queue.size());
                call.resolve(okRes);
            }
        });
    }

    @PluginMethod
    public void stop(PluginCall call) {
        synchronized (lock) {
            currentSessionId++;
            queue.clear();
            queueIndex = 0;
            stopEnginesLocked();
        }
        emitState("stopped", null, null);
        call.resolve();
    }

    @PluginMethod
    public void checkLanguages(PluginCall call) {
        runWhenReady(() -> {
            int idStatus = Math.max(
                checkLangStatusOn(defaultTts, "id-ID"),
                checkLangStatusOn(googleTts, "id-ID")
            );
            int arStatus = Math.max(
                checkLangStatusOn(defaultTts, "ar-SA"),
                checkLangStatusOn(googleTts, "ar-SA")
            );

            JSArray voicesOut = new JSArray();
            appendVoices(voicesOut, defaultTts, "system");
            appendVoices(voicesOut, googleTts, "google");

            String defEngine = "";
            try {
                if (defaultTts != null) defEngine = defaultTts.getDefaultEngine();
            } catch (Exception ignored) {}

            JSObject res = new JSObject();
            res.put("ready", defaultReady || googleReady);
            res.put("defaultEngine", defEngine);
            res.put("googleInstalled", isPackageInstalled(GOOGLE_TTS_PKG));
            res.put("idAvailable", idStatus >= TextToSpeech.LANG_AVAILABLE);
            res.put("idStatus", statusLabel(idStatus));
            res.put("arAvailable", arStatus >= TextToSpeech.LANG_AVAILABLE);
            res.put("arStatus", statusLabel(arStatus));
            res.put("voices", voicesOut);
            call.resolve(res);
        });
    }

    private void appendVoices(JSArray out, TextToSpeech eng, String source) {
        if (eng == null) return;
        try {
            Set<Voice> voices = eng.getVoices();
            if (voices == null) return;
            for (Voice v : voices) {
                if (!isVoiceInstalled(v)) continue;
                Locale loc = v.getLocale();
                boolean isAr = matchesLangFamily(loc, true);
                boolean isId = matchesLangFamily(loc, false);
                if (!isAr && !isId) continue;

                JSObject item = new JSObject();
                item.put("name", v.getName());
                item.put("lang", isAr ? "ar" : "id");
                item.put("locale", loc.toLanguageTag());
                item.put("offline", !v.isNetworkConnectionRequired());
                item.put("source", source);
                out.put(item);
            }
        } catch (Exception ignored) {}
    }

    private String statusLabel(int code) {
        if (code >= TextToSpeech.LANG_AVAILABLE) return "siap";
        if (code == TextToSpeech.LANG_MISSING_DATA) return "belum_diunduh";
        return "tidak_didukung";
    }

    @PluginMethod
    public void openInstallVoice(PluginCall call) {
        if (getActivity() == null) {
            call.reject("Activity tidak tersedia.");
            return;
        }
        try {
            Intent intent = new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA);
            if (isPackageInstalled(GOOGLE_TTS_PKG)) {
                intent.setPackage(GOOGLE_TTS_PKG);
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getActivity().startActivity(intent);
            call.resolve();
        } catch (Exception e) {
            try {
                Intent fallback = new Intent("com.android.settings.TTS_SETTINGS");
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getActivity().startActivity(fallback);
                call.resolve();
            } catch (Exception e2) {
                call.reject("Tidak bisa membuka halaman unduh data suara TTS: " + e2.getMessage());
            }
        }
    }

    @PluginMethod
    public void openTtsSettings(PluginCall call) {
        if (getActivity() == null) {
            call.reject("Activity tidak tersedia.");
            return;
        }
        try {
            Intent intent = new Intent("com.android.settings.TTS_SETTINGS");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getActivity().startActivity(intent);
            call.resolve();
        } catch (Exception e) {
            call.reject("Tidak bisa membuka Pengaturan TTS Android: " + e.getMessage());
        }
    }

    @Override
    protected void handleOnDestroy() {
        synchronized (lock) {
            currentSessionId++;
            queue.clear();
            try { if (defaultTts != null) defaultTts.shutdown(); } catch (Exception ignored) {}
            try { if (googleTts != null) googleTts.shutdown(); } catch (Exception ignored) {}
            defaultTts = null;
            googleTts = null;
        }
        super.handleOnDestroy();
    }
}
