import xyz.doikki.videoplayer.exo.ExoTransferSpeedTracker;

/** Host regression checks for the real ExoPlayer media download speed tracker (r111). */
public final class ExoTransferSpeedTrackerHostTest {
    private static int checks;

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        ExoTransferSpeedTracker tracker = new ExoTransferSpeedTracker();

        // 1. Fresh tracker reports 0 B/s.
        check(tracker.bytesPerSecond(10_000L) == 0L, "idle tracker is 0");

        // 2. Steady 1 MiB/s across 2 seconds (16 buckets of 125 ms, 131072 bytes each).
        long base = 100_000L;
        for (int i = 0; i < 16; i++) {
            tracker.recordBytes(131_072, base + i * 125L);
        }
        long steady = tracker.bytesPerSecond(base + 15 * 125L);
        check(steady >= 950_000L && steady <= 1_150_000L, "steady 1 MiB/s reported accurately: " + steady);

        // 3. Stalled for >= 2000 ms cleanly drops back to 0 B/s (never stuck showing stale 2.5 MB/s).
        check(tracker.bytesPerSecond(base + 15 * 125L + 2_000L) == 0L, "stalled >= 2s decays to 0");

        // 4. Non-network TransferListener callbacks are ignored.
        tracker.reset();
        tracker.onBytesTransferred(null, null, false, 5_000_000);
        check(tracker.bytesPerSecond() == 0L, "non-network local cache bytes ignored");

        // 5. Ring wrap-around overwrites expired slots cleanly without leaking old bytes.
        tracker.reset();
        tracker.recordBytes(2_000_000, 200_000L);
        tracker.recordBytes(50_000, 205_000L);
        long afterWrap = tracker.bytesPerSecond(205_000L);
        check(afterWrap >= 80_000L && afterWrap <= 120_000L, "expired bucket overwritten cleanly: " + afterWrap);

        // 6. Reset clears active speed immediately.
        tracker.reset();
        check(tracker.bytesPerSecond(205_100L) == 0L, "reset clears speed");

        System.out.println("ExoTransferSpeedTrackerHostTest PASS checks=" + checks);
    }
}
