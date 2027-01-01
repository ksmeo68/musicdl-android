package local.musicdl.player;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

import static android.view.ViewGroup.LayoutParams.*;

/** A single touchable, non-focusable window; never covers the rest of the screen. */
final class MixFloat {
    private final PlaybackService player;
    private final MicMix mix;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private WindowManager.LayoutParams params;
    private LinearLayout root;
    private TextView title, state, toggle, play, badge, amount, hint;
    private final TextView[] buttons = new TextView[3];
    private SeekBar slider;
    private boolean compact;
    private long confirmUntil;
    private int width, height;
    private static final int VIOLET = 0xff7452df, PILL = 0xff403558, INK = 0xff261e3d;
    MixFloat(PlaybackService player, MicMix mix) { this.player = player; this.mix = mix; }
    boolean visible() { return root != null; }
    private int dp(int n) { return Math.round(n * player.getResources().getDisplayMetrics().density); }
    private GradientDrawable bg(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }
    private TextView item(LinearLayout group, String text, int size, int h, int w, Runnable click) {
        TextView v = new TextView(player);
        v.setGravity(Gravity.CENTER);
        v.setTextSize(size);
        v.setTextColor(Color.WHITE);
        v.setSingleLine();
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setText(text);
        if (click != null) {
            v.setBackground(bg(PILL, 11));
            v.setOnClickListener(view -> { click.run(); refresh(); });
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w == 0 ? 0 : dp(w), dp(h), w == 0 ? 1 : 0);
        p.setMargins(dp(2), dp(2), dp(2), dp(2));
        group.addView(v, p);
        return v;
    }
    private LinearLayout row() {
        LinearLayout r = new LinearLayout(player);
        r.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(r, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        return r;
    }
    void show() {
        if (visible() || !Settings.canDrawOverlays(player)) return;
        wm = player.getSystemService(WindowManager.class);
        params = new WindowManager.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = dp(12);
        params.y = dp(100);
        params.setTitle("musicdl 混音");
        root = new LinearLayout(player);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setElevation(dp(5));
        try {
            draw(false);
            wm.addView(root, params);
            handler.post(tick);
        } catch (RuntimeException e) { hide(); mix.status = "无法显示悬浮窗，请检查悬浮窗权限。"; }
    }

    private void draw(boolean small) {
        compact = small;
        confirmUntil = 0;
        root.removeAllViews();
        Rect bounds = wm.getCurrentWindowMetrics().getBounds();
        width = bounds.width();
        height = bounds.height();
        params.width = small ? dp(58) : Math.min(dp(310),width - dp(12));
        int pad = dp(small ? 2 : 8);
        root.setPadding(pad,pad,pad,pad);
        root.setBackground(bg(INK, small ? 30 : 20));
        if (small) {
            badge = item(row(), "♫", 14, 50, 0, () -> draw(false));
            badge.setContentDescription("展开混音悬浮窗");
            drag(badge);
        } else {
            LinearLayout head = row();
            title = item(head,"",14,34,0,null);
            title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            title.setContentDescription("拖动悬浮窗");
            drag(title);
            item(head,"收起",12,34,48,() -> draw(true));
            item(head,"关闭",12,34,48,() -> { mix.stop(""); hide(); });
            LinearLayout transport = row();
            item(transport,"上一首",13,37,0,() -> player.next(false));
            play = item(transport,"播放",13,37,0,player::toggle);
            item(transport,"下一首",13,37,0,() -> player.next(true));
            LinearLayout choices = row();
            for (int i=0;i<3;i++) {
                int value=i;
                buttons[i]=item(choices,MixMode.LABELS[i],12,37,0,() -> pick(value));
            }
            hint = item(row(),"",11,21,0,null);
            hint.setTextColor(0xffe0d6ff);
            LinearLayout levels = row();
            amount = item(levels,"",12,34,78,null);
            slider = new SeekBar(player);
            slider.setContentDescription("发送音量");
            slider.setMax(100);
            slider.setProgressTintList(android.content.res.ColorStateList.valueOf(0xffc1acff));
            slider.setThumbTintList(android.content.res.ColorStateList.valueOf(0xffe1d8ff));
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onStartTrackingTouch(SeekBar b) {}
                public void onStopTrackingTouch(SeekBar b) {}
                public void onProgressChanged(SeekBar b,int n,boolean user) {
                    if (user) { mix.level(n); amount.setText("发送 " + n + "%"); }
                }
            });
            levels.addView(slider,new LinearLayout.LayoutParams(0,dp(38),1));
            state=item(row(),"",12,24,0,null);
            state.setEllipsize(TextUtils.TruncateAt.END);
            toggle=item(row(),"开启混音",15,42,0,() -> {
                if (mix.active()) mix.stop(""); else mix.startSelected();
            });
        }
        refresh();
        clamp();
    }

    private void pick(int value) {
        if (value == MixMode.ALL && mix.mode != value && SystemClock.elapsedRealtime() >= confirmUntil) {
            confirmUntil = SystemClock.elapsedRealtime()+4500;
            return;
        }
        confirmUntil = 0;
        mix.chooseMode(value);
    }

    private void drag(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            int x,y;
            float sx,sy;
            boolean moved;
            public boolean onTouch(View view,MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x=params.x; y=params.y; sx=e.getRawX(); sy=e.getRawY(); moved=false; break;
                    case MotionEvent.ACTION_MOVE:
                        float dx=e.getRawX()-sx, dy=e.getRawY()-sy;
                        if (Math.abs(dx)+Math.abs(dy)>dp(5)) moved=true;
                        if (moved) { params.x=x+(int)dx; params.y=y+(int)dy; clamp(); }
                        break;
                    case MotionEvent.ACTION_UP:
                        if (!moved) view.performClick();
                        break;
                }
                return true;
            }
        });
    }
    private void clamp() {
        params.x=Math.max(0,Math.min(params.x,width-params.width));
        params.y=Math.max(0,Math.min(params.y,height-dp(compact?92:326)));
        if (root != null && root.isAttachedToWindow()) wm.updateViewLayout(root,params);
    }

    private String destination;
    private void refresh() {
        if (!visible()) return;
        if (compact) {
            badge.setText(mix.routed() ? "发送" : mix.active() ? "连接" : "♫");
            badge.setBackground(bg(mix.active()?VIOLET:PILL,26));
            return;
        }
        PlaybackService.Item song = player.current();
        title.setText(" ⠿  " + (song == null ? "混音控制" : song.title));
        play.setText(player.playing()?"暂停":"播放");
        for(int i=0;i<3;i++) buttons[i].setBackground(bg(i==mix.mode?VIOLET:PILL,11));
        hint.setText(confirmUntil > SystemClock.elapsedRealtime() ? "可能回传对方声音 · 再点「全部可用」确认"
                : mix.mode == MixMode.PLAYER ? "暂停音乐仍传人声" : mix.mode == MixMode.MEDIA ?
                "全手机 · 排除标记为通话的声音" : "全手机 · 可能含对方声音，请戴耳机");
        if (!slider.isPressed()) slider.setProgress(mix.level());
        amount.setText("发送 " + mix.level() + "%");
        if (!mix.target().equals(destination)) {
            destination = mix.target();
            try {
                android.content.pm.PackageManager pm=player.getPackageManager();
                targetLabel=pm.getApplicationLabel(pm.getApplicationInfo(destination,0)).toString();
            } catch (Exception e) { targetLabel="请先在播放器选择应用"; }
        }
        state.setText(mix.active() ? mix.status : mix.status.isEmpty() ? "目标 · "+targetLabel : mix.status);
        toggle.setText(mix.active()?"停止混音":"开启混音 · "+targetLabel);
        toggle.setBackground(bg(mix.active()?0xffac3557:VIOLET,12));
    }
    private String targetLabel = "";
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!visible()) return;
            if (!Settings.canDrawOverlays(player)) { mix.stop(""); hide(); return; }
            Rect b=wm.getCurrentWindowMetrics().getBounds();
            if (b.width()!=width || b.height()!=height) draw(compact); else refresh();
            handler.postDelayed(this,420);
        }
    };
    void hide() {
        handler.removeCallbacks(tick);
        if (root != null) {
            try { wm.removeViewImmediate(root); } catch (RuntimeException ignored) {}
            root=null;
        }
    }
}
