package com.github.tvbox.osc.diag;

/**
 * Pure-Java PCM downmixer and resampler to target mono sample rate (16 kHz for cabin noise
 * estimation and AAC-LC diagnostics).
 *
 * <p>Uses exact integer boxcar decimation whenever {@code inputSampleRate % outputSampleRate == 0}
 * (including 48 kHz -&gt; 16 kHz and 32 kHz -&gt; 16 kHz) with carry state across blocks, and
 * continuous linear interpolation for fractional ratios such as 44.1 kHz -&gt; 16 kHz.</p>
 */
public final class PcmResampler {

    private final int inputSampleRate;
    private final int inputChannels;
    private final int outputSampleRate;
    private final int exactDivisor;

    // Carry state for exact integer decimation (e.g. 48 kHz -> 16 kHz)
    private long decimAccum;
    private int decimCount;

    // Carry state for general fractional linear interpolation (e.g. 44.1 kHz -> 16 kHz)
    private final double step;
    private double phase;
    private float prevMono;
    private boolean hasPrev;

    public PcmResampler(int inputSampleRate, int inputChannels, int outputSampleRate) {
        if (inputSampleRate <= 0 || outputSampleRate <= 0 || inputChannels <= 0) {
            throw new IllegalArgumentException("Invalid PCM parameters: sr=" + inputSampleRate
                    + " ch=" + inputChannels + " outSr=" + outputSampleRate);
        }
        this.inputSampleRate = inputSampleRate;
        this.inputChannels = inputChannels;
        this.outputSampleRate = outputSampleRate;
        this.exactDivisor = (inputSampleRate >= outputSampleRate && inputSampleRate % outputSampleRate == 0)
                ? (inputSampleRate / outputSampleRate)
                : 0;
        this.step = (double) inputSampleRate / (double) outputSampleRate;
    }

    public void reset() {
        decimAccum = 0L;
        decimCount = 0;
        phase = 0.0;
        prevMono = 0f;
        hasPrev = false;
    }

    /** Upper bound on mono samples produced for {@code inSampleCount} interleaved shorts. */
    public int maxOutputSamples(int inSampleCount) {
        if (inSampleCount <= 0) return 0;
        int inFrames = inSampleCount / inputChannels;
        return (int) Math.ceil(inFrames * ((double) outputSampleRate / (double) inputSampleRate)) + 4;
    }

    /**
     * Downmixes {@code inSampleCount} interleaved shorts (representing {@code inSampleCount / channels}
     * frames) to mono and resamples to {@code outputSampleRate}.
     *
     * @return number of output mono samples written into {@code monoOut}
     */
    public int process(short[] interleavedIn, int inSampleCount, short[] monoOut) {
        if (interleavedIn == null || monoOut == null || inSampleCount <= 0 || monoOut.length == 0) {
            return 0;
        }
        int usableSamples = Math.min(inSampleCount, interleavedIn.length);
        int inFrames = usableSamples / inputChannels;
        if (inFrames <= 0) return 0;

        // Fast path: already mono at exact target rate.
        if (inputChannels == 1 && exactDivisor == 1) {
            int n = Math.min(inFrames, monoOut.length);
            System.arraycopy(interleavedIn, 0, monoOut, 0, n);
            return n;
        }

        // Exact integer decimation path (e.g. 48000 -> 16000, 32000 -> 16000, or 16000 multi-ch -> mono).
        if (exactDivisor >= 1) {
            int outIdx = 0;
            int denom = exactDivisor * inputChannels;
            int idx = 0;
            for (int f = 0; f < inFrames; f++) {
                long frameSum = 0L;
                for (int c = 0; c < inputChannels; c++) {
                    frameSum += interleavedIn[idx++];
                }
                decimAccum += frameSum;
                decimCount++;
                if (decimCount == exactDivisor) {
                    if (outIdx < monoOut.length) {
                        monoOut[outIdx++] = clampShort(Math.round((double) decimAccum / denom));
                    }
                    decimAccum = 0L;
                    decimCount = 0;
                }
            }
            return outIdx;
        }

        // General fractional ratio path (e.g. 44100 -> 16000): downmix to mono then linearly interpolate.
        float[] monoIn = new float[inFrames];
        int idx = 0;
        float invCh = 1.0f / inputChannels;
        for (int f = 0; f < inFrames; f++) {
            int sum = 0;
            for (int c = 0; c < inputChannels; c++) {
                sum += interleavedIn[idx++];
            }
            monoIn[f] = sum * invCh;
        }

        int outIdx = 0;
        while (phase < inFrames && outIdx < monoOut.length) {
            int i0 = (int) Math.floor(phase);
            double frac = phase - i0;
            float s0;
            float s1;
            if (i0 < 0) {
                s0 = hasPrev ? prevMono : monoIn[0];
                s1 = monoIn[0];
            } else if (i0 >= inFrames - 1) {
                s0 = monoIn[inFrames - 1];
                s1 = s0;
            } else {
                s0 = monoIn[i0];
                s1 = monoIn[i0 + 1];
            }
            float sample = (float) (s0 + (s1 - s0) * frac);
            monoOut[outIdx++] = clampShort(Math.round(sample));
            phase += step;
        }
        phase -= inFrames;
        prevMono = monoIn[inFrames - 1];
        hasPrev = true;
        return outIdx;
    }

    private static short clampShort(long value) {
        if (value > Short.MAX_VALUE) return Short.MAX_VALUE;
        if (value < Short.MIN_VALUE) return Short.MIN_VALUE;
        return (short) value;
    }
}
