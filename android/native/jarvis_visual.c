/*
 * JARVIS NEXUS / REACTOR CORE - rasterizador C puro.
 * No HTML, no JavaScript, sin motor 3D ni dependencias externas.
 * Java expone Bitmap y Canvas para dibujar el resultado sobre Android.
 */
#include <jni.h>
#include <stdint.h>
#include <math.h>

static float clamp01(float n) { return n < 0 ? 0 : (n > 1 ? 1 : n); }
static float band(float d, float radius, float width) {
    return 1.0f - clamp01(fabsf(d-radius) / width);
}
static uint32_t shade(float r, float g, float b) {
    int ir=(int)(clamp01(r)*255.f), ig=(int)(clamp01(g)*255.f), ib=(int)(clamp01(b)*255.f);
    return 0xff000000u | ((uint32_t)ir<<16) | ((uint32_t)ig<<8) | (uint32_t)ib;
}
JNIEXPORT void JNICALL
Java_com_jarvis_nexus_NativeHubActivity_nativePixels(JNIEnv *env, jclass type,
                                                       jintArray dest, jint w, jint h, jfloat time) {
    (void)type;
    if (!dest || w < 32 || h < 32 || w > 768 || h > 768) return;
    jsize n = (*env)->GetArrayLength(env,dest);
    if ((int64_t)w*h > n) return;
    jint *pixels = (*env)->GetIntArrayElements(env,dest,NULL);
    if (!pixels) return;
    const float cx=(w-1)*.5f, cy=(h-1)*.5f, scale=fminf(w,h)*.5f;
    const float spin=time*.38f;
    for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
        float dx=(x-cx)/scale,dy=(y-cy)/scale;
        float d=sqrtf(dx*dx+dy*dy), a=atan2f(dy,dx);
        float core=clamp01((.63f-d)*8.f);
        float halo=expf(-powf((d-.48f)*6.f,2.f));
        float inner=band(d,.31f,.018f);
        float collar=band(d,.57f,.013f);
        float outer=band(d,.80f,.008f);
        float fine=band(d,.72f,.004f);
        float broken=(sinf(a*28.f+spin*1.3f)>.17f) ? band(d,.68f,.012f) : 0;
        float outerTics=(sinf(a*64.f)>.92f) ? band(d,.86f,.038f) : 0;
        float revolving=(sinf(a*4.f-spin)*.5f+.5f)*band(d,.76f,.023f);
        float spokes=(sinf(a*12.f-spin*.6f)>.96f) ? band(d,.46f,.11f) : 0;
        float sweep=(sinf(a-spin*1.8f)>.98f) ? band(d,.55f,.29f) : 0;
        float lens=clamp01(1.f-d*.9f);
        float power=(sinf(time*1.6f)*.5f+.5f);
        float lines=inner*.60f+collar*.52f+outer*.45f+fine*.4f+
                    broken*.30f+outerTics*.36f+revolving*.25f+spokes*.18f+sweep*.20f;
        float glow=core*(.4f+.14f*power)+halo*.09f;
        float red=.018f + lens*.012f + lines*.25f + glow*.20f;
        float green=.044f+lens*.04f+lines*.67f+glow*.42f;
        float blue=.085f+lens*.08f+lines*.89f+glow*.65f;
        if (d<.23f) {
            float metal=.1f+.05f*(.5f+.5f*sinf(d*37.f));
            red+=metal*.10f;green+=metal*.25f;blue+=metal*.32f;
        }
        if (d>.98f) {red*=.75f;green*=.75f;blue*=.75f;}
        pixels[(int64_t)y*w+x]=(jint)shade(red,green,blue);
    }
    (*env)->ReleaseIntArrayElements(env,dest,pixels,0);
}
