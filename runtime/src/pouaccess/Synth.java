package pouaccess;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * A small stereo synthesizer for the audio guidance: soft sine tones with gentle harmonics, bell-like
 * pings and filtered-noise wind. No square waves, so nothing sounds like an old 8-bit console.
 * Parameters are set from any thread; one audio thread mixes everything.
 */
final class Synth {
    static final int RATE = 44100;

    /** A continuous tone whose pitch, volume and pan glide smoothly to their targets. */
    static final class Tone {
        volatile float freq = 440, amp = 0, pan = 0;
        /** Pulse rate in Hz; 0 = steady. Pulses use a smooth raised-cosine envelope. */
        volatile float pulse = 0;
        /** Brightness: amount of 2nd and 3rd harmonics (0..1). */
        volatile float bright = 0.3f;
        float f = 440, a = 0, p = 0, phase = 0, lfo = 0;
    }

    /** Lowpassed noise, for wind. */
    static final class Noise {
        volatile float amp = 0, cutoff = 800, pan = 0;
        float a = 0, lp = 0, lp2 = 0, p = 0;
        int seed = 12345;
    }

    private static final class Bell {
        final float[] freqs, amps;
        final float decay, pan;
        float t = 0, gain;
        Bell(float[] freqs, float[] amps, float decay, float pan, float gain) {
            this.freqs = freqs; this.amps = amps; this.decay = decay; this.pan = pan; this.gain = gain;
        }
    }

    final List<Tone> tones = new ArrayList<>();
    final List<Noise> noises = new ArrayList<>();
    private final ConcurrentLinkedQueue<Bell> incoming = new ConcurrentLinkedQueue<>();
    private final List<Bell> bells = new ArrayList<>();
    private volatile boolean running;
    private volatile float master = 1f;
    private Thread thread;

    Tone tone() { Tone t = new Tone(); synchronized (tones) { tones.add(t); } return t; }
    Noise noise() { Noise n = new Noise(); synchronized (noises) { noises.add(n); } return n; }

    void setMaster(float v) { master = v; }

    /** A bell-like ping: inharmonic partials with exponential decay. */
    void bell(float freq, float pan, float gain, float decay) {
        incoming.add(new Bell(new float[]{freq, freq * 2.76f, freq * 5.40f}, new float[]{1f, 0.35f, 0.12f}, decay, pan, gain));
    }

    /** A soft chime of two notes played together (major third), brighter and friendlier than a bell. */
    void chime(float freq, float pan, float gain, float decay) {
        incoming.add(new Bell(new float[]{freq, freq * 1.26f, freq * 2f}, new float[]{0.8f, 0.6f, 0.2f}, decay, pan, gain));
    }

    synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "PouAccessSynth");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    synchronized void stop() {
        running = false;
        thread = null;
    }

    void silence() {
        synchronized (tones) { for (Tone t : tones) { t.amp = 0; t.pulse = 0; } }
        synchronized (noises) { for (Noise n : noises) n.amp = 0; }
    }

    private void loop() {
        int frames = 512;
        int minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track;
        try {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes(Math.max(minBuf, frames * 4 * 2))
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setTransferMode(AudioTrack.MODE_STREAM).build();
            track.play();
        } catch (Throwable t) {
            running = false;
            return;
        }
        short[] out = new short[frames * 2];
        float[] mixL = new float[frames], mixR = new float[frames];
        final float twoPi = (float) (Math.PI * 2);
        final float glide = 1f - (float) Math.exp(-1.0 / (RATE * 0.04)); // ~40 ms smoothing
        while (running) {
            java.util.Arrays.fill(mixL, 0);
            java.util.Arrays.fill(mixR, 0);
            Tone[] ts;
            synchronized (tones) { ts = tones.toArray(new Tone[0]); }
            for (Tone t : ts) {
                float tf = t.freq, ta = t.amp, tp = t.pan, pr = t.pulse, br = t.bright;
                if (ta <= 0 && t.a < 1e-4f) { t.a = 0; continue; }
                for (int i = 0; i < frames; i++) {
                    t.f += (tf - t.f) * glide;
                    t.a += (ta - t.a) * glide;
                    t.p += (tp - t.p) * glide;
                    t.phase += t.f / RATE;
                    if (t.phase >= 1) t.phase -= 1;
                    float ph = t.phase * twoPi;
                    float s = (float) Math.sin(ph) + br * 0.35f * (float) Math.sin(2 * ph) + br * 0.15f * (float) Math.sin(3 * ph);
                    float env = 1;
                    if (pr > 0) {
                        t.lfo += pr / RATE;
                        if (t.lfo >= 1) t.lfo -= 1;
                        // on for the first 45% of each cycle, with smooth edges
                        float x = t.lfo / 0.45f;
                        env = x < 1 ? 0.5f - 0.5f * (float) Math.cos(x * twoPi) : 0;
                    }
                    float v = s * t.a * env;
                    float pan = (t.p + 1) * 0.25f * (float) Math.PI;
                    mixL[i] += v * (float) Math.cos(pan);
                    mixR[i] += v * (float) Math.sin(pan);
                }
            }
            Noise[] ns;
            synchronized (noises) { ns = noises.toArray(new Noise[0]); }
            for (Noise n : ns) {
                float ta = n.amp;
                if (ta <= 0 && n.a < 1e-4f) { n.a = 0; continue; }
                float k = 1f - (float) Math.exp(-twoPi * n.cutoff / RATE);
                for (int i = 0; i < frames; i++) {
                    n.a += (ta - n.a) * glide * 0.3f;
                    n.p += (n.pan - n.p) * glide;
                    n.seed = n.seed * 1103515245 + 12345;
                    float w = ((n.seed >> 8) & 0xFFFF) / 32768f - 1f;
                    n.lp += (w - n.lp) * k;
                    n.lp2 += (n.lp - n.lp2) * k;
                    float v = n.lp2 * n.a * 2.5f;
                    float pan = (n.p + 1) * 0.25f * (float) Math.PI;
                    mixL[i] += v * (float) Math.cos(pan);
                    mixR[i] += v * (float) Math.sin(pan);
                }
            }
            for (Bell b; (b = incoming.poll()) != null; ) bells.add(b);
            for (int j = bells.size() - 1; j >= 0; j--) {
                Bell b = bells.get(j);
                float pan = (b.pan + 1) * 0.25f * (float) Math.PI;
                float gl = (float) Math.cos(pan), gr = (float) Math.sin(pan);
                for (int i = 0; i < frames; i++) {
                    float t = b.t;
                    float attack = Math.min(1f, t / 0.004f);
                    float s = 0;
                    for (int p = 0; p < b.freqs.length; p++) {
                        s += b.amps[p] * (float) Math.sin(twoPi * b.freqs[p] * t) * (float) Math.exp(-t * (1 + p * 1.5f) / b.decay);
                    }
                    s *= attack * b.gain;
                    mixL[i] += s * gl;
                    mixR[i] += s * gr;
                    b.t += 1f / RATE;
                }
                if (b.t > b.decay * 6) bells.remove(j);
            }
            float m = master;
            for (int i = 0; i < frames; i++) {
                out[2 * i] = clip(mixL[i] * m);
                out[2 * i + 1] = clip(mixR[i] * m);
            }
            track.write(out, 0, out.length);
        }
        try { track.stop(); track.release(); } catch (Throwable ignored) {}
    }

    private static short clip(float v) {
        // soft clip so overlapping sounds never crackle
        float x = (float) Math.tanh(v);
        return (short) (x * 32000);
    }
}
