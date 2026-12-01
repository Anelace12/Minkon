#include <android/bitmap.h>
#include <android/log.h>
#include <jni.h>

#include <algorithm>
#include <cstdint>

#if defined(__ARM_NEON) || defined(__aarch64__)
#include <arm_neon.h>
#endif

#define TAG "MinkonEinkGray"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

inline int computeLuma(uint8_t r, uint8_t g, uint8_t b) {
  return (77 * static_cast<int>(r) + 150 * static_cast<int>(g) + 29 * static_cast<int>(b)) >> 8;
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_eu_kanade_tachiyomi_util_eink_EinkGray_nativeAnalyze(
    JNIEnv *env, jobject /*thiz*/, jobject bitmap, jboolean needColor, jboolean needRange,
    jint sampleRows, jintArray outStats) {
  if (!bitmap || !outStats) return JNI_FALSE;

  AndroidBitmapInfo info;
  if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
      info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
    return JNI_FALSE;
  }

  const int width = static_cast<int>(info.width);
  const int height = static_cast<int>(info.height);
  if (width <= 0 || height <= 0) return JNI_FALSE;

  const jsize statsLen = env->GetArrayLength(outStats);
  const jsize expectedLen = needColor ? 515 : 3;
  if (statsLen < expectedLen) return JNI_FALSE;

  void *pixels = nullptr;
  if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS || !pixels) {
    return JNI_FALSE;
  }

  int cbHist[256] = {};
  int crHist[256] = {};
  int minLuma = 255;
  int maxLuma = 0;
  int sampledRows = 0;

  const uint8_t *base = static_cast<const uint8_t *>(pixels);
  const size_t stride = info.stride;
  const int stepY = std::max(1, height / std::max(1, static_cast<int>(sampleRows)));

  for (int y = 0; y < height; y += stepY) {
    const uint8_t *row = base + static_cast<size_t>(y) * stride;
    ++sampledRows;
    for (int x = 0; x < width; ++x) {
      const uint8_t r = row[x * 4 + 0];
      const uint8_t g = row[x * 4 + 1];
      const uint8_t b = row[x * 4 + 2];
      if (needRange) {
        const int luma = computeLuma(r, g, b);
        if (luma < minLuma) minLuma = luma;
        if (luma > maxLuma) maxLuma = luma;
      }
      if (needColor) {
        const int cb = ((-43 * static_cast<int>(r) - 85 * static_cast<int>(g) +
                         128 * static_cast<int>(b)) >>
                        8) +
                       128;
        const int cr = ((128 * static_cast<int>(r) - 107 * static_cast<int>(g) -
                         21 * static_cast<int>(b)) >>
                        8) +
                       128;
        ++cbHist[cb & 0xFF];
        ++crHist[cr & 0xFF];
      }
    }
  }

  AndroidBitmap_unlockPixels(env, bitmap);

  jint summary[3] = {
      needRange ? minLuma : 0,
      needRange ? maxLuma : 255,
      width * sampledRows,
  };
  if (needColor) {
    env->SetIntArrayRegion(outStats, 0, 256, cbHist);
    env->SetIntArrayRegion(outStats, 256, 256, crHist);
    env->SetIntArrayRegion(outStats, 512, 3, summary);
  } else {
    env->SetIntArrayRegion(outStats, 0, 3, summary);
  }
  return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_eu_kanade_tachiyomi_util_eink_EinkGray_nativeQuantize(
    JNIEnv *env, jobject /*thiz*/, jobject srcBitmap, jobject dstBitmap,
    jbyteArray lumaToGrayArr, jbyteArray lumaToBinArr, jintArray outHistArr) {
  if (!srcBitmap || !dstBitmap || !lumaToGrayArr || !lumaToBinArr || !outHistArr) return JNI_FALSE;
  if (env->GetArrayLength(lumaToGrayArr) < 256 ||
      env->GetArrayLength(lumaToBinArr) < 256 ||
      env->GetArrayLength(outHistArr) < 16) {
    return JNI_FALSE;
  }

  AndroidBitmapInfo srcInfo;
  AndroidBitmapInfo dstInfo;
  if (AndroidBitmap_getInfo(env, srcBitmap, &srcInfo) != ANDROID_BITMAP_RESULT_SUCCESS ||
      AndroidBitmap_getInfo(env, dstBitmap, &dstInfo) != ANDROID_BITMAP_RESULT_SUCCESS) {
    return JNI_FALSE;
  }
  if (srcInfo.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
      dstInfo.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
      srcInfo.width != dstInfo.width ||
      srcInfo.height != dstInfo.height) {
    return JNI_FALSE;
  }

  const int width = static_cast<int>(srcInfo.width);
  const int height = static_cast<int>(srcInfo.height);
  if (width <= 0 || height <= 0) return JNI_FALSE;

  uint8_t lumaToGray[256];
  uint8_t lumaToBin[256];
  env->GetByteArrayRegion(lumaToGrayArr, 0, 256, reinterpret_cast<jbyte *>(lumaToGray));
  env->GetByteArrayRegion(lumaToBinArr, 0, 256, reinterpret_cast<jbyte *>(lumaToBin));
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
    return JNI_FALSE;
  }

  const bool sameBitmap = env->IsSameObject(srcBitmap, dstBitmap) == JNI_TRUE;
  void *srcPixels = nullptr;
  void *dstPixels = nullptr;
  if (AndroidBitmap_lockPixels(env, srcBitmap, &srcPixels) != ANDROID_BITMAP_RESULT_SUCCESS || !srcPixels) {
    return JNI_FALSE;
  }
  if (sameBitmap) {
    dstPixels = srcPixels;
  } else if (AndroidBitmap_lockPixels(env, dstBitmap, &dstPixels) != ANDROID_BITMAP_RESULT_SUCCESS || !dstPixels) {
    AndroidBitmap_unlockPixels(env, srcBitmap);
    return JNI_FALSE;
  }

  const uint8_t *srcBase = static_cast<const uint8_t *>(srcPixels);
  uint8_t *dstBase = static_cast<uint8_t *>(dstPixels);
  const size_t srcStride = srcInfo.stride;
  const size_t dstStride = dstInfo.stride;

  int hist[16] = {};

#if defined(__ARM_NEON) || defined(__aarch64__)
  const uint8x8_t wR = vdup_n_u8(77);
  const uint8x8_t wG = vdup_n_u8(150);
  const uint8x8_t wB = vdup_n_u8(29);
#endif

  for (int y = 0; y < height; ++y) {
    const uint8_t *srow = srcBase + static_cast<size_t>(y) * srcStride;
    uint8_t *drow = dstBase + static_cast<size_t>(y) * dstStride;
    int x = 0;

#if defined(__ARM_NEON) || defined(__aarch64__)
    for (; x + 8 <= width; x += 8) {
      uint8x8x4_t px = vld4_u8(srow + static_cast<size_t>(x) * 4);
      uint16x8_t acc = vmull_u8(px.val[0], wR);
      acc = vmlal_u8(acc, px.val[1], wG);
      acc = vmlal_u8(acc, px.val[2], wB);
      uint8x8_t lumaVec = vshrn_n_u16(acc, 8);

      uint8_t lumas[8];
      uint8_t grays[8];
      vst1_u8(lumas, lumaVec);
      for (int i = 0; i < 8; ++i) {
        const uint8_t l = lumas[i];
        grays[i] = lumaToGray[l];
        ++hist[lumaToBin[l] & 0x0F];
      }
      uint8x8_t grayVec = vld1_u8(grays);
      px.val[0] = grayVec;
      px.val[1] = grayVec;
      px.val[2] = grayVec;
      vst4_u8(drow + static_cast<size_t>(x) * 4, px);
    }
#endif

    for (; x < width; ++x) {
      const uint8_t *sp = srow + static_cast<size_t>(x) * 4;
      uint8_t *dp = drow + static_cast<size_t>(x) * 4;
      const int luma = computeLuma(sp[0], sp[1], sp[2]);
      const uint8_t g = lumaToGray[luma];
      ++hist[lumaToBin[luma] & 0x0F];
      dp[0] = g;
      dp[1] = g;
      dp[2] = g;
      dp[3] = sp[3];
    }
  }

  AndroidBitmap_unlockPixels(env, srcBitmap);
  if (!sameBitmap) {
    AndroidBitmap_unlockPixels(env, dstBitmap);
  }
  env->SetIntArrayRegion(outHistArr, 0, 16, hist);
  return JNI_TRUE;
}
