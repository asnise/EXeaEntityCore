package com.exea.entity.core.ost;

/** Length of an Ogg Vorbis file: the last page's granule position (samples) over the header's sample rate. */
final class OggLength {

    private OggLength() { }

    /** Seconds, or 0 if the bytes are not Ogg Vorbis. */
    static double seconds(byte[] b) {
        long rate = sampleRate(b);
        if (rate <= 0) return 0;
        for (int i = b.length - 27; i >= 0; i--) {
            if (b[i] == 'O' && b[i + 1] == 'g' && b[i + 2] == 'g' && b[i + 3] == 'S') {
                long granule = le(b, i + 6, 8);
                return granule > 0 ? granule / (double) rate : 0;
            }
        }
        return 0;
    }

    /** From the identification header: page header (27 + segment table), then 0x01 "vorbis", version, channels, rate. */
    private static long sampleRate(byte[] b) {
        if (b.length < 64 || b[0] != 'O' || b[1] != 'g' || b[2] != 'g' || b[3] != 'S') return 0;
        int segments = b[26] & 0xFF;
        int p = 27 + segments;
        if (p + 16 > b.length || b[p] != 1 || b[p + 1] != 'v' || b[p + 2] != 'o' || b[p + 3] != 'r') return 0;
        return le(b, p + 12, 4);
    }

    private static long le(byte[] b, int off, int n) {
        long v = 0;
        for (int i = n - 1; i >= 0; i--) v = (v << 8) | (b[off + i] & 0xFF);
        return v;
    }
}
