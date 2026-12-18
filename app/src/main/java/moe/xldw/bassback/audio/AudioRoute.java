package moe.xldw.bassback.audio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRouting;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Set;

/** Android's dynamic routing API is a platform API. Never substitute a microphone builder. */
final class AudioRoute implements PcmRelay.Port {
    static final class CallStarted extends Exception { }
    private static final String POLICY = "android.media.audiopolicy.";
    private final Context context;
    private final AudioManager manager;
    private final int ownUid;
    private final Set<Integer> uids;
    private final Handler handler;
    private final Runnable onRouteChange;
    private Object policy;
    private Object mix;
    private Method unregister;
    private boolean registrationAttempted;
    private AudioTrack out;
    private AudioRecord rec;
    private AudioRouting.OnRoutingChangedListener listener;

    AudioRoute(Context context, AudioManager manager, int ownUid, Set<Integer> uids,
            Handler handler, Runnable onRouteChange) {
        this.context = context;
        this.manager = manager;
        this.ownUid = ownUid;
        this.uids = uids;
        this.handler = handler;
        this.onRouteChange = onRouteChange;
    }

    static AudioFormat format() {
        return new AudioFormat.Builder().setSampleRate(PcmRelay.RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build();
    }

    static AudioAttributes media() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    @Override public void openOutput() throws Exception {
        PrivilegedAudioContext.checkRouting(context);
        int min = AudioTrack.getMinBufferSize(PcmRelay.RATE, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        require(min > 0, "E_BUFFER " + min);
        AudioTrack.Builder track = new AudioTrack.Builder();
        if (Build.VERSION.SDK_INT >= 34) track.setContext(context);
        else if (Build.VERSION.SDK_INT >= 31) {
            try {
                AudioTrack.Builder.class.getMethod("setContext", Context.class).invoke(track, context);
            } catch (NoSuchMethodException ignored) {
                // Older releases build tracks from the process identity.
            }
        }
        out = track.setAudioAttributes(new AudioAttributes.Builder(media())
                        .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
                .setAudioFormat(format()).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(min, 9600))
                .build();
        require(out.getState() == AudioTrack.STATE_INITIALIZED, "E_OUTPUT_INIT");
        listener = router -> onRouteChange.run();
        out.addOnRoutingChangedListener(listener, handler);
    }

    @Override public int registerAudioPolicy() throws Exception {
        Class<?> ruleType = Class.forName(POLICY + "AudioMixingRule");
        Class<?> mixType = Class.forName(POLICY + "AudioMix");
        Class<?> policyType = Class.forName(POLICY + "AudioPolicy");
        int byUid = ruleType.getField("RULE_MATCH_UID").getInt(null);
        int byUsage = ruleType.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null);
        int loopback = mixType.getField("ROUTE_FLAG_LOOP_BACK").getInt(null);
        require(byUid == 4 && byUsage == 1 && loopback == 2, "E_POLICY_FLAGS");

        Object rules = Class.forName(POLICY + "AudioMixingRule$Builder").getConstructor().newInstance();
        Method add = rules.getClass().getMethod("addMixRule", int.class, Object.class);
        require(!uids.isEmpty(), "E_EMPTY_UIDS");
        for (int uid : uids) {
            require(RelayPlanner.allowedUid(uid, ownUid) && uid != Process.myUid(), "E_UNSAFE_UID");
            add.invoke(rules, byUid, uid);
        }
        add.invoke(rules, byUsage, media());
        Object rule = rules.getClass().getMethod("build").invoke(rules);
        Object mixBuilder = Class.forName(POLICY + "AudioMix$Builder")
                .getConstructor(ruleType).newInstance(rule);
        mixBuilder.getClass().getMethod("setFormat", AudioFormat.class).invoke(mixBuilder, format());
        mixBuilder.getClass().getMethod("setRouteFlags", int.class).invoke(mixBuilder, loopback);
        mix = mixBuilder.getClass().getMethod("build").invoke(mixBuilder);
        Object builder = Class.forName(POLICY + "AudioPolicy$Builder")
                .getConstructor(Context.class).newInstance(context);
        builder.getClass().getMethod("setLooper", Looper.class).invoke(builder, handler.getLooper());
        builder.getClass().getMethod("addMix", mixType).invoke(builder, mix);
        policy = builder.getClass().getMethod("build").invoke(builder);

        // Resolve the only way out before committing to a route.
        unregister = AudioManager.class.getMethod("unregisterAudioPolicy", policyType);
        Method register = AudioManager.class.getMethod("registerAudioPolicy", policyType);
        if (manager.getMode() != AudioManager.MODE_NORMAL) throw new CallStarted();
        registrationAttempted = true;
        return (int) register.invoke(manager, policy);
    }

    @Override public void startLoopback() throws Exception {
        Class<?> type = policy.getClass();
        try {
            Method sink = type.getMethod("createAudioRecordSink", mix.getClass(),
                    AudioRecord.Builder.class);
            AudioRecord.Builder builder = new AudioRecord.Builder();
            if (Build.VERSION.SDK_INT >= 31) builder.setContext(context);
            rec = (AudioRecord) sink.invoke(policy, mix, builder);
        } catch (NoSuchMethodException olderPlatform) {
            rec = (AudioRecord) type.getMethod("createAudioRecordSink", mix.getClass())
                    .invoke(policy, mix);
        }
        require(rec != null && rec.getState() == AudioRecord.STATE_INITIALIZED, "E_SUBMIX_INIT");
        require(rec.getAudioSource() == MediaRecorder.AudioSource.REMOTE_SUBMIX, "E_UNSAFE_SOURCE");
        require(rec.getChannelCount() == 2 && rec.getSampleRate() == PcmRelay.RATE
                && rec.getAudioFormat() == AudioFormat.ENCODING_PCM_16BIT, "E_SUBMIX_FORMAT");
        rec.startRecording();
        require(rec.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING, "E_SUBMIX_START");
        resumeOutput();
    }

    @Override public void resumeOutput() { out.play(); }

    @Override public void prioritize() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
    }

    @Override public int read(short[] data, int offset, int count) {
        return rec.read(data, offset, count, AudioRecord.READ_NON_BLOCKING);
    }

    @Override public int write(short[] data, int offset, int count) {
        return out.write(data, offset, count, AudioTrack.WRITE_NON_BLOCKING);
    }

    @Override public int device() {
        AudioDeviceInfo current = out.getRoutedDevice();
        return current == null ? AudioDeviceInfo.TYPE_UNKNOWN : current.getType();
    }

    @Override public int underruns() {
        return out == null || out.getState() != AudioTrack.STATE_INITIALIZED
                ? 0 : out.getUnderrunCount();
    }

    @Override public void stopInput() { rec.stop(); }

    @Override public void pause() {
        if (out != null && out.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) out.pause();
    }

    @Override public void flush() {
        if (out != null && out.getState() == AudioTrack.STATE_INITIALIZED) out.flush();
    }

    @Override public void releaseOutput() {
        if (out == null) return;
        try {
            if (listener != null) out.removeOnRoutingChangedListener(listener);
        } finally {
            out.release();
        }
    }

    @Override public void unregisterAudioPolicy() throws Exception {
        if (!registrationAttempted) return;
        try {
            unregister.invoke(manager, policy);
        } catch (InvocationTargetException first) {
            // One synchronous retry, never start a replacement while ownership is uncertain.
            try {
                unregister.invoke(manager, policy);
            } catch (ReflectiveOperationException retry) {
                retry.addSuppressed(first);
                throw retry;
            }
        }
    }

    @Override public void releaseInput() { if (rec != null) rec.release(); }

    private static void require(boolean condition, String error) {
        if (!condition) throw new IllegalStateException(error);
    }
}
