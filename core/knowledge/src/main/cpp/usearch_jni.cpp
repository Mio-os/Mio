#include <jni.h>
#include <vector>
#include "usearch.h"

namespace {
constexpr size_t search_expansion = 400;

bool throw_on_error(JNIEnv* env, usearch_error_t error) {
    if (!error) return false;
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error);
    return true;
}

usearch_index_t index_at(jlong handle) {
    return reinterpret_cast<usearch_index_t>(handle);
}
}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_mine_minechat_core_knowledge_search_ann_USearchJni_create(
    JNIEnv* env, jclass, jint dimensions, jint capacity) {
    usearch_init_options_t options{};
    options.metric_kind = usearch_metric_cos_k;
    options.quantization = usearch_scalar_f16_k;
    options.dimensions = dimensions;
    options.connectivity = 16;
    options.expansion_add = 200;
    options.expansion_search = search_expansion;
    usearch_error_t error = nullptr;
    auto index = usearch_init(&options, &error);
    if (!error) usearch_reserve(index, capacity, &error);
    if (throw_on_error(env, error)) {
        if (index) usearch_free(index, &error);
        return 0;
    }
    return reinterpret_cast<jlong>(index);
}

JNIEXPORT jlong JNICALL
Java_com_mine_minechat_core_knowledge_search_ann_USearchJni_open(
    JNIEnv* env, jclass, jstring path, jint dimensions) {
    auto name = env->GetStringUTFChars(path, nullptr);
    if (!name) return 0;
    usearch_error_t error = nullptr;
    auto index = usearch_init(nullptr, &error);
    if (!error) usearch_view(index, name, &error);
    if (!error && usearch_dimensions(index, &error) != static_cast<size_t>(dimensions) && !error)
        error = "USearch index dimension mismatch";
    if (!error) usearch_change_expansion_search(index, search_expansion, &error);
    env->ReleaseStringUTFChars(path, name);
    if (throw_on_error(env, error)) {
        if (index) usearch_free(index, &error);
        return 0;
    }
    return reinterpret_cast<jlong>(index);
}

JNIEXPORT jint JNICALL
Java_com_mine_minechat_core_knowledge_search_ann_USearchJni_size(
    JNIEnv* env, jclass, jlong handle) {
    usearch_error_t error = nullptr;
    auto count = usearch_size(index_at(handle), &error);
    return throw_on_error(env, error) ? 0 : static_cast<jint>(count);
}

JNIEXPORT void JNICALL
Java_com_mine_minechat_core_knowledge_search_ann_USearchJni_add(
    JNIEnv* env, jclass, jlong handle, jlong key, jfloatArray vector) {
    auto values = env->GetFloatArrayElements(vector, nullptr);
    if (!values) return;
    usearch_error_t error = nullptr;
    usearch_add(index_at(handle), key, values, usearch_scalar_f32_k, &error);
    env->ReleaseFloatArrayElements(vector, values, JNI_ABORT);
    throw_on_error(env, error);
}

JNIEXPORT jlongArray JNICALL
Java_com_mine_minechat_core_knowledge_search_ann_USearchJni_search(
    JNIEnv* env, jclass, jlong handle, jfloatArray query, jint limit) {
    std::vector<usearch_key_t> keys(limit);
    std::vector<usearch_distance_t> distances(limit);
    auto values = env->GetFloatArrayElements(query, nullptr);
    if (!values) return nullptr;
    usearch_error_t error = nullptr;
    auto count = usearch_search(index_at(handle), values, usearch_scalar_f32_k, limit,
                                keys.data(), distances.data(), &error);
    env->ReleaseFloatArrayElements(query, values, JNI_ABORT);
    if (throw_on_error(env, error)) return nullptr;

    auto result = env->NewLongArray(static_cast<jsize>(count));
    if (result) {
        std::vector<jlong> java_keys(keys.begin(), keys.begin() + count);
        env->SetLongArrayRegion(result, 0, static_cast<jsize>(count), java_keys.data());
    }
    return result;
}

JNIEXPORT void JNICALL
Java_com_mine_minechat_core_knowledge_search_ann_USearchJni_save(
    JNIEnv* env, jclass, jlong handle, jstring path) {
    auto name = env->GetStringUTFChars(path, nullptr);
    if (!name) return;
    usearch_error_t error = nullptr;
    usearch_save(index_at(handle), name, &error);
    env->ReleaseStringUTFChars(path, name);
    throw_on_error(env, error);
}

JNIEXPORT void JNICALL
Java_com_mine_minechat_core_knowledge_search_ann_USearchJni_close(
    JNIEnv* env, jclass, jlong handle) {
    usearch_error_t error = nullptr;
    usearch_free(index_at(handle), &error);
    throw_on_error(env, error);
}

}  // extern "C"
