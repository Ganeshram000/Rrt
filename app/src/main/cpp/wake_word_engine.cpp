#include <jni.h>
#include <cmath>
#include <cstdint>
#include <algorithm>
#include <android/log.h>

#define LOG_TAG "SheruNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {
    double gNoiseFloor = 240.0;
    int gConsecutiveVoiceFrames = 0;
}

extern "C" {

JNIEXPORT void JNICALL
Java_com_sheru_ai_nativeengine_SheruWakeWordNative_resetState(JNIEnv* env, jobject thiz) {
    gNoiseFloor = 240.0;
    gConsecutiveVoiceFrames = 0;
    LOGI("Sheru C++ audio VAD state reset");
}

JNIEXPORT jint JNICALL
Java_com_sheru_ai_nativeengine_SheruWakeWordNative_processAudioFrame(
        JNIEnv* env,
        jobject thiz,
        jshortArray pcm_frame,
        jint length,
        jfloat sensitivity) {
    if (pcm_frame == nullptr || length <= 0) return 0;

    jshort* samples = env->GetShortArrayElements(pcm_frame, nullptr);
    if (samples == nullptr) return 0;

    double sumSq = 0.0;
    int zeroCrossings = 0;
    for (int i = 0; i < length; ++i) {
        double s = static_cast<double>(samples[i]);
        sumSq += s * s;
        if (i > 0) {
            if ((samples[i - 1] >= 0 && samples[i] < 0) ||
                (samples[i - 1] < 0 && samples[i] >= 0)) {
                zeroCrossings++;
            }
        }
    }

    env->ReleaseShortArrayElements(pcm_frame, samples, JNI_ABORT);

    double rms = std::sqrt(sumSq / static_cast<double>(length));
    double zcr = static_cast<double>(zeroCrossings) / static_cast<double>(length);

    // Higher floor + 6 consecutive frames prevents background noise from triggering false mic beeps
    double threshold = std::max(460.0, gNoiseFloor * (3.2 - std::clamp(static_cast<double>(sensitivity), 0.1, 0.9)));
    if (rms < threshold) {
        gNoiseFloor = 0.96 * gNoiseFloor + 0.04 * rms;
        gConsecutiveVoiceFrames = std::max(0, gConsecutiveVoiceFrames - 1);
        return 0;
    }

    if (zcr >= 0.025 && zcr <= 0.38) {
        gConsecutiveVoiceFrames++;
    } else {
        gConsecutiveVoiceFrames = std::max(0, gConsecutiveVoiceFrames - 1);
    }

    if (gConsecutiveVoiceFrames >= 6) {
        gConsecutiveVoiceFrames = 0;
        return 1;
    }
    return 0;
}

}
