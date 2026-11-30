#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <string>
#include <vector>
#include "llama.h"

static llama_model *g_model = nullptr;
static llama_context *g_ctx = nullptr;
static std::atomic<bool> g_stop{false};

extern "C" JNIEXPORT jboolean JNICALL
Java_com_darren_ai_Llama_nativeLoad(JNIEnv *env, jobject, jstring jpath, jint nCtx, jint threads) {
    llama_backend_init();
    llama_model_params mp = llama_model_default_params();
    mp.use_mmap = true;
    const char *p = env->GetStringUTFChars(jpath, nullptr);
    g_model = llama_model_load_from_file(p, mp);
    env->ReleaseStringUTFChars(jpath, p);
    if (!g_model) return JNI_FALSE;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = nCtx; cp.n_batch = 512; cp.n_threads = threads; cp.n_threads_batch = threads;
    g_ctx = llama_init_from_model(g_model, cp);
    return g_ctx ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_darren_ai_Llama_nativeStop(JNIEnv *, jobject) { g_stop = true; }

extern "C" JNIEXPORT void JNICALL
Java_com_darren_ai_Llama_nativeFree(JNIEnv *, jobject) {
    if (g_ctx) llama_free(g_ctx);
    if (g_model) llama_model_free(g_model);
    g_ctx = nullptr; g_model = nullptr;
}

// Returns mean probability of the sampled tokens (0..1), or -1 on error.
extern "C" JNIEXPORT jfloat JNICALL
Java_com_darren_ai_Llama_nativeGenerate(JNIEnv *env, jobject, jstring jprompt, jint maxTok,
        jfloat temp, jfloat topP, jint topK, jfloat rep, jobject cb) {
    if (!g_model || !g_ctx) return -1.f;
    g_stop = false;
    const llama_vocab *vocab = llama_model_get_vocab(g_model);
    llama_memory_clear(llama_get_memory(g_ctx), true);

    const char *cs = env->GetStringUTFChars(jprompt, nullptr);
    std::string prompt(cs);
    env->ReleaseStringUTFChars(jprompt, cs);

    int n = -llama_tokenize(vocab, prompt.c_str(), (int) prompt.size(), nullptr, 0, true, true);
    if (n <= 0) return -1.f;
    std::vector<llama_token> toks(n);
    llama_tokenize(vocab, prompt.c_str(), (int) prompt.size(), toks.data(), n, true, true);
    int nctx = (int) llama_n_ctx(g_ctx);
    if (n + maxTok >= nctx) return -2.f;  // prompt too long

    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, rep, 0.f, 0.f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(topK));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    jclass cls = env->GetObjectClass(cb);
    jmethodID mid = env->GetMethodID(cls, "onToken", "([B)Z");

    for (int i = 0; i < n; i += 512) {
        int len = std::min(512, n - i);
        if (llama_decode(g_ctx, llama_batch_get_one(toks.data() + i, len)) != 0) {
            llama_sampler_free(smpl); return -1.f;
        }
        if (g_stop) { llama_sampler_free(smpl); return -1.f; }
    }

    double sumP = 0; int cnt = 0;
    const int nv = llama_vocab_n_tokens(vocab);
    for (int t = 0; t < maxTok && !g_stop; t++) {
        llama_token id = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, id)) break;
        const float *lg = llama_get_logits_ith(g_ctx, -1);
        float mx = lg[0];
        for (int k = 1; k < nv; k++) if (lg[k] > mx) mx = lg[k];
        double s = 0;
        for (int k = 0; k < nv; k++) s += std::exp((double) lg[k] - mx);
        sumP += std::exp((double) lg[id] - mx) / s; cnt++;

        char buf[256];
        int m = llama_token_to_piece(vocab, id, buf, sizeof(buf), 0, true);
        if (m > 0) {
            jbyteArray arr = env->NewByteArray(m);
            env->SetByteArrayRegion(arr, 0, m, (const jbyte *) buf);
            jboolean go = env->CallBooleanMethod(cb, mid, arr);
            env->DeleteLocalRef(arr);
            if (!go) break;
        }
        llama_token next = id;
        if (llama_decode(g_ctx, llama_batch_get_one(&next, 1)) != 0) break;
    }
    llama_sampler_free(smpl);
    return cnt ? (float) (sumP / cnt) : 0.f;
}
