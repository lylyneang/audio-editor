/*
 * mp3enc.c -- JNI wrapper around LAME 3.100 (libmp3lame, LGPL) for
 * Audio Editor (com.lyly.audioeditor): real Save-as-MP3 on Android,
 * which has no built-in MP3 encoder.
 *
 * Java side (parent integrates):
 *   package com.lyly.audioeditor;
 *   public final class Mp3Encoder {
 *       static { System.loadLibrary("mp3enc"); }
 *       // 0 = ok, negative = error (see codes below)
 *       public static native int nativeEncode(short[] interleavedPcm,
 *               int channels, int sampleRate, int bitrateKbps, String outPath);
 *   }
 *
 * interleavedPcm: 16-bit PCM, L,R,L,R... for stereo, plain samples for mono.
 * channels: 1 (mono) or 2 (joint stereo). sampleRate: 8000..48000.
 * bitrateKbps: CBR, clamped to 8..320 (<=0 means 128).
 *
 * Error codes: 0 ok, -1 invalid argument, -2 cannot open output file,
 * -3 lame_init failed, -4 lame_init_params failed, -5 encode failed,
 * -6 write failed, -7 flush failed, -8 JNI array/string access failed.
 * On any failure after the output file was opened, the partial file
 * is removed.
 *
 * Build (arm64, minSdk 24) -- see native/README or build log:
 *   aarch64-linux-android24-clang -O2 -fPIC -shared -DHAVE_CONFIG_H \
 *     -I jni -I lame-src/lame-3.100/include -I lame-src/lame-3.100/libmp3lame \
 *     jni/mp3enc.c <libmp3lame sources listed in libmp3lame/Makefile.am> \
 *     -o lib/arm64-v8a/libmp3enc.so -lm
 * (jni/config.h is a minimal hand-written config.h; mpglib_interface.c
 *  compiles to an empty unit without HAVE_MPGLIB: encoder only.)
 *
 * LAME is LGPL v2-or-later; see ../LICENSE-LAME.txt. Unmodified sources
 * are kept in ../lame-src/ (tarball + extracted tree).
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "lame.h"

#ifndef MP3ENC_NO_JNI
#include <jni.h>
#endif

#define MP3ENC_CHUNK_FRAMES 8192
/* LAME worst case: 1.25 * num_samples + 7200 bytes per call. */
#define MP3ENC_OUT_BYTES (MP3ENC_CHUNK_FRAMES * 5 / 4 + 7200 + 1024)

/*
 * Core encoder, shared by the JNI entry point and the host test CLI
 * (compiled with -DMP3ENC_NO_JNI). pcm holds frames*channels samples.
 */
int mp3enc_encode_pcm(const short *pcm, long frames, int channels,
                      int sample_rate, int bitrate_kbps, const char *out_path)
{
    lame_t gfp;
    FILE *fp;
    unsigned char *out;
    long done = 0;
    int rc = 0;
    int n;

    if (pcm == NULL || out_path == NULL || out_path[0] == '\0' ||
        frames <= 0 || (channels != 1 && channels != 2) ||
        sample_rate < 8000 || sample_rate > 48000)
        return -1;
    if (bitrate_kbps <= 0)
        bitrate_kbps = 128;
    if (bitrate_kbps < 8)
        bitrate_kbps = 8;
    if (bitrate_kbps > 320)
        bitrate_kbps = 320;

    gfp = lame_init();
    if (gfp == NULL)
        return -3;
    lame_set_num_channels(gfp, channels);
    lame_set_in_samplerate(gfp, sample_rate);
    lame_set_out_samplerate(gfp, sample_rate);
    lame_set_num_samples(gfp, (unsigned long)frames);
    lame_set_brate(gfp, bitrate_kbps);
    lame_set_VBR(gfp, vbr_off);            /* CBR at bitrate_kbps */
    lame_set_mode(gfp, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_quality(gfp, 2);              /* 0=best/slowest .. 9=fastest */
    lame_set_bWriteVbrTag(gfp, 1);         /* Xing/LAME tag, fixed up below */
    lame_set_write_id3tag_automatic(gfp, 0);
    if (lame_init_params(gfp) < 0) {
        lame_close(gfp);
        return -4;
    }

    fp = fopen(out_path, "wb+"); /* "+" : lame_mp3_tags_fid reads back */
    if (fp == NULL) {
        lame_close(gfp);
        return -2;
    }
    out = (unsigned char *)malloc(MP3ENC_OUT_BYTES);
    if (out == NULL) {
        fclose(fp);
        remove(out_path);
        lame_close(gfp);
        return -8;
    }

    while (done < frames && rc == 0) {
        long chunk = frames - done;
        if (chunk > MP3ENC_CHUNK_FRAMES)
            chunk = MP3ENC_CHUNK_FRAMES;
        if (channels == 2) {
            n = lame_encode_buffer_interleaved(
                    gfp, (short *)(pcm + done * 2), (int)chunk,
                    out, MP3ENC_OUT_BYTES);
        } else {
            /* lame_encode_buffer_interleaved always strides by 2,
               so mono must go through lame_encode_buffer. */
            n = lame_encode_buffer(gfp, pcm + done, pcm + done,
                                   (int)chunk, out, MP3ENC_OUT_BYTES);
        }
        if (n < 0)
            rc = -5;
        else if (n > 0 && fwrite(out, 1, (size_t)n, fp) != (size_t)n)
            rc = -6;
        done += chunk;
    }

    if (rc == 0) {
        n = lame_encode_flush(gfp, out, MP3ENC_OUT_BYTES);
        if (n < 0)
            rc = -7;
        else if (n > 0 && fwrite(out, 1, (size_t)n, fp) != (size_t)n)
            rc = -6;
    }
    if (rc == 0) {
        /* Rewrite the Xing/LAME tag with real frame/byte counts. */
        lame_mp3_tags_fid(gfp, fp);
        if (fflush(fp) != 0)
            rc = -6;
    }

    free(out);
    if (fclose(fp) != 0 && rc == 0)
        rc = -6;
    lame_close(gfp);
    if (rc != 0)
        remove(out_path);
    return rc;
}

#ifndef MP3ENC_NO_JNI
JNIEXPORT jint JNICALL
Java_com_lyly_audioeditor_Mp3Encoder_nativeEncode(
        JNIEnv *env, jclass clazz, jshortArray interleavedPcm,
        jint channels, jint sampleRate, jint bitrateKbps, jstring outPath)
{
    jshort *pcm;
    const char *path;
    jsize len;
    long frames;
    int rc;

    (void)clazz;
    if (interleavedPcm == NULL || outPath == NULL ||
        (channels != 1 && channels != 2))
        return -1;
    len = (*env)->GetArrayLength(env, interleavedPcm);
    if (len <= 0 || (len % channels) != 0)
        return -1;
    frames = (long)(len / channels);

    path = (*env)->GetStringUTFChars(env, outPath, NULL);
    if (path == NULL)
        return -8;
    pcm = (*env)->GetShortArrayElements(env, interleavedPcm, NULL);
    if (pcm == NULL) {
        (*env)->ReleaseStringUTFChars(env, outPath, path);
        return -8;
    }

    rc = mp3enc_encode_pcm((const short *)pcm, frames, (int)channels,
                           (int)sampleRate, (int)bitrateKbps, path);

    (*env)->ReleaseShortArrayElements(env, interleavedPcm, pcm, JNI_ABORT);
    (*env)->ReleaseStringUTFChars(env, outPath, path);
    return (jint)rc;
}
#endif /* MP3ENC_NO_JNI */
