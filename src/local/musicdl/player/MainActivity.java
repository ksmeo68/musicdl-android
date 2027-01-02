package local.musicdl.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.RecoverableSecurityException;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import local.musicdl.player.MusicIcon.Shape;

public class MainActivity extends Activity {
    private enum Page { SEARCH, LIBRARY, PLAYLISTS }

    private static final int PAPER = 0xfff7f5fb;
    private static final int INK = 0xff1f1931;
    private static final int MUTED = 0xff625873;
    private static final int ACCENT = 0xff6746ce;
    private static final int PALE = 0xffefeaf6;
    private static final int TINT = 0xffeee8fc;
    private static final int RULE = 0xffe6dff1;
    private static final Uri AUDIO = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
    private static final int PERMISSION = 15;
    private static final int DELETE_MEDIA = 16;
    private static final int DELETE_MEDIA_LEGACY = 17;
    private static final int RECOGNIZE_PERMISSION = 18, RECOGNIZE_PLAYBACK = 24;
    private static final int PLAYLIST_BACKUP_FOLDER = 19;
    private static final int IMPORT_PLAYLIST = 20, SAVE_PLAYLIST = 21;
    private Uri outgoingPlaylist;
    private PlaylistCard sharedStatus;
    private Button downloadButton;
    private DownloadPanel downloads;
    private long lastPlaylistRender;
    private int displayedCount;
    private boolean displayedRunning;

    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final ExecutorService searchWorkers = Executors.newFixedThreadPool(5);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final EnumSet<MusicSources.Source> enabled = EnumSet.of(MusicSources.Source.BILI, MusicSources.Source.KUGOU, MusicSources.Source.KUWO);
    private final List<MusicSources.Track> tracks = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private int songRevision = SongDownloadService.revision;
    private PlaylistDownloadService.Job repairJob;
    private int repairIndex;
    private final Set<String> selectedLocal = new LinkedHashSet<>();
    private final Set<String> deletedLocal = new HashSet<>();
    private List<Uri> pendingDeletion = Collections.emptyList();
    private int deletionIndex;
    private List<PlaybackService.Item> allLocalTracks = new ArrayList<>();
    private Map<String, PlaybackService.Item> localTracksByUri = Collections.emptyMap();
    private Map<String, List<PlaybackService.Item>> localFolders = new TreeMap<>();
    private PlaylistLibrary playlists;
    private PlaylistLibrary.Playlist openedPlaylist;
    private PlaybackService service;
    private boolean bound;
    private boolean dead;
    private boolean visible;
    private Page page = Page.SEARCH;
    private String localFolder = "";
    private boolean userSeeking;
    private boolean playerExpanded;
    private boolean keyboardVisible;
    private boolean loadingLibrary;
    private boolean refreshLibraryAgain;
    private volatile int searchRequest;
    private volatile int recognitionRequest;
    private AlertDialog recognitionDialog;
    private boolean internalRecognition, identifying;
    private android.media.AudioDeviceInfo recognitionInput;
    private Runnable pendingRecognition;
    private final Set<String> extraEnabled = new HashSet<>();
    private List<DesktopSources.Option> extraSources = new ArrayList<>();
    private String desktopToken = "";
    private boolean desktopConnected;
    private Button sourceChoice;
    private volatile int previewRequest;
    private int searchesRemaining;
    private Soda.Page sodaPage;
    private boolean loadingSoda;
    private String query = "";
    private String searchHint = "支持汽水音乐、抖音、B 站分享链接或 BV 号。";
    private static final int PICK_VIDEO = 23;
    private String previewHint = "";
    private String localError;
    private MusicSources.Track selected;
    private MusicSources.Track playable;
    private PreviewAudio preparedAudio;

    private LinearLayout root;
    private ScrollView contentScroll;
    private ScrollView playerScreen;
    private LinearLayout brandBar;
    private LinearLayout browseContent;
    private LinearLayout searchFeedback;
    private LinearLayout recentTerms;
    private LinearLayout selectionDock;
    private TextView previewFeedback;
    private LinearLayout navigation;
    private LinearLayout compactPlayer;
    private LinearLayout body;
    private LinearLayout results;
    private TextView note;
    private TextView nowTitle;
    private TextView nowHint;
    private TextView playerTitle;
    private TextView playerSubtitle;
    private TextView playerPosition;
    private TextView playerDuration;
    private ImageView miniCover;
    private ImageView playerCover;
    private ProgressBar miniProgress;
    private String artworkUri = "";
    private Button searchTab;
    private Button localTab;
    private Button playlistTab;
    private Button folderChoice;
    private Button allMusic;
    private LinearLayout localActions;
    private TextView selectionCount;
    private Button deleteSelected;
    private Button addSelectedToPlaylist;
    private Button cancelSelection;
    private ImageButton play;
    private ImageButton largePlay;
    private Button modeChoice, timerLabel, lyricSwitch;
    private ImageButton heart, queueButton;
    private ListeningLibrary listening;
    private VoiceDraft voice;
    private boolean showingDraft;
    private int lyricShift;
    private volatile boolean stopVoice;
    private boolean voiceBusy;
    private AlertDialog voiceDialog;
    private LyricPane lyricPane;
    private String lyricKey;
    private boolean showLyrics;
    private volatile int lyricRequest;
    private static final int IMPORT_LYRICS = 22;
    private PlaybackService.Item importingFor;
    private ImageButton previous;
    private ImageButton next;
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
        localFolder = getSharedPreferences("local-music", MODE_PRIVATE).getString("folder", "");
        playlists = PlaylistLibrary.get(this);
        listening = ListeningLibrary.get(this);
        voice = new VoiceDraft(this);
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(PAPER);
        playerExpanded = state != null && state.getBoolean("player-expanded");
        build();
        toggleLyrics(state != null && state.getBoolean("lyrics-shown"));
        if (state != null) {
            openedPlaylist = playlists.find(state.getString("opened-playlist", ""));
            show(Page.valueOf(state.getString("page", Page.SEARCH.name())));
        }
        readDesktopIntent(getIntent());
        if (state == null) handlePlaylistIntent(getIntent());
        else outgoingPlaylist = state.getParcelable("outgoing-playlist");
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets system = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                boolean edgeToEdge = Build.VERSION.SDK_INT >= 35;
                int top = edgeToEdge ? system.top : 0;
                int bottom = edgeToEdge ? Math.max(system.bottom, ime.bottom) : 0;
                view.setPadding(edgeToEdge ? system.left : 0, dp(5) + top,
                    edgeToEdge ? system.right : 0, bottom);
                boolean typing = insets.isVisible(WindowInsets.Type.ime());
                if (keyboardVisible != typing) {
                    keyboardVisible = typing;
                    updatePlayerVisibility();
                }
                return insets;
            });
        }
        bound = bindService(new Intent(this, PlaybackService.class), connection, Context.BIND_AUTO_CREATE);
        main.post(new Runnable() {
            @Override public void run() {
                if (dead) return;
                refreshPlayer();
                if (visible) { refreshDownloads(); updateSharedStatus(); }
                main.postDelayed(this, 300);
            }
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("lyrics-shown", showLyrics);
        if (outgoingPlaylist != null) state.putParcelable("outgoing-playlist", outgoingPlaylist);
        state.putBoolean("player-expanded", playerExpanded);
        state.putString("page", page.name());
        if (openedPlaylist != null) state.putString("opened-playlist", openedPlaylist.id);
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        if (pendingRecognition != null) {
            Runnable result = pendingRecognition;
            pendingRecognition = null;
            result.run();
        }
    }

    @Override protected void onStop() {
        visible = false;
        if (recognitionDialog != null && !internalRecognition) recognitionDialog.dismiss();
        if (editor != null) { editor.foreground = false; editor.pause(); }
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        if (editor != null) editor.foreground = true;
        if (hasLibraryView() && permitted()) loadLibrary();
    }

    private void build() {
        root = column();
        root.setBackgroundColor(PAPER);
        root.setPadding(0, dp(5), 0, 0);
        setContentView(root);

        brandBar = row();
        brandBar.setPadding(dp(20), dp(2), dp(20), 0);
        ImageView mark = badge(Shape.NOTE, 30, ACCENT, Color.WHITE);
        brandBar.addView(mark, new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView brand = text("musicdl 音乐", 16, INK, true);
        LinearLayout.LayoutParams brandMargin = new LinearLayout.LayoutParams(-2, -2);
        brandMargin.leftMargin = dp(8);
        brandMargin.width = 0;
        brandMargin.weight = 1;
        limitText(brand, 1);
        brandBar.addView(brand, brandMargin);
        downloadButton = button("下载", false, this::showDownloads);
        downloadButton.setTextColor(ACCENT);
        downloadButton.setCompoundDrawablesWithIntrinsicBounds(new MusicIcon(Shape.DOWNLOAD, dp(17), ACCENT), null, null, null);
        downloadButton.setCompoundDrawablePadding(dp(5));
        downloadButton.setBackground(touchBackground(TINT, 18));
        downloadButton.setPadding(dp(13), 0, dp(13), 0);
        brandBar.addView(downloadButton, new LinearLayout.LayoutParams(-2, dp(36)));
        root.addView(brandBar, new LinearLayout.LayoutParams(-1, dp(41)));

        FrameLayout stage = new FrameLayout(this);
        contentScroll = new ScrollView(this);
        contentScroll.setFillViewport(true);
        contentScroll.setVerticalScrollBarEnabled(false);
        body = column();
        body.setPadding(dp(20), dp(8), dp(20), dp(14));
        contentScroll.addView(body);
        browseContent = column();
        searchFeedback = column();
        searchFeedback.setPadding(dp(20), 0, dp(20), 0);
        searchFeedback.setBackgroundColor(PAPER);
        browseContent.addView(searchFeedback, new LinearLayout.LayoutParams(-1, -2));
        browseContent.addView(contentScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        selectionDock = column();
        selectionDock.setPadding(dp(12), 0, dp(12), 0);
        selectionDock.setBackgroundColor(PAPER);
        browseContent.addView(selectionDock, new LinearLayout.LayoutParams(-1, -2));
        stage.addView(browseContent, new FrameLayout.LayoutParams(-1, -1));
        playerScreen = buildPlayerScreen();
        stage.addView(playerScreen, new FrameLayout.LayoutParams(-1, -1));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        buildCompactPlayer();
        buildNavigation();
        setPlayerExpanded(playerExpanded);
        refreshPlayer();
        show(Page.SEARCH);
    }

    private void buildNavigation() {
        navigation = column();
        navigation.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout tabs = row();
        tabs.setPadding(dp(9), dp(2), dp(9), dp(2));
        searchTab = tab("搜歌", () -> show(Page.SEARCH));
        localTab = tab("本地音乐", () -> show(Page.LIBRARY));
        playlistTab = tab("歌单", () -> {
            openedPlaylist = null;
            show(Page.PLAYLISTS);
        });
        tabs.addView(searchTab, new LinearLayout.LayoutParams(0, dp(55), 1));
        tabs.addView(localTab, new LinearLayout.LayoutParams(0, dp(55), 1));
        tabs.addView(playlistTab, new LinearLayout.LayoutParams(0, dp(55), 1));
        navigation.addView(tabs);
        root.addView(navigation);
    }

    private void buildCompactPlayer() {
        compactPlayer = column();
        compactPlayer.setBackground(round(TINT, 15));
        compactPlayer.setClipToOutline(true);
        LinearLayout line = row();
        line.setPadding(dp(8), dp(5), dp(4), dp(5));

        LinearLayout expand = row();
        miniCover = badge(Shape.NOTE, 42, Color.WHITE, ACCENT);
        expand.addView(miniCover, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout info = column();
        info.setPadding(dp(10), 0, dp(2), 0);
        nowTitle = text("选择一首歌播放", 14, INK, true);
        limitText(nowTitle, 1);
        nowHint = text("", 11, MUTED, false);
        limitText(nowHint, 1);
        info.addView(nowTitle);
        info.addView(nowHint);
        expand.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView chevron = glyph(Shape.UP, 17, MUTED);
        expand.addView(chevron, new LinearLayout.LayoutParams(dp(26), dp(42)));
        expand.setContentDescription("展开播放控制");
        expand.setFocusable(true);
        expand.setOnClickListener(view -> setPlayerExpanded(true));
        line.addView(expand, new LinearLayout.LayoutParams(0, -2, 1));
        play = iconButton(Shape.PLAY, "播放", 23, ACCENT, () -> { if (service != null) service.toggle(); });
        line.addView(play, new LinearLayout.LayoutParams(dp(46), dp(48)));
        compactPlayer.addView(line);

        miniProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        miniProgress.setProgressTintList(ColorStateList.valueOf(ACCENT));
        miniProgress.setProgressBackgroundTintList(ColorStateList.valueOf(RULE));
        miniProgress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        compactPlayer.addView(miniProgress, new LinearLayout.LayoutParams(-1, dp(2)));
        LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(-1, -2);
        margin.setMargins(dp(12), dp(4), dp(12), dp(6));
        root.addView(compactPlayer, margin);
    }

    private ScrollView buildPlayerScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout player = column();
        player.setPadding(dp(23), dp(2), dp(23), dp(18));
        scroll.addView(player);

        LinearLayout header = row();
        header.addView(iconButton(Shape.DOWN, "收起播放控制", 23, INK, () -> setPlayerExpanded(false)),
            new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView heading = text("正在播放", 14, MUTED, true);
        heading.setGravity(Gravity.CENTER);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        lyricSwitch = button("歌词", false, () -> toggleLyrics(!showLyrics));
        lyricSwitch.setPadding(0, 0, 0, 0);
        header.addView(lyricSwitch, new LinearLayout.LayoutParams(dp(48), dp(38)));
        player.addView(header);

        FrameLayout stage = new FrameLayout(this);
        playerCover = badge(Shape.DISC, 272, TINT, ACCENT);
        playerCover.setContentDescription("查看歌词");
        playerCover.setOnClickListener(v -> toggleLyrics(true));
        FrameLayout.LayoutParams art = new FrameLayout.LayoutParams(dp(272), dp(272), Gravity.CENTER);
        stage.addView(playerCover, art);
        lyricPane = new LyricPane(this, ms -> { if (service != null) service.seek(ms - lyricShift); });
        stage.addView(lyricPane, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams stageLayout = new LinearLayout.LayoutParams(-1, dp(164), 1f);
        stageLayout.setMargins(0, dp(12), 0, dp(16));
        player.addView(stage, stageLayout);
        stage.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            int size = Math.min(dp(310), Math.min(r - l, b - t));
            if (size <= 0 || art.width == size) return;
            art.width = size;
            art.height = size;
            playerCover.setLayoutParams(art);
        });

        playerTitle = text("", 27, INK, true);
        limitText(playerTitle, 2);
        LinearLayout titleRow = row();
        titleRow.addView(playerTitle, new LinearLayout.LayoutParams(0, -2, 1));
        heart = iconButton(Shape.HEART, "加入我喜欢", 25, MUTED, this::toggleHeart);
        titleRow.addView(heart, new LinearLayout.LayoutParams(dp(46), dp(48)));
        player.addView(titleRow);
        playerSubtitle = text("", 13, MUTED, false);
        limitText(playerSubtitle, 2);
        playerSubtitle.setPadding(0, dp(4), 0, 0);
        player.addView(playerSubtitle);

        seek = new SeekBar(this);
        seek.setEnabled(false);
        seek.setMax(0);
        seek.setProgressTintList(ColorStateList.valueOf(ACCENT));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(RULE));
        seek.setThumbTintList(ColorStateList.valueOf(ACCENT));
        seek.setContentDescription("播放进度");
        seek.setPadding(0, 0, 0, 0);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                if (user) playerPosition.setText(MusicSources.clock(value / 1000));
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                userSeeking = false;
                if (service != null) service.seek(bar.getProgress());
            }
        });
        LinearLayout.LayoutParams seekLayout = new LinearLayout.LayoutParams(-1, dp(40));
        seekLayout.topMargin = dp(9);
        player.addView(seek, seekLayout);
        LinearLayout time = row();
        playerPosition = text("0:00", 12, MUTED, false);
        playerDuration = text("0:00", 12, MUTED, false);
        time.addView(playerPosition, new LinearLayout.LayoutParams(0, -2, 1));
        time.addView(playerDuration);
        player.addView(time);

        LinearLayout controls = row();
        controls.setGravity(Gravity.CENTER);
        previous = iconButton(Shape.PREVIOUS, "上一首", 28, INK, () -> { if (service != null) service.next(false); });
        playControlStyle(previous);
        largePlay = iconButton(Shape.PLAY, "播放", 32, Color.WHITE, () -> { if (service != null) service.toggle(); });
        largePlay.setBackground(touchBackground(ACCENT, 36));
        next = iconButton(Shape.NEXT, "下一首", 28, INK, () -> { if (service != null) service.next(true); });
        playControlStyle(next);
        controls.addView(previous, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout.LayoutParams primary = new LinearLayout.LayoutParams(dp(70), dp(70));
        primary.setMargins(dp(21), 0, dp(21), 0);
        controls.addView(largePlay, primary);
        controls.addView(next, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout.LayoutParams controlsLayout = new LinearLayout.LayoutParams(-1, -2);
        controlsLayout.topMargin = dp(12);
        player.addView(controls, controlsLayout);

        LinearLayout footer = row();
        modeChoice = button("顺序播放", false, () -> {
            if (service == null) return;
            PlaybackOrder.Mode[] modes = PlaybackOrder.Mode.values();
            service.setMode(modes[(service.mode().ordinal() + 1) % modes.length]);
            refreshPlayer();
        });
        footer.addView(modeChoice);
        timerLabel = button("", false, this::timerDialog);
        timerLabel.setBackground(touchBackground(Color.TRANSPARENT, 12));
        timerLabel.setTextColor(ACCENT);
        timerLabel.setSingleLine(true);
        footer.addView(timerLabel, new LinearLayout.LayoutParams(0, dp(46), 1));
        queueButton = iconButton(Shape.PLAYLIST, "播放队列", 25, INK, this::showQueue);
        footer.addView(queueButton, new LinearLayout.LayoutParams(dp(44), dp(48)));
        footer.addView(iconButton(Shape.MORE, "更多播放设置", 27, INK, this::showMore),
            new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams footerLayout = new LinearLayout.LayoutParams(-1, -2);
        footerLayout.topMargin = dp(15);
        player.addView(footer, footerLayout);
        return scroll;
    }

    private void playControlStyle(ImageButton button) {
        button.setBackground(touchBackground(PALE, 28));
    }

    private void setPlayerExpanded(boolean expanded) {
        playerExpanded = expanded;
        userSeeking = false;
        if (expanded) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
            playerScreen.scrollTo(0, 0);
        }
        updatePlayerVisibility();
    }

    private void updatePlayerVisibility() {
        int browse = playerExpanded ? View.GONE : View.VISIBLE;
        brandBar.setVisibility(browse);
        browseContent.setVisibility(browse);
        int dock = playerExpanded || keyboardVisible ? View.GONE : View.VISIBLE;
        compactPlayer.setVisibility(dock);
        navigation.setVisibility(dock);
        playerScreen.setVisibility(playerExpanded ? View.VISIBLE : View.GONE);
    }

    @Override public void onBackPressed() {
        if (playerExpanded) setPlayerExpanded(false);
        else if (page == Page.PLAYLISTS && openedPlaylist != null) openPlaylist(null);
        else super.onBackPressed();
    }



    private void show(Page destination) {
        if (destination != page) selectedLocal.clear();
        if (destination != Page.SEARCH) repairJob = null;
        page = destination;
        styleTab(searchTab, Shape.SEARCH, page == Page.SEARCH);
        styleTab(localTab, Shape.FOLDER, page == Page.LIBRARY);
        styleTab(playlistTab, Shape.PLAYLIST, page == Page.PLAYLISTS);
        body.removeAllViews();
        searchFeedback.removeAllViews();
        selectionDock.removeAllViews();
        contentScroll.scrollTo(0, 0);
        if (page == Page.PLAYLISTS) {
            renderPlaylistPage();
            if (openedPlaylist != null && permitted()) loadLibrary();
        } else if (page == Page.LIBRARY) {
            body.addView(pageTitle("本地音乐"));
            LinearLayout modes = row();
            folderChoice = button("选择文件夹", !localFolder.isEmpty(), this::chooseLocalFolder);
            allMusic = button("全部音乐", localFolder.isEmpty(), () -> selectLocalFolder(""));
            modes.addView(folderChoice, weighted(1));
            modes.addView(allMusic, weighted(1));
            body.addView(modes);
            localActions = row();
            localActions.setPadding(dp(9), dp(4), dp(5), dp(4));
            localActions.setBackground(round(TINT, 12));
            localActions.setVisibility(View.GONE);
            selectionCount = text("", 13, INK, true);
            localActions.addView(selectionCount, weighted(1));
            cancelSelection = button("取消选择", false, () -> { selectedLocal.clear(); renderLocal(); });
            addSelectedToPlaylist = button("加入歌单", true, this::addLocalSelectionToPlaylist);
            deleteSelected = button("删除", true, this::deleteLocalSelection);
            localActions.addView(cancelSelection);
            localActions.addView(addSelectedToPlaylist);
            LinearLayout.LayoutParams deleteLayout = new LinearLayout.LayoutParams(-2, -2);
            deleteLayout.leftMargin = dp(5);
            localActions.addView(deleteSelected, deleteLayout);
            LinearLayout.LayoutParams selectionLayout = new LinearLayout.LayoutParams(-1, -2);
            selectionLayout.topMargin = dp(6);
            selectionLayout.bottomMargin = dp(4);
            selectionDock.addView(localActions, selectionLayout);
            note = hint();
            body.addView(note);
            results = column();
            body.addView(results);
            if (permitted()) { renderLocal(); loadLibrary(); }
            else {
                note.setText("允许读取音频后，就可以选择手机上的音乐文件夹。");
                results.addView(button("允许读取本地音乐", true, this::askPermission));
            }
        } else {
            LinearLayout heading = row();
            heading.addView(pageTitle("搜歌"), weighted(1));
            body.addView(heading);
            LinearLayout entry = row();
            GradientDrawable fieldBackground = round(Color.WHITE, 16);
            fieldBackground.setStroke(dp(1), RULE);
            entry.setBackground(fieldBackground);
            entry.setPadding(dp(5), dp(4), dp(5), dp(4));
            entry.addView(glyph(Shape.SEARCH, 19, MUTED), new LinearLayout.LayoutParams(dp(33), dp(44)));
            EditText keywords = new EditText(this);
            LinearLayout recent = recentTerms = column();
            heading.addView(button("搜索历史", false, () -> showSearchHistory(keywords, recent)));
            keywords.setSingleLine(true);
            keywords.setText(query);
            keywords.setHint("歌名、歌手或链接");
            keywords.setTextSize(15);
            keywords.setTextColor(INK);
            keywords.setHintTextColor(MUTED);
            keywords.setPadding(0, 0, dp(5), 0);
            keywords.setMinHeight(dp(44));
            keywords.setBackground(null);
            keywords.setContentDescription("歌名、歌手或版本");
            keywords.setInputType(InputType.TYPE_CLASS_TEXT);
            keywords.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            entry.addView(keywords, new LinearLayout.LayoutParams(0, -2, 1));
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
            body.addView(entry, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout sources = row();
            sourceChoice = button("", false, this::showSources);
            updateSourceButton();
            sources.addView(sourceChoice, weighted(1));
            sources.addView(button("听歌识曲", false, this::recognizeSong), weighted(1));
            sources.addView(button("电脑连接", false, this::showConnection), weighted(1));
            LinearLayout.LayoutParams sourceMargin = new LinearLayout.LayoutParams(-1, -2);
            sourceMargin.topMargin = dp(9);
            body.addView(sources, sourceMargin);
            body.addView(recent);
            recentSearches(keywords, recent);
            keywords.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(android.text.Editable s) {
                    if (s.length() == 0) recentSearches(keywords, recent);
                    else if (recent.getChildCount() > 0) recent.removeAllViews();
                }
            });
            note = hint();
            note.setPadding(0, dp(4), 0, dp(4));
            limitText(note, 3);
            note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            searchFeedback.addView(note);
            previewFeedback = hint();
            previewFeedback.setPadding(0, 0, 0, dp(5));
            limitText(previewFeedback, 2);
            searchFeedback.addView(previewFeedback);
            searchFeedback.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
            results = column();
            body.addView(results);
            renderSearch();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readDesktopIntent(intent);
        handlePlaylistIntent(intent);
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
                + "\n手机接上 USB 后，在电脑运行「连接手机音乐来源」。酷狗手机直连失败时，应用可以用电脑上的上游 musicdl 再试。")
            .setPositiveButton("知道了", null).show();
    }

    private void recognizeSong() {
        if (recognitionDialog != null) return;
        android.media.AudioDeviceInfo wired = SongRecognition.wiredInput(this);
        LinearLayout panel = column();
        panel.setPadding(dp(18), dp(12), dp(18), 0);
        AlertDialog choice = new AlertDialog.Builder(this).setTitle("听歌识曲").setView(panel)
            .setNegativeButton("取消", null).create();
        String[] titles = {"手机内部声音", "外部声音"};
        String[] hints = {"识别本机播放的音乐。系统会提示共享，只采集声音，不录画面。",
            wired == null ? "用麦克风识别周围的音乐，接入有线或 USB 音源后可直接录入。"
                : "已检测到有线或 USB 输入，将使用接入的音源。"};
        for (int i = 0; i < 2; i++) {
            boolean internal = i == 0;
            LinearLayout option = column();
            option.setPadding(dp(14), dp(11), dp(14), dp(12));
            option.setBackground(touchBackground(PALE, 14));
            option.addView(text(titles[i], 16, ACCENT, true));
            TextView tip = text(hints[i], 13, MUTED, false);
            tip.setPadding(0, dp(4), 0, 0);
            option.addView(tip);
            option.setFocusable(true);
            option.setOnClickListener(v -> {
                choice.dismiss();
                internalRecognition = internal;
                recognitionInput = internal ? null : wired;
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, RECOGNIZE_PERMISSION);
                else requestRecognition();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(9);
            panel.addView(option, lp);
        }
        panel.addView(text("采集约 9 秒，仅向 Shazam 发送音频指纹，不保存录音。", 12, MUTED, false));
        choice.show();
    }

    private void requestRecognition() {
        if (!internalRecognition) { beginRecognition(null); return; }
        try {
            android.media.projection.MediaProjectionManager manager =
                getSystemService(android.media.projection.MediaProjectionManager.class);
            Intent consent = Build.VERSION.SDK_INT >= 34
                ? manager.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
                : manager.createScreenCaptureIntent();
            startActivityForResult(consent, RECOGNIZE_PLAYBACK);
        } catch (RuntimeException e) { toast("无法请求系统内录授权。"); }
    }

    private void beginRecognition(Intent grant) {
        if (recognitionDialog != null) return;
        internalRecognition = grant != null;
        android.media.AudioDeviceInfo input = recognitionInput;
        if (!internalRecognition && service != null) service.pauseForPreview();
        int request = ++recognitionRequest;
        String title = internalRecognition ? "正在听手机内部声音" : input == null ? "正在听麦克风" : "正在听有线输入";
        String tip = internalRecognition ? "请保持播放，可以切到其他应用，完成后回这里查看结果。"
            : input == null ? "请靠近播放音乐的设备。" : "请保持音源连接并播放音乐。";
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title)
            .setNegativeButton("取消", null).setMessage(tip).create();
        recognitionDialog = dialog;
        dialog.setOnDismissListener(window -> {
            if (recognitionDialog == dialog) cancelRecognition();
        });
        dialog.show();
        long start = android.os.SystemClock.elapsedRealtime();
        main.post(new Runnable() {
            @Override public void run() {
                if (request != recognitionRequest || !dialog.isShowing() || identifying) return;
                long left = SongRecognition.SECONDS - (android.os.SystemClock.elapsedRealtime() - start) / 1000;
                dialog.setMessage(tip + "\n\n" + (left > 0 ? "剩余约 " + left + " 秒" : "正在处理声音…"));
                if (left > 0) main.postDelayed(this, 1000);
            }
        });
        if (!internalRecognition) {
            workers.execute(() -> {
                try {
                    short[] audio = SongRecognition.capture(null, input, () -> request != recognitionRequest);
                    onMain(() -> identifying(request));
                    SongRecognition.Match match = SongRecognition.recognize(audio, () -> request != recognitionRequest);
                    onMain(() -> finishRecognition(request, match, null));
                } catch (Exception e) { onMain(() -> finishRecognition(request, null, message(e))); }
            });
            return;
        }
        android.os.ResultReceiver receiver = new android.os.ResultReceiver(main) {
            @Override protected void onReceiveResult(int code, Bundle data) {
                if (dead || request != recognitionRequest) return;
                if (code != RecognitionService.READY || data.getString("uri") == null) {
                    finishRecognition(request, null, data.getString("error"));
                    return;
                }
                identifying(request);
                workers.execute(() -> {
                    try {
                        SongRecognition.Match match = SongRecognition.lookup(data.getString("uri"), data.getInt("ms"),
                            () -> request != recognitionRequest);
                        onMain(() -> finishRecognition(request, match, null));
                    } catch (Exception e) { onMain(() -> finishRecognition(request, null, message(e))); }
                });
            }
        };
        try {
            startForegroundService(new Intent(this, RecognitionService.class)
                .putExtra("grant", grant).putExtra("receiver", receiver));
        } catch (RuntimeException e) { finishRecognition(request, null, "系统未允许内录，请在前台重新尝试。"); }
    }

    private void identifying(int request) {
        if (request != recognitionRequest || recognitionDialog == null) return;
        identifying = true;
        recognitionDialog.setMessage("录音完成，正在识别歌曲…");
    }

    private void cancelRecognition() {
        recognitionRequest++;
        if (internalRecognition && !identifying) stopService(new Intent(this, RecognitionService.class));
        identifying = false;
        recognitionDialog = null;
    }

    private void finishRecognition(int request, SongRecognition.Match found, String error) {
        if (request != recognitionRequest || recognitionDialog == null) return;
        AlertDialog dialog = recognitionDialog;
        recognitionDialog = null;
        identifying = false;
        recognitionRequest++;
        dialog.dismiss();
        Runnable result = () -> {
            if (dead || isFinishing()) return;
            if (found == null) {
                new AlertDialog.Builder(this).setTitle("未识别到歌曲")
                    .setMessage(error != null ? error : "请在音乐最清晰的部分再试一次。")
                    .setPositiveButton("重新识曲", (d,i) -> recognizeSong())
                    .setNegativeButton("关闭", null).show();
                return;
            }
            new AlertDialog.Builder(this).setTitle(found.title)
                .setMessage(found.artist.isEmpty() ? "识别到这首歌曲。" : found.artist)
                .setPositiveButton("搜这首", (window, which) -> {
                    query = found.artist.isEmpty() ? found.title : found.title + " " + found.artist;
                    show(Page.SEARCH);
                    search(query);
                }).setNegativeButton("关闭", null).show();
        };
        if (visible) result.run();
        else pendingRecognition = result;
    }

    private void showSources() {
        MusicSources.Source[] direct = {MusicSources.Source.BILI, MusicSources.Source.KUGOU, MusicSources.Source.KUWO};
        int count = direct.length + extraSources.size();
        CharSequence[] labels = new CharSequence[count];
        boolean[] choices = new boolean[count];
        for (int i = 0; i < direct.length; i++) {
            labels[i] = direct[i].label;
            choices[i] = enabled.contains(direct[i]);
        }
        for (int i = 0; i < extraSources.size(); i++) {
            DesktopSources.Option item = extraSources.get(i);
            labels[i + direct.length] = item.label;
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

    private void repeatSearch(EditText keywords, String term) {
        keywords.setText(term);
        keywords.setSelection(term.length());
        keywords.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(keywords.getWindowToken(), 0);
        contentScroll.scrollTo(0, 0);
        search(term);
    }

    private void recentSearches(EditText keywords, LinearLayout recent) {
        recent.removeAllViews();
        if (keywords.length() != 0) return;
        List<String> terms = SearchHistory.read(this);
        if (terms.isEmpty()) return;
        recent.setPadding(0, dp(8), 0, 0);
        TextView label = text("最近搜索", 13, MUTED, false);
        label.setPadding(dp(5), dp(4), 0, dp(4));
        recent.addView(label);
        LinearLayout list = column();
        list.setBackground(round(Color.WHITE, 14));
        recent.addView(list);
        for (String term : terms.subList(0, Math.min(6, terms.size()))) {
            if (list.getChildCount() > 0) list.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
            LinearLayout line = row();
            TextView name = text(term, 15, INK, false);
            name.setPadding(dp(14), dp(10), dp(4), dp(10));
            name.setGravity(Gravity.CENTER_VERTICAL);
            name.setMinHeight(dp(46));
            limitText(name, 2);
            name.setBackground(touchBackground(Color.TRANSPARENT, 10));
            name.setOnClickListener(v -> repeatSearch(keywords, term));
            line.addView(name, weighted(1));
            Button remove = button("×", false, () -> {
                List<String> saved = SearchHistory.read(this);
                saved.remove(term);
                SearchHistory.save(this, saved);
                recentSearches(keywords, recent);
            });
            remove.setTextSize(20);
            remove.setTextColor(MUTED);
            remove.setContentDescription("删除搜索记录 " + term);
            remove.setBackground(touchBackground(Color.TRANSPARENT, 10));
            line.addView(remove, new LinearLayout.LayoutParams(dp(46), dp(46)));
            list.addView(line);
        }
        if (terms.size() > 6) {
            Button all = button("查看全部 " + terms.size() + " 条记录", false, () -> showSearchHistory(keywords, recent));
            all.setBackground(touchBackground(Color.TRANSPARENT, 10));
            list.addView(all);
        }
    }

    private void showSearchHistory(EditText keywords, LinearLayout recent) {
        List<String> terms = SearchHistory.read(this);
        if (terms.isEmpty()) { toast("暂无搜索历史"); return; }
        LinearLayout list = column();
        list.setPadding(dp(16), dp(6), dp(12), 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("搜索历史")
            .setView(scroll).setNegativeButton("关闭", null).setNeutralButton("清空历史", null).create();
        for (String term : new ArrayList<>(terms)) {
            LinearLayout line = row();
            TextView name = text(term, 16, INK, false);
            limitText(name, 2);
            name.setPadding(dp(10), dp(10), dp(6), dp(10));
            name.setGravity(Gravity.CENTER_VERTICAL);
            name.setMinHeight(dp(48));
            name.setBackground(touchBackground(Color.TRANSPARENT, 10));
            name.setOnClickListener(v -> {
                dialog.dismiss();
                repeatSearch(keywords, term);
            });
            line.addView(name, weighted(1));
            Button remove = button("×", false, () -> {
                terms.remove(term);
                SearchHistory.save(this, terms);
                list.removeView(line);
                recentSearches(keywords, recent);
                if (terms.isEmpty()) dialog.dismiss();
            });
            remove.setTextSize(20);
            remove.setContentDescription("删除搜索记录 " + term);
            remove.setBackground(touchBackground(Color.TRANSPARENT, 10));
            line.addView(remove, new LinearLayout.LayoutParams(dp(48), dp(48)));
            list.addView(line);
        }
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
            new AlertDialog.Builder(this).setTitle("清空搜索历史？")
                .setMessage("仅删除本机的搜索记录，已下载的歌曲和歌单会保留。")
                .setNegativeButton("取消", null).setPositiveButton("确认清空", (d, i) -> {
                    SearchHistory.save(this, Collections.emptyList());
                    recentSearches(keywords, recent);
                    dialog.dismiss();
                }).show());
    }

    private void search(String text) {
        if (text.length() > 8192) { note.setText("分享文字太长，请仅粘贴链接。"); return; }
        boolean soda = Soda.matches(text);
        boolean douyin = !soda && Douyin.matches(text);
        boolean share = soda || douyin;
        boolean isBiliLink = !share && MusicSources.isBiliReference(text);
        if (text.isEmpty() || (!share && !isBiliLink && enabled.isEmpty() && extraEnabled.isEmpty())) {
            note.setText(text.isEmpty() ? "请输入歌名或分享链接。" : "至少选择一个搜索来源。");
            return;
        }
        if (!share && text.length() > 330) { note.setText("链接或关键词太长。"); return; }
        if (!share) SearchHistory.remember(this, text);
        recentTerms.removeAllViews();
        query = text;
        int id = ++searchRequest;
        sodaPage = null;
        loadingSoda = false;
        tracks.clear();
        failures.clear();
        EnumSet<MusicSources.Source> local = soda ? EnumSet.of(MusicSources.Source.SODA)
            : douyin ? EnumSet.of(MusicSources.Source.DOUYIN) : isBiliLink
            ? EnumSet.of(MusicSources.Source.BILI) : EnumSet.copyOf(enabled);
        List<DesktopSources.Option> extras = new ArrayList<>();
        if (!share && !isBiliLink) for (DesktopSources.Option source : extraSources) if (extraEnabled.contains(source.id)) extras.add(source);
        String token = desktopConnected ? desktopToken : "";
        searchesRemaining = local.size() + extras.size();
        searchHint = soda ? "正在读取汽水音乐分享…" : douyin ? "正在读取抖音分享…" : "正在搜索…";
        previewHint = "";
        renderSearch();
        for (MusicSources.Source source : local) searchWorkers.execute(() -> {
            if (searchRequest != id) return;
            try {
                List<MusicSources.Track> found = MusicSources.search(source, text);
                String noMatch = source == MusicSources.Source.KUGOU && found.isEmpty() ? source.label + " · 暂无匹配歌曲。" : null;
                onMain(() -> addResults(id, found, noMatch));
            } catch (Exception error) {
                onMain(() -> addResults(id, null, source.label + " · " + message(error)));
            }
        });
        for (DesktopSources.Option source : extras) searchWorkers.execute(() -> {
            if (searchRequest != id) return;
            try {
                List<MusicSources.Track> found = searchExtra(source, text, token);
                onMain(() -> addResults(id, found, null));
            } catch (Exception error) {
                onMain(() -> addResults(id, null, source.label + " · " + message(error)));
            }
        });
    }

    private List<MusicSources.Track> searchExtra(DesktopSources.Option source, String text, String token) throws Exception {
        if (Soda.CLIENT.equals(source.id)) return PhoneSources.search(getApplicationContext(), source, text);
        try {
            List<MusicSources.Track> found = PhoneSources.search(getApplicationContext(), source, text);
            if (!found.isEmpty() || token.isEmpty()) return found;
        } catch (Exception error) {
            if (token.isEmpty()) throw error;
        }
        return DesktopSources.search(token, source, text);
    }

    private void addResults(int request, List<MusicSources.Track> found, String error) {
        if (request != searchRequest) return;
        if (found instanceof Soda.Page) {
            sodaPage = (Soda.Page)found;
            if (found.isEmpty()) error = "汽水音乐 · 曲库里没有匹配歌曲。";
        }
        if (found != null) tracks.addAll(found);
        if (error != null) failures.add(error);
        searchesRemaining--;
        searchHint = searchesRemaining > 0
            ? tracks.size() + " 条结果 · 还有 " + searchesRemaining + " 个来源在搜索"
            : (tracks.isEmpty() ? "没有找到可用的结果。" : tracks.size() + " 条结果");
        if (page == Page.SEARCH) renderSearch();
    }

    private void moreSoda() {
        Soda.Page previous = sodaPage;
        if (loadingSoda || previous == null || !previous.hasMore()) return;
        int request = searchRequest;
        loadingSoda = true;
        renderSearch();
        searchWorkers.execute(() -> {
            try {
                Soda.Page next = previous.next();
                onMain(() -> {
                    if (request != searchRequest || previous != sodaPage) return;
                    loadingSoda = false;
                    HashSet<String> seen = new HashSet<>();
                    for (MusicSources.Track t : tracks) seen.add(t.key());
                    int before = tracks.size();
                    for (MusicSources.Track t : next) if (seen.add(t.key())) tracks.add(t);
                    sodaPage = next;
                    if (before == tracks.size()) toast("这一页没有新曲目。");
                    searchHint = tracks.size() + " 条结果" + (searchesRemaining > 0
                        ? " · 还有 " + searchesRemaining + " 个来源在搜索" : "");
                    if (page == Page.SEARCH) renderSearch();
                });
            } catch (Exception e) {
                onMain(() -> {
                    if (request != searchRequest || previous != sodaPage) return;
                    loadingSoda = false;
                    if (page == Page.SEARCH) {
                        renderSearch();
                        toast("汽水下一页加载失败，请重试。");
                    }
                });
            }
        });
    }

    private void renderSearch() {
        boolean showDetails = failures.size() > 1;
        boolean dy = !Soda.matches(query) && Douyin.matches(query) && searchesRemaining == 0;
        boolean soundPage = dy && !tracks.isEmpty() && Douyin.isSound(tracks.get(0));
        String status = dy && !tracks.isEmpty() && tracks.get(0).source == MusicSources.Source.DOUYIN
            ? (soundPage ? "抖音原声 · 点标题在抖音查看" : "视频原声 · 仅保存自有或获准下载的内容") : searchHint;
        if (sodaPage != null && !sodaPage.isEmpty()) status += " · 汽水曲库";
        if ((Soda.matches(query) || sodaPage != null) && !tracks.isEmpty()
                && tracks.stream().allMatch(t -> t.source == MusicSources.Source.SODA))
            status += "\n点歌名在汽水打开，下载前核对权限。";
        if (tracks.stream().anyMatch(t -> t.source == MusicSources.Source.SODA && t.label.contains(" · ")))
            status += "\n汽水全站搜索暂不可用，显示公开歌单和最近打开的匹配项。";
        if (repairJob != null) status = "正在补选「" + repairJob.list.songs.get(repairIndex).title
            + "」· 选好后点下载\n" + status;
        if (showDetails) status += "\n" + failures.size() + " 个来源未返回结果 · 点此查看";
        else if (!failures.isEmpty()) status += "\n" + failures.get(0);
        note.setText(status);
        note.setOnClickListener(showDetails ? view -> new AlertDialog.Builder(this)
            .setTitle("来源搜索状态")
            .setItems(failures.toArray(new String[0]), null)
            .setPositiveButton("关闭", null).show() : null);
        note.setClickable(showDetails);
        previewFeedback.setText(previewHint);
        previewFeedback.setVisibility(previewHint.isEmpty() ? View.GONE : View.VISIBLE);
        results.removeAllViews();
        for (MusicSources.Track item : tracks) {
            LinearLayout entry = row();
            if (Douyin.isSound(item)) {
                entry.setOnClickListener(v -> openSound(item));
                entry.setFocusable(true);
                entry.addView(glyph(Shape.LINK, 19, ACCENT), new LinearLayout.LayoutParams(dp(42), dp(42)));
                entry.addView(trackText(item.title, item.byline()), new LinearLayout.LayoutParams(0, -2, 1));
                entry.addView(button("打开抖音", false, () -> openSound(item)));
                addResultRow(entry);
                continue;
            }
            boolean sodaTrack = item.source == MusicSources.Source.SODA;
            ImageButton listen = iconButton(sodaTrack ? Shape.LINK : Shape.PLAY,
                sodaTrack ? "在汽水打开" : selected == item ? "重新试听" : "试听", 19, ACCENT, () -> preview(item));
            listen.setBackground(touchBackground(selected == item ? TINT : PALE, 10));
            entry.addView(listen, new LinearLayout.LayoutParams(dp(42), dp(42)));
            LinearLayout title = trackText(item.title, item.byline());
            title.setFocusable(true);
            title.setOnClickListener(view -> preview(item));
            entry.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            TransferProgress transfer = SongDownloadService.progress(key(item));
            boolean pending = transfer != null;
            if (pending) title.addView(new DownloadView(transfer, true));
            boolean saved = !pending && getSharedPreferences("downloads", MODE_PRIVATE).contains(key(item));
            if (saved) title.addView(text("下载过 · 可加入其他歌单", 11, ACCENT, false));
            ImageButton save = iconButton(pending ? Shape.MORE : Shape.DOWNLOAD,
                pending ? "查看下载任务" : saved ? "加入其他歌单" : sodaTrack ? "检查汽水下载权限" : "下载", 19, pending || saved ? ACCENT : INK,
                () -> {
                    if (pending) showDownloads();
                    else if (sodaTrack && !saved) checkSodaDownload(item);
                    else download(item);
                });
            if (pending) save.setBackground(touchBackground(TINT, 16));
            entry.addView(save, new LinearLayout.LayoutParams(dp(41), dp(48)));
            if (!sodaTrack && !item.page().isEmpty()) {
                ImageButton source = iconButton(Shape.LINK, "打开来源", 17, MUTED, () -> openPage(item.page()));
                entry.addView(source, new LinearLayout.LayoutParams(dp(41), dp(48)));
            }
            addResultRow(entry);
        }
        if (sodaPage != null && sodaPage.hasMore()) {
            LinearLayout actions = row();
            Button more = button(loadingSoda ? "正在加载…" : "更多汽水音乐结果", false, this::moreSoda);
            more.setEnabled(!loadingSoda);
            actions.addView(more, weighted(1));
            addResultRow(actions);
        }
        if (dy && !soundPage) {
            LinearLayout actions = row();
            if (tracks.isEmpty()) {
                try {
                    String url = Douyin.page(Douyin.reference(query));
                    actions.addView(button("打开原作品", false, () -> openPage(url)), weighted(1));
                } catch (java.io.IOException ignored) {}
            }
            actions.addView(button("从已保存的视频提取", false, this::pickVideo), weighted(1));
            addResultRow(actions);
        }
    }

    private void openSound(MusicSources.Track item) {
        Uri uri = Uri.parse(item.page());
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri).setPackage("com.ss.android.ugc.aweme"));
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            openPage(item.page());
        }
    }

    private void pickVideo() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/*")
                .addCategory(Intent.CATEGORY_OPENABLE), PICK_VIDEO);
        } catch (RuntimeException e) { toast("未找到视频选择器。"); }
    }

    private void showVideo(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) return;
        int request = ++searchRequest;
        sodaPage = null;
        loadingSoda = false;
        workers.execute(() -> {
            String display = "";
            try (android.database.Cursor c = getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && !c.isNull(0)) display = c.getString(0);
            } catch (RuntimeException ignored) {}
            String title = Douyin.clean(display.replaceFirst("[.][a-zA-Z0-9]{2,5}$", ""), 72);
            String id = java.util.UUID.nameUUIDFromBytes(uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
            MusicSources.Track video = new MusicSources.Track(MusicSources.Source.VIDEO, id,
                title.isEmpty() ? "视频原声" : title, "", 0, "", "本机视频", uri.toString());
            onMain(() -> {
                if (request != searchRequest) return;
                tracks.clear();
                tracks.add(video);
                failures.clear();
                searchesRemaining = 0;
                searchHint = "本机视频 · 可试听或下载原声到歌单";
                previewHint = "";
                if (page == Page.SEARCH) renderSearch();
            });
        });
    }

    private void preview(MusicSources.Track track) {
        if (track.source == MusicSources.Source.SODA) { openSoda(track); return; }
        selected = track;
        playable = null;
        if (preparedAudio != null) { preparedAudio.release(); preparedAudio = null; }
        if (service != null) service.pauseForPreview();
        int request = ++previewRequest;
        String sourceBridge = desktopToken;
        previewHint = track.source == MusicSources.Source.DOUYIN
            ? "正在获取视频并提取原声，长视频需要更多时间和流量…"
            : "正在获取试听音频 · " + track.title;
        renderSearch();
        workers.execute(() -> {
            try {
                if (request != previewRequest) return;
                PreviewAudio audio = track.source == MusicSources.Source.VIDEO
                    ? PreviewAudio.localVideo(this, track, () -> request != previewRequest)
                    : PreviewAudio.load(track, getCacheDir(), () -> request != previewRequest, sourceBridge);
                main.post(() -> {
                    if (dead || request != previewRequest) { audio.release(); return; }
                    if (!visible || service == null) {
                        audio.release();
                        previewHint = "返回后点「重新试听」继续。";
                        if (page == Page.SEARCH) renderSearch();
                        return;
                    }
                    preparedAudio = audio;
                    try {
                        startService(new Intent(this, PlaybackService.class));
                        String subtitle = track.byline() + (audio.media.preview ? " · 试听片段" : "");
                        service.playPreview(track, audio, subtitle);
                        previewHint = audio.file == null ? "正在连接酷狗试听…" : "音频已取得，正在打开播放器…";
                    } catch (RuntimeException error) {
                        preparedAudio = null;
                        audio.release();
                        previewHint = "未能打开播放器，请重新试听。";
                    }
                    if (page == Page.SEARCH) renderSearch();
                });
            } catch (Exception error) {
                onMain(() -> {
                    if (request != previewRequest) return;
                    previewHint = "试听失败 · " + message(error);
                    if (page == Page.SEARCH) renderSearch();
                });
            }
        });
    }

    private void openSoda(MusicSources.Track track) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(track.page())).setPackage("com.luna.music"));
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            openPage(track.page());
        }
    }

    private void checkSodaDownload(MusicSources.Track track) {
        int request = ++previewRequest;
        previewHint = "正在核对汽水下载权限…";
        renderSearch();
        workers.execute(() -> {
            String problem = "";
            try { Soda.download(track); }
            catch (Exception e) { problem = message(e); }
            String result = problem;
            onMain(() -> {
                if (request != previewRequest || !tracks.contains(track)) return;
                previewHint = "";
                if (!visible || page != Page.SEARCH) return;
                renderSearch();
                if (result.isEmpty()) download(track);
                else new AlertDialog.Builder(this).setTitle(track.title).setMessage(result)
                    .setPositiveButton("在汽水打开", (d,i) -> openSoda(track))
                    .setNeutralButton("重新检查", (d,i) -> checkSodaDownload(track))
                    .setNegativeButton("关闭",null).show();
            });
        });
    }

    private void download(MusicSources.Track track) {
        PlaylistDownloadService.Job job = repairJob;
        int index = repairIndex;
        if (job != null && job == PlaylistDownloadService.get(this) && !job.running
                && job.uris[index] == null && playlists.find(job.id) != null) {
            new AlertDialog.Builder(this).setTitle("补回歌单原位置？")
                .setMessage("「" + playlists.find(job.id).name() + "」第 " + (index + 1) + " 首\n"
                    + job.list.songs.get(index).description() + "\n\n已选版本\n" + track.title + "\n" + track.byline())
                .setPositiveButton("下载并补回", (d, i) -> enqueueSong(track, Collections.singleton(job.id), job, index))
                .setNeutralButton("普通下载", (d, i) -> {
                    repairJob = null;
                    renderSearch();
                    chooseDownloadPlaylists(track, new LinkedHashSet<>());
                }).setNegativeButton("取消", null).show();
            return;
        }
        Set<String> remembered = new LinkedHashSet<>(getSharedPreferences("download-options", MODE_PRIVATE)
            .getStringSet("playlists", Collections.emptySet()));
        remembered.removeIf(id -> playlists.find(id) == null);
        chooseDownloadPlaylists(track, remembered);
    }

    private void chooseDownloadPlaylists(MusicSources.Track track, Set<String> selectedIds) {
        List<PlaylistLibrary.Playlist> options = new ArrayList<>(playlists.all());
        if (options.isEmpty()) {
            createDownloadPlaylist(track, selectedIds);
            return;
        }
        String[] names = new String[options.size()];
        boolean[] checked = new boolean[options.size()];
        for (int i = 0; i < options.size(); i++) {
            PlaylistLibrary.Playlist playlist = options.get(i);
            names[i] = playlist.name() + " · " + playlist.size() + " 首";
            checked[i] = selectedIds.contains(playlist.id);
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("下载到歌单")
            .setMultiChoiceItems(names, checked, (window, index, enabled) -> {
                String id = options.get(index).id;
                if (enabled) selectedIds.add(id); else selectedIds.remove(id);
                ((AlertDialog) window).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!selectedIds.isEmpty());
            })
            .setPositiveButton("下载", (window, which) -> download(track, new LinkedHashSet<>(selectedIds)))
            .setNeutralButton("新建歌单", (window, which) -> createDownloadPlaylist(track, selectedIds))
            .setNegativeButton("取消", null).create();
        dialog.setOnShowListener(view -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!selectedIds.isEmpty()));
        dialog.show();
    }

    private void createDownloadPlaylist(MusicSources.Track track, Set<String> selectedIds) {
        editPlaylistName(null, playlist -> {
            selectedIds.add(playlist.id);
            chooseDownloadPlaylists(track, selectedIds);
        });
    }

    private void download(MusicSources.Track track, Set<String> destinations) {
        enqueueSong(track, destinations, null, -1);
    }

    private void enqueueSong(MusicSources.Track track, Set<String> destinations,
                             PlaylistDownloadService.Job repair, int index) {
        PreviewAudio cached = preparedAudio != null && selected != null && key(track).equals(key(selected))
            && preparedAudio.canSave() ? preparedAudio : null;
        if (!SongDownloadService.enqueue(this, track, destinations, desktopToken, cached, repair, index)) {
            toast("歌曲已在队列中或任务已更改，请查看下载进度。");
            return;
        }
        if (repair == null) getSharedPreferences("download-options", MODE_PRIVATE).edit()
            .putStringSet("playlists", new LinkedHashSet<>(destinations)).apply();
        repairJob = null;
        requestDownloadNotifications();
        updateDownloadButton();
        toast("已加入队列 · 点右上角「下载」查看");
        if (page == Page.SEARCH) renderSearch();
    }

    private void requestDownloadNotifications() {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) return;
        android.content.SharedPreferences prefs = getSharedPreferences("download-options", MODE_PRIVATE);
        if (prefs.getBoolean("requested", false)) return;
        prefs.edit().putBoolean("requested", true).apply();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 23);
    }

    private String downloadLabel() {
        int pending = SongDownloadService.queue().size();
        PlaylistDownloadService.Job job = PlaylistDownloadService.get(this);
        if (job != null && job.running) pending++;
        if (pending > 0) return "下载中 " + pending;
        if (job != null && job.completed < job.uris.length && playlists.find(job.id) != null) return "有未完成";
        return "下载";
    }

    private void updateDownloadButton() {
        String label = downloadLabel();
        if (!label.contentEquals(downloadButton.getText())) downloadButton.setText(label);
    }

    private void showDownloads() {
        if (downloads != null || dead) return;
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
        downloads = new DownloadPanel();
        downloads.show();
    }

    private String destinationNames(Set<String> ids) {
        List<String> names = new ArrayList<>();
        for (String id : ids) {
            PlaylistLibrary.Playlist dest = playlists.find(id);
            if (dest != null) names.add(dest.name());
        }
        return names.isEmpty() ? "原歌单已删除" : TextUtils.join("、", names);
    }

    private void retryDownload(DownloadHistory.Entry entry) {
        PlaylistDownloadService.Job job = entry.repair;
        Set<String> ids = new LinkedHashSet<>(entry.destinations);
        ids.removeIf(id -> playlists.find(id) == null);
        if (entry.retry == null || ids.isEmpty() || (job != null &&
                (job != PlaylistDownloadService.get(this) || job.uris[entry.index] != null))) {
            downloads.sheet.dismiss();
            setPlayerExpanded(false);
            repairJob = null;
            query = entry.title;
            show(Page.SEARCH);
            search(query);
            return;
        }
        if (job != null && job.running) { toast("歌单正在下载，请稍候"); return; }
        if (!SongDownloadService.enqueue(this, entry.retry, ids, desktopToken, null, job, entry.index)) {
            toast("暂时无法加入队列，请检查下载任务");
            return;
        }
        DownloadHistory.get(this).remove(entry);
        DownloadHistory.save(this);
        if (page == Page.SEARCH) renderSearch();
        requestDownloadNotifications();
        downloads.refresh();
    }

    private final class DownloadPanel {
        final android.app.Dialog sheet = new android.app.Dialog(MainActivity.this);
        final LinearLayout content = column();
        final ScrollView scroll = new ScrollView(MainActivity.this);
        private PlaylistCard card;
        private int revision = -1;
        private PlaylistDownloadService.Job playlist;
        private boolean wasRunning;
        private boolean wasSaving;

        void show() {
            sheet.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            LinearLayout panel = column();
            panel.setBackground(round(PAPER, 24));
            panel.setPadding(dp(18), dp(12), dp(18), dp(12));
            LinearLayout top = row();
            top.addView(text("下载管理", 22, INK, true), weighted(1));
            top.addView(button("关闭", false, sheet::dismiss));
            panel.addView(top);
            scroll.addView(content);
            scroll.setVerticalScrollBarEnabled(false);
            panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            sheet.setContentView(panel);
            sheet.setOnDismissListener(d -> { if (downloads == this) downloads = null; });
            android.view.Window window = sheet.getWindow();
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(Gravity.BOTTOM);
            sheet.show();
            int height = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
            window.setLayout(-1, Math.min(dp(720), (int)(height * .86)));
            refresh();
        }

        private LinearLayout heading(String name) {
            LinearLayout head = row();
            head.setPadding(0, dp(14), 0, dp(7));
            head.addView(text(name, 14, MUTED, true), weighted(1));
            content.addView(head);
            return head;
        }

        private LinearLayout tile() {
            LinearLayout tile = column();
            tile.setBackground(round(Color.WHITE, 15));
            tile.setPadding(dp(14), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
            layout.bottomMargin = dp(7);
            content.addView(tile, layout);
            return tile;
        }

        private LinearLayout titleRow(LinearLayout tile, String title, String subtitle) {
            LinearLayout row = row();
            LinearLayout labels = trackText(title, subtitle);
            labels.setPadding(0, dp(2), dp(6), dp(2));
            row.addView(labels, weighted(1));
            tile.addView(row);
            return row;
        }

        private void task(SongDownloadService.Task task, int position) {
            LinearLayout tile = tile();
            String detail = (position == 0 ? task.track.label : "排队第 " + position + " 首")
                + " · " + destinationNames(task.destinations);
            LinearLayout row = titleRow(tile, task.track.title, detail);
            if (!task.saving && !task.cancel) {
                Button cancel = button(position == 0 ? "取消" : "移除", false, () -> {
                    if (SongDownloadService.cancelOne(MainActivity.this, task)) refresh();
                });
                cancel.setContentDescription((position == 0 ? "取消下载 " : "移出队列 ") + task.track.title);
                row.addView(cancel);
            }
            if (task.cancel) tile.addView(text("正在取消，等待连接关闭…", 12, MUTED, false));
            else if (position == 0) tile.addView(new DownloadView(task.progress, true));
        }

        private void result(DownloadHistory.Entry item) {
            LinearLayout tile = tile();
            String when = android.text.format.DateUtils.formatDateTime(MainActivity.this, item.time,
                android.text.format.DateUtils.FORMAT_SHOW_TIME | android.text.format.DateUtils.FORMAT_SHOW_DATE
                | android.text.format.DateUtils.FORMAT_NO_YEAR);
            LinearLayout row = titleRow(tile, item.title, item.status + " · " + when);
            if (item.canRetry()) {
                Button retry = button(item.retry == null ? "重新搜索" : "重试", item.status.equals("失败"),
                    () -> retryDownload(item));
                retry.setContentDescription(retry.getText() + " " + item.title);
                row.addView(retry);
                if (!item.reason.isEmpty()) {
                    TextView error = text(item.reason, 13, 0xffa83b35, false);
                    error.setPadding(0, dp(5), 0, 0);
                    tile.addView(error);
                }
            } else {
                for (String id : item.destinations) if (playlists.find(id) != null) {
                    row.addView(button("看歌单", false, () -> {
                        sheet.dismiss();
                        setPlayerExpanded(false);
                        openPlaylist(playlists.find(id));
                    }));
                    break;
                }
            }
            TextView details = text(item.source + " · " + destinationNames(item.destinations), 12, MUTED, false);
            details.setPadding(0, dp(4), 0, 0);
            limitText(details, 2);
            tile.addView(details);
        }

        void refresh() {
            PlaylistDownloadService.Job job = PlaylistDownloadService.get(MainActivity.this);
            if (job != null && playlists.find(job.id) == null) job = null;
            Collection<SongDownloadService.Task> tasks = SongDownloadService.queue();
            boolean saving = !tasks.isEmpty() && tasks.iterator().next().saving;
            boolean running = job != null && job.running;
            if (revision == SongDownloadService.queueRevision && job == playlist && running == wasRunning
                    && saving == wasSaving) {
                if (card != null) card.refresh();
                return;
            }
            wasSaving = saving;
            revision = SongDownloadService.queueRevision;
            playlist = job;
            wasRunning = running;
            card = null;
            content.removeAllViews();
            if (!tasks.isEmpty()) {
                heading("正在下载" + (tasks.size() > 1 ? "  ·  另有 " + (tasks.size()-1) + " 首排队" : ""));
                task(tasks.iterator().next(), 0);
            }
            if (job != null) {
                heading("分享歌单");
                card = new PlaylistCard(job, true);
                content.addView(card);
            }
            if (tasks.size() > 1) {
                heading("等待下载");
                int pos = 0;
                for (SongDownloadService.Task task : tasks) {
                    if (pos > 0) task(task, pos);
                    pos++;
                }
            }
            List<DownloadHistory.Entry> history = DownloadHistory.get(MainActivity.this);
            if (!history.isEmpty()) {
                LinearLayout head = heading("最近单曲  ·  " + history.size());
                head.addView(button("清空记录", false, () -> new AlertDialog.Builder(MainActivity.this)
                    .setTitle("清空单曲记录？").setMessage("已保存的音乐、歌单和正在下载的任务都会保留。")
                    .setPositiveButton("清空记录", (d, i) -> {
                        DownloadHistory.clear(MainActivity.this);
                        revision = -1;
                        refresh();
                    }).setNegativeButton("取消", null).show()));
                for (DownloadHistory.Entry item : history) result(item);
            }
            if (content.getChildCount() == 0) {
                LinearLayout empty = column();
                empty.setGravity(Gravity.CENTER_HORIZONTAL);
                empty.setPadding(0, dp(72), 0, dp(24));
                empty.addView(badge(Shape.DOWNLOAD, 52, TINT, ACCENT), new LinearLayout.LayoutParams(dp(52), dp(52)));
                TextView title = text("还没有下载任务", 18, INK, true);
                title.setPadding(0, dp(18), 0, dp(6));
                empty.addView(title);
                empty.addView(text("在搜歌页点下载，选择要加入的歌单", 14, MUTED, false));
                content.addView(empty);
            }
            TextView footer = hint();
            footer.setText("保存位置  ·  Music/musicdl/");
            footer.setGravity(Gravity.CENTER);
            content.addView(footer);
        }
    }

    private void refreshDownloads() {
        updateDownloadButton();
        if (downloads != null) downloads.refresh();
        if (songRevision == SongDownloadService.revision) return;
        songRevision = SongDownloadService.revision;
        if (downloads == null) toast(SongDownloadService.lastMessage);
        if (page == Page.SEARCH) renderSearch();
        if (page == Page.PLAYLISTS) renderPlaylistPage();
        if (hasLibraryView() && permitted()) loadLibrary();
    }

    private boolean hasLibraryView() {
        return page == Page.LIBRARY || (page == Page.PLAYLISTS && openedPlaylist != null);
    }

    private void loadLibrary() {
        if (loadingLibrary) { refreshLibraryAgain = true; return; }
        loadingLibrary = true;
        if (page == Page.LIBRARY && allLocalTracks.isEmpty()) note.setText("正在读取手机音乐…");
        workers.execute(() -> {
            List<PlaybackService.Item> items = new ArrayList<>();
            Map<String, PlaybackService.Item> byUri = new HashMap<>();
            Map<String, List<PlaybackService.Item>> folders = new TreeMap<>();
            String[] columns = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.VOLUME_NAME};
            String failure = null;
            try (Cursor cursor = getContentResolver().query(AUDIO, columns, null, null, MediaStore.Audio.Media.DISPLAY_NAME + " COLLATE NOCASE")) {
                if (cursor != null) while (cursor.moveToNext()) {
                    Uri uri = ContentUris.withAppendedId(AUDIO, cursor.getLong(0));
                    String title = cursor.getString(1);
                    if (title == null) continue;
                    String artist = cursor.getString(2);
                    String folder = cursor.getString(3);
                    String volume = cursor.getString(4);
                    String sub = artist == null || "<unknown>".equals(artist) ? (folder == null ? "" : folder) : artist;
                    PlaybackService.Item item = new PlaybackService.Item(uri.toString(),
                        title.replaceFirst("\\.[A-Za-z0-9]{2,5}$", ""), sub);
                    items.add(item);
                    byUri.put(item.uri, item);
                    String folderKey = (volume == null ? MediaStore.VOLUME_EXTERNAL_PRIMARY : volume) + "/"
                        + (folder == null ? "" : folder);
                    folders.computeIfAbsent(folderKey, unused -> new ArrayList<>()).add(item);
                }
            } catch (RuntimeException error) { failure = message(error); }
            final String error = failure;
            onMain(() -> {
                loadingLibrary = false;
                localError = error;
                allLocalTracks = items;
                localTracksByUri = byUri;
                localFolders = folders;
                if (refreshLibraryAgain) {
                    refreshLibraryAgain = false;
                    if (hasLibraryView()) { loadLibrary(); return; }
                }
                if (page == Page.LIBRARY && permitted()) renderLocal();
                if (page == Page.PLAYLISTS && openedPlaylist != null) renderPlaylistPage();
            });
        });
    }

    private void chooseLocalFolder() {
        if (!permitted()) { askPermission(); return; }
        if (localFolders.isEmpty()) {
            toast(loadingLibrary ? "正在读取音乐文件夹。" : "还没有找到含音乐的文件夹。");
            return;
        }
        List<String> folders = new ArrayList<>(localFolders.keySet());
        String[] names = new String[folders.size()];
        for (int i = 0; i < folders.size(); i++) {
            String folder = folders.get(i);
            names[i] = folderName(folder) + " · " + localFolders.get(folder).size() + " 首";
        }
        new AlertDialog.Builder(this).setTitle("选择文件夹")
            .setSingleChoiceItems(names, folders.indexOf(localFolder), (dialog, index) -> {
                selectLocalFolder(folders.get(index));
                dialog.dismiss();
            })
            .setNegativeButton("取消", null).show();
    }

    private void selectLocalFolder(String folder) {
        if (!permitted()) { askPermission(); return; }
        if (!localFolder.equals(folder)) selectedLocal.clear();
        localFolder = folder;
        getSharedPreferences("local-music", MODE_PRIVATE).edit().putString("folder", folder).apply();
        renderLocal();
    }

    private String folderName(String folder) {
        int separator = folder.indexOf('/');
        if (separator < 0) return folder;
        String volume = folder.substring(0, separator);
        String path = folder.substring(separator + 1);
        if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        if (path.isEmpty()) path = "根目录";
        return MediaStore.VOLUME_EXTERNAL_PRIMARY.equals(volume) ? path : path + " · " + volume;
    }

    private void renderPlaylistPage() {
        body.removeAllViews();
        results = column();
        if (openedPlaylist != null) {
            renderPlaylist(openedPlaylist);
            return;
        }
        LinearLayout heading = row();
        heading.addView(pageTitle("歌单"), new LinearLayout.LayoutParams(0, -2, 1));
        heading.addView(button("歌单备份", false, this::showPlaylistBackup));
        heading.addView(button("新建歌单", true, () -> editPlaylistName(null, this::openPlaylist)));
        body.addView(heading);
        LinearLayout quick = row();
        quick.setPadding(0, dp(4), 0, dp(10));
        quick.addView(button("我喜欢", false, () -> showPersonal(true)), weighted(1));
        quick.addView(button("最近播放", false, () -> showPersonal(false)), weighted(1));
        quick.addView(button("播放队列", false, this::showQueue), weighted(1));
        body.addView(quick);
        body.addView(button("导入分享歌单", false, this::showPlaylistImportOptions), new LinearLayout.LayoutParams(-1, -2));
        showSharedStatus();
        if (playlists.all().isEmpty()) {
            TextView empty = hint();
            empty.setText("新建歌单后，可以下载歌曲或添加手机里的音乐。");
            body.addView(empty);
        }
        body.addView(results);
        for (PlaylistLibrary.Playlist playlist : playlists.all()) {
            LinearLayout entry = row();
            ImageView cover = badge(Shape.PLAYLIST, 42, TINT, ACCENT);
            entry.addView(cover, new LinearLayout.LayoutParams(dp(42), dp(42)));
            LinearLayout title = trackText(playlist.name(), playlist.size() + " 首");
            entry.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            entry.setFocusable(true);
            entry.setOnClickListener(view -> openPlaylist(playlist));
            addResultRow(entry);
        }
    }

    private void sharePlaylist(PlaylistLibrary.Playlist playlist) {
        String name = playlist.name();
        List<PlaybackService.Item> songs = playlist.songs();
        if (songs.isEmpty()) { toast("请先添加歌曲。"); return; }
        if (songs.size() > SharedPlaylist.MAX_TRACKS) { toast("一次最多分享 1000 首，请分成几个歌单。"); return; }
        new AlertDialog.Builder(this).setTitle("分享「" + name + "」")
            .setMessage(songs.size() + " 首 · 仅分享歌单和曲目信息。朋友安装新版 musicdl 后，打开文件即可批量下载。")
            .setPositiveButton("分享文件", (dialog, which) -> prepareShare(name, songs, false))
            .setNeutralButton("保存文件", (dialog, which) -> prepareShare(name, songs, true))
            .setNegativeButton("取消", null).show();
    }

    private void prepareShare(String name, List<PlaybackService.Item> songs, boolean save) {
        toast("正在整理歌单…");
        workers.execute(() -> {
            try {
                Uri file = PlaylistProvider.publish(this, SharedPlaylist.export(this, name, songs));
                onMain(() -> {
                    try {
                        if (save) {
                            outgoingPlaylist = file;
                            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE).setType(PlaylistProvider.MIME)
                                .putExtra(Intent.EXTRA_TITLE, file.getLastPathSegment()), SAVE_PLAYLIST);
                        } else {
                            Intent send = new Intent(Intent.ACTION_SEND).setType(PlaylistProvider.MIME)
                                .putExtra(Intent.EXTRA_STREAM, file).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            send.setClipData(android.content.ClipData.newUri(getContentResolver(), name, file));
                            startActivity(Intent.createChooser(send, "分享歌单"));
                        }
                    } catch (RuntimeException e) { toast("无法打开分享窗口，请尝试保存文件。"); }
                });
            } catch (Exception e) { onMain(() -> toast("无法分享 · " + message(e))); }
        });
    }

    private void showPlaylistImportOptions() {
        new AlertDialog.Builder(this).setTitle("导入分享歌单")
            .setItems(new String[]{"选择文件", "从其他应用选文件", "粘贴歌单内容"}, (d, which) -> {
                if (which == 2) pasteSharedPlaylist();
                else pickSharedPlaylist(which == 1 ? Intent.ACTION_GET_CONTENT : Intent.ACTION_OPEN_DOCUMENT);
            }).setNegativeButton("取消", null).show();
    }

    private void pickSharedPlaylist(String action) {
        try {
            startActivityForResult(new Intent(action).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), IMPORT_PLAYLIST);
        } catch (RuntimeException error) {
            if (Intent.ACTION_OPEN_DOCUMENT.equals(action)) pickSharedPlaylist(Intent.ACTION_GET_CONTENT);
            else toast("无法打开文件选择器，请将文件保存到「下载」后再试。");
        }
    }

    private void pasteSharedPlaylist() {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("在此长按粘贴完整的分享歌单内容");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setMaxLines(6);
        input.setFilters(new android.text.InputFilter[]{(source, start, end, dest, dstart, dend) ->
            dest.length() - (dend - dstart) + (end - start) > SharedPlaylist.LIMIT ? "" : null});
        LinearLayout panel = column();
        panel.setPadding(dp(20), 0, dp(20), 0);
        panel.addView(input);
        new AlertDialog.Builder(this).setTitle("粘贴歌单内容").setView(panel)
            .setPositiveButton("预览歌单", (d, i) -> readSharedText(input.getText().toString()))
            .setNegativeButton("取消", null).show();
    }

    private void handlePlaylistIntent(Intent intent) {
        String action = intent.getAction();
        if (DownloadSupport.SINGLES.equals(action)) {
            setPlayerExpanded(false);
            showDownloads();
        } else if (DownloadSupport.PLAYLIST.equals(action)) {
            if (downloads != null) downloads.sheet.dismiss();
            PlaylistDownloadService.Job job = PlaylistDownloadService.get(this);
            setPlayerExpanded(false);
            openPlaylist(job == null ? null : playlists.find(job.id));
        } else if (Intent.ACTION_VIEW.equals(action) || Intent.ACTION_SEND.equals(action)) {
            try {
                boolean send = Intent.ACTION_SEND.equals(action);
                Uri uri = send ? intent.getParcelableExtra(Intent.EXTRA_STREAM) : null;
                if (uri == null) uri = intent.getData();
                if (uri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0)
                    uri = intent.getClipData().getItemAt(0).getUri();
                if (uri != null) {
                    if (!"content".equals(uri.getScheme()) || checkUriPermission(uri, android.os.Process.myPid(),
                            android.os.Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
                        showPlaylistImportError("微信或文件管理器没有授权读取。请先保存到「下载」，再在这里选择文件。");
                    } else {
                        readSharedPlaylist(uri);
                    }
                } else if (send) {
                    CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
                    if (shared == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0)
                        shared = intent.getClipData().getItemAt(0).getText();
                    if (shared != null && shared.length() <= SharedPlaylist.LIMIT) readSharedText(shared.toString());
                    else showPlaylistImportError("没有收到可读取的歌单，请保存到手机后再选择文件。");
                } else showPlaylistImportError("没有收到可读取的歌单文件。");
            } catch (RuntimeException error) {
                showPlaylistImportError("分享应用没有提供可读取的文件，请先保存到手机。");
            }
        }
    }

    private void readSharedText(String content) {
        workers.execute(() -> {
            try {
                SharedPlaylist list = SharedPlaylist.readText(content);
                onMain(() -> previewSharedPlaylist(list));
            } catch (SharedPlaylist.InvalidPlaylist error) {
                onMain(() -> showPlaylistImportError(error.getMessage()));
            } catch (java.io.IOException error) {
                onMain(() -> showPlaylistImportError("无法读取分享的歌单内容。"));
            }
        });
    }

    private void readSharedPlaylist(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) {
            showPlaylistImportError("请选择手机里已保存的分享歌单文件。");
            return;
        }
        workers.execute(() -> {
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                SharedPlaylist list = SharedPlaylist.read(stream);
                onMain(() -> previewSharedPlaylist(list));
            } catch (SharedPlaylist.InvalidPlaylist error) {
                onMain(() -> showPlaylistImportError(error.getMessage()));
            } catch (SecurityException error) {
                onMain(() -> showPlaylistImportError("没有读取这个文件的权限。请先保存到「下载」，再选择文件。"));
            } catch (Exception error) {
                onMain(() -> showPlaylistImportError("文件无法打开。请确认微信已下载完整，并从手机存储选择文件。"));
            }
        });
    }

    private void showPlaylistImportError(String reason) {
        new AlertDialog.Builder(this).setTitle("歌单未导入").setMessage(reason)
            .setPositiveButton("选择文件", (d, i) -> pickSharedPlaylist(Intent.ACTION_OPEN_DOCUMENT))
            .setNegativeButton("关闭", null).show();
    }

    private void previewSharedPlaylist(SharedPlaylist list) {
        String[] rows = new String[list.songs.size()];
        for (int i = 0; i < rows.length; i++) rows[i] = (i + 1) + ".  " + list.songs.get(i).description();
        LinearLayout header = column();
        header.setPadding(dp(22), dp(20), dp(22), dp(10));
        TextView name = text(list.name, 20, INK, true);
        limitText(name, 2);
        header.addView(name);
        TextView subtitle = text("已读出 " + rows.length + " 首"
            + (list.skipped > 0 ? " · 跳过 " + list.skipped + " 条无效曲目" : "")
            + (list.repaired > 0 ? " · " + list.repaired + " 首需按歌名重新匹配" : "")
            + "\n点「全部下载」后才会获取音频；已有文件会复用，找不到原版的歌曲可以手动选择。", 13, MUTED, false);
        subtitle.setPadding(0, dp(7), 0, 0);
        header.addView(subtitle);
        android.widget.ArrayAdapter<String> previewRows = new android.widget.ArrayAdapter<String>(
                this, android.R.layout.simple_list_item_1, rows) {
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int position) { return false; }
        };
        new AlertDialog.Builder(this).setCustomTitle(header).setAdapter(previewRows, null)
            .setPositiveButton("全部下载", (d, i) -> beginSharedDownload(list))
            .setNegativeButton("取消", null).show();
    }

    private void beginSharedDownload(SharedPlaylist list) {
        PlaylistDownloadService.Job previous = PlaylistDownloadService.get(this);
        if (previous != null && (previous.running || SongDownloadService.repairing(previous, -1))) {
            toast("已有歌单正在下载，请完成后再导入。");
            return;
        }
        if (previous != null && previous.completed < previous.uris.length && playlists.find(previous.id) != null) {
            new AlertDialog.Builder(this).setTitle("还有歌单未下载完")
                .setMessage("开始新任务后，旧歌单和已下载的音乐会保留，但未完成项将不能直接重试。")
                .setPositiveButton("开始新任务", (d, i) -> createSharedDownload(list))
                .setNegativeButton("查看旧任务", (d, i) -> { setPlayerExpanded(false); openPlaylist(playlists.find(previous.id)); })
                .show();
            return;
        }
        createSharedDownload(list);
    }

    private void createSharedDownload(SharedPlaylist list) {
        String name = list.name;
        for (int n = 2; playlists.nameInUse(name, null); n++) name = list.name + "（" + n + "）";
        PlaylistLibrary.Playlist destination = playlists.create(name, Collections.emptyList());
        PlaylistDownloadService.Job job = new PlaylistDownloadService.Job(destination.id, list);
        if (!PlaylistDownloadService.start(this, job)) toast("无法开始下载，请点进度栏重试。");
        else requestDownloadNotifications();
        setPlayerExpanded(false);
        openPlaylist(destination);
    }

    private void showSharedStatus() {
        sharedStatus = null;
        PlaylistDownloadService.Job job = PlaylistDownloadService.get(this);
        if (job == null || playlists.find(job.id) == null || (openedPlaylist != null && !openedPlaylist.id.equals(job.id))) return;
        sharedStatus = new PlaylistCard(job, false);
        body.addView(sharedStatus, new LinearLayout.LayoutParams(-1, -2));
        displayedCount = job.completed;
        displayedRunning = job.running;
    }

    private void manageDownload(PlaylistDownloadService.Job job) {
            if (job.running) {
                new AlertDialog.Builder(this).setTitle("停止下载？").setMessage("已加入歌单的歌曲会保留，可稍后继续。")
                    .setPositiveButton("停止下载", (d, i) -> PlaylistDownloadService.requestStop(this, job)).setNegativeButton("继续下载", null).show();
            } else if (job.completed < job.uris.length) {
                if (SongDownloadService.repairing(job, -1)) { toast("正在补回歌曲，请稍候。"); return; }
                new AlertDialog.Builder(this).setTitle("下载未完成 · 点歌名换版本").setItems(job.pending(), (d, which) -> {
                    int index = 0;
                    while (index < job.uris.length) {
                        if (job.uris[index] == null && which-- == 0) break;
                        index++;
                    }
                    if (index == job.uris.length) return;
                    repairJob = job;
                    repairIndex = index;
                    query = job.list.songs.get(index).query();
                    show(Page.SEARCH);
                    search(query);
                }).setPositiveButton("重试未完成项", (d, i) -> {
                    if (!PlaylistDownloadService.start(this, job)) toast("暂时无法重试。");
                    else requestDownloadNotifications();
                    if (page == Page.PLAYLISTS) renderPlaylistPage();
                }).setNeutralButton("复制详情", (d, i) -> {
                    StringBuilder report = new StringBuilder("musicdl · ").append(job.summary());
                    for (String row : job.pending()) {
                        if (report.length() + row.length() > 32000) { report.append("\n…其余条目已省略"); break; }
                        report.append('\n').append(row);
                    }
                    getSystemService(android.content.ClipboardManager.class).setPrimaryClip(
                        android.content.ClipData.newPlainText("未完成歌曲", report.toString()));
                    if (Build.VERSION.SDK_INT < 33) toast("已复制未完成的歌名和原因");
                }).setNegativeButton("关闭", null).show();
            } else toast("整张歌单已处理完成。");
    }

    private void updateSharedStatus() {
        if (page != Page.PLAYLISTS || sharedStatus == null) return;
        PlaylistDownloadService.Job job = PlaylistDownloadService.get(this);
        if (job == null || playlists.find(job.id) == null) return;
        sharedStatus.refresh();
        long now = android.os.SystemClock.elapsedRealtime();
        if (displayedRunning != job.running ||
                (displayedCount != job.completed && (!job.running || now - lastPlaylistRender >= 1200))) {
            lastPlaylistRender = now;
            renderPlaylistPage();
        }
    }

    private final class PlaylistCard extends LinearLayout {
        final PlaylistDownloadService.Job job;
        final TextView count = text("", 13, INK, true);
        final TextView detail = text("", 12, MUTED, false);
        final ProgressBar total = downloadBar();
        final Button action;
        final DownloadView transfer;
        int index = -1, completed = -1;
        String last = "";

        PlaylistCard(PlaylistDownloadService.Job job, boolean inPanel) {
            super(MainActivity.this);
            this.job = job;
            setOrientation(VERTICAL);
            setBackground(round(Color.WHITE, 16));
            setPadding(dp(14), dp(10), dp(14), dp(10));
            LinearLayout head = row();
            PlaylistLibrary.Playlist playlist = playlists.find(job.id);
            boolean link = inPanel || openedPlaylist == null;
            TextView name = text(link ? playlist.name() + "  ›" : "歌单下载", 15, link ? ACCENT : INK, true);
            limitText(name, 1);
            if (link) {
                name.setMinimumHeight(dp(40));
                name.setGravity(Gravity.CENTER_VERTICAL);
                name.setOnClickListener(v -> {
                    if (downloads != null) downloads.sheet.dismiss();
                    setPlayerExpanded(false);
                    openPlaylist(playlists.find(job.id));
                });
            }
            head.addView(name, weighted(1));
            action = button("", false, () -> {
                if (downloads != null) downloads.sheet.dismiss();
                manageDownload(job);
            });
            head.addView(action);
            addView(head);
            count.setPadding(0, dp(6), 0, dp(4));
            addView(count);
            total.setMax(job.uris.length);
            addView(total, new LinearLayout.LayoutParams(-1, dp(10)));
            detail.setPadding(0, dp(6), 0, 0);
            limitText(detail, 3);
            addView(detail);
            transfer = new DownloadView(job.transfer, true);
            addView(transfer);
            refresh();
        }
        void refresh() {
            String status = job.summary();
            if (last.equals(status) && completed == job.completed && index == job.index) return;
            last = status;
            index = job.index;
            String counts = job.counts();
            count.setText(counts);
            total.setContentDescription("歌单 " + counts);
            total.setProgress(job.completed, completed >= 0 && job.completed > completed);
            completed = job.completed;
            action.setVisibility(job.running || completed < job.uris.length ? VISIBLE : GONE);
            action.setText(job.running ? (job.cancel ? "正在停止" : "停止") : "查看未完成");
            action.setEnabled(!job.running || !job.cancel);
            boolean active = job.running && !job.cancel;
            detail.setText(active ? "第 " + (job.index + 1) + " 首 · " + job.list.songs.get(job.index).title
                : job.running ? "正在停止，已加入歌单的歌曲会保留" : status);
            transfer.setVisibility(active ? VISIBLE : GONE);
            if (active) transfer.refresh();
        }
    }

    private void showPlaylistBackup() {
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
            .setTitle("歌单备份")
            .setMessage(playlists.backupStatus() + "\n\n请选择「文档」下的公共文件夹。卸载不会删除备份；重装后选回同一文件夹，即可合并恢复。只备份歌单和曲目记录，不复制音频文件。")
            .setPositiveButton("选择备份文件夹", (window, which) -> {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                try { startActivityForResult(intent, PLAYLIST_BACKUP_FOLDER); }
                catch (Exception error) { toast("无法打开系统文件夹选择器。"); }
            })
            .setNegativeButton("关闭", null);
        if (playlists.backupEnabled()) dialog.setNeutralButton("停止备份", (window, which) -> {
            playlists.disconnectBackup();
            toast("已停止自动备份；原文件仍保留。");
        });
        dialog.show();
    }

    private void openPlaylist(PlaylistLibrary.Playlist playlist) {
        openedPlaylist = playlist;
        show(Page.PLAYLISTS);
    }

    private void renderPlaylist(PlaylistLibrary.Playlist playlist) {
        LinearLayout header = row();
        header.addView(iconButton(Shape.BACK, "返回歌单", 22, INK, () -> openPlaylist(null)),
            new LinearLayout.LayoutParams(dp(44), dp(44)));
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1));
        header.addView(button("分享歌单", false, () -> sharePlaylist(playlist)));
        header.addView(button("歌单管理", false, () -> managePlaylist(playlist)));
        body.addView(header);

        body.addView(pageTitle(playlist.name()));
        TextView count = hint();
        count.setText(playlist.size() + " 首");
        count.setPadding(0, 0, 0, dp(11));
        body.addView(count);
        showSharedStatus();

        List<PlaybackService.Item> songs = playlist.songs();
        LinearLayout controls = row();
        Button playAll = button("播放歌单", true, () -> {
            int start = service != null && service.mode() == PlaybackOrder.Mode.SHUFFLE
                ? ThreadLocalRandom.current().nextInt(songs.size()) : 0;
            playFrom(songs, start, playlist.id);
        });
        playAll.setEnabled(!songs.isEmpty());
        playAll.setAlpha(songs.isEmpty() ? .45f : 1f);
        controls.addView(playAll, weighted(1));
        controls.addView(button("添加歌曲", false, () -> choosePlaylistFolder(playlist)), weighted(1));
        body.addView(controls);
        results.setPadding(0, dp(8), 0, 0);
        body.addView(results);
        if (songs.isEmpty()) {
            TextView empty = hint();
            empty.setText("点「添加歌曲」从手机文件夹选歌。");
            results.addView(empty);
        }
        for (int i = 0; i < songs.size(); i++) {
            PlaybackService.Item song = songs.get(i);
            int position = i;
            LinearLayout entry = row();
            TextView number = text(Integer.toString(i + 1), 12, MUTED, false);
            number.setGravity(Gravity.CENTER);
            number.setContentDescription("第 " + (i + 1) + " 首");
            entry.addView(number, new LinearLayout.LayoutParams(dp(26), -2));
            String displayName = playlistDisplayTitle(playlist, song);
            LinearLayout name = trackText(displayName, song.subtitle);
            name.setFocusable(true);
            name.setOnClickListener(view -> playFrom(songs, position, playlist.id));
            entry.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            ImageButton more = iconButton(Shape.MORE, displayName + " 的选项", 21, MUTED,
                () -> playlistSongMenu(playlist, songs, position));
            entry.addView(more, new LinearLayout.LayoutParams(dp(46), dp(48)));
            addResultRow(entry);
        }
    }

    private boolean hidePlaylistPrefixes(PlaylistLibrary.Playlist playlist) {
        return getSharedPreferences("playlist-display", MODE_PRIVATE).getBoolean(playlist.id, false);
    }

    private String playlistDisplayTitle(PlaylistLibrary.Playlist playlist, PlaybackService.Item item) {
        String title = songTitle(item);
        return hidePlaylistPrefixes(playlist) ? SongTitles.withoutPlaylistPrefix(title) : title;
    }

    private void managePlaylist(PlaylistLibrary.Playlist playlist) {
        boolean hidden = hidePlaylistPrefixes(playlist);
        String toggle = hidden ? "显示歌名编号" : "隐藏歌名编号";
        new AlertDialog.Builder(this).setTitle(playlist.name()).setItems(new String[]{"重命名", toggle, "删除歌单"}, (dialog, index) -> {
            if (index == 0) {
                editPlaylistName(playlist, renamed -> renderPlaylistPage());
            } else if (index == 1) {
                getSharedPreferences("playlist-display", MODE_PRIVATE).edit().putBoolean(playlist.id, !hidden).apply();
                renderPlaylistPage();
                toast(hidden ? "已恢复显示歌名编号。" : "已隐藏此歌单的歌名编号。");
            } else {
                new AlertDialog.Builder(this).setTitle("删除「" + playlist.name() + "」？")
                    .setNegativeButton("取消", null).setPositiveButton("删除歌单", (confirm, which) -> {
                        PlaylistDownloadService.Job job = PlaylistDownloadService.get(this);
                        if (job != null && job.id.equals(playlist.id)) job.cancel = true;
                        playlists.delete(playlist);
                        openPlaylist(null);
                    }).show();
            }
        }).show();
    }

    private void playlistSongMenu(PlaylistLibrary.Playlist playlist, List<PlaybackService.Item> songs, int index) {
        PlaybackService.Item item = songs.get(index);
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add("下一首播放");
        actions.add(() -> playNext(item));
        labels.add(listening.liked(item) ? "取消喜欢" : "加入我喜欢");
        actions.add(() -> toggleLike(item));
        if (index > 0) {
            labels.add("上移一首");
            actions.add(() -> playlists.swapSongs(playlist, item.uri, songs.get(index - 1).uri));
        }
        if (index + 1 < songs.size()) {
            labels.add("下移一首");
            actions.add(() -> playlists.swapSongs(playlist, item.uri, songs.get(index + 1).uri));
        }
        labels.add("音频剪辑");
        actions.add(() -> editAudio(item));
        labels.add("给歌曲改名");
        actions.add(() -> editSongTitle(item));
        labels.add("移出歌单");
        actions.add(() -> playlists.removeSong(playlist, item.uri));
        new AlertDialog.Builder(this).setTitle(playlistDisplayTitle(playlist, item)).setItems(labels.toArray(new String[0]), (dialog, choice) -> {
            actions.get(choice).run();
            renderPlaylistPage();
        }).show();
    }

    private void editPlaylistName(PlaylistLibrary.Playlist existing, Consumer<PlaylistLibrary.Playlist> saved) {
        LinearLayout layout = column();
        layout.setPadding(dp(20), dp(7), dp(20), 0);
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("歌单名称");
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        if (existing != null) name.setText(existing.name());
        layout.addView(name);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(existing == null ? "新建歌单" : "重命名歌单")
            .setView(layout).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(view -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) { name.setError("请输入歌单名称"); return; }
            if (playlists.nameInUse(value, existing)) { name.setError("这个歌单名称已存在"); return; }
            PlaylistLibrary.Playlist playlist = existing;
            if (playlist == null) playlist = playlists.create(value, Collections.emptyList());
            else playlists.rename(playlist, value);
            dialog.dismiss();
            saved.accept(playlist);
        }));
        dialog.show();
        name.requestFocus();
        if (existing != null) name.selectAll();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }

    private void choosePlaylistFolder(PlaylistLibrary.Playlist playlist) {
        if (!permitted()) { askPermission(); return; }
        if (allLocalTracks.isEmpty()) {
            toast(loadingLibrary ? "正在读取手机音乐。" : "还没有找到本地音乐。");
            return;
        }
        List<String> labels = new ArrayList<>();
        List<List<PlaybackService.Item>> folders = new ArrayList<>();
        labels.add("全部本地音乐");
        folders.add(allLocalTracks);
        for (Map.Entry<String, List<PlaybackService.Item>> folder : localFolders.entrySet()) {
            labels.add(folderName(folder.getKey()) + " · " + folder.getValue().size() + " 首");
            folders.add(folder.getValue());
        }
        new AlertDialog.Builder(this).setTitle("选择音乐文件夹")
            .setItems(labels.toArray(new String[0]), (dialog, index) -> pickPlaylistSongs(playlist, folders.get(index)))
            .setNegativeButton("取消", null).show();
    }

    private void pickPlaylistSongs(PlaylistLibrary.Playlist playlist, List<PlaybackService.Item> source) {
        List<PlaybackService.Item> options = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (PlaybackService.Item song : source) {
            if (playlist.hasSong(song.uri)) continue;
            options.add(song);
            names.add(songTitle(song));
        }
        if (options.isEmpty()) { toast("这个范围内的歌曲已在歌单中。"); return; }
        Set<PlaybackService.Item> chosen = new LinkedHashSet<>();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("选歌加入「" + playlist.name() + "」")
            .setMultiChoiceItems(names.toArray(new String[0]), null, (window, index, checked) -> {
                PlaybackService.Item song = options.get(index);
                if (checked) chosen.add(song); else chosen.remove(song);
                ((AlertDialog) window).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!chosen.isEmpty());
            })
            .setPositiveButton("加入", (window, which) -> addPlaylistSongs(playlist, chosen))
            .setNeutralButton("全选", null).setNegativeButton("取消", null).create();
        dialog.setOnShowListener(view -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(button -> {
                boolean select = chosen.size() != options.size();
                chosen.clear();
                if (select) chosen.addAll(options);
                for (int i = 0; i < options.size(); i++) dialog.getListView().setItemChecked(i, select);
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(select);
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setText(select ? "清除全选" : "全选");
            });
        });
        dialog.show();
    }

    private void addPlaylistSongs(PlaylistLibrary.Playlist playlist, Collection<PlaybackService.Item> songs) {
        int added = playlists.addSongs(playlist, songs);
        toast(added > 0 ? "已加入 " + added + " 首到「" + playlist.name() + "」。" : "这些歌曲已在歌单中。");
        if (page == Page.PLAYLISTS) renderPlaylistPage();
    }

    private void addLocalSelectionToPlaylist() {
        List<PlaybackService.Item> songs = new ArrayList<>();
        for (String uri : selectedLocal) {
            PlaybackService.Item song = localTracksByUri.get(uri);
            if (song != null) songs.add(song);
        }
        if (!songs.isEmpty()) chooseLocalPlaylist(songs, false);
    }

    private void chooseLocalPlaylist(List<PlaybackService.Item> songs, boolean openAfter) {
        List<PlaylistLibrary.Playlist> options = new ArrayList<>(playlists.all());
        Consumer<PlaylistLibrary.Playlist> add = playlist -> {
            addPlaylistSongs(playlist, songs);
            selectedLocal.clear();
            if (openAfter) openPlaylist(playlist);
            else if (page == Page.LIBRARY) renderLocal();
        };
        if (options.isEmpty()) { editPlaylistName(null, add); return; }
        List<String> names = new ArrayList<>();
        for (PlaylistLibrary.Playlist option : options) names.add(option.name() + " · " + option.size() + " 首");
        new AlertDialog.Builder(this).setTitle("加入歌单").setItems(names.toArray(new String[0]),
            (dialog, index) -> add.accept(options.get(index)))
            .setNeutralButton("新建歌单", (dialog, which) -> editPlaylistName(null, add))
            .setNegativeButton("取消", null).show();
    }

    private void renderLocal() {
        boolean all = localFolder.isEmpty();
        boolean choosing = !selectedLocal.isEmpty();
        boolean deleting = !pendingDeletion.isEmpty();
        localActions.setVisibility(choosing ? View.VISIBLE : View.GONE);
        selectionCount.setText("已选 " + selectedLocal.size() + " 首");
        deleteSelected.setEnabled(!deleting);
        cancelSelection.setEnabled(!deleting);
        addSelectedToPlaylist.setEnabled(!deleting);
        style(folderChoice, !all);
        style(allMusic, all);
        List<PlaybackService.Item> items = all ? allLocalTracks
            : localFolders.getOrDefault(localFolder, Collections.emptyList());
        String summary = items.isEmpty() ? "没有找到音乐。" : items.size() + " 首 · 点按或长按选择加入歌单";
        if (loadingLibrary && allLocalTracks.isEmpty()) summary = "正在读取手机音乐…";
        if (localError != null) summary = "无法读取本地音乐 · " + localError;
        note.setText((all ? "" : folderName(localFolder) + " · ") + summary);
        results.removeAllViews();
        for (int rowIndex = 0; rowIndex < items.size(); rowIndex++) {
            PlaybackService.Item item = items.get(rowIndex);
            LinearLayout name = trackText(songTitle(item), item.subtitle);
            LinearLayout entry = row();
            if (choosing) {
                boolean checked = selectedLocal.contains(item.uri);
                if (checked) entry.setBackground(round(TINT, 9));
                entry.setSelected(checked);
                CheckBox check = new CheckBox(this);
                check.setChecked(checked);
                check.setClickable(false);
                check.setFocusable(false);
                check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                entry.addView(check, new LinearLayout.LayoutParams(dp(40), dp(48)));
            } else entry.addView(badge(Shape.NOTE, 38, PALE, MUTED), new LinearLayout.LayoutParams(dp(38), dp(38)));
            entry.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            if (!choosing) {
                int at = rowIndex;
                entry.addView(iconButton(Shape.PLAY, "播放 " + songTitle(item), 19, ACCENT,
                    () -> playLocal(items, at)), new LinearLayout.LayoutParams(dp(40), dp(48)));
                entry.addView(iconButton(Shape.MORE, songTitle(item) + " 的选项", 19, MUTED, () -> localOptions(item)),
                    new LinearLayout.LayoutParams(dp(40), dp(48)));
            }
            entry.setFocusable(true);
            entry.setOnLongClickListener(view -> {
                toggleLocalSelection(item.uri);
                return true;
            });
            entry.setOnClickListener(view -> {
                if (!selectedLocal.isEmpty()) { toggleLocalSelection(item.uri); return; }
                chooseLocalPlaylist(Collections.singletonList(item), true);
            });
            addResultRow(entry);
        }
    }

    private void playLocal(List<PlaybackService.Item> items, int position) {
        playFrom(items, position, "");
    }

    private void playFrom(List<PlaybackService.Item> items, int position, String playlistId) {
        if (service == null) { toast("播放器正在启动，请重试。"); return; }
        previewRequest++;
        startService(new Intent(this, PlaybackService.class));
        service.playFrom(items, position, playlistId);
        refreshPlayer();
    }

    private void toggleLocalSelection(String uri) {
        if (!pendingDeletion.isEmpty()) return;
        if (!selectedLocal.remove(uri)) selectedLocal.add(uri);
        renderLocal();
    }

    private void deleteLocalSelection() {
        if (selectedLocal.isEmpty() || !pendingDeletion.isEmpty()) return;
        List<Uri> choices = new ArrayList<>();
        for (String uri : selectedLocal) choices.add(Uri.parse(uri));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pendingDeletion = choices;
            renderLocal();
            try {
                IntentSender prompt = MediaStore.createDeleteRequest(getContentResolver(), choices).getIntentSender();
                startIntentSenderForResult(prompt, DELETE_MEDIA, null, 0, 0, 0);
            } catch (IntentSender.SendIntentException | RuntimeException error) {
                finishLocalDeletion();
                toast("无法打开系统删除确认。");
            }
        } else {
            new AlertDialog.Builder(this).setTitle("删除选中的歌曲？")
                .setMessage("将从手机永久删除 " + choices.size() + " 首歌曲。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    pendingDeletion = choices;
                    deletionIndex = 0;
                    renderLocal();
                    deleteNextLegacy(true);
                }).show();
        }
    }

    private void deleteNextLegacy(boolean requestPermission) {
        if (deletionIndex >= pendingDeletion.size()) { finishLocalDeletion(); return; }
        Uri uri = pendingDeletion.get(deletionIndex);
        workers.execute(() -> {
            try {
                boolean deleted = getContentResolver().delete(uri, null, null) > 0;
                onMain(() -> afterLegacyDelete(uri, deleted));
            } catch (RecoverableSecurityException error) {
                onMain(() -> {
                    if (requestPermission) {
                        try {
                            startIntentSenderForResult(error.getUserAction().getActionIntent().getIntentSender(),
                                DELETE_MEDIA_LEGACY, null, 0, 0, 0);
                            return;
                        } catch (IntentSender.SendIntentException | RuntimeException ignored) {}
                    }
                    afterLegacyDelete(uri, false);
                });
            } catch (RuntimeException error) {
                onMain(() -> afterLegacyDelete(uri, false));
            }
        });
    }

    private void afterLegacyDelete(Uri uri, boolean deleted) {
        if (deleted) deletedLocal.add(uri.toString());
        deletionIndex++;
        deleteNextLegacy(true);
    }

    private void finishLocalDeletion() {
        int count = deletedLocal.size();
        if (count > 0) {
            selectedLocal.removeAll(deletedLocal);
            playlists.removeDeletedSongs(deletedLocal);
            listening.remove(deletedLocal);
            if (service != null) service.removeLocalTracks(deletedLocal);
            toast("已删除 " + count + " 首" + (count < pendingDeletion.size() ? "，部分歌曲未删除。" : "。"));
        } else if (deletionIndex > 0) {
            toast("未能删除选中的歌曲。");
        }
        pendingDeletion = Collections.emptyList();
        deletedLocal.clear();
        deletionIndex = 0;
        if (page == Page.LIBRARY) renderLocal();
        if (page == Page.PLAYLISTS) renderPlaylistPage();
        if (count > 0 && hasLibraryView() && permitted()) loadLibrary();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == RECOGNIZE_PLAYBACK) {
            if (resultCode == RESULT_OK && data != null) beginRecognition(data);
            else toast("已取消手机内录。");
            return;
        }
        if (requestCode == PICK_VIDEO) {
            if (resultCode == RESULT_OK && data != null) showVideo(data.getData());
            return;
        }
        if (requestCode == IMPORT_LYRICS) {
            PlaybackService.Item target = importingFor;
            importingFor = null;
            if (resultCode == RESULT_OK && data != null) importLyrics(data.getData(), target);
            return;
        }
        if (requestCode == IMPORT_PLAYLIST || requestCode == SAVE_PLAYLIST) {
            Uri file = outgoingPlaylist;
            outgoingPlaylist = null;
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            Uri target = data.getData();
            if (requestCode == IMPORT_PLAYLIST) readSharedPlaylist(target);
            else if (file != null && "content".equals(target.getScheme())) workers.execute(() -> {
                try (InputStream input = getContentResolver().openInputStream(file);
                     java.io.OutputStream output = getContentResolver().openOutputStream(target, "wt")) {
                    byte[] buffer = new byte[8192];
                    for (int n; (n = input.read(buffer)) != -1;) output.write(buffer, 0, n);
                } catch (Exception e) { onMain(() -> toast("保存歌单失败，请重新选择位置。")); return; }
                onMain(() -> toast("歌单文件已保存。"));
            });
            return;
        }
        if (requestCode == PLAYLIST_BACKUP_FOLDER) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                playlists.connectBackup(data.getData(), data.getFlags(), (restored, error) -> {
                    if (dead) return;
                    if (error != null) toast("歌单备份失败 · " + error);
                    else {
                        toast(restored ? "已恢复现有备份，并开启自动备份。" : "已开启自动备份。");
                        if (page == Page.PLAYLISTS) renderPlaylistPage();
                    }
                });
            }
            return;
        }
        if (requestCode == DELETE_MEDIA && !pendingDeletion.isEmpty()) {
            if (resultCode == RESULT_OK) {
                for (Uri uri : pendingDeletion) deletedLocal.add(uri.toString());
            }
            finishLocalDeletion();
        } else if (requestCode == DELETE_MEDIA_LEGACY && !pendingDeletion.isEmpty()) {
            if (resultCode == RESULT_OK) deleteNextLegacy(false);
            else finishLocalDeletion();
        }
    }

    private void refreshPlayer() {
        modeChoice.setEnabled(service != null);
        if (service != null) changeText(modeChoice, service.mode().label);
        String remaining = service == null ? "" : service.sleepLabel();
        timerLabel.setVisibility(remaining.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        changeText(timerLabel, remaining.isEmpty() ? "" : "定时 · " + remaining);

        PlaybackService.Item item = service == null ? null : service.current();
        boolean playing = item != null && service.playing();
        boolean available = item != null && !item.uri.isEmpty();
        heart.setEnabled(available);
        heart.setAlpha(available ? 1f : .35f);
        boolean saved = available && listening.liked(item);
        if (heart.isSelected() != saved) {
            heart.setSelected(saved);
            heart.setContentDescription(saved ? "取消喜欢" : "加入我喜欢");
            heart.setImageDrawable(new MusicIcon(saved ? Shape.LIKED : Shape.HEART, dp(25), saved ? ACCENT : MUTED));
        }
        boolean ready = item != null && service.canPlay();
        int duration = item == null ? 0 : service.duration();
        int position = item == null ? 0 : service.position();
        String title = item == null ? "选择一首歌播放" : songTitle(item);
        String subtitle = item == null ? "" : item.subtitle;
        String status = item == null ? "" : service.status();
        if (item != null && selected != null && preparedAudio != null && preparedAudio.file == null
                && item.speedKey.equals(key(selected)) && status.startsWith("酷狗试听连接失败")
                && !status.equals(previewHint)) {
            previewHint = status;
            if (page == Page.SEARCH) renderSearch();
        }
        String miniTitle = title;
        if (available && !service.playlistId().isEmpty()) {
            PlaylistLibrary.Playlist origin = playlists.find(service.playlistId());
            int number = origin == null ? 0 : origin.numberOf(item.uri);
            String clean = SongTitles.withoutPlaylistPrefix(title);
            miniTitle = number > 0 ? number + " · " + clean : clean;
        }
        changeText(nowTitle, miniTitle);
        changeText(playerTitle, title);
        changeText(nowHint, status.isEmpty() ? subtitle : status);
        changeText(playerSubtitle, status.isEmpty() ? subtitle : status);
        nowHint.setVisibility(nowHint.length() == 0 ? View.GONE : View.VISIBLE);
        playerSubtitle.setVisibility(playerSubtitle.length() == 0 ? View.GONE : View.VISIBLE);

        updatePlayButton(play, playing, ready, 23, ACCENT);
        updatePlayButton(largePlay, playing, ready, 32, Color.WHITE);
        previous.setEnabled(item != null && service.canSkip(false));
        previous.setAlpha(previous.isEnabled() ? 1f : .38f);
        next.setEnabled(item != null && service.canSkip(true));
        next.setAlpha(next.isEnabled() ? 1f : .38f);
        updateLyrics(item, position, duration);

        seek.setEnabled(duration > 0);
        miniProgress.setMax(duration);
        miniProgress.setProgress(position);
        changeText(playerDuration, MusicSources.clock(duration / 1000));
        if (!userSeeking) {
            seek.setMax(duration);
            seek.setProgress(position);
            changeText(playerPosition, MusicSources.clock(position / 1000));
        }
        updateArtwork(item);

        if (item != null && selected != null && preparedAudio != null && duration > 0 && position > 0
            && item.speedKey.equals(key(selected)) && playable != selected) {
            playable = selected;
            previewHint = preparedAudio.media.preview ? "正在播放酷狗试听片段"
                : preparedAudio.file == null ? "酷狗在线试听 · 下载权限由平台单独提供" : "正在试听 · 确认版本后点下载";
            if (page == Page.SEARCH) renderSearch();
        }
    }

    private void updatePlayButton(ImageButton button, boolean playing, boolean ready, int size, int color) {
        String label = playing ? "暂停" : "播放";
        if (!TextUtils.equals(button.getContentDescription(), label)) {
            button.setContentDescription(label);
            button.setImageDrawable(new MusicIcon(playing ? Shape.PAUSE : Shape.PLAY, dp(size), color));
        }
        button.setEnabled(ready);
        button.setAlpha(ready ? 1f : .45f);
    }

    private void changeText(TextView view, String content) {
        if (!TextUtils.equals(view.getText(), content)) view.setText(content);
    }

    private void updateArtwork(PlaybackService.Item item) {
        String uri = item == null ? "" : item.uri;
        if (artworkUri.equals(uri)) return;
        artworkUri = uri;
        miniCover.setScaleType(ImageView.ScaleType.CENTER);
        miniCover.setImageDrawable(new MusicIcon(Shape.NOTE, dp(20), ACCENT));
        playerCover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        playerCover.setImageDrawable(new MusicIcon(Shape.DISC, dp(272), ACCENT));
        if (uri.isEmpty()) return;
        workers.execute(() -> {
            Bitmap artwork = readArtwork(Uri.parse(uri));
            if (artwork == null) return;
            onMain(() -> {
                if (!uri.equals(artworkUri)) return;
                miniCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                miniCover.setImageBitmap(artwork);
                playerCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                playerCover.setImageBitmap(artwork);
            });
        });
    }

    private Bitmap readArtwork(Uri uri) {
        try (MediaMetadataRetriever metadata = new MediaMetadataRetriever()) {
            metadata.setDataSource(this, uri);
            byte[] image = metadata.getEmbeddedPicture();
            if (image == null || image.length > 12 * 1024 * 1024) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(image, 0, image.length, options);
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 640)
                options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            return BitmapFactory.decodeByteArray(image, 0, image.length, options);
        } catch (Exception ignored) { return null; }
    }



    private void toggleHeart() {
        if (service != null && service.current() != null) toggleLike(service.current());
    }

    private void toggleLike(PlaybackService.Item song) {
        toast(listening.toggle(song) ? "已加入我喜欢" : "已取消喜欢");
        refreshPlayer();
    }

    private void playNext(PlaybackService.Item item) {
        if (service == null || service.current() == null || service.current().uri.isEmpty()) {
            playLocal(Collections.singletonList(item), 0);
            return;
        }
        boolean repeat = service.mode() == PlaybackOrder.Mode.REPEAT_ONE;
        if (!service.putNext(item)) { toast("正在播放这首歌"); return; }
        toast(repeat ? "已退出单曲循环，下一首播放「" + item.title + "」" : "下一首播放「" + item.title + "」");
    }

    private void localOptions(PlaybackService.Item item) {
        String liked = listening.liked(item) ? "取消喜欢" : "加入我喜欢";
        new AlertDialog.Builder(this).setTitle(songTitle(item))
            .setItems(new String[]{"下一首播放", liked, "加入歌单", "给歌曲改名", "音频剪辑"}, (d, i) -> {
                if (i == 0) playNext(item);
                else if (i == 1) toggleLike(item);
                else if (i == 2) chooseLocalPlaylist(Collections.singletonList(item), false);
                else if (i == 3) editSongTitle(item);
                else editAudio(item);
            }).show();
    }

    private String songTitle(PlaybackService.Item item) {
        return SongTitles.display(this, item);
    }

    private void refreshSongTitle(PlaybackService.Item item) {
        if (page == Page.LIBRARY) renderLocal();
        else if (page == Page.PLAYLISTS) renderPlaylistPage();
        if (service != null) service.refreshPublishedTitle(item.uri);
        refreshPlayer();
    }

    private void editSongTitle(PlaybackService.Item item) {
        LinearLayout layout = column();
        layout.setPadding(dp(22), dp(8), dp(22), 0);
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(SongTitles.MAX_LENGTH)});
        field.setHint("歌曲显示名");
        field.setContentDescription("歌曲显示名");
        field.setText(songTitle(item));
        layout.addView(field, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("给歌曲改名")
            .setMessage("仅修改 musicdl 中的显示名，不修改手机文件。")
            .setView(layout)
            .setNegativeButton("取消", null)
            .setNeutralButton("恢复原名", (d, which) -> {
                SongTitles.save(this, item, "");
                refreshSongTitle(item);
            })
            .setPositiveButton("保存", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = field.getText().toString();
            if (value.trim().isEmpty()) { field.setError("请输入歌曲显示名"); return; }
            SongTitles.save(this, item, value);
            dialog.dismiss();
            refreshSongTitle(item);
        }));
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        field.requestFocus();
        field.selectAll();
        dialog.show();
    }

    private void showPersonal(boolean likes) {
        List<PlaybackService.Item> songs = listening.songs(likes);
        if (songs.isEmpty()) { toast(likes ? "在播放页点爱心收藏本地歌曲。" : "还没有本地播放记录。"); return; }
        String[] names = new String[songs.size()];
        for (int i = 0; i < names.length; i++) names[i] = songTitle(songs.get(i));
        AlertDialog.Builder menu = new AlertDialog.Builder(this)
            .setTitle((likes ? "我喜欢" : "最近播放") + " · " + names.length)
            .setItems(names, (d, i) -> playLocal(songs, i))
            .setPositiveButton("播放全部", (d, i) -> playLocal(songs, 0))
            .setNegativeButton("关闭", null);
        if (!likes) menu.setNeutralButton("清空记录", (d, i) ->
            new AlertDialog.Builder(this).setTitle("清空最近播放？").setMessage("原音乐和歌单都会保留。")
                .setPositiveButton("清空", (v, x) -> listening.clearHistory()).setNegativeButton("取消", null).show());
        else menu.setNeutralButton("加入歌单", (d, i) -> chooseLocalPlaylist(songs, false));
        AlertDialog dialog = menu.show();
        dialog.getListView().setOnItemLongClickListener((parent, row, index, id) -> {
            dialog.dismiss();
            localOptions(songs.get(index));
            return true;
        });
    }

    private void showQueue() {
        if (service == null) return;
        List<PlaybackService.Item> items = service.queueSnapshot();
        if (items.isEmpty()) { toast("播放本地歌曲或歌单后即可查看队列。"); return; }
        int current = items.indexOf(service.current());
        String[] names = new String[items.size()];
        for (int i = 0; i < names.length; i++)
            names[i] = (i == current ? "▶  " : (i + 1) + "   ") + songTitle(items.get(i));
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("播放队列 · " + items.size() + " 首")
            .setItems(names, (d, i) -> { if (service != null) service.jumpTo(items.get(i)); })
            .setNegativeButton("关闭", null)
            .setNeutralButton("最近播放", (d, i) -> showPersonal(false)).show();
        dialog.getListView().setSelection(Math.max(0, current - 1));
        dialog.getListView().setOnItemLongClickListener((parent, row, index, id) -> {
            PlaybackService.Item item = items.get(index);
            if (service == null || item == service.current()) { toast("正在播放这首歌"); return true; }
            dialog.dismiss();
            new AlertDialog.Builder(this).setTitle(songTitle(item)).setItems(new String[]{"下一首播放", "从队列移除"},
                (d, i) -> {
                    if (service == null) return;
                    if (i == 0) playNext(item); else service.dequeue(item);
                    showQueue();
                }).show();
            return true;
        });
    }

    private int shiftFor(PlaybackService.Item item) {
        return getSharedPreferences("lyric-shift", MODE_PRIVATE).getInt(item.speedKey, 0);
    }

    private void adjustLyrics() {
        if (service == null || service.current() == null) return;
        PlaybackService.Item target = service.current();
        int original = shiftFor(target);
        toggleLyrics(true);
        LinearLayout box = column();
        box.setPadding(dp(20), dp(10), dp(20), 0);
        TextView value = text("", 17, ACCENT, true);
        value.setGravity(Gravity.CENTER);
        box.addView(value);
        SeekBar slider = new SeekBar(this);
        slider.setMax(600);
        Runnable preview = () -> {
            int shift = (slider.getProgress() - 300) * 100;
            value.setText(shift == 0 ? "原始时间" : String.format(Locale.ROOT, "%s %.1f 秒",
                shift > 0 ? "提前" : "延后", Math.abs(shift) / 1000f));
            if (service != null && service.current() == target) lyricShift = shift;
        };
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int i, boolean user) { preview.run(); }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        slider.setProgress(300 + original / 100);
        preview.run();
        box.addView(slider);
        LinearLayout steps = row();
        steps.addView(button("延后 0.2 秒", false, () -> slider.incrementProgressBy(-2)), weighted(1));
        steps.addView(button("重置", false, () -> slider.setProgress(300)), weighted(1));
        steps.addView(button("提前 0.2 秒", false, () -> slider.incrementProgressBy(2)), weighted(1));
        box.addView(steps);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("歌词时间微调").setView(box)
            .setNegativeButton("取消", null).setPositiveButton("保存", (d, i) -> {
                getSharedPreferences("lyric-shift", MODE_PRIVATE).edit()
                    .putInt(target.speedKey, (slider.getProgress() - 300) * 100).apply();
            }).show();
        dialog.setOnDismissListener(d -> {
            if (service != null && service.current() != null) lyricShift = shiftFor(service.current());
        });
    }

    private AlertDialog mixDialog;
    private void showMixer() {
        if (service == null || dead) return;
        mixDialog = new MixPanel(this, service).show();
    }

    private void showMore() {
        android.app.Dialog sheet = new android.app.Dialog(this);
        sheet.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout menu = column();
        menu.setPadding(dp(18), dp(18), dp(18), dp(20));
        menu.setBackground(round(PAPER, 24));
        TextView label = text("更多播放设置", 18, INK, true);
        label.setPadding(dp(8), 0, 0, dp(12));
        menu.addView(label);
        boolean hasItem = service != null && service.current() != null;
        String timer = service == null ? "" : service.sleepLabel();
        addSetting(menu, sheet, "下载管理", downloadLabel(), true, this::showDownloads);
        addSetting(menu, sheet, "麦克风混音", service != null && service.mix.active() ? "已开启" : "微信 / 游戏", service != null, this::showMixer);
        addSetting(menu, sheet, "定时关闭", timer.isEmpty() ? "未开启" : timer, service != null, this::timerDialog);
        addSetting(menu, sheet, "单曲音量", hasItem ? service.volume() + "%" : "未播放", hasItem && service.canPlay(), this::volumeDialog);
        addSetting(menu, sheet, "单曲倍速", hasItem ? String.format(Locale.ROOT, "%.2f×", service.speed()) : "未播放", hasItem, this::speedDialog);
        boolean local = hasItem && !service.current().uri.isEmpty();
        addSetting(menu, sheet, "音频剪辑", "裁剪 / 压低", local, () -> {
            if (service != null) editAudio(service.current());
        });
        addSetting(menu, sheet, "加入歌单", "选择歌单", local, () -> {
            if (service != null && service.current() != null)
                chooseLocalPlaylist(Collections.singletonList(service.current()), false);
        });
        addSetting(menu, sheet, "歌词时间微调", "按单曲保存", hasItem, this::adjustLyrics);
        addSetting(menu, sheet, "自动识曲找歌词", identifyLyrics() ? "已开启" : "设置", true, this::lyricSettings);
        addSetting(menu, sheet, "手动查歌词", "校正歌名", hasItem, this::editLyricMatch);
        addSetting(menu, sheet, "离线听写", voice.ready() ? "SenseVoice" : "按需下载", true, this::voiceSettings);
        addSetting(menu, sheet, "导入歌词", "LRC / TXT", hasItem, this::chooseLyrics);
        Button cancel = button("关闭", false, sheet::dismiss);
        menu.addView(cancel, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroller = new ScrollView(this);
        scroller.addView(menu);
        sheet.setContentView(scroller);
        android.view.Window window = sheet.getWindow();
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setGravity(Gravity.BOTTOM);
        sheet.show();
        window.setLayout(-1, -2);
    }

    private void addSetting(LinearLayout menu, android.app.Dialog sheet, String name, String detail,
                            boolean enabled, Runnable run) {
        LinearLayout entry = row();
        entry.setPadding(dp(8), 0, dp(8), 0);
        entry.setBackground(touchBackground(PAPER, 12));
        entry.addView(text(name, 16, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
        entry.addView(text(detail + "   ›", 14, MUTED, false));
        if (enabled) {
            entry.setFocusable(true);
            entry.setOnClickListener(v -> { sheet.dismiss(); run.run(); });
        } else entry.setAlpha(.4f);
        menu.addView(entry, new LinearLayout.LayoutParams(-1, dp(54)));
    }

    private ClipEditor editor;

    private void editAudio(PlaybackService.Item item) {
        if (editor != null || item == null || !item.uri.startsWith("content://")) {
            toast("请先选择手机里的音乐");
            return;
        }
        previewRequest++;
        int start = 0;
        if (service != null) {
            if (service.current() != null && item.uri.equals(service.current().uri)) start = service.position();
            service.pauseForPreview();
        }
        try {
            editor = new ClipEditor(item);
            editor.open(start);
        } catch (java.io.IOException e) { toast("无法创建剪辑缓存，请检查剩余空间"); }
    }

    private final class ClipEditor {
        final ClipAudio audio = new ClipAudio(getCacheDir());
        final android.app.Dialog sheet = new android.app.Dialog(MainActivity.this);
        final android.media.AudioManager manager = getSystemService(android.media.AudioManager.class);
        final android.media.AudioFocusRequest focus = new android.media.AudioFocusRequest.Builder(
            android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setOnAudioFocusChangeListener(change -> { if (change < 0) pause(); }).build();
        final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        final String title;
        final String uri;
        final LinearLayout panel = column(), controls = column(), edits = column();
        final TextView status = text("正在读取本地音频…", 13, MUTED, false);
        final TextView clock = text("", 18, INK, true);
        final TextView help = text("", 13, MUTED, false);
        final SeekBar seek = new SeekBar(MainActivity.this);
        final Wave wave = new Wave();
        final Button play = button("播放", true, this::toggle);
        final Button mark = button("标起点", false, this::mark);
        final Button head = button("剪掉前奏", false, () -> add(0, this.cursor, false));
        final Button tail = button("剪掉尾奏", false, () -> add(this.cursor, audio.duration, false));
        final Button preview = button("试听效果", false, () -> process(false));
        final Button save = button("保存副本", true, () -> process(true));
        final Button cut = button("剪掉选段", true, () -> finishRange(false));
        final Button lower = button("压低选段", false, () -> finishRange(true));
        final LinearLayout trim = row(), range = row(), bottom = row();
        final android.widget.ProgressBar spinner = new android.widget.ProgressBar(MainActivity.this,
            null, android.R.attr.progressBarStyleHorizontal);
        android.media.MediaPlayer player;
        int cursor, anchor = -1, originalCursor;
        boolean processed, rendered, ready, moving, busy, foreground = true;
        volatile boolean closed;

        ClipEditor(PlaybackService.Item song) throws java.io.IOException {
            title = songTitle(song);
            uri = song.uri;
        }

        private String time(int ms) {
            return String.format(java.util.Locale.ROOT,"%02d:%02d.%d", ms / 60000, ms / 1000 % 60, ms / 100 % 10);
        }

        private void actions(LinearLayout parent, Button... buttons) {
            for (int i = 0; i < buttons.length; i++) {
                LinearLayout.LayoutParams lp = weighted(1);
                lp.leftMargin = i == 0 ? 0 : dp(6);
                buttons[i].setMinHeight(dp(44));
                buttons[i].setPadding(dp(2), dp(3), dp(2), dp(3));
                parent.addView(buttons[i], lp);
            }
            parent.setPadding(0,dp(7),0,0);
        }

        void open(int start) {
            sheet.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            sheet.setCanceledOnTouchOutside(false);
            sheet.setOnCancelListener(d -> close());
            sheet.setOnDismissListener(d -> close());
            sheet.setOnKeyListener((d,key,event) -> {
                if (key != android.view.KeyEvent.KEYCODE_BACK) return false;
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) exit();
                return true;
            });
            panel.setBackground(round(PAPER, 24));
            panel.setPadding(dp(18), dp(14), dp(18), dp(18));
            LinearLayout top = row();
            top.addView(text("音频剪辑", 21, INK, true), weighted(1));
            top.addView(button("关闭", false, this::exit));
            panel.addView(top);
            TextView name = text(title, 15, INK, true);
            limitText(name, 1);
            name.setPadding(0,dp(6),0,dp(3));
            panel.addView(name);
            panel.addView(status);
            spinner.setIndeterminate(true);
            panel.addView(spinner, new LinearLayout.LayoutParams(-1,dp(18)));
            panel.addView(controls);
            controls.addView(clock);
            clock.setGravity(Gravity.CENTER);
            clock.setPadding(0,dp(10),0,dp(5));
            controls.addView(wave, new LinearLayout.LayoutParams(-1, dp(80)));
            seek.setContentDescription("剪辑位置");
            seek.setPadding(dp(8),0,dp(8),0);
            controls.addView(seek, new LinearLayout.LayoutParams(-1,dp(36)));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onStartTrackingTouch(SeekBar s) { moving = true; pause(); }
                public void onStopTrackingTouch(SeekBar s) { moving = false; jump(cursor); }
                public void onProgressChanged(SeekBar s, int value, boolean user) {
                    if (user) { if (moving) position(value); else jump(value); }
                }
            });
            LinearLayout transport = row();
            actions(transport, button("−5 秒", false, () -> jump(cursor-5000)),
                button("−0.1", false, () -> jump(cursor-100)), play,
                button("+0.1", false, () -> jump(cursor+100)), button("+5 秒", false, () -> jump(cursor+5000)));
            controls.addView(transport);
            help.setPadding(0,dp(12),0,dp(2));
            controls.addView(help);
            actions(trim, head, mark, tail);
            controls.addView(trim);
            actions(range, cut, lower, button("取消标记", false, () -> { anchor = -1; refresh(); }));
            controls.addView(range);
            actions(bottom, preview, save);
            controls.addView(bottom);
            controls.addView(edits);
            TextView tip = text("剪掉会移除这一段的所有声音。压低保留节拍和时长，人声和伴奏一起降到 16%。原文件不变。",12,MUTED,false);
            tip.setPadding(0,dp(12),0,0);
            controls.addView(tip);
            ScrollView scroller = new ScrollView(MainActivity.this);
            scroller.addView(panel);
            sheet.setContentView(scroller);
            sheet.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            sheet.getWindow().setGravity(Gravity.BOTTOM);
            sheet.show();
            sheet.getWindow().setLayout(-1,-2);
            waiting("正在读取本地音频…");
            worker.execute(() -> {
                try {
                    audio.load(getApplicationContext(),uri,() -> closed);
                    float[] peaks = audio.waveform(180);
                    post(() -> { wave.peaks = peaks; prepare(false, start, false); });
                } catch (Exception e) { post(() -> failure(e)); }
            });
        }

        void post(Runnable r) { main.post(() -> { if (!closed && !dead) r.run(); }); }
        void waiting(String label) {
            busy = true;
            status.setText(label);
            spinner.setVisibility(View.VISIBLE);
            controls.setVisibility(View.GONE);
        }
        void failure(Exception e) {
            busy = false;
            status.setText(e instanceof java.io.IOException && e.getMessage() != null
                && e.getMessage().matches(".*[一-鿿].*") ? e.getMessage() : "处理失败，请检查文件格式和剩余空间");
            spinner.setVisibility(View.GONE);
            if (ready) controls.setVisibility(View.VISIBLE);
        }
        void prepare(boolean edited, int start, boolean auto) {
            release();
            processed = edited;
            android.media.MediaPlayer p = player = new android.media.MediaPlayer();
            try {
                p.setDataSource((edited ? audio.result : audio.source).getAbsolutePath());
                p.setOnErrorListener((mp,what,extra) -> {
                    if (mp == player) { release(); failure(new java.io.IOException("无法试听这份音频")); }
                    return true;
                });
                p.setOnPreparedListener(mp -> {
                    if (closed || mp != player) return;
                    ready = true;
                    busy = false;
                    spinner.setVisibility(View.GONE);
                    controls.setVisibility(View.VISIBLE);
                    seek.setMax(edited ? audio.timeline(audio.duration) : audio.duration);
                    jump(start);
                    refresh();
                    if (auto && foreground && visible) toggle();
                });
                p.setOnCompletionListener(mp -> {
                    if (mp == player) { pause(); position(seek.getMax()); }
                });
                p.prepareAsync();
            } catch (Exception e) { release(); failure(e); }
        }

        void enabled(Button b, boolean on) { b.setEnabled(on); b.setAlpha(on ? 1f : .45f); }

        void refresh() {
            boolean pending = anchor >= 0;
            boolean changed = !audio.edits.isEmpty();
            status.setText((processed ? "试听剪辑版" : "原曲") + "  ·  " + audio.edits.size() + " 处修改  ·  成品 "
                + time(audio.timeline(audio.duration)) + "  /  " + TransferProgress.size(audio.bytes()));
            trim.setVisibility(processed || pending ? View.GONE : View.VISIBLE);
            range.setVisibility(pending ? View.VISIBLE : View.GONE);
            bottom.setVisibility(pending ? View.GONE : View.VISIBLE);
            preview.setText(processed ? "返回编辑" : "试听效果");
            enabled(preview,changed);
            enabled(save,changed);
            help.setText(processed ? "正在查看剪辑结果，可拖动试听。返回编辑可以继续修改。"
                : pending ? "起点 " + time(anchor) + "  ·  播放或拖到终点，再选处理方式。"
                : "定位到前奏结束或尾奏开始处，点对应按钮。剪中间一段，先点「标起点」。");
            edits.removeAllViews();
            if (!processed) for (int i = audio.edits.size()-1; i >= 0; i--) {
                ClipAudio.Edit e = audio.edits.get(i);
                LinearLayout line = row();
                line.setPadding(0,dp(8),0,0);
                TextView span = text((e.quiet ? "压低  " : "剪掉  ") + time(e.from) + " – " + time(e.to),14,INK,false);
                span.setOnClickListener(v -> jump(e.from));
                span.setMinimumHeight(dp(40));
                span.setGravity(Gravity.CENTER_VERTICAL);
                line.addView(span,weighted(1));
                line.addView(button("撤销",false, () -> {
                    audio.edits.remove(e);
                    rendered = false;
                    refresh();
                }));
                edits.addView(line);
            }
            position(cursor);
        }

        void mark() {
            if (player.isPlaying()) position(player.getCurrentPosition());
            anchor = cursor;
            refresh();
        }
        void finishRange(boolean quiet) {
            if (player.isPlaying()) position(player.getCurrentPosition());
            add(Math.min(anchor,cursor), Math.max(anchor,cursor), quiet);
        }
        void add(int from, int to, boolean quiet) {
            String error = audio.add(from,to,quiet);
            if (!error.isEmpty()) { toast(error); return; }
            pause();
            anchor = -1;
            rendered = false;
            refresh();
        }

        void process(boolean saving) {
            if (busy || !ready || audio.edits.isEmpty()) return;
            pause();
            if (!saving && processed) {
                waiting("返回原曲…");
                prepare(false,originalCursor,false);
                return;
            }
            if (!processed) originalCursor = cursor;
            waiting(saving ? "正在保存 WAV 副本…" : "正在生成试听…");
            int seam = audio.timeline(audio.edits.get(audio.edits.size()-1).from);
            boolean needsRender = !rendered;
            worker.execute(() -> {
                try {
                    if (needsRender) audio.render(() -> closed);
                    if (saving) {
                        PlaybackService.Item saved = audio.export(getApplicationContext(),title,() -> closed);
                        post(() -> {
                            close();
                            if (permitted()) loadLibrary();
                            new AlertDialog.Builder(MainActivity.this).setTitle("剪辑版已保存")
                                .setMessage(saved.title + "\nMusic/musicdl/Clips/")
                                .setPositiveButton("加入歌单",(d,i) -> chooseLocalPlaylist(Collections.singletonList(saved),false))
                                .setNeutralButton("播放副本",(d,i) -> playLocal(Collections.singletonList(saved),0))
                                .setNegativeButton("完成",null).show();
                        });
                    } else post(() -> { rendered = true; prepare(true,Math.max(0,seam-3000),true); });
                } catch (Exception e) { post(() -> failure(e)); }
            });
        }

        void position(int value) {
            cursor = Math.max(0,Math.min(value,seek.getMax()));
            clock.setText(time(cursor) + "   /   " + time(seek.getMax()));
            if (!moving) seek.setProgress(cursor);
            wave.invalidate();
        }
        void jump(int ms) {
            if (!ready || busy) return;
            pause();
            position(ms);
            player.seekTo(cursor, android.media.MediaPlayer.SEEK_CLOSEST);
        }
        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!ready || closed || !player.isPlaying()) return;
                position(player.getCurrentPosition());
                main.postDelayed(this,60);
            }
        };
        void toggle() {
            if (!ready || busy) return;
            if (player.isPlaying()) { pause(); return; }
            if (manager.requestAudioFocus(focus) != android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                toast("暂时无法播放"); return;
            }
            if (cursor >= seek.getMax()) {
                player.seekTo(0);
                position(0);
            }
            player.start();
            play.setText("暂停");
            main.removeCallbacks(tick);
            main.postDelayed(tick,90);
        }
        void pause() {
            main.removeCallbacks(tick);
            if (ready && player.isPlaying()) player.pause();
            manager.abandonAudioFocusRequest(focus);
            play.setText("播放");
        }
        void release() {
            pause();
            ready = false;
            if (player != null) player.release();
            player = null;
        }
        void exit() {
            pause();
            if (audio.edits.isEmpty() && anchor < 0) { close(); return; }
            new AlertDialog.Builder(MainActivity.this).setTitle("放弃这次剪辑？")
                .setMessage("关闭后不保留未保存的修改。原文件不变。")
                .setPositiveButton("放弃剪辑",(d,i) -> close()).setNegativeButton("继续编辑",null).show();
        }
        void close() {
            if (closed) return;
            closed = true;
            release();
            editor = null;
            sheet.dismiss();
            worker.execute(audio::dispose);
            worker.shutdown();
        }

        final class Wave extends View {
            final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            float[] peaks;
            Wave() {
                super(MainActivity.this);
                setBackground(round(Color.WHITE,14));
                setContentDescription("音频波形，点按定位");
                setClickable(true);
            }
            float x(int ms) { return dp(8) + (getWidth()-2*dp(8)) * (ms/(float)seek.getMax()); }
            @Override public boolean onTouchEvent(android.view.MotionEvent e) {
                if (!ready || busy) return false;
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                    jump(Math.round((e.getX()-dp(8)) * seek.getMax() / Math.max(1,getWidth()-2*dp(8))));
                    performClick();
                }
                return true;
            }
            @Override public boolean performClick() { super.performClick(); return true; }
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                if (peaks == null || seek.getMax() <= 0) return;
                if (!processed) {
                    for (ClipAudio.Edit e : audio.edits) {
                        paint.setColor(e.quiet ? 0x45e6a217 : 0x40eb4565);
                        canvas.drawRect(x(e.from),0,x(e.to),getHeight(),paint);
                    }
                    if (anchor >= 0) {
                        paint.setColor(0x366746ce);
                        canvas.drawRect(x(Math.min(anchor,cursor)),0,x(Math.max(anchor,cursor)),getHeight(),paint);
                    }
                }
                int center = getHeight()/2;
                paint.setStrokeWidth(dp(1));
                for (int i=0; i<peaks.length; i++) {
                    int ms = (int)(audio.duration * (i + .5) / peaks.length);
                    float height = peaks[i];
                    if (processed) {
                        for (ClipAudio.Edit e : audio.edits) if (ms >= e.from && ms < e.to) height *= e.quiet ? .16f : 0f;
                        ms = audio.timeline(ms);
                    }
                    int half = Math.max(dp(1),Math.round(height * center * .82f));
                    paint.setColor(ms <= cursor ? ACCENT : 0xffb8b0d7);
                    canvas.drawLine(x(ms),center-half,x(ms),center+half,paint);
                }
                paint.setStrokeWidth(dp(2));
                paint.setColor(INK);
                canvas.drawLine(x(cursor),dp(4),x(cursor),getHeight()-dp(4),paint);
            }
        }
    }

    private void timerDialog() {
        if (service == null) return;
        String timer = service.sleepLabel();
        LinearLayout panel = column();
        panel.setPadding(dp(20), dp(10), dp(20), dp(4));
        android.widget.Switch finish = new android.widget.Switch(this);
        finish.setText("到点后播完当前歌曲");
        finish.setTextSize(16);
        finish.setTextColor(INK);
        finish.setMinHeight(dp(48));
        finish.setSwitchPadding(dp(12));
        finish.setChecked(service.finishTrackOnTimeout());
        panel.addView(finish, new LinearLayout.LayoutParams(-1, -2));
        TextView hint = text("", 13, MUTED, false);
        hint.setPadding(0, 0, 0, dp(16));
        panel.addView(hint);
        Runnable explain = () -> hint.setText(finish.isChecked()
            ? "倒计时结束后，听完正在播放的这首再停。" : "倒计时结束时立即暂停。");
        explain.run();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(timer.isEmpty() ? "定时关闭" : "定时关闭 · " + timer)
            .setView(scroll).setNegativeButton("返回", null)
            .setNeutralButton(timer.isEmpty() ? null : "取消定时", (d, which) -> setTimer(0)).create();
        finish.setOnCheckedChangeListener((v, enabled) -> {
            explain.run();
            if (service == null) return;
            boolean active = !service.sleepLabel().isEmpty();
            service.setFinishTrackOnTimeout(enabled);
            refreshPlayer();
            if (active && service.sleepLabel().isEmpty()) dialog.dismiss();
        });
        int[] choices = {15, 30, 45, 60, 90, 0};
        for (int r = 0; r < 2; r++) {
            LinearLayout line = row();
            for (int c = 0; c < 3; c++) {
                int minutes = choices[3 * r + c];
                Button choice = button(minutes == 0 ? "自定义" : minutes + " 分钟", false, () -> {
                    dialog.dismiss();
                    if (minutes == 0) customTimer(); else setTimer(minutes);
                });
                choice.setPadding(0, dp(8), 0, dp(8));
                choice.setTextSize(14);
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
                layout.setMargins(dp(3), dp(3), dp(3), dp(3));
                line.addView(choice, layout);
            }
            panel.addView(line);
        }
        dialog.show();
    }

    private void customTimer() {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        field.setHint("1 到 1440 分钟");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("定时多少分钟？")
            .setView(field).setPositiveButton("开始定时", null).setNegativeButton("取消", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int minutes = 0;
            try { minutes = Integer.parseInt(field.getText().toString()); } catch (NumberFormatException ignored) {}
            if (minutes < 1 || minutes > 1440) { field.setError("请输入 1 到 1440 之间的分钟数"); return; }
            dialog.dismiss();
            setTimer(minutes);
        });
    }

    private void setTimer(int minutes) {
        if (service == null) return;
        service.sleep(minutes);
        refreshPlayer();
        toast(minutes == 0 ? "已取消定时" : minutes + (service.finishTrackOnTimeout()
            ? " 分钟后，播完当时的歌曲再停" : " 分钟后立即暂停"));
    }

    private boolean onlineLyrics() {
        return getSharedPreferences("playback", MODE_PRIVATE).getBoolean("online-lyrics", false);
    }

    private boolean identifyLyrics() {
        return onlineLyrics() && getSharedPreferences("playback", MODE_PRIVATE).getBoolean("lyric-fingerprint", false);
    }

    private void lyricSettings() {
        String[] levels = {"仅本地歌词和缓存", "按歌名和歌手查询", "自动匹配，找不到时识别音频"};
        LinearLayout layout = column();
        layout.setPadding(dp(22), dp(8), dp(22), dp(8));
        TextView notice = text("打开歌词页时，联网查询会把歌名和歌手发给 LRCLIB。选择自动匹配后，匹配失败时会从本地歌曲提取约 9 秒的音频指纹，发给 Shazam 识别。原音频留在手机。", 13, MUTED, false);
        layout.addView(notice);
        android.widget.RadioGroup group = new android.widget.RadioGroup(this);
        for (int i = 0; i < levels.length; i++) {
            android.widget.RadioButton choice = new android.widget.RadioButton(this);
            choice.setId(100 + i);
            choice.setText(levels[i]);
            choice.setTextSize(15);
            choice.setMinHeight(dp(48));
            group.addView(choice);
        }
        group.check(identifyLyrics() ? 102 : onlineLyrics() ? 101 : 100);
        layout.addView(group);
        new AlertDialog.Builder(this).setTitle("自动识曲找歌词").setView(layout)
            .setPositiveButton("保存", (d, i) -> {
                int level = group.getCheckedRadioButtonId() - 100;
                getSharedPreferences("playback", MODE_PRIVATE).edit()
                    .putBoolean("online-lyrics", level > 0).putBoolean("lyric-fingerprint", level == 2).apply();
                lyricKey = null;
                lyricRequest++;
                refreshPlayer();
            }).setNegativeButton("取消", null).show();
    }

    private void editLyricMatch() {
        PlaybackService.Item song = service == null ? null : service.current();
        if (song == null) return;
        LinearLayout form = column();
        form.setPadding(dp(20), dp(10), dp(20), 0);
        EditText name = new EditText(this), artist = new EditText(this);
        name.setHint("歌名");
        artist.setHint("歌手（可选）");
        name.setSingleLine();
        artist.setSingleLine();
        String[] parts = song.title.split(" - ", 2);
        name.setText(parts[parts.length - 1]);
        if (parts.length == 2) artist.setText(parts[0]);
        name.setSelectAllOnFocus(true);
        form.addView(name);
        form.addView(artist);
        form.addView(text("仅本次向 LRCLIB 发送上面的内容，按时长筛选版本。保留原文件和导入的歌词。", 13, MUTED, false));
        new AlertDialog.Builder(this).setTitle("手动查歌词").setView(form)
            .setNegativeButton("取消", null).setPositiveButton("查询", (d, i) -> {
                if (service == null || service.current() != song) { toast("歌曲已切换"); return; }
                String title = name.getText().toString().trim(), singer = artist.getText().toString().trim();
                if (title.isEmpty() || title.length() > 160 || singer.length() > 160) {
                    toast("请填写歌名，每项限 160 字"); return;
                }
                int seconds = service.duration() / 1000;
                int request = ++lyricRequest;
                lyricKey = song.speedKey;
                lyricShift = shiftFor(song);
                showingDraft = false;
                lyricPane.notice("正在查找歌词…", "", null);
                toggleLyrics(true);
                workers.execute(() -> {
                    try {
                        Lyrics match = Lyrics.lookup(this, song, title, singer, seconds);
                        onMain(() -> {
                            if (request != lyricRequest) return;
                            if (match != null) lyricPane.display(match);
                            else lyricPane.notice("没有找到歌名和时长相符的版本", "修改查询", this::editLyricMatch);
                        });
                    } catch (Exception error) {
                        onMain(() -> {
                            if (request == lyricRequest)
                                lyricPane.notice("在线查询暂时不可用", "重新查询", this::editLyricMatch);
                        });
                    }
                });
            }).show();
    }

    private void voiceSettings() {
        if (voiceBusy) { toast("已有听写任务在进行"); return; }
        PlaybackService.Item song = service == null ? null : service.current();
        boolean local = song != null && song.uri.startsWith("content://");
        boolean ready = voice.ready();
        AlertDialog.Builder menu = new AlertDialog.Builder(this).setTitle("SenseVoice Small")
            .setMessage((ready ? "模型已就绪，可离线听写。" : "首次需下载约 239 MB 模型，建议使用 Wi-Fi。中断后可以续传。")
                + "\n\n只处理你选择的本地音频。结果是按片段计时的草稿，伴奏和混音可能造成误识别。仅用于你有权处理的音频。"
                + (local ? "\n\n当前歌曲 · " + song.title : "\n\n先播放本地歌曲，再开始听写。"))
            .setNegativeButton("返回", null);
        if (local && Lyrics.hasDraft(this, song)) {
            if (!showingDraft || !song.speedKey.equals(lyricKey)) {
                menu.setNegativeButton("查看草稿", (d, i) -> {
                    if (service == null || service.current() != song) { toast("歌曲已切换"); return; }
                    try {
                        Lyrics saved = Lyrics.readDraft(this, song);
                        ++lyricRequest;
                        lyricKey = song.speedKey;
                        lyricShift = shiftFor(song);
                        showingDraft = true;
                        lyricPane.display(saved);
                        toggleLyrics(true);
                    } catch (java.io.IOException e) { toast("草稿无法读取"); }
                });
            }
            menu.setPositiveButton("移除草稿", (d, i) -> {
                new AlertDialog.Builder(this).setTitle("移除这首歌的听写草稿？")
                    .setNegativeButton("取消", null).setPositiveButton("移除", (v, k) -> {
                        if (Lyrics.discardDraft(this, song)) { lyricKey = null; lyricRequest++; refreshPlayer(); }
                        else toast("草稿移除失败");
                    }).show();
            });
        } else if (local || !ready) {
            menu.setPositiveButton(ready ? "开始听写" : local ? "下载并听写" : "下载模型",
                (d, i) -> startVoice(local ? song : null));
        }
        if (ready) menu.setNeutralButton("删除模型", (d, i) -> new AlertDialog.Builder(this)
            .setTitle("移除离线模型？").setMessage("已有听写草稿会保留。")
            .setPositiveButton("删除", (v, k) -> toast(voice.clear() ? "离线模型已删除" : "未能完全删除"))
            .setNegativeButton("取消", null).show());
        menu.show();
    }

    private void startVoice(PlaybackService.Item item) {
        if (voiceBusy) return;
        voiceBusy = true;
        stopVoice = false;
        int duration = service == null ? 0 : service.duration();
        TransferProgress transfer = new TransferProgress();
        DownloadView view = new DownloadView(transfer, false);
        view.setPadding(dp(24), dp(8), dp(24), dp(8));
        voiceDialog = new AlertDialog.Builder(this).setTitle("离线听写").setView(view)
            .setMessage("正在准备…").setCancelable(false).setNegativeButton("取消", null).show();
        voiceDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            stopVoice = true;
            view.setVisibility(View.GONE);
            voiceDialog.setMessage("正在停止…");
            v.setEnabled(false);
        });
        Consumer<String> progress = value -> onMain(() -> {
            if (voiceDialog != null && !stopVoice) {
                voiceDialog.setMessage(value);
                view.refresh();
            }
        });
        workers.execute(() -> {
            try {
                if (!voice.ready()) voice.install(() -> stopVoice, progress, transfer);
                Lyrics draft = item == null ? null : voice.run(this, item, duration, () -> stopVoice, progress);
                onMain(() -> {
                    if (draft == null) { toast("离线模型已就绪"); return; }
                    if (service == null || service.current() == null || !service.current().speedKey.equals(item.speedKey)) {
                        toast("已保存「" + item.title + "」的听写草稿");
                        return;
                    }
                    ++lyricRequest;
                    lyricKey = item.speedKey;
                    lyricShift = shiftFor(item);
                    showingDraft = true;
                    lyricPane.display(draft);
                    toggleLyrics(true);
                    toast("已生成分段听写草稿，原歌词仍保留");
                });
            } catch (Exception | LinkageError | OutOfMemoryError error) {
                String reason = stopVoice ? "已停止" : error instanceof java.io.IOException
                    ? message((Exception)error) : "无法启动听写，请检查剩余内存和模型文件。";
                onMain(() -> toast(reason));
            } finally {
                onMain(() -> {
                    voiceBusy = false;
                    if (voiceDialog != null) voiceDialog.dismiss();
                    voiceDialog = null;
                });
            }
        });
    }

    private void chooseLyrics() {
        if (service == null || service.current() == null) { toast("请先选择歌曲。"); return; }
        importingFor = service.current();
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE), IMPORT_LYRICS);
        } catch (RuntimeException e) { toast("无法打开文件选择器。"); }
    }

    private void importLyrics(Uri uri, PlaybackService.Item target) {
        if (target == null || uri == null || !"content".equals(uri.getScheme())) return;
        workers.execute(() -> {
            try {
                Lyrics lyrics = Lyrics.importFile(this, target, uri);
                onMain(() -> {
                    toast("已保存「" + target.title + "」的歌词");
                    if (service == null || service.current() == null || !target.speedKey.equals(service.current().speedKey)) return;
                    lyricRequest++;
                    lyricKey = target.speedKey;
                    lyricShift = shiftFor(target);
                    showingDraft = false;
                    lyricPane.display(lyrics);
                    toggleLyrics(true);
                });
            } catch (Exception e) { onMain(() -> toast("导入失败，请选择有效的 LRC 或 TXT 歌词文件。")); }
        });
    }

    private void toggleLyrics(boolean visible) {
        showLyrics = visible;
        lyricPane.setVisibility(visible ? View.VISIBLE : View.GONE);
        playerCover.setVisibility(visible ? View.GONE : View.VISIBLE);
        lyricSwitch.setText(visible ? "封面" : "歌词");
        if (playerScreen != null) refreshPlayer();
    }

    private void updateLyrics(PlaybackService.Item item, int position, int duration) {
        if (item == null || !item.speedKey.equals(lyricKey)) {
            if (lyricKey != null && !lyricKey.isEmpty()) { lyricRequest++; lyricKey = null; showingDraft = false; }
        }
        if (!playerExpanded || !showLyrics || !visible) return;
        if (item == null) {
            if (!"".equals(lyricKey)) {
                lyricKey = "";
                lyricRequest++;
                lyricPane.notice("播放歌曲后查看歌词", "", null);
            }
            return;
        }
        if (!item.speedKey.equals(lyricKey)) {
            if (duration <= 0 && service != null && !service.canPlay()) {
                lyricPane.notice("等待音频准备好…", "", null);
                return;
            }
            lyricKey = item.speedKey;
            lyricShift = shiftFor(item);
            showingDraft = false;
            int request = ++lyricRequest;
            boolean online = onlineLyrics();
            boolean local = item.uri.startsWith("content://");
            boolean identify = local && identifyLyrics();
            lyricPane.notice("正在查找歌词…", "", null);
            workers.execute(() -> {
                Lyrics found = null;
                boolean failed = false;
                try { found = Lyrics.load(this, item, duration / 1000, online); }
                catch (Exception error) { failed = true; }
                if (request != lyricRequest) return;
                if (found == null && identify) {
                    onMain(() -> {
                        if (request == lyricRequest) lyricPane.notice("正在识别本地音频…", "", null);
                    });
                    try { found = Lyrics.byAudio(this, item, duration / 1000, () -> request != lyricRequest); }
                    catch (Exception error) { failed = true; }
                }
                Lyrics lyrics = found;
                boolean error = failed;
                onMain(() -> {
                    if (request != lyricRequest) return;
                    if (lyrics != null) {
                        showingDraft = lyrics.draft;
                        lyricPane.display(lyrics);
                    } else if (!online || (local && !identify)) {
                        lyricPane.notice((online ? "歌名未匹配到歌词" : "还没有本地歌词") + "\n也可以从右下角「···」离线听写或导入",
                            "设置自动识曲", this::lyricSettings);
                    } else if (local) {
                        lyricPane.notice(error ? "在线匹配暂时不可用" : "没找到这个版本的歌词",
                            "试试离线听写", this::voiceSettings);
                    } else lyricPane.notice("暂时没有匹配歌词，下载后可识别音频", "重新查找",
                        () -> { lyricKey = null; refreshPlayer(); });
                });
            });
        }
        if (showingDraft) changeText(playerSubtitle, "AI 听写草稿 · 分段时间仅供参考");
        lyricPane.progress(Math.max(0, position + lyricShift));
    }

    private void volumeDialog() { trackAdjustment(true); }
    private void speedDialog() { trackAdjustment(false); }

    private static String adjustmentLabel(boolean volume, int ticks) {
        return volume ? ticks + "%" : String.format(Locale.ROOT, "%.2f×", ticks / 100f);
    }

    private void trackAdjustment(boolean volume) {
        if (service == null || service.current() == null || (volume && !service.canPlay())) return;
        PlaybackService.Item song = service.current();
        String heading = volume ? "单曲音量" : "单曲倍速";
        LinearLayout controls = column();
        controls.setPadding(dp(22), dp(6), dp(22), dp(6));
        TextView title = text(songTitle(song), 14, MUTED, false);
        limitText(title, 2);
        controls.addView(title);
        SeekBar bar = new SeekBar(this);
        bar.setContentDescription(heading);
        bar.setMin(volume ? 0 : PlaybackService.MIN_SPEED);
        bar.setMax(volume ? (service.canBoost() ? PlaybackService.MAX_VOLUME : 100) : PlaybackService.MAX_SPEED);
        bar.setKeyProgressIncrement(1);
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setThumbTintList(ColorStateList.valueOf(ACCENT));
        bar.setProgress(volume ? service.volume() : Math.round(service.speed() * 100));
        TextView value = text("", 28, ACCENT, true);
        value.setGravity(Gravity.CENTER);
        controls.addView(value);
        controls.addView(bar);
        LinearLayout range = row();
        range.setPadding(dp(10), 0, dp(10), dp(12));
        range.addView(text(adjustmentLabel(volume, bar.getMin()), 12, MUTED, false), weighted(1));
        TextView upper = text("", 12, MUTED, false);
        upper.setGravity(Gravity.END);
        range.addView(upper, weighted(1));
        controls.addView(range);
        LinearLayout steps = row();
        Button less = button(volume ? "−1%" : "−0.01×", false, () -> bar.incrementProgressBy(-1));
        Button reset = button(volume ? "原音量" : "恢复 1×", false, () -> bar.setProgress(100));
        Button more = button(volume ? "+1%" : "+0.01×", false, () -> bar.incrementProgressBy(1));
        for (Button b : new Button[]{less, reset, more}) {
            b.setMinimumHeight(dp(46));
            b.setMinHeight(dp(46));
            b.setPadding(dp(3), 0, dp(3), 0);
            b.setSingleLine();
            b.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            steps.addView(b, weighted(1));
        }
        controls.addView(steps);
        TextView note = hint();
        controls.addView(note);
        Runnable refresh = () -> {
            int n = bar.getProgress();
            value.setText(adjustmentLabel(volume, n));
            upper.setText(adjustmentLabel(volume, bar.getMax()));
            less.setEnabled(n > bar.getMin());
            more.setEnabled(n < bar.getMax());
            less.setAlpha(less.isEnabled() ? 1f : .4f);
            more.setAlpha(more.isEnabled() ? 1f : .4f);
            note.setText(volume ? (bar.getMax() == 100 ? "当前设备不支持增强。音量只对这首歌生效。"
                : "仅调整这首歌。超过 100% 可能失真，建议逐步调高。")
                : "拖动滑杆粗调，点两侧按钮微调。保存后只对这首歌生效。");
        };
        refresh.run();
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            private int accepted = bar.getProgress();
            private void preview() {
                if (service == null || service.current() != song) return;
                int n = bar.getProgress();
                if (volume) {
                    if (service.canPlay() && !service.applyVolume(n) && n > 100) {
                        bar.setMax(100);
                        bar.setKeyProgressIncrement(1);
                        bar.setProgress(100);
                        refresh.run();
                    }
                } else if (service.previewSpeed(n)) {
                    accepted = n;
                } else {
                    bar.setProgress(accepted);
                    note.setText("设备不支持这个倍速，已恢复到上一个可用值。");
                }
            }
            public void onProgressChanged(SeekBar v, int n, boolean user) {
                refresh.run();
                if (volume || !dragging) preview();
            }
            public void onStartTrackingTouch(SeekBar v) { dragging = true; }
            public void onStopTrackingTouch(SeekBar v) {
                dragging = false;
                if (!volume) preview();
            }
        });
        ScrollView scroller = new ScrollView(this);
        scroller.addView(controls);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(heading).setView(scroller)
            .setNegativeButton("取消", null).setPositiveButton(volume ? "保存音量" : "保存倍速", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int n = bar.getProgress();
            if (volume) {
                getSharedPreferences("track-volume", MODE_PRIVATE).edit().putInt(song.speedKey, n).apply();
            } else if (service != null && service.current() != null && service.current().speedKey.equals(song.speedKey)) {
                if (!service.saveSpeed(n)) {
                    note.setText("设备不支持这个倍速，请调近 1.00× 再保存。");
                    return;
                }
            } else {
                getSharedPreferences("track-speeds", MODE_PRIVATE).edit().putFloat(song.speedKey, n / 100f).apply();
            }
            toast("已保存" + heading + " " + adjustmentLabel(volume, n));
            dialog.dismiss();
        });
        dialog.setOnDismissListener(d -> {
            if (service == null || service.current() == null || !service.current().speedKey.equals(song.speedKey)) return;
            if (volume) service.applyVolume(service.volume());
            else service.previewSpeed(Math.round(service.speed() * 100));
            refreshPlayer();
        });
    }

    private void openPage(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (RuntimeException error) { toast("没有找到可打开网页的浏览器。"); }
    }

    private TextView hint() {
        TextView value = text("", 13, MUTED, false);
        value.setPadding(0, dp(11), 0, dp(9));
        return value;
    }

    private TextView pageTitle(String label) {
        TextView title = text(label, 32, INK, true);
        limitText(title, 2);
        title.setPadding(0, dp(6), 0, dp(12));
        return title;
    }

    private ProgressBar downloadBar() {
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(
            new android.graphics.drawable.Drawable[]{round(TINT, 5),
                new android.graphics.drawable.ScaleDrawable(round(ACCENT, 5), Gravity.START, 1f, -1f)});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        bar.setProgressDrawable(layers);
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(TINT));
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        return bar;
    }

    private final class DownloadView extends LinearLayout implements Runnable {
        private final ProgressBar bar = downloadBar();
        private final TextView caption = text("", 12, ACCENT, false);
        private final TransferProgress transfer;
        private final boolean showStage;
        private TransferProgress.State displayed;

        DownloadView(TransferProgress transfer, boolean showStage) {
            super(MainActivity.this);
            this.transfer = transfer;
            this.showStage = showStage;
            setOrientation(VERTICAL);
            setPadding(0, dp(4), 0, dp(4));
            addView(bar, new LinearLayout.LayoutParams(-1, dp(8)));
            addView(caption, new LinearLayout.LayoutParams(-1, -2));
            refresh();
        }
        void refresh() {
            TransferProgress.State next = transfer.read();
            if (displayed == next) return;
            boolean animate = displayed != null && displayed.percent >= 0 && next.percent > displayed.percent;
            displayed = next;
            bar.setVisibility(next.label.equals("排队中…") ? GONE : VISIBLE);
            bar.setIndeterminate(next.percent < 0);
            if (next.percent >= 0) bar.setProgress(next.percent, animate);
            bar.setContentDescription(next.label);
            caption.setVisibility(showStage || next.percent >= 0 ? VISIBLE : GONE);
            caption.setTextColor(next.waiting ? 0xff975017 : ACCENT);
            caption.setText(next.label);
        }
        @Override public void run() {
            if (!isAttachedToWindow() || getVisibility() != VISIBLE) return;
            refresh();
            postDelayed(this, 200);
        }
        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            run();
        }
        @Override protected void onDetachedFromWindow() {
            removeCallbacks(this);
            super.onDetachedFromWindow();
        }
    }

    private LinearLayout trackText(String title, String subtitle) {
        LinearLayout view = column();
        view.setPadding(dp(10), dp(9), dp(5), dp(9));
        TextView name = text(title, 15, INK, true);
        limitText(name, 2);
        view.addView(name);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView details = text(subtitle, 12, MUTED, false);
            details.setPadding(0, dp(2), 0, 0);
            limitText(details, 1);
            view.addView(details);
        }
        return view;
    }

    private void addResultRow(LinearLayout entry) {
        entry.setMinimumHeight(dp(60));
        results.addView(entry, new LinearLayout.LayoutParams(-1, -2));
        results.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private View divider() {
        View divider = new View(this);
        divider.setBackgroundColor(RULE);
        return divider;
    }

    private void limitText(TextView view, int lines) {
        view.setMaxLines(lines);
        view.setEllipsize(TextUtils.TruncateAt.END);
    }

    private Button tab(String label, Runnable click) {
        Button tab = button(label, false, click);
        tab.setTextSize(12);
        tab.setCompoundDrawablePadding(dp(3));
        tab.setPadding(0, dp(4), 0, dp(4));
        tab.setGravity(Gravity.CENTER);
        return tab;
    }

    private void styleTab(Button tab, Shape shape, boolean selected) {
        int color = selected ? ACCENT : MUTED;
        MusicIcon icon = new MusicIcon(shape, dp(21), color);
        icon.setBounds(0, 0, icon.getIntrinsicWidth(), icon.getIntrinsicHeight());
        tab.setSelected(selected);
        tab.setCompoundDrawables(null, icon, null, null);
        tab.setTextColor(color);
        tab.setBackground(touchBackground(selected ? TINT : Color.TRANSPARENT, 12));
    }

    private ImageButton iconButton(Shape shape, String label, int size, int color, Runnable click) {
        ImageButton button = new ImageButton(this);
        button.setBackground(touchBackground(Color.TRANSPARENT, 12));
        button.setPadding(0, 0, 0, 0);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setImageDrawable(new MusicIcon(shape, dp(size), color));
        button.setContentDescription(label);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    private ImageView glyph(Shape shape, int size, int color) {
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER);
        image.setImageDrawable(new MusicIcon(shape, dp(size), color));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private ImageView badge(Shape shape, int size, int fill, int color) {
        ImageView view = glyph(shape, size > 100 ? size : Math.min(21, size - 9), color);
        if (size > 100) view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setBackground(round(fill, size > 100 ? 22 : 9));
        view.setClipToOutline(true);
        return view;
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
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setOnClickListener(view -> listener.run());
        style(button, active);
        return button;
    }

    private void style(Button button, boolean selected) {
        button.setBackground(touchBackground(selected ? ACCENT : PALE, 11));
        button.setTextColor(selected ? Color.WHITE : INK);
    }

    private RippleDrawable touchBackground(int color, int radius) {
        int ripple = color == ACCENT ? 0x32ffffff : (ACCENT & 0x00ffffff) | 0x1f000000;
        return new RippleDrawable(ColorStateList.valueOf(ripple), round(color, radius), round(Color.WHITE, radius));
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
    private String key(MusicSources.Track track) { return track.key(); }
    private String audioPermission() { return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE; }
    private boolean permitted() { return checkSelfPermission(audioPermission()) == PackageManager.PERMISSION_GRANTED; }
    private void askPermission() { requestPermissions(new String[]{audioPermission()}, PERMISSION); }
    @Override public void onRequestPermissionsResult(int code, String[] names, int[] result) {
        super.onRequestPermissionsResult(code, names, result);
        if (code == PERMISSION && hasLibraryView()) show(page);
        if (code == RECOGNIZE_PERMISSION) {
            if (result.length > 0 && result[0] == PackageManager.PERMISSION_GRANTED) requestRecognition();
            else toast("听歌识曲需要系统录音权限。");
        }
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
        if (recognitionDialog != null) {
            recognitionDialog.dismiss();
            cancelRecognition();
        }
        if (editor != null) editor.close();
        if (mixDialog != null) mixDialog.dismiss();
        if (downloads != null) downloads.sheet.dismiss();
        stopVoice = true;
        lyricRequest++;
        if (voiceDialog != null) voiceDialog.dismiss();
        previewRequest++;
        if (preparedAudio != null) { preparedAudio.release(); preparedAudio = null; }
        if (bound) unbindService(connection);
        searchWorkers.shutdownNow();
        workers.shutdown();
        super.onDestroy();
    }
}








