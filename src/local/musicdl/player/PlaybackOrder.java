package local.musicdl.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class PlaybackOrder {
    enum Mode {
        SEQUENTIAL("顺序播放"), SHUFFLE("随机播放"), REPEAT_ONE("单曲循环");

        final String label;
        Mode(String label) { this.label = label; }
    }

    private Mode mode = Mode.SEQUENTIAL;
    private int size;
    private int index = -1;
    private final List<Integer> shuffled = new ArrayList<>();
    private int shufflePosition;

    Mode mode() { return mode; }

    void mode(Mode value) {
        if (mode == value) return;
        mode = value;
        if (mode == Mode.SHUFFLE) shuffle();
    }

    void reset(int count, int start) {
        size = count;
        index = start;
        if (mode == Mode.SHUFFLE) shuffle();
    }

    boolean canSkip(boolean forward) {
        if (index < 0) return false;
        if (mode == Mode.SHUFFLE) return size > 1;
        return forward ? index + 1 < size : index > 0;
    }

    int skip(boolean forward) {
        if (!canSkip(forward)) return -1;
        if (mode == Mode.SHUFFLE) {
            if (forward && shufflePosition == size - 1) shuffle();
            shufflePosition = Math.floorMod(shufflePosition + (forward ? 1 : -1), size);
            index = shuffled.get(shufflePosition);
        } else {
            index += forward ? 1 : -1;
        }
        return index;
    }

    int completed() {
        return mode == Mode.REPEAT_ONE ? -1 : skip(true);
    }

    List<Integer> displayOrder() {
        if (mode == Mode.SHUFFLE) return new ArrayList<>(shuffled);
        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < size; i++) indices.add(i);
        return indices;
    }

    void preferNext(int at) {
        if (mode != Mode.SHUFFLE || at == index || !shuffled.remove(Integer.valueOf(at))) return;
        shufflePosition = shuffled.indexOf(index);
        shuffled.add(shufflePosition + 1, at);
    }

    void select(int at) {
        index = at;
        if (mode == Mode.SHUFFLE) shufflePosition = shuffled.indexOf(at);
    }

    private void shuffle() {
        shuffled.clear();
        shufflePosition = 0;
        if (index < 0) return;
        for (int track = 0; track < size; track++) {
            if (track != index) shuffled.add(track);
        }
        Collections.shuffle(shuffled);
        shuffled.add(0, index);
    }
}
