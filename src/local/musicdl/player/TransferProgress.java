package local.musicdl.player;

import java.util.Locale;

/** One writer per transfer. UI reads a consistent snapshot without posting per network packet. */
final class TransferProgress {
    static final class State {
        final String label;
        final int percent;
        final long updated;
        final String amounts;
        final boolean waiting;
        State(String label, int percent) { this(label, percent, 0, "", false); }
        State(String label, int percent, long updated, String amounts, boolean waiting) {
            this.label = label;
            this.percent = percent;
            this.updated = updated;
            this.amounts = amounts;
            this.waiting = waiting;
        }
    }

    private volatile State state = new State("正在准备…", -1);
    private long next, sampledAt, sampledBytes;
    private double rate;

    State read() {
        State s = state;
        if (s.updated != 0 && !s.waiting && s.percent != 100 && System.nanoTime() - s.updated > 4000000000L) {
            synchronized (this) {
                if (state == s) state = new State(s.amounts + " · 等待数据…", s.percent, s.updated, s.amounts, true);
                return state;
            }
        }
        return s;
    }

    synchronized void stage(String label) {
        next = sampledAt = sampledBytes = 0;
        rate = 0;
        state = new State(label, -1);
    }

    // Keep the completed data bar visible during validation and MediaStore writes.
    synchronized void finishing(String label) {
        state = new State(label, 100);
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
        sample(done, total, -1, -1, System.nanoTime());
    }
    void segments(int count, int total, long bytes) {
        sample(bytes, -1, count, total, System.nanoTime());
    }

    private static String timeLeft(long seconds) {
        if (seconds < 60) return seconds + " 秒";
        if (seconds >= 3600) return (seconds / 3600) + " 小时 " + (seconds % 3600 / 60) + " 分";
        return seconds / 60 + " 分 " + seconds % 60 + " 秒";
    }

    synchronized void sample(long bytes, long length, int part, int parts, long now) {
        int pct = part < 0 ? percent(bytes, length) : percent(part, parts);
        if (bytes != 0 && pct != 100 && part < 0 && now < next && bytes >= sampledBytes) return;
        next = now + 150000000L;
        if (sampledAt == 0 || bytes < sampledBytes || bytes == 0 || state.waiting) {
            rate = 0;
            sampledAt = now;
            sampledBytes = bytes;
        } else if (now - sampledAt >= 450000000L && bytes > sampledBytes) {
            double recent = (bytes - sampledBytes) * 1e9 / (now - sampledAt);
            rate = rate == 0 ? recent : rate * .65 + recent * .35;
            sampledAt = now;
            sampledBytes = bytes;
        }
        String amounts = (pct >= 0 ? pct + "%  ·  " : "已下载 ")
            + (part < 0 ? size(bytes) + (length > 0 ? " / " + size(length) : "")
                : part + (parts > 0 ? "/" + parts : "") + " 段  ·  " + size(bytes));
        String detail = "";
        if (pct == 100) amounts = "传输完毕 · " + size(bytes);
        else if (rate >= 1) {
            detail = "\n" + size((long)rate) + "/s";
            if (length > bytes) detail += "  ·  约剩 " + timeLeft((long)Math.ceil((length - bytes) / rate));
        }
        state = new State(amounts + detail, pct, now, amounts, false);
    }
}
