package com.github.tvbox.osc.diag;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.os.Build;
import android.util.Log;

import com.github.tvbox.osc.car.CarEnhance;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import xyz.doikki.videoplayer.exo.AudioGainProcessor;

/**
 * Opt-in playback-bound cabin audio recorder, noise observer, and R2 cloud uploader (U2 probe).
 *
 * <p>Design strictly follows {@code 53-recording-and-vehicle-condition-development-guide.md}:</p>
 * <ul>
 *   <li>Disabled by default; requires explicit user toggle in Advanced Settings and runtime
 *       {@code RECORD_AUDIO} permission.</li>
 *   <li>Uses {@link MediaRecorder.AudioSource#VOICE_RECOGNITION} (fallback {@code DEFAULT}) and
 *       never requests {@code AudioFocus}.</li>
 *   <li>Monitors {@link AudioManager.AudioRecordingCallback} and {@code isClientSilenced()}: yields
 *       immediately ({@link State#SUSPENDED_FOR_AI}) whenever car AI ASR, phone/VoIP, or BT SCO
 *       opens a capture session, then resumes after a 5 s clear cooldown.</li>
 *   <li>Encodes 60 s slices into 16 kHz mono 32 kbps AAC-LC ({@code .m4a}, ~240 KiB, safely under
 *       R2's 512 KiB limit) and uploads via {@link DiagLog}'s OkHttp/DoH channel with public
 *       {@code audio_latest.json} and {@code audio_dates/YYYY-MM-DD.json} indexes.</li>
 * </ul>
 */
public final class CabinAudioRecorder {

    public static final String TAG = "CabinAudioRec";
    private static final int SAMPLE_RATE = 16_000;
    private static final int BIT_RATE = 32_000;
    private static final int FRAME_SAMPLES = 320; // 20 ms @ 16 kHz
    private static final long SLICE_DURATION_MS = 60_000L;
    private static final long MIN_UPLOAD_DURATION_MS = 8_000L;
    private static final int MAX_UPLOAD_BYTES = 420 * 1024;
    private static final long MAX_LOCAL_CACHE_BYTES = 32L * 1024 * 1024;
    private static final int MAX_DAILY_CLIPS = 240;
    private static final long AI_YIELD_COOLDOWN_MS = 5_000L;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public enum State {
        IDLE,
        WAITING_PERMISSION,
        STARTING,
        RUNNING,
        SILENCED,
        SUSPENDED_FOR_AI,
        INTERRUPTED,
        STOPPING
    }

    public interface StateListener {
        void onRecorderStateChanged(State state);
    }

    private static final CabinAudioRecorder INSTANCE = new CabinAudioRecorder();

    private final CabinNoiseEstimator noiseEstimator = new CabinNoiseEstimator(SAMPLE_RATE);
    private final ExecutorService uploader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cabin-audio-upload");
        t.setDaemon(true);
        return t;
    });

    private volatile Context appContext;
    private volatile State state = State.IDLE;
    private volatile boolean playbackActive;
    private volatile String currentTitle = "";
    private volatile String activeSourceName = "-";
    private volatile String lastUploadSummary = "尚未上传";
    private volatile int activeSessionId = -1;
    private volatile boolean yieldRequested;
    private volatile long lastYieldEventMs;
    private volatile StateListener stateListener;

    private final AtomicInteger silencedEvents = new AtomicInteger(0);
    private final AtomicInteger yieldEvents = new AtomicInteger(0);
    private final AtomicInteger uploadedToday = new AtomicInteger(0);
    private volatile String uploadedDay = "";

    private Thread captureThread;
    private volatile boolean stopRequested;
    private int captureGeneration;
    private AudioManager.AudioRecordingCallback recordingCallback;
    private boolean callbackRegistered;

    private CabinAudioRecorder() {
    }

    public static CabinAudioRecorder get() {
        return INSTANCE;
    }

    public static boolean isEnabled() {
        try {
            Object raw = Hawk.get(HawkConfig.CABIN_AUDIO_DIAG, false);
            if (raw instanceof Boolean) return (Boolean) raw;
            return "true".equalsIgnoreCase(String.valueOf(raw));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean setEnabled(Context context, boolean enabled) {
        if (enabled && !hasRecordPermission(context)) {
            Hawk.put(HawkConfig.CABIN_AUDIO_DIAG, false);
            DiagLog.event("cabin_rec_toggle denied_no_permission");
            INSTANCE.syncState(context);
            return false;
        }
        Hawk.put(HawkConfig.CABIN_AUDIO_DIAG, enabled);
        DiagLog.event("cabin_rec_toggle enabled=" + enabled);
        INSTANCE.syncState(context);
        return true;
    }

    public void setStateListener(StateListener listener) {
        this.stateListener = listener;
    }

    public State currentState() {
        return state;
    }

    public boolean isActivelyRecording() {
        return state == State.RUNNING;
    }

    public float latestNoiseFloorDb() {
        return noiseEstimator.noiseFloorDb();
    }

    /** Called by PlayFragment on playback start/pause/stop/destroy. */
    public synchronized void onPlaybackStateChanged(Context context, boolean playing, String title) {
        if (context != null) appContext = context.getApplicationContext();
        playbackActive = playing;
        if (title != null && !title.isEmpty()) currentTitle = title;
        if (playing && appContext != null) {
            VehicleSpeedMonitor.get().ensureStarted(appContext);
        }
        syncState(appContext);
        if (!playing) setState(State.IDLE);
    }

    /** Re-evaluates whether capture should run based on user toggle, permission, and playback state. */
    public synchronized void syncState(Context context) {
        if (context != null) appContext = context.getApplicationContext();
        boolean want = isEnabled() && playbackActive && appContext != null;
        if (!want) {
            stopCaptureLocked();
            return;
        }
        if (!hasRecordPermission(appContext)) {
            stopCaptureLocked();
            setState(State.WAITING_PERMISSION);
            return;
        }
        if (captureThread != null && captureThread.isAlive()) {
            return;
        }
        startCaptureLocked();
    }

    public static boolean hasRecordPermission(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public String statusSummary() {
        if (!isEnabled()) return "已关闭";
        String noise = Float.isNaN(noiseEstimator.noiseFloorDb())
                ? "-"
                : String.format(Locale.US, "%.1fdB", noiseEstimator.noiseFloorDb());
        return state.name() + " · 底噪 " + noise + " · " + lastUploadSummary;
    }

    private void setState(State next) {
        if (state == next) return;
        state = next;
        StateListener listener = stateListener;
        if (listener != null) {
            try {
                listener.onRecorderStateChanged(next);
            } catch (Throwable ignored) {
            }
        }
    }

    private void startCaptureLocked() {
        final int generation = ++captureGeneration;
        stopRequested = false;
        yieldRequested = false;
        registerRecordingCallback();
        setState(State.STARTING);
        captureThread = new Thread(() -> captureLoop(generation), "cabin-audio-capture");
        captureThread.setDaemon(true);
        captureThread.start();
    }

    private void retryLocalClips() {
        File[] files = audioDir().listFiles((dir, name) -> name.endsWith(".m4a"));
        if (files == null) return;
        for (File file : files) {
            if (!file.isFile() || file.length() <= 1024 || file.length() > MAX_UPLOAD_BYTES) continue;
            final String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(file.lastModified()));
            final ClipMeta retry = new ClipMeta(file, day, file.lastModified(), 0L,
                    CarEnhance.audioProcessingMode().label, Math.round(CarEnhance.appGain() * 100),
                    VehicleSpeedMonitor.get().latestSpeedRaw(), VehicleSpeedMonitor.get().latestDisplaySpeedRaw(),
                    VehicleSpeedMonitor.get().currentState().name(), noiseEstimator.noiseFloorDb(),
                    activeSourceName, silencedEvents.get(), yieldEvents.get(), "");
            uploader.execute(() -> uploadClip(retry));
        }
    }

    private void stopCaptureLocked() {
        captureGeneration++;
        stopRequested = true;
        if (captureThread != null) {
            setState(State.STOPPING);
            captureThread.interrupt();
            captureThread = null;
        }
        unregisterRecordingCallback();
        setState(State.IDLE);
    }

    private void registerRecordingCallback() {
        if (callbackRegistered || appContext == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        AudioManager am = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        recordingCallback = new AudioManager.AudioRecordingCallback() {
            @Override
            public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                if (configs == null) return;
                int mySession = activeSessionId;
                boolean competing = false;
                boolean silenced = false;
                for (AudioRecordingConfiguration cfg : configs) {
                    int sid = cfg.getClientAudioSessionId();
                    if (mySession > 0 && sid == mySession) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cfg.isClientSilenced()) {
                            silenced = true;
                        }
                    } else {
                        // Another client (car AI ASR, phone, VoIP, BT SCO) is actively recording.
                        competing = true;
                    }
                }
                if (competing || silenced) {
                    lastYieldEventMs = System.currentTimeMillis();
                    if (!yieldRequested) {
                        yieldRequested = true;
                        if (competing) yieldEvents.incrementAndGet();
                        if (silenced) silencedEvents.incrementAndGet();
                        DiagLog.event("cabin_rec_yield competing=" + competing + " silenced=" + silenced);
                    }
                }
            }
        };
        try {
            am.registerAudioRecordingCallback(recordingCallback, null);
            callbackRegistered = true;
        } catch (Throwable error) {
            Log.w(TAG, "registerAudioRecordingCallback failed: " + error.getClass().getSimpleName());
        }
    }

    private void unregisterRecordingCallback() {
        if (!callbackRegistered || appContext == null || recordingCallback == null
                || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        try {
            AudioManager am = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) am.unregisterAudioRecordingCallback(recordingCallback);
        } catch (Throwable ignored) {
        } finally {
            callbackRegistered = false;
            recordingCallback = null;
        }
    }

    private AudioRecord openAudioRecord() {
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(minBuf * 2, FRAME_SAMPLES * 2 * 8);
        int[] sources = {MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.DEFAULT};
        String[] names = {"VOICE_RECOGNITION", "DEFAULT"};
        for (int i = 0; i < sources.length; i++) {
            AudioRecord rec = null;
            try {
                rec = new AudioRecord(sources[i], SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufSize);
                if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                    activeSourceName = names[i];
                    return rec;
                }
                rec.release();
            } catch (Throwable error) {
                if (rec != null) try { rec.release(); } catch (Throwable ignored) {}
                Log.w(TAG, "openAudioRecord failed src=" + names[i] + " err=" + error.getClass().getSimpleName());
            }
        }
        return null;
    }

    private void captureLoop(int generation) {
        short[] pcm = new short[FRAME_SAMPLES];
        noiseEstimator.reset();
        while (!stopRequested && generation == captureGeneration && isEnabled() && playbackActive) {
            if (yieldRequested) {
                setState(State.SUSPENDED_FOR_AI);
                long waitLeft = AI_YIELD_COOLDOWN_MS - (System.currentTimeMillis() - lastYieldEventMs);
                if (waitLeft > 0) {
                    sleepQuietly(Math.min(waitLeft, 1000L));
                    continue;
                }
                yieldRequested = false;
            }
            if (!hasRecordPermission(appContext)) {
                setState(State.WAITING_PERMISSION);
                break;
            }

            AudioRecord record = openAudioRecord();
            if (record == null) {
                setState(State.INTERRUPTED);
                DiagLog.event("cabin_rec_open_failed");
                sleepQuietly(5_000L);
                continue;
            }

            activeSessionId = record.getAudioSessionId();
            AacSliceWriter slice = null;
            try {
                record.startRecording();
                synchronized (this) {
                    if (stopRequested || generation != captureGeneration || !isEnabled() || !playbackActive) {
                        break;
                    }
                    setState(State.RUNNING);
                }
                DiagLog.event("cabin_rec_started src=" + activeSourceName + " session=" + activeSessionId);

                slice = createSliceWriter();
                long sliceStartMs = System.currentTimeMillis();
                long lastNoiseLogMs = sliceStartMs;

                while (!stopRequested && generation == captureGeneration && !yieldRequested && isEnabled() && playbackActive) {
                    int read = record.read(pcm, 0, pcm.length);
                    if (read == AudioRecord.ERROR_DEAD_OBJECT || read == AudioRecord.ERROR_INVALID_OPERATION) {
                        setState(State.INTERRUPTED);
                        DiagLog.event("cabin_rec_dead_object code=" + read);
                        break;
                    }
                    if (read <= 0) {
                        sleepQuietly(20L);
                        continue;
                    }

                    float playDb = AudioGainProcessor.latestOutputRmsDb();
                    noiseEstimator.processFrame(pcm, read, playDb);
                    if (noiseEstimator.consecutiveZeroFrames() == 100) {
                        silencedEvents.incrementAndGet();
                        setState(State.SILENCED);
                        DiagLog.event("cabin_rec_silenced_zeros");
                    } else if (state == State.SILENCED && noiseEstimator.consecutiveZeroFrames() == 0) {
                        setState(State.RUNNING);
                    }

                    if (slice != null) {
                        slice.writePcm(pcm, read);
                    }

                    long now = System.currentTimeMillis();
                    if (now - lastNoiseLogMs >= 15_000L) {
                        lastNoiseLogMs = now;
                        DiagLog.event(String.format(Locale.US,
                                "cabin_noise floor=%s mic=%.1f band=%.1f play=%.1f speed=%s",
                                Float.isNaN(noiseEstimator.noiseFloorDb()) ? "-"
                                        : String.format(Locale.US, "%.1f", noiseEstimator.noiseFloorDb()),
                                noiseEstimator.lastMicRmsDb(),
                                noiseEstimator.lastBandRmsDb(),
                                playDb,
                                VehicleSpeedMonitor.get().statusSummary()));
                    }

                    if (now - sliceStartMs >= SLICE_DURATION_MS) {
                        finishAndQueueUpload(slice, now - sliceStartMs);
                        slice = createSliceWriter();
                        sliceStartMs = now;
                    }
                }

                if (slice != null) {
                    long dur = System.currentTimeMillis() - sliceStartMs;
                    finishAndQueueUpload(slice, dur);
                    slice = null;
                }
            } catch (Throwable error) {
                setState(State.INTERRUPTED);
                DiagLog.event("cabin_rec_error type=" + error.getClass().getSimpleName());
                Log.w(TAG, "captureLoop error: " + error.getClass().getSimpleName());
                sleepQuietly(3_000L);
            } finally {
                if (slice != null) slice.abort();
                activeSessionId = -1;
                try {
                    record.stop();
                } catch (Throwable ignored) {
                }
                try {
                    record.release();
                } catch (Throwable ignored) {
                }
            }
            if (!stopRequested && yieldRequested) {
                setState(State.SUSPENDED_FOR_AI);
            }
        }
        if (generation == captureGeneration && (stopRequested || !isEnabled() || !playbackActive)) {
            setState(State.IDLE);
        }
    }

    private File audioDir() {
        File dir = new File(new File(appContext.getFilesDir(), "diaglog"), "audio");
        if (!dir.exists()) //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        return dir;
    }

    private AacSliceWriter createSliceWriter() {
        try {
            pruneLocalCache();
            File out = new File(audioDir(), "clip-" + System.currentTimeMillis() + ".m4a");
            return new AacSliceWriter(out, SAMPLE_RATE, BIT_RATE);
        } catch (Throwable error) {
            Log.w(TAG, "createSliceWriter failed: " + error.getClass().getSimpleName());
            return null;
        }
    }

    private void finishAndQueueUpload(AacSliceWriter slice, long durationMs) {
        if (slice == null) return;
        File file = slice.finish();
        if (file == null || !file.isFile()) return;
        if (durationMs < MIN_UPLOAD_DURATION_MS || file.length() <= 1024 || file.length() > MAX_UPLOAD_BYTES) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return;
        }
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        if (!today.equals(uploadedDay)) {
            uploadedDay = today;
            uploadedToday.set(0);
        }
        if (uploadedToday.get() >= MAX_DAILY_CLIPS) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return;
        }

        final ClipMeta meta = new ClipMeta(
                file,
                today,
                System.currentTimeMillis(),
                durationMs,
                CarEnhance.audioProcessingMode().label,
                Math.round(CarEnhance.appGain() * 100),
                VehicleSpeedMonitor.get().latestSpeedRaw(),
                VehicleSpeedMonitor.get().latestDisplaySpeedRaw(),
                VehicleSpeedMonitor.get().currentState().name(),
                noiseEstimator.noiseFloorDb(),
                activeSourceName,
                silencedEvents.get(),
                yieldEvents.get(),
                currentTitle);

        uploader.execute(() -> uploadClip(meta));
    }

    private void uploadClip(ClipMeta meta) {
        try {
            byte[] bytes = readFileBytes(meta.file);
            if (bytes.length == 0 || bytes.length > MAX_UPLOAD_BYTES) return;
            String device = DiagLog.currentDeviceId();
            String objectKey = "logs/tvboxos-car-2880/audio/" + device + "-" + meta.timestampMs + ".m4a";
            boolean ok = DiagLog.putDiagObject(objectKey, bytes, "audio/mp4");
            if (!ok) {
                lastUploadSummary = "上传失败（待重试）";
                DiagLog.event("cabin_audio_upload_failed bytes=" + bytes.length);
                return;
            }

            JSONObject record = new JSONObject();
            record.put("schema", "tvbox-cabin-audio-v1");
            record.put("device", device);
            record.put("appVersion", DiagLog.currentAppVersion());
            record.put("publishedAt", meta.timestampMs);
            record.put("date", meta.date);
            record.put("durationMs", meta.durationMs);
            record.put("bytes", bytes.length);
            record.put("audioUrl", DiagLog.r2BaseUrl() + objectKey);
            record.put("audioMode", meta.audioMode);
            record.put("appGainPct", meta.appGainPct);
            record.put("speedState", meta.speedState);
            if (!Float.isNaN(meta.speedRaw)) record.put("speedRaw", Math.round(meta.speedRaw * 100.0) / 100.0);
            if (!Float.isNaN(meta.speedDisplayRaw)) record.put("speedDisplayRaw", Math.round(meta.speedDisplayRaw * 100.0) / 100.0);
            if (!Float.isNaN(meta.noiseFloorDb)) record.put("cabinNoiseFloorDb", Math.round(meta.noiseFloorDb * 10.0) / 10.0);
            record.put("micSource", meta.micSource);
            record.put("silencedEvents", meta.silencedCount);
            record.put("yieldEvents", meta.yieldCount);
            byte[] recordBytes = record.toString().getBytes(UTF8);
            boolean latestOk = DiagLog.putDiagObject("logs/tvboxos-car-2880/audio_latest.json",
                    recordBytes, "application/json; charset=utf-8");
            boolean dateOk = mergeAudioDateIndex("logs/tvboxos-car-2880/audio_dates/" + meta.date + ".json", record);
            if (!latestOk || !dateOk) {
                lastUploadSummary = "索引待重试";
                DiagLog.event("cabin_audio_index_pending latest=" + latestOk + " date=" + dateOk);
                return;
            }

            uploadedToday.incrementAndGet();
            lastUploadSummary = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(meta.timestampMs))
                    + " (" + (bytes.length / 1024) + "KB)";
            DiagLog.event("cabin_audio_uploaded key=" + objectKey + " bytes=" + bytes.length);
            //noinspection ResultOfMethodCallIgnored
            meta.file.delete();
        } catch (Throwable error) {
            lastUploadSummary = "异常 " + error.getClass().getSimpleName();
            Log.w(TAG, "uploadClip failed: " + error.getClass().getSimpleName());
        }
    }

    private boolean mergeAudioDateIndex(String dateKey, JSONObject record) {
        try {
            String existing = DiagLog.getDiagObjectText(dateKey);
            if (existing == null) return false;
            JSONArray items;
            if (existing.isEmpty()) {
                items = new JSONArray();
            } else {
                JSONObject old = new JSONObject(existing);
                items = old.optJSONArray("records");
                if (items == null) items = new JSONArray();
            }
            String audioUrl = record.optString("audioUrl", "");
            for (int i = items.length() - 1; i >= 0; i--) {
                if (audioUrl.equals(items.optJSONObject(i).optString("audioUrl", ""))) items.remove(i);
            }
            items.put(record);
            JSONObject index = new JSONObject();
            index.put("schema", "tvbox-cabin-audio-date-v1");
            index.put("date", record.optString("date", ""));
            index.put("updatedAt", System.currentTimeMillis());
            index.put("count", items.length());
            index.put("records", items);
            return DiagLog.putDiagObject(dateKey, index.toString().getBytes(UTF8), "application/json; charset=utf-8");
        } catch (Throwable error) {
            Log.w(TAG, "mergeAudioDateIndex failed: " + error.getClass().getSimpleName());
            return false;
        }
    }

    private void pruneLocalCache() {
        File[] files = audioDir().listFiles();
        if (files == null || files.length == 0) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        long total = 0;
        for (File f : files) total += f.length();
        for (File f : files) {
            if (total <= MAX_LOCAL_CACHE_BYTES) break;
            long len = f.length();
            if (f.delete()) total -= len;
        }
    }

    private static byte[] readFileBytes(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static void sleepQuietly(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    private static final class ClipMeta {
        final File file;
        final String date;
        final long timestampMs;
        final long durationMs;
        final String audioMode;
        final int appGainPct;
        final float speedRaw;
        final float speedDisplayRaw;
        final String speedState;
        final float noiseFloorDb;
        final String micSource;
        final int silencedCount;
        final int yieldCount;
        final String title;

        ClipMeta(File file, String date, long timestampMs, long durationMs, String audioMode,
                 int appGainPct, float speedRaw, float speedDisplayRaw, String speedState,
                 float noiseFloorDb, String micSource, int silencedCount, int yieldCount, String title) {
            this.file = file;
            this.date = date;
            this.timestampMs = timestampMs;
            this.durationMs = durationMs;
            this.audioMode = audioMode;
            this.appGainPct = appGainPct;
            this.speedRaw = speedRaw;
            this.speedDisplayRaw = speedDisplayRaw;
            this.speedState = speedState;
            this.noiseFloorDb = noiseFloorDb;
            this.micSource = micSource;
            this.silencedCount = silencedCount;
            this.yieldCount = yieldCount;
            this.title = title;
        }
    }

    /** Lightweight hardware AAC-LC -> MP4 (.m4a) writer using platform MediaCodec + MediaMuxer. */
    private static final class AacSliceWriter {
        private final File outputFile;
        private final int sampleRate;
        private final MediaCodec codec;
        private final MediaMuxer muxer;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private int trackIndex = -1;
        private boolean muxerStarted;
        private long totalSamples;

        AacSliceWriter(File outputFile, int sampleRate, int bitRate) throws Exception {
            this.outputFile = outputFile;
            this.sampleRate = sampleRate;
            MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192);
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            muxer = new MediaMuxer(outputFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        }

        void writePcm(short[] pcm, int length) {
            int offset = 0;
            while (offset < length) {
                int inIdx = codec.dequeueInputBuffer(10_000L);
                if (inIdx < 0) {
                    drainEncoder(false);
                    continue;
                }
                ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                if (inBuf == null) break;
                inBuf.clear();
                int maxShorts = inBuf.remaining() / 2;
                int chunk = Math.min(length - offset, maxShorts);
                for (int i = 0; i < chunk; i++) {
                    short s = pcm[offset + i];
                    inBuf.put((byte) (s & 0xff));
                    inBuf.put((byte) ((s >>> 8) & 0xff));
                }
                long ptsUs = (totalSamples * 1_000_000L) / sampleRate;
                codec.queueInputBuffer(inIdx, 0, chunk * 2, ptsUs, 0);
                totalSamples += chunk;
                offset += chunk;
                drainEncoder(false);
            }
        }

        File finish() {
            try {
                int inIdx = codec.dequeueInputBuffer(10_000L);
                if (inIdx >= 0) {
                    long ptsUs = (totalSamples * 1_000_000L) / sampleRate;
                    codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                }
                drainEncoder(true);
            } catch (Throwable ignored) {
            } finally {
                releaseQuietly();
            }
            return outputFile.isFile() && outputFile.length() > 0 ? outputFile : null;
        }

        void abort() {
            releaseQuietly();
            //noinspection ResultOfMethodCallIgnored
            outputFile.delete();
        }

        private void drainEncoder(boolean eos) {
            int spins = 0;
            while (spins++ < 64) {
                int outIdx = codec.dequeueOutputBuffer(info, eos ? 10_000L : 0L);
                if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!eos) break;
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        trackIndex = muxer.addTrack(codec.getOutputFormat());
                        muxer.start();
                        muxerStarted = true;
                    }
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                            && info.size > 0 && muxerStarted) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        muxer.writeSampleData(trackIndex, outBuf, info);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
        }

        private void releaseQuietly() {
            try { codec.stop(); } catch (Throwable ignored) {}
            try { codec.release(); } catch (Throwable ignored) {}
            try { if (muxerStarted) muxer.stop(); } catch (Throwable ignored) {}
            try { muxer.release(); } catch (Throwable ignored) {}
        }
    }
}
