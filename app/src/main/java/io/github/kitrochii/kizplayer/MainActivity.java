package io.github.kitrochii.kizplayer;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.viewpager.widget.*;
import com.google.common.util.concurrent.ListenableFuture;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity implements Player.Listener {
    private int BG, PANEL, INK, ACCENT, TEXT, DIM, SELECTED;
    private Palette palette;
    private boolean hidden;
    private LinearLayout lyricsPanel;
    private View lyricsGap;
    private TextView lyricsToggle, studioToggle;
    private OnlinePanel online;
    private static final int AUDIO = 1, LRC = 2;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService lyricIO = Executors.newFixedThreadPool(2);
    private Future<?> lyricTask;
    private int lyricGeneration;
    private boolean findingLyrics;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private ListenableFuture<MediaController> pending;
    private MediaController player;
    private boolean ru, favorites, dragging, resumed;
    private int style, mode, generation;
    private String current = "", lyricTarget;
    private long duration = -1;
    private Lyrics lyrics = new Lyrics("", 0);
    private ViewPager pager;
    private final TextView[] tabs = new TextView[3], lines = new TextView[3];
    private ImageView image;
    private SeekBar progress;
    private TextView title, provider, elapsed, length, play, shuffle, repeat, source, styleLabel, modeLabel, filter;
    private EditText search;
    private ListView queue;
    private final ArrayList<Integer> indices = new ArrayList<>();
    private Bars bars;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Extractor.attach(this);
        prefs = getSharedPreferences("player", MODE_PRIVATE);
        hidden = prefs.getBoolean("hideLyrics", false);
        palette = Palette.ALL[prefs.getInt("palette", 0)];
        BG = palette.bg(); PANEL = palette.panel(); INK = palette.ink(); ACCENT = palette.accent();
        TEXT = palette.text(); DIM = palette.dim(); SELECTED = palette.selected();
        if (Color.luminance(BG) > .5) getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        ru = prefs.getBoolean("ru", Locale.getDefault().getLanguage().equals("ru"));
        style = prefs.getInt("style", 0);
        mode = prefs.getInt("mode", 0);
        if (state != null) lyricTarget = state.getString("target");
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        build(state == null ? 0 : state.getInt("page"));
        online = new OnlinePanel(this, palette, ru, this::enqueue);
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        pending = new MediaController.Builder(this, token).buildAsync();
        pending.addListener(() -> {
            if (isDestroyed()) return;
            try {
                player = pending.get();
                player.addListener(this);
                refresh();
            } catch (Exception e) { error(); }
        }, main::post);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("target", lyricTarget);
        out.putInt("page", pager.getCurrentItem());
        super.onSaveInstanceState(out);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        tick.run();
    }

    @Override protected void onPause() {
        resumed = Signal.visible = false;
        main.removeCallbacks(tick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (player != null) player.removeListener(this);
        MediaController.releaseFuture(pending);
        online.close();
        lyricGeneration++;
        lyricIO.shutdownNow();
        io.shutdownNow();
        super.onDestroy();
    }

    private String tr(String rus, String eng) { return ru ? rus : eng; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private GradientDrawable box(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    private LinearLayout layout(boolean row) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        return l;
    }
    private <T extends View> T add(LinearLayout parent, T view, int size) {
        boolean row = parent.getOrientation() == LinearLayout.HORIZONTAL;
        int span = size > 0 ? dp(size) : size;
        parent.addView(view, new LinearLayout.LayoutParams(row ? span : -1, row ? -1 : span, size == 0 ? 1 : 0));
        return view;
    }
    private TextView text(String value, int sp, int color) {
        TextView t = new TextView(this);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setText(value);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
    private TextView action(String value, Runnable task) {
        TextView t = text(value, 15, ACCENT);
        t.setOnClickListener(v -> task.run());
        return t;
    }
    private void build(int page) {
        LinearLayout root = layout(false);
        root.setBackgroundColor(BG);
        root.setPadding(dp(12), dp(6), dp(12), dp(10));
        LinearLayout head = add(root, layout(true), 48);
        TextView brand = add(head, text("KiZplayer", 18, TEXT), 94);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        SpannableString logo = new SpannableString("KiZplayer");
        logo.setSpan(new android.text.style.ForegroundColorSpan(ACCENT), 0, 3, 0);
        brand.setText(logo);
        LinearLayout menu = add(head, layout(true), 0);
        menu.setBackground(box(PANEL, 24));
        menu.setPadding(dp(3), dp(4), dp(3), dp(4));
        String[] names = {tr("Обложка","Cover"), tr("Плеер","Player"), tr("Студия","Studio")};
        for (int i = 0; i < 3; i++) {
            int index = i;
            tabs[i] = add(menu, action(names[i], () -> pager.setCurrentItem(index)), 0);
            tabs[i].setTextSize(13);
        }
        add(root, new View(this), 10);
        pager = add(root, new ViewPager(this), 0);
        View[] pages = {cover(), library(), studio()};
        pager.setOffscreenPageLimit(2);
        pager.setAdapter(new PagerAdapter() {
            public int getCount() { return pages.length; }
            public boolean isViewFromObject(View v, Object o) { return v == o; }
            public Object instantiateItem(ViewGroup parent, int i) {
                parent.addView(pages[i]);
                return pages[i];
            }
            public void destroyItem(ViewGroup parent, int i, Object o) { parent.removeView((View)o); }
        });
        pager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override public void onPageSelected(int i) { select(i); }
        });
        pager.setCurrentItem(page, false);
        select(page);
        setContentView(root);
    }
    private void select(int page) {
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setBackground(box(i == page ? SELECTED : PANEL, 22));
            tabs[i].setTextColor(i == page ? TEXT : DIM);
            tabs[i].setSelected(i == page);
        }
        if (page != 1) {
            search.clearFocus();
            getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(search.getWindowToken(), 0);
        }
    }

    private LinearLayout frame() {
        LinearLayout frame = layout(false);
        GradientDrawable border = box(INK, 7);
        border.setStroke(dp(1), SELECTED);
        frame.setBackground(border);
        frame.setPadding(dp(6), dp(3), dp(6), dp(3));
        return frame;
    }
    private View cover() {
        Configuration config = getResources().getConfiguration();
        boolean wide = config.screenWidthDp > config.screenHeightDp;
        boolean shortScreen = config.screenHeightDp < 540;
        LinearLayout page = layout(wide);
        LinearLayout art = add(page, frame(), 0);
        LinearLayout caption = add(art, layout(true), 36);
        add(caption, new View(this), 80);
        add(caption, text("COVER", 12, ACCENT), 0).setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        lyricsToggle = add(caption, action("", this::toggleLyrics), 80);
        image = add(art, new ImageView(this), 0);
        image.setContentDescription(tr("Сменить стиль","Change style"));
        image.setOnClickListener(v -> cycleArt());
        add(page, new View(this), 8);
        LinearLayout right = wide ? add(page, layout(false), 0) : page;
        LinearLayout lrc = lyricsPanel = add(right, frame(), wide ? 0 : shortScreen ? 96 : 138);
        TextView open = add(lrc, action("LYRICS   + LRC", () -> pick(LRC)), shortScreen ? 26 : 36);
        open.setOnLongClickListener(v -> {
            String key = "lyrics:"+current;
            if (!prefs.contains(key)) {
                loadLyrics(true);
                if (player != null) updateTime();
                return true;
            }
            new AlertDialog.Builder(this).setTitle(tr("Отвязать текст от трека?","Detach lyrics from track?"))
                    .setPositiveButton(android.R.string.ok, (d,w) -> {
                        prefs.edit().remove(key).apply();
                        loadLyrics();
                        updateTime();
                    }).setNegativeButton(android.R.string.cancel, null).show();
            return true;
        });
        open.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        open.setTextSize(13);
        for (int i = 0; i < lines.length; i++) {
            TextView line = lines[i] = add(lrc, text("", 13, DIM), 0);
            line.setTypeface(Typeface.MONOSPACE);
            line.setOnClickListener(v -> {
                if (line.getTag() instanceof Long pos && player != null) player.seekTo(pos);
                else if (lyrics.lines.isEmpty()) pick(LRC);
            });
        }
        lyricsGap = add(right, new View(this), 8);
        LinearLayout controls = add(right, layout(false), shortScreen ? 118 : 179);
        controls.setBackground(box(PANEL, 16));
        controls.setPadding(dp(8), dp(4), dp(8), dp(5));
        title = add(controls, text("", 14, TEXT), 26);
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        provider = add(controls,text("",12,DIM),18);
        provider.setVisibility(View.GONE);
        bars = add(controls, new Bars(), 0);
        LinearLayout seek = add(controls, layout(true), shortScreen ? 32 : 44);
        elapsed = add(seek, text("00:00", 12, DIM), 46);
        progress = add(seek, new SeekBar(this), 0);
        tint(progress);
        progress.setOnSeekBarChangeListener(new Slider() {
            public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            public void onStopTrackingTouch(SeekBar s) {
                if (player != null) player.seekTo(s.getProgress());
                dragging = false;
            }
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) elapsed.setText(clock(p));
            }
        });
        length = add(seek, text("00:00", 12, DIM), 46);
        LinearLayout keys = add(controls, layout(true), shortScreen ? 46 : 56);
        shuffle = key(keys, "⇄", tr("Перемешать","Shuffle"), () ->
                player.setShuffleModeEnabled(!player.getShuffleModeEnabled()));
        key(keys, "Ι◀", tr("Предыдущий","Previous"), () -> {
            player.seekToPrevious();
            if (player.getPlayWhenReady()) player.prepare();
        });
        key(keys, "−5", tr("Назад 5 с","Back 5 s"), () -> player.seekTo(Math.max(0, player.getCurrentPosition()-5000)));
        play = key(keys, "▶", tr("Воспроизведение","Playback"), () -> {
            if (player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED) player.pause();
            else {
                if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(0);
                player.prepare();
                player.play();
            }
        });
        play.setBackground(box(ACCENT, 20));
        play.setTextColor(INK);
        key(keys, "+5", tr("Вперёд 5 с","Forward 5 s"), () ->
                player.seekTo(Math.min(duration, player.getCurrentPosition()+5000)));
        key(keys, "▶Ι", tr("Следующий","Next"), () -> {
            player.seekToNextMediaItem();
            if (player.getPlayWhenReady()) player.prepare();
        });
        repeat = key(keys, "↻", tr("Повтор","Repeat"), () ->
                player.setRepeatMode(switch (player.getRepeatMode()) {
                    case Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL;
                    case Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE;
                    case Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_OFF;
                    default -> Player.REPEAT_MODE_OFF;
                }));
        return page;
    }
    private TextView key(LinearLayout row, String label, String hint, Runnable run) {
        TextView t = add(row, action(label, () -> { if (player != null) run.run(); }), 0);
        t.setTextSize(label.contains("5") ? 16 : 20);
        t.setContentDescription(hint);
        return t;
    }

    private View library() {
        LinearLayout page = layout(false);
        page.setBackground(box(PANEL, 16));
        page.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout buttons = add(page, layout(true), 48);
        filter = add(buttons, action("", () -> { favorites = !favorites; reload(); }), 0);
        add(buttons, action(tr("+ Аудио","+ Audio"), () -> pick(AUDIO)), 0).setBackground(box(SELECTED, 22));
        LinearLayout web = add(page, layout(true), 48);
        add(web, action(tr("Поиск онлайн","Online search"), () -> online.search("")), 0);
        add(web, action(tr("Плейлисты","Playlists"), () -> online.playlists()), 0);
        search = add(page, new EditText(this), 58);
        search.setTextColor(TEXT);
        search.setHintTextColor(DIM);
        search.setBackgroundTintList(ColorStateList.valueOf(DIM));
        search.setHint(tr("Поиск по очереди","Search queue"));
        search.setTextSize(16);
        search.setSingleLine();
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable e) { reload(); }
        });
        queue = add(page, new ListView(this), 0);
        queue.setDivider(null);
        queue.setAdapter(new BaseAdapter() {
            public int getCount() { return indices.size(); }
            public Integer getItem(int i) { return indices.get(i); }
            public long getItemId(int i) { return getItem(i); }
            public View getView(int i, View old, ViewGroup parent) {
                int index = getItem(i);
                MediaItem item = player.getMediaItemAt(index);
                LinearLayout row = layout(true);
                row.setLayoutParams(new AbsListView.LayoutParams(-1, dp(68)));
                row.setBackground(box(item.mediaId.equals(current) ? SELECTED : PANEL, 12));
                LinearLayout info = add(row, layout(false), 0);
                info.setPadding(dp(12), 0, 0, 0);
                TextView name = add(info, text(String.valueOf(item.mediaMetadata.title), 16, TEXT), 24);
                name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                String label = Catalog.label(item.mediaId, ru);
                add(info, text(item.mediaMetadata.artist + (label.isEmpty() ? "" : " · "+label), 13, DIM), 20)
                        .setGravity(Gravity.START);
                info.setOnClickListener(v -> {
                    player.seekToDefaultPosition(index);
                    player.prepare();
                    player.play();
                    pager.setCurrentItem(0);
                });
                info.setOnLongClickListener(v -> {
                    if (PlaybackService.DEMO.equals(item.mediaId)) return true;
                    new AlertDialog.Builder(MainActivity.this).setTitle(item.mediaMetadata.title)
                            .setPositiveButton(tr("Убрать из очереди","Remove from queue"), (d,w) -> {
                                player.removeMediaItem(index);
                                if (!item.mediaId.startsWith("content:")) return;
                                try {
                                    getContentResolver().releasePersistableUriPermission(Uri.parse(item.mediaId),
                                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                } catch (SecurityException ignored) {}
                            }).setNegativeButton(android.R.string.cancel, null).show();
                    return true;
                });
                String key = "heart:"+item.mediaId;
                boolean liked = prefs.getBoolean(key, false);
                add(row, action(liked ? "♥" : "♡", () -> {
                    prefs.edit().putBoolean(key, !liked).apply();
                    reload();
                }), 50).setTextSize(24);
                return row;
            }
        });
        return page;
    }
    private void reload() {
        if (player == null) return;
        filter.setText(favorites ? tr("← Очередь","← Queue") : tr("♡ Избранное","♡ Favorites"));
        String query = search.getText().toString().toLowerCase(Locale.ROOT);
        indices.clear();
        for (int i = 0; i < player.getMediaItemCount(); i++) {
            MediaItem item = player.getMediaItemAt(i);
            if (favorites && !prefs.getBoolean("heart:"+item.mediaId, false)) continue;
            String label = item.mediaMetadata.title + " " + item.mediaMetadata.artist;
            if (label.toLowerCase(Locale.ROOT).contains(query)) indices.add(i);
        }
        ((BaseAdapter)queue.getAdapter()).notifyDataSetChanged();
    }

    private View studio() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = layout(false);
        scroll.addView(page);
        page.setBackground(box(PANEL, 16));
        page.setPadding(dp(14), dp(12), dp(14), dp(12));
        add(page, action(tr("Тема   ·   ","Theme   ·   ")+palette.name(), () -> {
            String[] names = new String[Palette.ALL.length];
            for (int i = 0; i < names.length; i++) names[i] = Palette.ALL[i].name();
            new AlertDialog.Builder(this).setTitle(tr("Тема","Theme"))
                    .setSingleChoiceItems(names, prefs.getInt("palette",0), (dialog, i) -> {
                        dialog.dismiss();
                        prefs.edit().putInt("palette",i).apply();
                        recreate();
                    }).show();
        }), 48);
        add(page, action(tr("Язык   ·   Русский","Language   ·   English"), () -> {
            prefs.edit().putBoolean("ru", !ru).apply();
            recreate();
        }), 48).setBackground(box(SELECTED, 20));
        styleLabel = add(page, action("", this::cycleArt), 52);
        studioToggle = add(page, action("", this::toggleLyrics), 48);
        applyLyricsVisibility();
        modeLabel = add(page, action("", () -> {
            mode = (mode+1)%3;
            prefs.edit().putInt("mode", mode).apply();
            labels();
            if (player != null) updateTime();
        }), 48);
        labels();
        add(page, text(tr("Эквалайзер","Equalizer"), 17, TEXT), 52).setTypeface(Typeface.DEFAULT_BOLD);
        SeekBar[] sliders = new SeekBar[5];
        for (int i = 0; i < 5; i++) {
            int band = i;
            LinearLayout row = add(page, layout(true), 48);
            add(row, text(Signal.HZ[i]+" Hz", 13, DIM), 72);
            SeekBar slider = sliders[i] = add(row, new SeekBar(this), 0);
            tint(slider);
            TextView value = add(row, text("", 13, TEXT), 54);
            slider.setMax(24);
            int db = prefs.getInt("eq"+i, 0);
            slider.setProgress(db+12);
            value.setText(db+" dB");
            slider.setOnSeekBarChangeListener(new Slider() {
                public void onProgressChanged(SeekBar s, int progress, boolean user) {
                    int[] copy = Signal.gains.clone();
                    copy[band] = progress-12;
                    Signal.gains = copy;
                    value.setText(copy[band]+" dB");
                    prefs.edit().putInt("eq"+band, copy[band]).apply();
                }
            });
            value.setOnClickListener(v -> slider.setProgress(12));
        }
        add(page, action(tr("Сбросить","Reset"), () -> {
            for (SeekBar slider : sliders) slider.setProgress(12);
        }), 48);
        add(page, action(tr("Обложка выглядит не так?  Сменить стиль","Cover looks off?  Change style"),
                this::cycleArt), 50).setTextSize(13);
        source = add(page, text("", 13, DIM), 28);
        add(page, action("KiZplayer · GitHub", () -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://github.com/kitrochii/KiZplayer-Android")))), 48);
        return scroll;
    }
    private void toggleLyrics() {
        hidden = !hidden;
        prefs.edit().putBoolean("hideLyrics",hidden).apply();
        applyLyricsVisibility();
        if (player != null) updateTime();
    }
    private void applyLyricsVisibility() {
        lyricsPanel.setVisibility(hidden ? View.GONE : View.VISIBLE);
        lyricsGap.setVisibility(hidden ? View.GONE : View.VISIBLE);
        lyricsToggle.setText(hidden ? "+ LRC" : "− LRC");
        studioToggle.setText(hidden ? tr("Показать текст","Show lyrics") : tr("Скрыть текст","Hide lyrics"));
        lyricsToggle.setContentDescription(studioToggle.getText());
    }
    private void labels() {
        String[] styles = ru ? new String[]{"Пиксели","Мозаика","Символы","Точки","Штриховка","Эскиз","Оригинал"}
                : new String[]{"Pixels","Mosaic","Characters","Dots","Hatching","Sketch","Original"};
        String[] modes = ru ? new String[]{"По буквам","По словам","По строкам"} : new String[]{"Character","Word","Line"};
        styleLabel.setText(tr("Обложка","Cover")+"   ·   "+styles[style]);
        modeLabel.setText(tr("Текст","Lyrics")+"   ·   "+modes[mode]);
    }
    private void cycleArt() {
        style = (style+1)%7;
        prefs.edit().putInt("style", style).apply();
        labels();
        loadArt();
    }
    private void loadArt() {
        int request = ++generation, selected = style;
        String id = current;
        image.setTag(Catalog.hasArt(id) ? id : null);
        io.execute(() -> {
            Bitmap bitmap = Artwork.render(Artwork.load(this, id), selected);
            main.post(() -> {
                if (isDestroyed() || request != generation) return;
                if (bitmap == null) image.setImageResource(R.drawable.icon);
                else image.setImageBitmap(bitmap);
            });
        });
    }
    private void loadLyrics() { loadLyrics(false); }

    private void loadLyrics(boolean retry) {
        int token = ++lyricGeneration;
        if (lyricTask != null) lyricTask.cancel(true);
        findingLyrics = false;
        boolean demo = current.equals(PlaybackService.DEMO) && !prefs.contains("lyrics:"+current);
        lyrics = new Lyrics(prefs.getString("lyrics:"+current, demo ? Lyrics.DEMO : ""), duration);
        source.setText(lyrics.lines.isEmpty() ? "" : tr("Текст предоставлен · ","Lyrics provided by · ")
                + (demo ? "KiZplayer" : tr("Файл","File")));
        if (demo || prefs.contains("lyrics:"+current) || duration<=0 || player==null
                || current.startsWith("kiz://dz/") || current.startsWith("kiz://it/")) return;
        MediaItem item = player.getCurrentMediaItem();
        if (item == null || item.mediaMetadata.title == null) return;
        String by = item.mediaMetadata.artist == null ? "" : item.mediaMetadata.artist.toString();
        LrcLib.Query query = LrcLib.query(item.mediaMetadata.title.toString(),by,duration);
        String target = current;
        findingLyrics = true;
        source.setText(tr("Поиск текста · LRCLIB","Finding lyrics · LRCLIB"));
        lyricTask = lyricIO.submit(() -> {
            String result;
            try { result = LrcLib.lookup(getCacheDir(),query,retry); }
            catch (Exception e) { result = null; }
            String raw = result;
            main.post(() -> {
                if (isDestroyed() || token != lyricGeneration || !target.equals(current)
                        || prefs.contains("lyrics:"+target)) return;
                findingLyrics = false;
                if (raw == null) source.setText(tr("LRCLIB недоступен","LRCLIB unavailable"));
                else if (raw.isEmpty()) source.setText(tr("LRCLIB · текст не найден","LRCLIB · no lyrics found"));
                else {
                    lyrics = new Lyrics(raw,duration);
                    source.setText(tr("Текст предоставлен · LRCLIB","Lyrics provided by · LRCLIB"));
                }
                updateTime();
            });
        });
    }
    private void pick(int kind) {
        if (player == null) return;
        lyricTarget = current;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(kind == AUDIO ? "audio/*" : "*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, kind == AUDIO), kind);
    }
    @Override protected void onActivityResult(int kind, int result, Intent data) {
        super.onActivityResult(kind, result, data);
        if (result != RESULT_OK || data == null) return;
        if (kind == OnlinePanel.FILE) {
            if (data.getData() != null) online.importFile(data.getData());
            return;
        }
        LinkedHashSet<Uri> uris = new LinkedHashSet<>();
        if (data.getData() != null) uris.add(data.getData());
        ClipData clips = data.getClipData();
        if (clips != null) for (int i = 0; i < clips.getItemCount(); i++) uris.add(clips.getItemAt(i).getUri());
        String target = lyricTarget;
        io.execute(() -> {
            ArrayList<MediaItem> items = new ArrayList<>();
            for (Uri uri : uris) {
                try {
                    if (kind == AUDIO) items.add(Documents.audio(this, uri));
                    else prefs.edit().putString("lyrics:"+target, Documents.lyrics(this, uri)).apply();
                } catch (Exception e) { main.post(this::error); }
            }
            main.post(() -> {
                if (isDestroyed()) return;
                if (kind == LRC) {
                    loadLyrics();
                    if (player != null) updateTime();
                }
                else if (!items.isEmpty()) pending.addListener(() -> {
                    if (isDestroyed() || player == null) return;
                    Set<String> existing = new HashSet<>();
                    for (int i = 0; i < player.getMediaItemCount(); i++) existing.add(player.getMediaItemAt(i).mediaId);
                    items.removeIf(item -> existing.contains(item.mediaId));
                    favorites = false;
                    search.setText("");
                    if (!items.isEmpty()) {
                        int first = player.getMediaItemCount();
                        player.addMediaItems(items);
                        player.seekToDefaultPosition(first);
                        player.prepare();
                        player.play();
                        pager.setCurrentItem(0);
                    }
                }, main::post);
            });
        });
    }
    private void enqueue(List<Catalog.Song> songs, int start) {
        if (player == null || songs.isEmpty()) return;
        ArrayList<MediaItem> items = new ArrayList<>();
        for (Catalog.Song song : songs) {
            Catalog.remember(song);
            items.add(PlaybackService.track(song.key(),song.title(),song.artist()));
        }
        int first = player.getMediaItemCount();
        if (items.size() <= first) {
            for (int i = 0; i <= first-items.size(); i++) {
                int j = 0;
                while (j < items.size() && player.getMediaItemAt(i+j).mediaId.equals(items.get(j).mediaId)) j++;
                if (j == items.size()) { first = i; break; }
            }
        }
        if (first == player.getMediaItemCount()) player.addMediaItems(items);
        favorites = false;
        search.setText("");
        player.seekToDefaultPosition(first+start);
        player.prepare();
        player.play();
        pager.setCurrentItem(0);
    }
    private void error() {
        Toast.makeText(this, tr("Не удалось открыть файл или плеер","Cannot open file or player"), Toast.LENGTH_LONG).show();
    }
    @Override public void onEvents(Player p, Player.Events events) {
        if (events.contains(Player.EVENT_PLAYER_ERROR)) {
            MediaItem item = p.getCurrentMediaItem();
            if (item != null && item.mediaId.startsWith("kiz:"))
                Toast.makeText(this,tr("Запись недоступна. Выберите другую через поиск онлайн.",
                        "Recording unavailable. Try another result in online search."),Toast.LENGTH_LONG).show();
            else error();
        }
        refresh();
    }
    private void refresh() {
        MediaItem item = player.getCurrentMediaItem();
        if (item == null) return;
        boolean changed = !current.equals(item.mediaId);
        if (changed || (item.mediaId.startsWith("kiz:") && player.getPlaybackState() == Player.STATE_READY
                && image.getTag() == null && Catalog.hasArt(item.mediaId))) {
            current = item.mediaId;
            image.setImageDrawable(null);
            loadArt();
        }
        String by = String.valueOf(item.mediaMetadata.artist);
        String label = Catalog.label(current,ru);
        boolean separate = !label.isEmpty() && getResources().getConfiguration().screenHeightDp >= 540;
        provider.setVisibility(separate ? View.VISIBLE : View.GONE);
        if (separate) {
            title.setText(item.mediaMetadata.title);
            provider.setText(label+" · "+(player.getPlaybackState() == Player.STATE_BUFFERING
                    ? tr("Загрузка…","Loading…") : by));
        } else {
            title.setText(!label.isEmpty() ? label+" · "+item.mediaMetadata.title
                    : (by.isEmpty() ? "" : by+" — ")+item.mediaMetadata.title);
        }
        long ms = Math.max(0, player.getDuration());
        if (changed || duration != ms) {
            duration = ms;
            progress.setMax((int)Math.min(Integer.MAX_VALUE, duration));
            length.setText(clock(duration));
            loadLyrics();
        }
        boolean active = player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED;
        play.setText(active ? "Ⅱ" : "▶");
        play.setContentDescription(active ? tr("Пауза","Pause") : tr("Играть","Play"));
        shuffle.setTextColor(player.getShuffleModeEnabled() ? ACCENT : DIM);
        shuffle.setBackground(box(player.getShuffleModeEnabled() ? SELECTED : PANEL, 16));
        repeat.setText(player.getRepeatMode() == Player.REPEAT_MODE_ONE ? "↻¹" : "↻");
        repeat.setBackground(box(player.getRepeatMode() == Player.REPEAT_MODE_OFF ? PANEL : SELECTED, 16));
        reload();
        updateTime();
    }
    private static String clock(long ms) {
        return String.format(Locale.ROOT,"%02d:%02d", ms/60000, ms/1000%60);
    }
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!resumed) return;
            Signal.visible = pager.getCurrentItem() == 0;
            boolean live = Signal.visible && player != null && player.isPlaying();
            if (live) {
                updateTime();
                bars.invalidate();
            }
            main.postDelayed(this, live ? 55 : 200);
        }
    };
    private void updateTime() {
        long pos = player.getCurrentPosition();
        if (!dragging) {
            progress.setProgress((int)pos);
            elapsed.setText(clock(pos));
        }
        if (hidden) return;
        int active = lyrics.current(pos);
        int start = Math.max(0, Math.min(active-1, lyrics.lines.size()-3));
        for (int j = 0; j < lines.length; j++) {
            int i = start+j;
            TextView line = lines[j];
            boolean valid = i < lyrics.lines.size();
            String value = valid ? lyrics.lines.get(i).text() : "";
            if (lyrics.lines.isEmpty() && j == 1) value = findingLyrics ? tr("Поиск · LRCLIB…","Searching · LRCLIB…")
                    : tr("Открыть текст · LRC / TXT","Open lyrics · LRC / TXT");
            if (i == active) value = lyrics.reveal(i, pos, duration, mode);
            if (!TextUtils.equals(line.getText(), value)) line.setText(value);
            line.setTextColor(i == active ? TEXT : DIM);
            line.setTag(valid ? lyrics.lines.get(i).ms() : null);
        }
    }
    private void tint(SeekBar bar) {
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setThumbTintList(ColorStateList.valueOf(ACCENT));
        bar.setOnTouchListener((v,e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
    }
    private abstract static class Slider implements SeekBar.OnSeekBarChangeListener {
        public void onStartTrackingTouch(SeekBar bar) {}
        public void onStopTrackingTouch(SeekBar bar) {}
    }
    private final class Bars extends View {
        private final Paint paint = new Paint();
        private final float[] levels = new float[48];
        private Signal.Spectrum last;
        Bars() { super(MainActivity.this); paint.setColor(ACCENT); }
        @Override protected void onDraw(Canvas c) {
            Signal.Spectrum data = Signal.latest;
            if (data != null && data != last) data.compute(levels);
            last = data;
            float w = getWidth() * .88f / levels.length;
            for (int i = 0; i < levels.length; i++) {
                float x = getWidth() * .06f + i*w;
                c.drawRect(x, getHeight() * (1-levels[i]) - dp(2), x+w-1, getHeight(), paint);
            }
        }
    }
}
