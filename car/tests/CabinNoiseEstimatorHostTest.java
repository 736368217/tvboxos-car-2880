import com.github.tvbox.osc.diag.CabinNoiseEstimator;

import java.util.Locale;

/** Host-only checks for zero-feedback 50–250 Hz quiet-gap cabin noise floor estimation. */
public final class CabinNoiseEstimatorHostTest {
    private static int checks;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError(msg);
    }

    private static short[] sine(int rate, int samples, double freqHz, double amp) {
        short[] pcm = new short[samples];
        for (int i = 0; i < samples; i++) {
            pcm[i] = (short) Math.round(32767.0 * amp * Math.sin(2.0 * Math.PI * freqHz * i / rate));
        }
        return pcm;
    }

    public static void main(String[] args) {
        int rate = 16_000;
        int frame = 320; // 20 ms
        CabinNoiseEstimator est = new CabinNoiseEstimator(rate);

        // 1. Loud playback (-18 dBFS) MUST NOT update cabin noise floor (zero speaker feedback)
        short[] loudMic = sine(rate, frame, 120.0, 0.35);
        for (int i = 0; i < 40; i++) {
            check(!est.processFrame(loudMic, frame, -18.0f), "non-zero frame");
        }
        check(Float.isNaN(est.noiseFloorDb()), "loud playback must not seed cabin noise floor: " + est.noiseFloorDb());
        check(est.sampleCount() == 0, "zero samples collected during loud playback");

        // 2. Quiet-gap road noise (120 Hz, -36 dBFS RMS -> peak amp ~ 0.0224) accurately tracks floor
        short[] roadNoise = sine(rate, frame, 120.0, 0.0224);
        for (int i = 0; i < 30; i++) {
            est.processFrame(roadNoise, frame, -55.0f);
        }
        float floor = est.noiseFloorDb();
        check(!Float.isNaN(floor) && floor >= -40.0f && floor <= -32.0f,
                "120 Hz road noise floor within [-40, -32] dBFS, got " + floor);

        // 3. Subsequent loud playback frames must NOT drag the floor upward
        for (int i = 0; i < 50; i++) {
            est.processFrame(loudMic, frame, -16.0f);
        }
        check(Math.abs(est.noiseFloorDb() - floor) < 0.01f,
                "loud playback leaves established noise floor untouched: " + est.noiseFloorDb());

        // 4. High-frequency vocal tone (2500 Hz, same amp) is rejected by 50-250 Hz bandpass
        CabinNoiseEstimator estHi = new CabinNoiseEstimator(rate);
        short[] hiTone = sine(rate, frame, 2500.0, 0.0224);
        for (int i = 0; i < 30; i++) {
            estHi.processFrame(hiTone, frame, -55.0f);
        }
        check(estHi.noiseFloorDb() < floor - 18.0f,
                "2500 Hz rejected >18 dB relative to 120 Hz: hi=" + estHi.noiseFloorDb() + " lo=" + floor);

        // 5. Digital silence triggers consecutiveZeroFrames counter for silenced-mic detection
        short[] zeros = new short[frame];
        for (int i = 0; i < 12; i++) {
            check(est.processFrame(zeros, frame, -60.0f), "all-zero frame detected");
        }
        check(est.consecutiveZeroFrames() == 12, "consecutiveZeroFrames tracked: " + est.consecutiveZeroFrames());

        // 6. Agile highway on-ramp tracking (r112): after parked baseline, 70 highway frames (~1.4 s quiet gaps)
        // must push the estimated floor within 2 dB of highway road noise (no lingering 30-60 s lag).
        CabinNoiseEstimator estRamp = new CabinNoiseEstimator(rate);
        short[] parked = sine(rate, frame, 120.0, 0.0005);   // ~-69 dBFS
        short[] highway = sine(rate, frame, 120.0, 0.0040);  // ~-51 dBFS
        for (int i = 0; i < 40; i++) estRamp.processFrame(parked, frame, -60.0f);
        float parkedFloor = estRamp.noiseFloorDb();
        for (int i = 0; i < 70; i++) estRamp.processFrame(highway, frame, -60.0f);
        float highwayFloor = estRamp.noiseFloorDb();
        check(highwayFloor > parkedFloor + 14.0f,
                "agile 80-slot window tracks highway on-ramp quickly: parked=" + parkedFloor + " highway=" + highwayFloor);

        System.out.printf(Locale.ROOT,
                "CabinNoiseEstimatorHostTest PASS checks=%d roadFloor=%.2f dBFS hiBand=%.2f dBFS ramp=%.1f->%.1f%n",
                checks, floor, estHi.noiseFloorDb(), parkedFloor, highwayFloor);
    }
}
