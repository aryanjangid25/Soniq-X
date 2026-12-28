#include <jni.h>
#include <vector>
#include "ggwave/ggwave.h"
static ggwave_Instance g = -1;
extern "C" JNIEXPORT void JNICALL Java_com_acoustix_Modem_init(JNIEnv*, jobject) {
    if (g >= 0) return;
    ggwave_setLogFile(nullptr);
    auto p = ggwave_getDefaultParameters();
    p.sampleFormatInp = p.sampleFormatOut = GGWAVE_SAMPLE_FORMAT_I16;
    g = ggwave_init(p);
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_acoustix_Modem_encode(JNIEnv* e, jobject, jbyteArray data, jint protocol) {
    jsize len = e->GetArrayLength(data);
    std::vector<char> in(len);
    e->GetByteArrayRegion(data, 0, len, (jbyte*)in.data());
    auto id = (ggwave_ProtocolId)protocol;
    int n = ggwave_encode(g, in.data(), len, id, 10, nullptr, 1);
    if (n <= 0) return e->NewByteArray(0);
    std::vector<char> wave(n);
    int bytes = ggwave_encode(g, in.data(), len, id, 10, wave.data(), 0);
    if (bytes < 0) bytes = 0;
    auto out = e->NewByteArray(bytes);
    e->SetByteArrayRegion(out, 0, bytes, (jbyte*)wave.data());
    return out;
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_acoustix_Modem_decode(JNIEnv* e, jobject, jbyteArray pcm, jint len) {
    std::vector<char> in(len);
    e->GetByteArrayRegion(pcm, 0, len, (jbyte*)in.data());
    char out[256];
    int n = ggwave_ndecode(g, in.data(), len, out, sizeof(out));
    if (n <= 0) return nullptr;
    auto result = e->NewByteArray(n);
    e->SetByteArrayRegion(result, 0, n, (jbyte*)out);
    return result;
}
