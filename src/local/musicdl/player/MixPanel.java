package local.musicdl.player;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.View;
import android.widget.*;
import java.util.*;
import rikka.shizuku.Shizuku;

final class MixPanel {
    private static final int REQUEST = 831;
    private final Activity activity;
    private final PlaybackService player;
    private final MicMix mix;
    private final PackageManager pm;
    private final LinearLayout box;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Button target, start, setup, floating, source;
    private final TextView detail;
    private final TextView state, level;
    private final ProgressBar mic, music;
    private String label = "";
    private int uid = -1;
    private boolean requesting;

    MixPanel(Activity activity, PlaybackService player) {
        this.activity = activity;
        this.player = player;
        mix = player.mix;
        pm = activity.getPackageManager();
        box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, pad / 2);
        note("请先选接收应用、开混音，再进入语音。建议戴耳机，避免回声。", false);
        target = button("选择应用", this::choose);
        resolve();
        source = button("声音来源", () -> new AlertDialog.Builder(activity).setTitle("选择发送内容")
                .setItems(MixMode.LABELS, (d, i) -> {
                    if (i == MixMode.ALL) new AlertDialog.Builder(activity).setTitle("发送全部可用声音？")
                            .setMessage(MixMode.DETAILS[i]).setNegativeButton("取消",null)
                            .setPositiveButton("确认",(v,which)->mix.chooseMode(i)).show();
                    else mix.chooseMode(i);
                }).show());
        detail = note("", false);
        floating = button("显示悬浮窗", this::toggleWindow);
        level = note("", true);
        SeekBar slider = new SeekBar(activity);
        slider.setMax(100);
        slider.setContentDescription("发送音乐音量");
        slider.setProgress(mix.level());
        box.addView(slider);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
            public void onProgressChanged(SeekBar s, int value, boolean user) {
                mix.level(value);
                updateLevel();
            }
        });
        updateLevel();
        note("人声保持原音量，说话时自动压低音乐。0% 只传人声。", false);
        mic = meter("麦克风");
        music = meter("发送音乐");
        state = note("", true);
        setup = button("设置权限", this::setup);
        start = button("开启混音", () -> {
            if (mix.active()) mix.stop("");
            else if (Build.VERSION.SDK_INT < 33) toast("需要 Android 13 及以上");
            else if (uid < 0) choose();
            else if (!authorized() || !mix.allowed()) setup();
            else mix.startSelected();
            refresh();
        });
        note("仅在本机实时混音，不保存录音。暂停音乐或离开通话仍会传人声，请主动停止。最长 2 小时。", false);
    }

    private void toggleWindow() {
        if (mix.floating.visible()) { mix.floating.hide(); return; }
        if (!Settings.canDrawOverlays(activity)) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName())));
                toast("请允许 musicdl 音乐显示悬浮窗，再返回点「显示悬浮窗」。");
            } catch (RuntimeException e) { toast("请在系统设置中开启 musicdl 音乐的悬浮窗权限。"); }
            return;
        }
        mix.floating.show();
    }

    private void toast(String s) { Toast.makeText(activity, s, Toast.LENGTH_LONG).show(); }
    private TextView note(String s, boolean bold) {
        TextView v = new TextView(activity);
        v.setText(s);
        v.setTextColor(bold ? 0xff6746ce : 0xff625873);
        v.setTextSize(bold ? 15 : 13);
        v.setPadding(0, 10, 0, 10);
        box.addView(v);
        return v;
    }
    private Button button(String text, Runnable action) {
        Button v = new Button(activity);
        v.setText(text);
        v.setAllCaps(false);
        v.setOnClickListener(ignored -> action.run());
        box.addView(v);
        return v;
    }
    private ProgressBar meter(String name) {
        LinearLayout row = new LinearLayout(activity);
        TextView label = new TextView(activity);
        label.setText(name);
        label.setTextSize(13);
        label.setTextColor(0xff625873);
        label.setEms(5);
        row.addView(label);
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(32768);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.addView(bar, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(row);
        return bar;
    }
    private void updateLevel() { level.setText("发给对方的音乐音量  " + mix.level() + "%"); }

    private void resolve() {
        try {
            ApplicationInfo app = pm.getApplicationInfo(mix.target(), 0);
            label = pm.getApplicationLabel(app).toString();
            uid = app.uid;
            target.setText("发送给  ·  " + label);
        } catch (PackageManager.NameNotFoundException e) {
            uid = -1;
            target.setText("选择微信或游戏");
        }
    }

    private void choose() {
        List<String> names = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Map<String,String> packages = new HashMap<>();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : pm.queryIntentActivities(query, 0)) {
            ApplicationInfo app = info.activityInfo.applicationInfo;
            String pkg = app.packageName;
            if (app.uid < 10000 || pkg.equals(activity.getPackageName()) || !seen.add(pkg)) continue;
            try {
                String[] requested = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS).requestedPermissions;
                if (requested == null || !Arrays.asList(requested).contains(Manifest.permission.RECORD_AUDIO)) continue;
            } catch (PackageManager.NameNotFoundException e) { continue; }
            String name = pm.getApplicationLabel(app) + "\n" + pkg;
            packages.put(name, pkg);
            names.add(name);
        }
        Collections.sort(names, Comparator.comparing((String s) -> !"com.tencent.mm".equals(packages.get(s)))
                .thenComparing(String::compareToIgnoreCase));
        if (names.isEmpty()) { toast("没有找到支持麦克风的应用"); return; }
        new AlertDialog.Builder(activity).setTitle("仅向所选应用发送")
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    mix.select(packages.get(names.get(i)));
                    resolve();
                }).show();
    }

    private boolean authorized() {
        try { return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == 0; }
        catch (RuntimeException e) { return false; }
    }

    private void setup() {
        try {
            if (!Shizuku.pingBinder()) {
                Intent intent = pm.getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (intent == null) intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/zh-hans/download/"));
                activity.startActivity(intent);
            } else if (!authorized()) {
                if (Shizuku.shouldShowRequestPermissionRationale()) {
                    toast("请在 Shizuku 的已授权应用中允许 musicdl 音乐");
                    Intent intent = pm.getLaunchIntentForPackage("moe.shizuku.privileged.api");
                    if (intent != null) activity.startActivity(intent);
                } else Shizuku.requestPermission(REQUEST);
            } else if (!mix.allowed()) {
                if (!requesting && (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != 0 ||
                        activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != 0)) {
                    requesting = true;
                    activity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, REQUEST);
                } else {
                    activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + activity.getPackageName())));
                }
            }
        } catch (RuntimeException e) { toast("请检查 Shizuku 是否已启动并授权。"); }
    }

    private void refresh() {
        boolean active = mix.active();
        boolean ready = authorized() && mix.allowed();
        target.setEnabled(!active);
        floating.setText(mix.floating.visible() ? "隐藏悬浮窗" : Settings.canDrawOverlays(activity) ? "显示悬浮窗" : "允许悬浮窗");
        source.setText("声音来源  ·  " + MixMode.LABELS[mix.mode]);
        detail.setText(MixMode.DETAILS[mix.mode]);
        start.setText(active ? "停止混音" : "开启混音");
        start.setVisibility(active || ready ? View.VISIBLE : View.GONE);
        setup.setVisibility(active || ready ? View.GONE : View.VISIBLE);
        setup.setText(!Shizuku.pingBinder() ? "安装或打开 Shizuku" : !authorized() ? "授权 Shizuku" : "允许麦克风和通知");
        state.setText(!mix.status.isEmpty() ? mix.status : !Shizuku.pingBinder() ? "请先用 USB 或无线调试启动 Shizuku"
                : !ready ? "需要 Shizuku 授权、麦克风和通知" : "未开启 · 通知栏可随时停止");
        mic.setProgress(mix.voice);
        music.setProgress(mix.music);
    }

    AlertDialog show() {
        if (Build.VERSION.SDK_INT < 33) return new AlertDialog.Builder(activity).setTitle("麦克风混音")
                .setMessage("需要 Android 13 或更高版本和 Shizuku。").setPositiveButton("知道了", null).show();
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("麦克风混音").setView(scroll)
                .setPositiveButton("返回播放器", null).show();
        dialog.setOnDismissListener(d -> main.removeCallbacksAndMessages(null));
        main.post(new Runnable() {
            public void run() {
                if (!dialog.isShowing()) return;
                refresh();
                main.postDelayed(this, mix.active() ? 200 : 800);
            }
        });
        return dialog;
    }
}
