import com.github.tvbox.osc.diag.PcmResampler;

public final class PcmResamplerHostTest {

    private static int checks;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
    }

    public static void main(String[] args) {
        testPassthrough16kMono();
        testDecimate48kStereoExact();
        testDecimate48kQuadMicCarry();
        testResample44100StereoSine();
        testEmptyAndSafety();
        System.out.println("PcmResamplerHostTest PASS (" + checks + " checks)");
    }

    private static void testPassthrough16kMono() {
        PcmResampler r = new PcmResampler(16_000, 1, 16_000);
        short[] in = {0, 1000, -2000, 32767, -32768};
        short[] out = new short[r.maxOutputSamples(in.length)];
        int n = r.process(in, in.length, out);
        check(n == in.length, "16k mono count");
        for (int i = 0; i < in.length; i++) {
            check(out[i] == in[i], "16k mono sample " + i);
        }
    }

    private static void testDecimate48kStereoExact() {
        PcmResampler r = new PcmResampler(48_000, 2, 16_000);
        // 960 frames @ 48 kHz stereo = 1920 shorts -> exact 320 mono samples @ 16 kHz.
        int frames = 960;
        short[] in = new short[frames * 2];
        for (int f = 0; f < frames; f++) {
            in[f * 2] = 4000;
            in[f * 2 + 1] = 2000;
        }
        short[] out = new short[r.maxOutputSamples(in.length)];
        int n = r.process(in, in.length, out);
        check(n == 320, "48k stereo 20ms -> 320 samples, got " + n);
        for (int i = 0; i < n; i++) {
            check(out[i] == 3000, "48k stereo avg DC == 3000 at " + i + ", got " + out[i]);
        }
    }

    private static void testDecimate48kQuadMicCarry() {
        PcmResampler r = new PcmResampler(48_000, 4, 16_000);
        // Feed 5 frames then 4 frames (total 9 frames @ 48 kHz = 3 samples @ 16 kHz)
        short[] b1 = new short[5 * 4];
        short[] b2 = new short[4 * 4];
        for (int i = 0; i < 5; i++) {
            b1[i * 4] = 1000;
            b1[i * 4 + 1] = 2000;
            b1[i * 4 + 2] = 3000;
            b1[i * 4 + 3] = 4000; // avg = 2500
        }
        for (int i = 0; i < 4; i++) {
            b2[i * 4] = 1000;
            b2[i * 4 + 1] = 2000;
            b2[i * 4 + 2] = 3000;
            b2[i * 4 + 3] = 4000;
        }
        short[] out = new short[16];
        int n1 = r.process(b1, b1.length, out);
        check(n1 == 1, "5 frames @ 3:1 yields 1 sample, got " + n1);
        check(out[0] == 2500, "quad avg == 2500, got " + out[0]);
        int n2 = r.process(b2, b2.length, out);
        check(n2 == 2, "carry 2 + 4 = 6 frames yields 2 samples, got " + n2);
        check(out[0] == 2500 && out[1] == 2500, "quad carry values");
    }

    private static void testResample44100StereoSine() {
        PcmResampler r = new PcmResampler(44_100, 2, 16_000);
        // 1 second of 200 Hz sine wave @ 44.1 kHz stereo -> ~16000 samples @ 16 kHz with ~200 Hz zero crossings.
        int blockFrames = 882; // 20 ms @ 44.1 kHz
        short[] in = new short[blockFrames * 2];
        short[] out = new short[r.maxOutputSamples(in.length)];
        int totalOut = 0;
        int zeroCrossings = 0;
        short prev = 0;
        double sumSq = 0.0;
        int sampleIdx = 0;
        for (int b = 0; b < 50; b++) {
            for (int f = 0; f < blockFrames; f++) {
                double v = Math.sin(2.0 * Math.PI * 200.0 * (sampleIdx++) / 44_100.0) * 10_000.0;
                short s = (short) Math.round(v);
                in[f * 2] = s;
                in[f * 2 + 1] = s;
            }
            int n = r.process(in, in.length, out);
            for (int i = 0; i < n; i++) {
                if (prev <= 0 && out[i] > 0) zeroCrossings++;
                prev = out[i];
                sumSq += (double) out[i] * out[i];
            }
            totalOut += n;
        }
        double rms = Math.sqrt(sumSq / Math.max(1, totalOut));
        check(Math.abs(totalOut - 16_000) <= 5, "44.1k->16k 1s count ~16000, got " + totalOut);
        check(Math.abs(zeroCrossings - 200) <= 2, "200Hz rising crossings ~200, got " + zeroCrossings);
        check(Math.abs(rms - 7071.0) < 150.0, "sine RMS ~7071, got " + rms);
    }

    private static void testEmptyAndSafety() {
        PcmResampler r = new PcmResampler(48_000, 2, 16_000);
        short[] out = new short[8];
        check(r.process(null, 10, out) == 0, "null input");
        check(r.process(new short[4], 0, out) == 0, "zero count");
        check(r.process(new short[4], 4, null) == 0, "null output");
        r.reset();
        check(r.maxOutputSamples(1920) >= 320, "maxOutputSamples bound");
    }
}
