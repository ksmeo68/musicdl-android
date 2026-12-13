package local.musicdl.player;

import java.util.Locale;

/** One writer per transfer. UI reads a consistent snapshot without posting per network packet. */
final class TransferProgress {
    static final class State {
        final String label;
        final int percent;
        State(String label, int percent) { this.label = label; this.percent = percent; }
    }
    private volatile State state = new State("正在准备…", -1);
    private long next;
    State read() { return state; }
    void stage(String label) {
        next = 0;
        state = new State(label, -1);
    }
    static int percent(long done, long total) {
        return total <= 0 ? -1 : (int)Math.max(0, Math.min(100, done * 100.0 / total));
    }
    static String size(long bytes) {
        if (bytes < 1000) return bytes + " B";
        if (bytes < 1000000) return (bytes / 1000) + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1000000.0);
    }
    void bytes(long done, long total) {
        long now = System.nanoTime();
        if (done != 0 && done != total && now < next) return;
        next = now + 150000000L;
        int percent = percent(done, total);
        state = new State(percent < 0 ? "已下载 " + size(done)
            : percent + "%  ·  " + size(done) + " / " + size(total), percent);
    }
    void segments(int count, int total, long bytes) {
        int percent = percent(count, total);
        state = new State(percent + "%  ·  " + count + "/" + total + " 段  ·  " + size(bytes), percent);
    }
}
