// Fixed-size, per-render state. No JVM array stays pinned during the FFT.
#include <jni.h>
#include <array>
#include <memory>
#include <signalsmith-stretch.h>

namespace {
constexpr int block = 2048;
struct Render {
    signalsmith::stretch::SignalsmithStretch<float> engine{42};
    std::array<std::array<float, block>, 2> input{}, output{};
    std::array<float, block * 2> interleaved{};
    Render() { engine.presetDefault(2, 48000); }
};
}

#define METHOD(x) Java_io_github_enoogo_audiomass_Spectral_##x

extern "C" JNIEXPORT jlong JNICALL METHOD(create)(JNIEnv *env, jobject, jintArray latency) {
    if (!latency || env->GetArrayLength(latency) < 2) return 0;
    try {
        auto state = std::make_unique<Render>();
        const jint values[] = {state->engine.inputLatency(), state->engine.outputLatency()};
        env->SetIntArrayRegion(latency, 0, 2, values);
        if (env->ExceptionCheck()) return 0;
        return reinterpret_cast<jlong>(state.release());
    } catch (...) { return 0; }
}

extern "C" JNIEXPORT jboolean JNICALL METHOD(process)(JNIEnv *env, jobject, jlong handle,
        jfloatArray pcm, jint read, jint written, jfloat shift, jfloat formants, jboolean preserve, jfloat fundamental) {
    auto *s = reinterpret_cast<Render *>(handle);
    if (!s || !pcm || read < 1 || read > block || written < 1 || written > block ||
        env->GetArrayLength(pcm) < 2*std::max(read, written) ||
        !(shift >= -12 && shift <= 12 && formants >= -12 && formants <= 12 &&
          fundamental >= 0 && fundamental <= 2000)) return false;
    try {
        env->GetFloatArrayRegion(pcm, 0, 2*read, s->interleaved.data());
        if (env->ExceptionCheck()) return false;
        for (int i=0; i<read; ++i) {
            s->input[0][i]=s->interleaved[2*i];
            s->input[1][i]=s->interleaved[2*i+1];
        }
        s->engine.setTransposeSemitones(shift);
        s->engine.setFormantSemitones(formants, preserve);
        s->engine.setFormantBase(fundamental/48000.f);
        s->engine.process(s->input, read, s->output, written);
        for (int i=0; i<written; ++i) {
            s->interleaved[2*i]=s->output[0][i];
            s->interleaved[2*i+1]=s->output[1][i];
        }
        env->SetFloatArrayRegion(pcm, 0, 2*written, s->interleaved.data());
        return !env->ExceptionCheck();
    } catch (...) { return false; }
}

extern "C" JNIEXPORT void JNICALL METHOD(destroy)(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Render *>(handle);
}
