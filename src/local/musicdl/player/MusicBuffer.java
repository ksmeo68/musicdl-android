package local.musicdl.player;

/** Stereo PCM FIFO. Only the music waits for pre-roll, never the live microphone. */
final class MusicBuffer {
    static final int BLOCK = 960; // 10 ms at 48 kHz, two channels
    private final short[] queue = new short[BLOCK * 7];
    private int size;
    private boolean primed;

    void reset() {
        size = 0;
        primed = false;
    }

    int pull(short[] incoming, int count, short[] block) {
        // Discard a stale backlog rather than growing delay after a route stall.
        count &= ~1;
        int keep = Math.min(size, queue.length - count);
        if (keep < size) System.arraycopy(queue, size - keep, queue, 0, keep);
        System.arraycopy(incoming, 0, queue, keep, count);
        size = keep + count;
        if (!primed && size < 3 * BLOCK) return 0;
        primed = true;
        if (size < BLOCK) {
            primed = false;
            return 0;
        }
        System.arraycopy(queue, 0, block, 0, BLOCK);
        size -= BLOCK;
        System.arraycopy(queue, BLOCK, queue, 0, size);
        return BLOCK;
    }
}
