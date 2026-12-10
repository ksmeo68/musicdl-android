package local.musicdl.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int PAPER = Color.rgb(247,245,251);
    private static final int INK = Color.rgb(31,25,49);
    private static final int MUTED = Color.rgb(98,88,115);
    private static final int ACCENT = Color.rgb(103,70,206);
    private static final int PALE = Color.rgb(238,232,252);
    private static final int NIGHT = Color.rgb(39,30,66);
    private static final int LIGHT = Color.rgb(223,213,245);
    private static final Uri AUDIO = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
    private static final String SAVED_FOLDER = "Music/musicdl/";
    private static final int PERMISSION = 15;

    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final ExecutorService searchWorkers = Executors.newFixedThreadPool(5);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final EnumSet<MusicSources.Source> enabled = EnumSet.of(MusicSources.Source.BILI, MusicSources.Source.KUGOU, MusicSources.Source.KUWO);
    private final List<MusicSources.Track> tracks = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private final Set<String> saving = new HashSet<>();
    private List<PlaybackService.Item> localLibrary = new ArrayList<>();
    private PlaybackService service;
    private boolean bound;
    private boolean dead;
    private boolean visible;
    private boolean localPage;
    private boolean onlyCar = true;
    private boolean userSeeking;
    private boolean loadingLibrary;
    private volatile int searchRequest;
    private final Set<String> extraEnabled = new HashSet<>();
    private List<DesktopSources.Option> extraSources = new ArrayList<>();
    private String desktopToken = "";
    private boolean desktopConnected;
    private Button sourceChoice;
    private volatile int previewRequest;
    private int searchesRemaining;
    private String query = "";
    private String searchHint = "搜歌名，也可以加上歌手或 DJ 版。";
    private String localHint = "";
    private MusicSources.Track selected;
    private MusicSources.Track playable;
    private PreviewAudio preparedAudio;

    private LinearLayout root;
    private LinearLayout body;
    private LinearLayout results;
    private TextView note;
    private TextView nowTitle;
    private TextView nowHint;
    private Button searchTab;
    private Button localTab;
    private Button play;
    private Button speed;
    private Button previous;
    private Button next;
    private SeekBar seek;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder token) {
            service = ((PlaybackService.PlayerBinder) token).service();
            refreshPlayer();
        }
        @Override public void onServiceDisconnected(ComponentName name) { service = null; }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        try (InputStream list = getAssets().open("sources.json")) {
            extraSources = DesktopSources.options(list);
        } catch (Exception ignored) {}
        android.content.SharedPreferences choices = getSharedPreferences("source-options", MODE_PRIVATE);
        Set<String> nativeSaved = choices.getStringSet("mobile-selected", null);
        if (nativeSaved != null) enabled.removeIf(source -> !nativeSaved.contains(source.name()));
        extraEnabled.addAll(choices.getStringSet("selected", java.util.Collections.emptySet()));
        Set<String> available = new HashSet<>();
        for (DesktopSources.Option option : extraSources) available.add(option.id);
        extraEnabled.retainAll(available);
        desktopToken = choices.getString("desktop-token", "");
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(PAPER);
        build();
        readDesktopIntent(getIntent());
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets system = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                boolean edgeToEdge = Build.VERSION.SDK_INT >= 35;
                int top = edgeToEdge ? system.top : 0;
                int bottom = edgeToEdge ? Math.max(system.bottom, ime.bottom) : 0;
                view.setPadding(dp(16) + (edgeToEdge ? system.left : 0), dp(10) + top,
                    dp(16) + (edgeToEdge ? system.right : 0), dp(10) + bottom);
                return insets;
            });
        }
        bound = bindService(new Intent(this, PlaybackService.class), connection, Context.BIND_AUTO_CREATE);
        main.post(new Runnable() {
            @Override public void run() {
                if (dead) return;
                refreshPlayer();
                main.postDelayed(this, 300);
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
    }

    @Override protected void onStop() {
        visible = false;
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        if (localPage && permitted()) loadLibrary();
    }

    private void build() {
        root = column();
        root.setBackgroundColor(PAPER);
        root.setPadding(dp(16), dp(10), dp(16), dp(10));
        setContentView(root);

        LinearLayout brand = row();
        TextView mark = text("♪", 24, Color.WHITE, true);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(round(ACCENT, 11));
        brand.addView(mark, new LinearLayout.LayoutParams(dp(38), dp(38)));
        TextView title = text("musicdl 音乐", 24, INK, true);
        LinearLayout.LayoutParams titleMargin = new LinearLayout.LayoutParams(-2, -2);
        titleMargin.setMargins(dp(10), 0, 0, 0);
        brand.addView(title, titleMargin);
        root.addView(brand);

        LinearLayout tabs = row();
        searchTab = button("搜歌", false, () -> show(false));
        localTab = button("本地音乐", false, () -> show(true));
        tabs.addView(searchTab, weighted(1));
        tabs.addView(localTab, weighted(1));
        LinearLayout.LayoutParams tabMargin = new LinearLayout.LayoutParams(-1, -2);
        tabMargin.setMargins(0, dp(12), 0, dp(8));
        root.addView(tabs, tabMargin);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = column();
        body.setPadding(0, 0, 0, dp(8));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout player = column();
        player.setPadding(dp(12), dp(10), dp(12), dp(9));
        player.setBackground(round(NIGHT, 17));
        nowTitle = text("选择一首歌播放", 16, Color.WHITE, true);
        nowTitle.setMaxLines(2);
        nowHint = text("", 12, LIGHT, false);
        player.addView(nowTitle);
        player.addView(nowHint);
        seek = new SeekBar(this);
        seek.setEnabled(false);
        seek.setMax(0);
        seek.setProgressTintList(ColorStateList.valueOf(0xffb19aff));
        seek.setThumbTintList(ColorStateList.valueOf(0xffcfbeff));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                if (user) nowHint.setText(MusicSources.clock(value / 1000) + " / " + MusicSources.clock(bar.getMax() / 1000));
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                userSeeking = false;
                if (service != null) service.seek(bar.getProgress());
            }
        });
        player.addView(seek, new LinearLayout.LayoutParams(-1, dp(30)));
        LinearLayout controls = row();
        previous = button("上一首", true, () -> { if (service != null) service.next(false); });
        play = button("播放", true, () -> { if (service != null) service.toggle(); });
        next = button("下一首", true, () -> { if (service != null) service.next(true); });
        speed = button("1.0×", true, () -> speedDialog());
        controls.addView(previous, weighted(1));
        controls.addView(play, weighted(1));
        controls.addView(next, weighted(1));
        controls.addView(speed, weighted(1));
        player.addView(controls);
        root.addView(player, new LinearLayout.LayoutParams(-1, -2));
        show(false);
    }

    private void show(boolean local) {
        localPage = local;
        style(searchTab, !local);
        style(localTab, local);
        body.removeAllViews();
        if (local) {
            LinearLayout modes = row();
            Button car = button("车载及下载", onlyCar, () -> { onlyCar = true; show(true); });
            Button all = button("全部音乐", !onlyCar, () -> { onlyCar = false; show(true); });
            modes.addView(car, weighted(1));
            modes.addView(all, weighted(1));
            body.addView(modes);
            note = hint();
            body.addView(note);
            results = column();
            body.addView(results);
            if (permitted()) loadLibrary();
            else {
                note.setText("允许读取音频后，就可以播放手机里的车载音乐和其他歌曲。");
                results.addView(button("允许读取本地音乐", true, this::askPermission));
            }
        } else {
            LinearLayout panel = column();
            panel.setPadding(dp(11), dp(10), dp(11), dp(8));
            panel.setBackground(round(Color.WHITE, 14));
            LinearLayout entry = row();
            EditText keywords = new EditText(this);
            keywords.setSingleLine(true);
            keywords.setText(query);
            keywords.setHint("歌名、版本或 B 站视频链接");
            keywords.setTextSize(15);
            keywords.setContentDescription("歌名、歌手或版本");
            keywords.setInputType(InputType.TYPE_CLASS_TEXT);
            keywords.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            entry.addView(keywords, weighted(1));
            Runnable submit = () -> {
                ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(keywords.getWindowToken(), 0);
                keywords.clearFocus();
                search(keywords.getText().toString().trim());
            };
            entry.addView(button("搜索", true, submit));
            keywords.setOnEditorActionListener((view, action, event) -> {
                if (action != EditorInfo.IME_ACTION_SEARCH) return false;
                submit.run();
                return true;
            });
            panel.addView(entry);
            LinearLayout sources = row();
            sourceChoice = button("", false, this::showSources);
            updateSourceButton();
            sources.addView(sourceChoice, weighted(1));
            sources.addView(button("电脑连接", false, this::showConnection));
            panel.addView(sources);
            body.addView(panel);
            note = hint();
            body.addView(note);
            results = column();
            body.addView(results);
            renderSearch();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readDesktopIntent(intent);
    }

    private void readDesktopIntent(Intent intent) {
        String given = intent == null ? null : intent.getStringExtra(DesktopSources.EXTRA);
        if (DesktopSources.validToken(given)) {
            desktopToken = given;
            getSharedPreferences("source-options", MODE_PRIVATE).edit().putString("desktop-token", given).apply();
        }
        checkDesktop();
    }

    private void checkDesktop() {
        String token = desktopToken;
        if (!DesktopSources.validToken(token)) return;
        workers.execute(() -> {
            boolean available = DesktopSources.available(token);
            onMain(() -> {
                if (!desktopToken.equals(token)) return;
                desktopConnected = available;
                updateSourceButton();
            });
        });
    }

    private void updateSourceButton() {
        if (sourceChoice == null) return;
        int total = Math.min(extraSources.size() + 3, enabled.size() + extraEnabled.size());
        sourceChoice.setText("来源 " + total + "/" + (extraSources.size() + 3)
            + (desktopConnected ? " · 电脑已连" : ""));
    }

    private void showConnection() {
        checkDesktop();
        new AlertDialog.Builder(this).setTitle("使用电脑上的 musicdl")
            .setMessage((desktopConnected ? "当前已通过 USB 连接电脑。" : "当前还未连接电脑。")
                + "\n手机接上 USB 后，在电脑运行「连接手机音乐来源」。连接只走 USB，本地音乐和三个手机直连来源可独立使用。")
            .setPositiveButton("知道了", null).show();
    }

    private void showSources() {
        MusicSources.Source[] direct = {MusicSources.Source.BILI, MusicSources.Source.KUGOU, MusicSources.Source.KUWO};
        int count = direct.length + extraSources.size();
        CharSequence[] labels = new CharSequence[count];
        boolean[] choices = new boolean[count];
        for (int i = 0; i < direct.length; i++) {
            labels[i] = direct[i].label + " · 手机直连";
            choices[i] = enabled.contains(direct[i]);
        }
        for (int i = 0; i < extraSources.size(); i++) {
            DesktopSources.Option item = extraSources.get(i);
            labels[i + direct.length] = item.label + " · 电脑";
            choices[i + direct.length] = extraEnabled.contains(item.id);
        }
        Runnable apply = () -> {
            enabled.clear();
            extraEnabled.clear();
            for (int i = 0; i < direct.length; i++) if (choices[i]) enabled.add(direct[i]);
            for (int i = 0; i < extraSources.size(); i++) if (choices[i + direct.length]) extraEnabled.add(extraSources.get(i).id);
            Set<String> nativeSelected = new HashSet<>();
            for (MusicSources.Source source : enabled) nativeSelected.add(source.name());
            getSharedPreferences("source-options", MODE_PRIVATE).edit()
                .putStringSet("mobile-selected", nativeSelected)
                .putStringSet("selected", new HashSet<>(extraEnabled))
                .apply();
            updateSourceButton();
        };
        new AlertDialog.Builder(this).setTitle("选择音乐来源")
            .setMultiChoiceItems(labels, choices, (dialog, index, isChecked) -> {
                choices[index] = isChecked;
                apply.run();
            })
            .setNeutralButton("全选", (dialog, button) -> { java.util.Arrays.fill(choices, true); apply.run(); })
            .setPositiveButton("完成", null).show();
    }

    private void search(String text) {
        if (text.isEmpty() || (enabled.isEmpty() && extraEnabled.isEmpty())) {
            note.setText(text.isEmpty() ? "请输入歌名或 B 站链接。" : "至少选择一个搜索来源。");
            return;
        }
        if (text.length() > 330) { note.setText("链接或关键词太长。"); return; }
        query = text;
        int id = ++searchRequest;
        tracks.clear();
        failures.clear();
        boolean isBiliLink = text.matches("(?i)^BV[0-9a-z]{10}$")
            || text.matches("(?is).*https://(?:www\\.|m\\.)?bilibili\\.com/video/BV[0-9a-z]{10}.*")
            || text.contains("https://b23.tv/");
        EnumSet<MusicSources.Source> local = isBiliLink
            ? EnumSet.of(MusicSources.Source.BILI) : EnumSet.copyOf(enabled);
        List<DesktopSources.Option> extras = new ArrayList<>();
        if (!isBiliLink) for (DesktopSources.Option source : extraSources) if (extraEnabled.contains(source.id)) extras.add(source);
        String token = desktopToken;
        searchesRemaining = local.size() + extras.size();
        searchHint = "正在搜索…";
        renderSearch();
        for (MusicSources.Source source : local) searchWorkers.execute(() -> {
            if (searchRequest != id) return;
            try {
                List<MusicSources.Track> found = MusicSources.search(source, text);
                onMain(() -> addResults(id, found, null));
            } catch (Exception error) {
                onMain(() -> addResults(id, null, source.label + " · " + message(error)));
            }
        });
        if (!extras.isEmpty()) workers.execute(() -> {
            boolean available = DesktopSources.available(token);
            onMain(() -> {
                if (searchRequest != id) return;
                desktopConnected = available;
                updateSourceButton();
                if (!available) {
                    searchesRemaining -= extras.size() - 1;
                    addResults(id, null, "电脑未连接，已跳过 " + extras.size() + " 个电脑来源。");
                    return;
                }
                for (DesktopSources.Option source : extras) searchWorkers.execute(() -> {
                    if (searchRequest != id) return;
                    try {
                        List<MusicSources.Track> found = DesktopSources.search(token, source, text);
                        onMain(() -> addResults(id, found, null));
                    } catch (Exception error) {
                        onMain(() -> addResults(id, null, source.label + " · " + message(error)));
                    }
                });
            });
        });
    }

    private void addResults(int request, List<MusicSources.Track> found, String error) {
        if (request != searchRequest) return;
        if (found != null) tracks.addAll(found);
        if (error != null) failures.add(error);
        searchesRemaining--;
        searchHint = tracks.isEmpty() ? (searchesRemaining > 0 ? "正在搜索…" : "没有找到可用的结果。")
            : tracks.size() + " 条结果" + (searchesRemaining > 0 ? " · 还有来源在搜索" : "");
        if (!localPage) renderSearch();
    }

    private void renderSearch() {
        note.setText(searchHint + (failures.isEmpty() ? "" : "\n" + String.join("\n", failures)));
        results.removeAllViews();
        for (MusicSources.Track item : tracks) {
            LinearLayout card = card(item.title, item.byline());
            LinearLayout actions = row();
            actions.addView(button(selected == item ? "重新试听" : "试听", true, () -> preview(item)));
            boolean pending = saving.contains(key(item));
            Button save = button(pending ? "下载中…" : "下载", false, () -> download(item));
            save.setEnabled(item == playable && !pending);
            save.setAlpha(save.isEnabled() ? 1f : .45f);
            actions.addView(save);
            if (!item.page().isEmpty()) actions.addView(button("来源", false, () -> openPage(item.page())));
            card.addView(actions);
            addCard(card);
        }
    }

    private void preview(MusicSources.Track track) {
        selected = track;
        playable = null;
        if (preparedAudio != null) { preparedAudio.release(); preparedAudio = null; }
        if (service != null) service.pauseForPreview();
        int request = ++previewRequest;
        searchHint = "正在获取试听音频 · " + track.title;
        renderSearch();
        workers.execute(() -> {
            try {
                MusicSources.Media media = MusicSources.resolve(track);
                if (request != previewRequest) return;
                PreviewAudio audio = PreviewAudio.load(media, getCacheDir(), () -> request != previewRequest);
                main.post(() -> {
                    if (dead || request != previewRequest) { audio.release(); return; }
                    if (!visible || service == null) {
                        audio.release();
                        searchHint = "返回后点「重新试听」继续。";
                        if (!localPage) renderSearch();
                        return;
                    }
                    preparedAudio = audio;
                    try {
                        startService(new Intent(this, PlaybackService.class));
                        service.playPreview(track, audio.file);
                        searchHint = "音频已取得，正在打开播放器…";
                    } catch (RuntimeException error) {
                        preparedAudio = null;
                        audio.release();
                        searchHint = "未能打开播放器，请重新试听。";
                    }
                    if (!localPage) renderSearch();
                });
            } catch (Exception error) {
                onMain(() -> {
                    if (request != previewRequest) return;
                    searchHint = "试听失败 · " + message(error);
                    if (!localPage) renderSearch();
                });
            }
        });
    }

    private void download(MusicSources.Track track) {
        if (track != playable || preparedAudio == null) return;
        String key = key(track);
        if (!saving.add(key)) return;
        PreviewAudio audio = preparedAudio;
        audio.retain();
        renderSearch();
        workers.execute(() -> {
            try {
                String filename = saveMedia(track, audio, key);
                onMain(() -> {
                    saving.remove(key);
                    toast(filename);
                    if (localPage && permitted()) loadLibrary(); else renderSearch();
                });
            } catch (Exception error) {
                onMain(() -> {
                    saving.remove(key);
                    toast("下载失败 · " + message(error));
                    if (!localPage) renderSearch();
                });
            } finally { audio.release(); }
        });
    }

    private String saveMedia(MusicSources.Track track, PreviewAudio audio, String key) throws IOException {
        android.content.SharedPreferences saved = getSharedPreferences("downloads", MODE_PRIVATE);
        String known = saved.getString(key, "");
        if (!known.isEmpty()) {
            try (android.os.ParcelFileDescriptor handle = getContentResolver().openFileDescriptor(Uri.parse(known), "r")) {
                if (handle != null) return "这首歌已经下载。";
            } catch (IOException | SecurityException ignored) {}
        }
        return "已下载 " + publish(audio.file, track, audio.media, key);
    }

    private String publish(File file, MusicSources.Track track, MusicSources.Media media, String key) throws IOException {
        String title = track.title.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_").trim();
        String filename = (title.isEmpty() ? "歌曲" : title.substring(0, Math.min(title.length(), 95))) + media.extension;
        ContentValues values = new ContentValues();
        values.put(MediaStore.Audio.Media.DISPLAY_NAME, filename);
        values.put(MediaStore.Audio.Media.MIME_TYPE, media.mime);
        values.put(MediaStore.Audio.Media.RELATIVE_PATH, SAVED_FOLDER);
        values.put(MediaStore.Audio.Media.IS_PENDING, 1);
        Uri uri = getContentResolver().insert(AUDIO, values);
        if (uri == null) throw new IOException("手机存储无法创建文件。");
        try {
            try (OutputStream output = getContentResolver().openOutputStream(uri, "w");
                 InputStream input = new java.io.FileInputStream(file)) {
                if (output == null) throw new IOException("手机存储无法写入文件。");
                byte[] bytes = new byte[128 * 1024];
                int count;
                while ((count = input.read(bytes)) != -1) output.write(bytes, 0, count);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.Audio.Media.IS_PENDING, 0);
            getContentResolver().update(uri, ready, null, null);
            getSharedPreferences("downloads", MODE_PRIVATE).edit().putString(key, uri.toString()).apply();
            android.content.SharedPreferences speeds = getSharedPreferences("track-speeds", MODE_PRIVATE);
            if (speeds.contains(key)) speeds.edit().putFloat("local:" + uri, speeds.getFloat(key, 1f)).apply();
            return filename;
        } catch (IOException | RuntimeException error) {
            getContentResolver().delete(uri, null, null);
            throw error;
        }
    }

    private void loadLibrary() {
        if (loadingLibrary) return;
        loadingLibrary = true;
        boolean carOnly = onlyCar;
        note.setText("正在读取手机音乐…");
        results.removeAllViews();
        workers.execute(() -> {
            List<PlaybackService.Item> items = new ArrayList<>();
            String[] columns = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.RELATIVE_PATH};
            String where = carOnly ? MediaStore.Audio.Media.RELATIVE_PATH + " LIKE ? OR "
                + MediaStore.Audio.Media.RELATIVE_PATH + " LIKE ?" : null;
            String[] args = carOnly ? new String[]{"Music/车载音乐/%", SAVED_FOLDER + "%"} : null;
            String failure = null;
            try (Cursor cursor = getContentResolver().query(AUDIO, columns, where, args, MediaStore.Audio.Media.DISPLAY_NAME + " COLLATE NOCASE")) {
                if (cursor != null) while (cursor.moveToNext()) {
                    Uri uri = ContentUris.withAppendedId(AUDIO, cursor.getLong(0));
                    String title = cursor.getString(1);
                    if (title == null) continue;
                    String artist = cursor.getString(2);
                    String folder = cursor.getString(3);
                    String sub = artist == null || "<unknown>".equals(artist) ? (folder == null ? "" : folder) : artist;
                    items.add(new PlaybackService.Item(uri.toString(), title.replaceFirst("\\.[A-Za-z0-9]{2,5}$", ""), sub));
                }
            } catch (RuntimeException error) { failure = message(error); }
            final String error = failure;
            onMain(() -> {
                loadingLibrary = false;
                if (!localPage) return;
                if (carOnly != onlyCar) { loadLibrary(); return; }
                localLibrary = items;
                localHint = error == null ? (items.isEmpty() ? "这个范围内没有找到音乐。" : items.size() + " 首 · 点曲名播放")
                    : "无法读取本地音乐 · " + error;
                renderLocal();
            });
        });
    }

    private void renderLocal() {
        note.setText(localHint);
        results.removeAllViews();
        for (int index = 0; index < localLibrary.size(); index++) {
            PlaybackService.Item item = localLibrary.get(index);
            int position = index;
            LinearLayout card = card(item.title, item.subtitle);
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(view -> {
                if (service == null) { toast("播放器正在启动，请重试。"); return; }
                previewRequest++;
                startService(new Intent(this, PlaybackService.class));
                service.playLocal(localLibrary, position);
                refreshPlayer();
            });
            addCard(card);
        }
    }

    private void refreshPlayer() {
        PlaybackService.Item item = service == null ? null : service.current();
        if (item == null) {
            nowTitle.setText("选择一首歌播放");
            nowHint.setText("");
            play.setText("播放");
            seek.setEnabled(false);
            speed.setEnabled(false);
            speed.setText("1.0×");
            previous.setEnabled(false);
            next.setEnabled(false);
            return;
        }
        int duration = service.duration();
        nowTitle.setText(item.title);
        if (!userSeeking) {
            String playback = service.status().isEmpty() && duration > 0
                ? MusicSources.clock(service.position() / 1000) + " / " + MusicSources.clock(duration / 1000)
                : service.status();
            nowHint.setText(playback.isEmpty() ? item.subtitle : playback + " · " + item.subtitle);
            seek.setMax(duration);
            seek.setProgress(service.position());
        }
        seek.setEnabled(duration > 0);
        play.setText(service.playing() ? "暂停" : "播放");
        speed.setEnabled(true);
        speed.setText(String.format(Locale.ROOT, "%.2f×", service.speed()));
        previous.setEnabled(!item.uri.isEmpty());
        next.setEnabled(!item.uri.isEmpty());
        if (selected != null && preparedAudio != null && duration > 0 && service.position() > 0
            && item.speedKey.equals(key(selected)) && playable != selected) {
            playable = selected;
            searchHint = "正在试听 · 确认版本后点下载";
            if (!localPage) renderSearch();
        }
    }

    private void speedDialog() {
        if (service == null || service.current() == null) return;
        String currentKey = service.current().speedKey;
        LinearLayout controls = column();
        controls.setPadding(dp(20), dp(6), dp(20), dp(6));
        TextView value = text(String.format(Locale.ROOT, "%.2f×", service.speed()), 23, ACCENT, true);
        value.setGravity(Gravity.CENTER);
        controls.addView(value);
        SeekBar speeds = new SeekBar(this);
        speeds.setMax(30);
        speeds.setProgress(Math.round((service.speed() - 0.5f) * 20));
        controls.addView(speeds);
        speeds.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                value.setText(String.format(Locale.ROOT, "%.2f×", .5f + progress / 20f));
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        TextView explanation = hint();
        explanation.setText("只记住当前这首歌的倍速，下次播放自动应用。");
        controls.addView(explanation);
        new AlertDialog.Builder(this).setTitle(service.current().title + " · 倍速").setView(controls)
            .setNegativeButton("取消", null)
            .setNeutralButton("恢复 1×", (dialog, which) -> writeSpeed(currentKey, 1f))
            .setPositiveButton("保存倍速", (dialog, which) -> writeSpeed(currentKey, .5f + speeds.getProgress() / 20f))
            .show();
    }

    private void writeSpeed(String trackKey, float value) {
        if (service != null && service.current() != null && service.current().speedKey.equals(trackKey)) {
            service.saveSpeed(value);
            refreshPlayer();
        } else {
            getSharedPreferences("track-speeds", MODE_PRIVATE).edit().putFloat(trackKey, value).apply();
        }
        toast(String.format(Locale.ROOT, "已保存 %.2f×", value));
    }

    private void openPage(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (RuntimeException error) { toast("没有找到可打开网页的浏览器。"); }
    }

    private TextView hint() {
        TextView value = text("", 13, MUTED, false);
        value.setPadding(dp(4), dp(9), dp(4), dp(8));
        return value;
    }

    private LinearLayout card(String title, String subtitle) {
        LinearLayout view = column();
        view.setPadding(dp(13), dp(10), dp(13), dp(9));
        view.setBackground(round(Color.WHITE, 13));
        view.addView(text(title, 16, INK, true));
        if (subtitle != null && !subtitle.isEmpty()) view.addView(text(subtitle, 12, MUTED, false));
        return view;
    }

    private void addCard(LinearLayout card) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(7);
        results.addView(card, layout);
    }

    private Button button(String name, boolean active, Runnable listener) {
        Button button = new Button(this);
        button.setText(name);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(38));
        button.setMinimumHeight(dp(38));
        button.setPadding(dp(9), dp(4), dp(9), dp(4));
        button.setOnClickListener(view -> listener.run());
        style(button, active);
        return button;
    }

    private void style(Button button, boolean selected) {
        button.setBackground(round(selected ? ACCENT : PALE, 9));
        button.setTextColor(selected ? Color.WHITE : INK);
    }

    private TextView text(String content, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(content);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(null, Typeface.BOLD);
        return text;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }
    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }
    private LinearLayout.LayoutParams weighted(int weight) {
        LinearLayout.LayoutParams out = new LinearLayout.LayoutParams(0, -2, weight);
        out.setMargins(0, 0, dp(5), 0);
        return out;
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private String key(MusicSources.Track track) { return track.source.name() + ":" + track.id; }
    private String audioPermission() { return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE; }
    private boolean permitted() { return checkSelfPermission(audioPermission()) == PackageManager.PERMISSION_GRANTED; }
    private void askPermission() { requestPermissions(new String[]{audioPermission()}, PERMISSION); }
    @Override public void onRequestPermissionsResult(int code, String[] names, int[] result) {
        super.onRequestPermissionsResult(code, names, result);
        if (code == PERMISSION && localPage) show(true);
    }

    private String message(Exception error) {
        if (error instanceof java.net.SocketTimeoutException) return "连接超时，请稍后重试。";
        if (error instanceof java.net.UnknownHostException) return "连不上这个来源。";
        String text = error.getMessage();
        return text == null || !text.matches(".*[\\u4e00-\\u9fff].*") ? "暂时无法处理，请换个来源再试。" : text;
    }
    private void toast(String value) { android.widget.Toast.makeText(this, value, android.widget.Toast.LENGTH_SHORT).show(); }
    private void onMain(Runnable work) { main.post(() -> { if (!dead) work.run(); }); }

    @Override protected void onDestroy() {
        dead = true;
        previewRequest++;
        if (preparedAudio != null) { preparedAudio.release(); preparedAudio = null; }
        if (bound) unbindService(connection);
        searchWorkers.shutdownNow();
        workers.shutdown();
        super.onDestroy();
    }
}








