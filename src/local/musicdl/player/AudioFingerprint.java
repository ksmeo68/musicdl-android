package local.musicdl.player;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.function.BooleanSupplier;
import java.util.zip.CRC32;

// Adapted from goshazam and ShazamIO. See assets/NOTICE-goshazam.txt.
final class AudioFingerprint {
    static final int SAMPLE_RATE = 16000;
    private static final int WINDOW = 2048;
    private static final int STEP = 128;
    private static final int BINS = WINDOW / 2 + 1;
    private static final int FRAMES = 256;
    private static final double MIN_PEAK = 1.0 / 64;
    private static final double[] HANN = new double[WINDOW];
    private static final int[] REVERSED = new int[WINDOW];
    private static final double[] COS = new double[WINDOW / 2];
    private static final double[] SIN = new double[WINDOW / 2];
    private static final int[] NEAR_BINS = {-10, -7, -4, -3, 1, 2, 5, 8};
    private static final int[] NEAR_FRAMES = {-53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249};

    static {
        for (int i = 0; i < WINDOW; i++) {
            HANN[i] = .5 * (1 - Math.cos(2 * Math.PI * (i + 1) / (WINDOW + 1)));
            REVERSED[i] = Integer.reverse(i) >>> 21;
        }
        for (int i = 0; i < COS.length; i++) {
            double angle = -2 * Math.PI * i / WINDOW;
            COS[i] = Math.cos(angle);
            SIN[i] = Math.sin(angle);
        }
    }

    static final class Signature {
        final String uri;
        final int milliseconds;
        Signature(byte[] bytes, int samples) {
            uri = "data:audio/vnd.shazam.sig;base64," + Base64.getEncoder().encodeToString(bytes);
            milliseconds = samples * 1000 / SAMPLE_RATE;
        }
    }

    private final double[][] spectrum = new double[FRAMES][BINS];
    private final double[][] spread = new double[FRAMES][BINS];
    private final double[] real = new double[WINDOW];
    private final double[] imaginary = new double[WINDOW];
    private final ByteArrayOutputStream[] bands = {
        new ByteArrayOutputStream(), new ByteArrayOutputStream(), new ByteArrayOutputStream(), new ByteArrayOutputStream()
    };
    private final int[] lastFrame = new int[bands.length];
    private int peakCount;

    Signature create(short[] samples, BooleanSupplier cancelled) {
        int frames = 0;
        while ((frames + 1) * STEP <= samples.length && (frames * STEP < 4 * SAMPLE_RATE || peakCount < 255)) {
            if (cancelled.getAsBoolean()) return null;
            int position = frames & (FRAMES - 1);
            spectrum(samples, (frames + 1) * STEP - WINDOW, spectrum[position]);
            spread(position);
            frames++;
            if (frames >= 46) recordPeaks(frames);
        }
        return peakCount < 10 ? null : new Signature(encode(frames * STEP), frames * STEP);
    }

    private void spectrum(short[] samples, int start, double[] out) {
        for (int i = 0; i < WINDOW; i++) {
            int input = start + i;
            real[REVERSED[i]] = input >= 0 ? samples[input] * HANN[i] : 0;
            imaginary[REVERSED[i]] = 0;
        }
        for (int size = 2; size <= WINDOW; size <<= 1) {
            int half = size / 2;
            for (int base = 0; base < WINDOW; base += size) {
                for (int j = 0; j < half; j++) {
                    int a = base + j, b = a + half, k = j * WINDOW / size;
                    double r = real[b] * COS[k] - imaginary[b] * SIN[k];
                    double im = real[b] * SIN[k] + imaginary[b] * COS[k];
                    real[b] = real[a] - r;
                    imaginary[b] = imaginary[a] - im;
                    real[a] += r;
                    imaginary[a] += im;
                }
            }
        }
        for (int i = 0; i < BINS; i++)
            out[i] = Math.max(1e-10, (real[i] * real[i] + imaginary[i] * imaginary[i]) / 131072);
    }

    private void spread(int frame) {
        double[] source = spectrum[frame];
        double[] latest = spread[frame];
        double[] prior1 = relative(spread, frame - 1);
        double[] prior3 = relative(spread, frame - 3);
        double[] prior6 = relative(spread, frame - 6);
        for (int i = 0; i < BINS; i++) {
            double value = i < BINS - 3 ? Math.max(source[i], Math.max(source[i + 1], source[i + 2])) : source[i];
            latest[i] = value;
            prior1[i] = Math.max(prior1[i], value);
            prior3[i] = Math.max(prior3[i], prior1[i]);
            prior6[i] = Math.max(prior6[i], prior3[i]);
        }
    }

    private void recordPeaks(int frame) {
        double[] input = relative(spectrum, frame - 46);
        double[] surrounding = relative(spread, frame - 49);
        for (int i = 10; i < BINS - 10; i++) {
            double value = input[i];
            if (value < MIN_PEAK || value < surrounding[i - 1] || !localMaximum(frame, surrounding, i, value)) continue;
            double center = magnitude(value);
            double before = magnitude(input[i - 1]);
            double after = magnitude(input[i + 1]);
            double curvature = 2 * center - before - after;
            double bin = i * 64 + (curvature > 0 ? 32 * (after - before) / curvature : 0);
            double hertz = bin * SAMPLE_RATE / (WINDOW * 64);
            if (hertz <= 250 || hertz > 5500) continue;
            int band = hertz < 520 ? 0 : hertz < 1450 ? 1 : hertz < 3500 ? 2 : 3;
            record(band, frame - 46, (int) center, (int) bin);
        }
    }

    private boolean localMaximum(int frame, double[] surrounding, int bin, double value) {
        for (int offset : NEAR_BINS) if (value <= surrounding[bin + offset]) return false;
        for (int offset : NEAR_FRAMES) if (value <= relative(spread, frame + offset)[bin - 1]) return false;
        return true;
    }

    private static double[] relative(double[][] frames, int index) { return frames[index & (FRAMES - 1)]; }
    private static double magnitude(double power) { return Math.log(Math.max(MIN_PEAK, power)) * 1477.3 + 6144; }

    private void record(int band, int frame, int magnitude, int bin) {
        ByteArrayOutputStream data = bands[band];
        int delta = frame - lastFrame[band];
        if (delta >= 255) {
            data.write(255);
            for (int shift = 0; shift < 32; shift += 8) data.write(frame >>> shift);
            delta = 0;
        }
        data.write(delta);
        data.write(magnitude);
        data.write(magnitude >>> 8);
        data.write(bin);
        data.write(bin >>> 8);
        lastFrame[band] = frame;
        peakCount++;
    }

    private byte[] encode(int samples) {
        int size = 8;
        for (ByteArrayOutputStream band : bands) if (band.size() > 0) size += 8 + aligned(band.size());
        ByteBuffer out = ByteBuffer.allocate(48 + size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(0xCAFE2580).putInt(0).putInt(size).putInt(0x94119C00);
        out.position(28);
        out.putInt(3 << 27);
        out.position(40);
        out.putInt(samples + 3840).putInt(0x007C0000).putInt(0x40000000).putInt(size);
        for (int i = 0; i < bands.length; i++) {
            int length = bands[i].size();
            if (length == 0) continue;
            out.putInt(0x60030040 + i).putInt(length).put(bands[i].toByteArray());
            out.position(out.position() + aligned(length) - length);
        }
        CRC32 crc = new CRC32();
        crc.update(out.array(), 8, out.capacity() - 8);
        out.putInt(4, (int) crc.getValue());
        return out.array();
    }

    private static int aligned(int length) { return (length + 3) & ~3; }
}
