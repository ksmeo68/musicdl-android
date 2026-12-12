package local.musicdl.player;

import android.content.Context;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;

final class LyricPane extends FrameLayout {
    private final ListView list;
    private final LinearLayout empty;
    private final TextView message;
    private final Button action;
    private Lyrics lyrics;
    private int active = -1;
    private long followAt;
    private final int purple = 0xff6746ce;
    private final int muted = 0xff726981;
    private final BaseAdapter rows = new BaseAdapter() {
        public int getCount() { return lyrics == null ? 0 : lyrics.lines.size(); }
        public Object getItem(int index) { return lyrics.lines.get(index); }
        public long getItemId(int index) { return index; }
        public View getView(int index, View reuse, ViewGroup parent) {
            TextView row = reuse == null ? new TextView(getContext()) : (TextView)reuse;
            row.setGravity(Gravity.CENTER);
            row.setPadding(dp(5), dp(11), dp(5), dp(11));
            row.setTextSize(17);
            row.setText(lyrics.lines.get(index).text);
            style(row, index == active);
            return row;
        }
    };

    LyricPane(Context context, IntConsumer seek) {
        super(context);
        list = new ListView(context);
        list.setDivider(null);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setAdapter(rows);
        list.setOnTouchListener((v, e) -> {
            int type = e.getActionMasked();
            if (type == MotionEvent.ACTION_DOWN || type == MotionEvent.ACTION_MOVE) {
                getParent().requestDisallowInterceptTouchEvent(true);
                followAt = Long.MAX_VALUE;
            } else if (type == MotionEvent.ACTION_UP || type == MotionEvent.ACTION_CANCEL) {
                followAt = SystemClock.elapsedRealtime() + 3600;
            }
            return false;
        });
        list.setOnItemClickListener((parent, view, index, id) -> {
            if (lyrics != null && lyrics.timed && index < lyrics.lines.size()) {
                seek.accept(lyrics.lines.get(index).time);
                followAt = 1;
            }
        });
        addView(list, new LayoutParams(-1, -1));
        empty = new LinearLayout(context);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        message = new TextView(context);
        message.setTextSize(15);
        message.setGravity(Gravity.CENTER);
        message.setTextColor(muted);
        message.setPadding(dp(15), 0, dp(15), dp(12));
        empty.addView(message);
        action = new Button(context);
        action.setTextColor(purple);
        action.setBackgroundColor(0x116746ce);
        empty.addView(action);
        addView(empty, new LayoutParams(-1, -1));
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        int pad = Math.max(0, h / 2 - dp(24));
        list.setPadding(0, lyrics != null && lyrics.timed ? pad : dp(6), 0, pad);
        followAt = 1;
    }

    void notice(String content, String button, Runnable click) {
        lyrics = null;
        rows.notifyDataSetChanged();
        active = -1;
        list.setVisibility(GONE);
        empty.setVisibility(VISIBLE);
        message.setText(content);
        action.setVisibility(click == null ? GONE : VISIBLE);
        action.setText(button);
        action.setOnClickListener(v -> { if (click != null) click.run(); });
    }

    void display(Lyrics value) {
        lyrics = value;
        active = -1;
        followAt = 1;
        empty.setVisibility(GONE);
        list.setVisibility(VISIBLE);
        int pad = Math.max(0, getHeight() / 2 - dp(24));
        list.setPadding(0, value.timed ? pad : dp(6), 0, pad);
        rows.notifyDataSetChanged();
        list.setSelection(0);
    }

    private void style(TextView view, boolean selected) {
        view.setTextColor(selected ? purple : muted);
        view.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    }

    void progress(int ms) {
        if (lyrics == null || !lyrics.timed || getHeight() <= 0) return;
        int next = lyrics.at(ms);
        boolean changed = next != active;
        if (changed) {
            active = next;
            for (int i = 0; i < list.getChildCount(); i++)
                style((TextView)list.getChildAt(i), list.getFirstVisiblePosition() + i == active);
        }
        if (SystemClock.elapsedRealtime() < followAt || (!changed && followAt == 0)) return;
        followAt = 0;
        int index = Math.max(0, next);
        if (index < list.getFirstVisiblePosition() || index > list.getLastVisiblePosition())
            list.setSelectionFromTop(index, 0);
        else list.smoothScrollToPositionFromTop(index, 0, 300);
    }
}
