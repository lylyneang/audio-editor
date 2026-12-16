/* Host verification CLI: synthetic sine -> MP3 via the exact same
 * mp3enc_encode_pcm core used by the Android JNI wrapper.
 * Usage: mp3enc_host_test <out.mp3> <channels 1|2> <seconds> <freqHz> <bitrateKbps>
 */
#include <math.h>
#include <stdio.h>
#include <stdlib.h>

int mp3enc_encode_pcm(const short *pcm, long frames, int channels,
                      int sample_rate, int bitrate_kbps, const char *out_path);

int main(int argc, char **argv)
{
    const char *out;
    int channels, bitrate, sr = 44100;
    double seconds, freq;
    long frames, i;
    short *pcm;
    int rc;

    if (argc != 6) {
        fprintf(stderr, "usage: %s out.mp3 channels seconds freqHz bitrateKbps\n", argv[0]);
        return 2;
    }
    out = argv[1];
    channels = atoi(argv[2]);
    seconds = atof(argv[3]);
    freq = atof(argv[4]);
    bitrate = atoi(argv[5]);
    frames = (long)(seconds * sr);
    pcm = (short *)malloc((size_t)frames * (size_t)channels * sizeof(short));
    if (!pcm)
        return 2;
    for (i = 0; i < frames; i++) {
        short s = (short)(0.5 * 32767.0 * sin(2.0 * M_PI * freq * (double)i / sr));
        pcm[i * channels] = s;
        if (channels == 2)
            pcm[i * channels + 1] = s;
    }
    rc = mp3enc_encode_pcm(pcm, frames, channels, sr, bitrate, out);
    printf("mp3enc_encode_pcm(frames=%ld ch=%d sr=%d br=%dk) -> rc=%d\n",
           frames, channels, sr, bitrate, rc);
    free(pcm);
    return rc == 0 ? 0 : 1;
}
