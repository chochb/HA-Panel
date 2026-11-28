// Mel-Merkmale fürs Aktivwort (ab 1.94, HP-085): TFLM-Mikrofrontend mit den Einstellungen von ESPHome
// micro_wake_word (preprocessor_settings.h), Ausgabe je 10 ms eine Zeile mit 40 int8-Werten wie ESPHome:
// int8 = clamp((uint16 * 256 + 333) / 666 - 128). Gegenstück: voice/MelFrontend.kt.
#include <jni.h>
#include <cstdint>
#include <vector>

extern "C" {
#include "microfrontend/frontend.h"
#include "microfrontend/frontend_util.h"
}

namespace {
constexpr int kChannels = 40;

struct Mel {
    FrontendConfig config;
    FrontendState state;
    std::vector<int16_t> pcm;
    std::vector<jbyte> out;
};

void configure(FrontendConfig& c) {
    c.window.size_ms = 30;
    c.window.step_size_ms = 10;
    c.filterbank.num_channels = kChannels;
    c.filterbank.lower_band_limit = 125.0f;
    c.filterbank.upper_band_limit = 7500.0f;
    c.noise_reduction.smoothing_bits = 10;
    c.noise_reduction.even_smoothing = 0.025f;
    c.noise_reduction.odd_smoothing = 0.06f;
    c.noise_reduction.min_signal_remaining = 0.05f;
    c.pcan_gain_control.enable_pcan = 1;
    c.pcan_gain_control.strength = 0.95f;
    c.pcan_gain_control.offset = 80.0f;
    c.pcan_gain_control.gain_bits = 21;
    c.log_scale.enable_log = 1;
    c.log_scale.scale_shift = 6;
}

jbyte quantize(uint16_t v) {
    int32_t q = (static_cast<int32_t>(v) * 256 + 333) / 666 - 128;
    if (q < -128) q = -128;
    if (q > 127) q = 127;
    return static_cast<jbyte>(q);
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_chochb_hapanel_MelFrontend_nativeCreate(JNIEnv*, jclass) {
    auto* m = new Mel();
    configure(m->config);
    if (!FrontendPopulateState(&m->config, &m->state, 16000)) {
        FrontendFreeStateContents(&m->state);
        delete m;
        return 0;
    }
    return reinterpret_cast<jlong>(m);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_chochb_hapanel_MelFrontend_nativeDestroy(JNIEnv*, jclass, jlong h) {
    auto* m = reinterpret_cast<Mel*>(h);
    if (!m) return;
    FrontendFreeStateContents(&m->state);
    delete m;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_chochb_hapanel_MelFrontend_nativeReset(JNIEnv*, jclass, jlong h) {
    auto* m = reinterpret_cast<Mel*>(h);
    if (m) FrontendReset(&m->state);
}

// pcm: 16 kHz mono int16 (Little Endian als short[]); out: Platz für Zeilen×40; Rückgabe: Anzahl Zeilen
extern "C" JNIEXPORT jint JNICALL
Java_io_github_chochb_hapanel_MelFrontend_nativeFeed(JNIEnv* env, jclass, jlong h, jshortArray pcm, jint n, jbyteArray out) {
    auto* m = reinterpret_cast<Mel*>(h);
    if (!m || n <= 0) return 0;
    m->pcm.resize(n);
    env->GetShortArrayRegion(pcm, 0, n, m->pcm.data());
    if (env->ExceptionCheck()) return -1;
    const jsize cap = env->GetArrayLength(out) / kChannels;
    m->out.resize(static_cast<size_t>(cap) * kChannels);
    int rows = 0;
    size_t pos = 0;
    while (pos < static_cast<size_t>(n) && rows < cap) {
        size_t used = 0;
        FrontendOutput f = FrontendProcessSamples(&m->state, m->pcm.data() + pos, n - pos, &used);
        pos += used;
        if (used == 0 && f.size == 0) break;
        if (f.size == 0 || f.values == nullptr) continue;
        jbyte* row = m->out.data() + rows * kChannels;
        for (int i = 0; i < kChannels && i < static_cast<int>(f.size); ++i) row[i] = quantize(f.values[i]);
        ++rows;
    }
    if (rows > 0) env->SetByteArrayRegion(out, 0, rows * kChannels, m->out.data());
    return rows;
}
