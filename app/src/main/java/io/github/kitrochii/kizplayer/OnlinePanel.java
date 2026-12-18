package io.github.kitrochii.kizplayer;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import org.json.*;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import static io.github.kitrochii.kizplayer.Catalog.Song;
import static io.github.kitrochii.kizplayer.Playlists.Album;

final class OnlinePanel {
    static final int FILE = 3;
    private final Activity host;
    private final Palette colors;
    private final boolean ru;
    private final SharedPreferences storage;
    private final BiConsumer<List<Song>,Integer> enqueue;
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final List<Future<?>> tasks = new ArrayList<>();
    private Dialog dialog;
    private LinearLayout page;
    private TextView status;
    private ListView list;
    private int generation;
    private int finished, failures;
    private final List<Song> results = new ArrayList<>();

    OnlinePanel(Activity activity, Palette palette, boolean russian, BiConsumer<List<Song>,Integer> play) {
        host = activity;
        colors = palette;
        ru = russian;
        enqueue = play;
        storage = host.getSharedPreferences("playlists",Context.MODE_PRIVATE);
    }

    private String tr(String rus, String en) { return ru ? rus : en; }
    private int dp(int size) { return Math.round(size*host.getResources().getDisplayMetrics().density); }
    private void cancel() {
        generation++;
        for (Future<?> task : tasks) task.cancel(true);
        tasks.clear();
    }
    void close() {
        cancel();
        if (dialog != null) dialog.dismiss();
        pool.shutdownNow();
    }
    private TextView text(String value, int size, int color) {
        TextView t = new TextView(host);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(dp(6),dp(4),dp(6),dp(4));
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }
    private LinearLayout row() {
        LinearLayout row = new LinearLayout(host);
        page.addView(row,-1,dp(50));
        return row;
    }
    private TextView button(LinearLayout row, String name, Runnable click) {
        TextView t = text(name,15,colors.accent());
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(v -> click.run());
        row.addView(t,new LinearLayout.LayoutParams(0,-1,1));
        return t;
    }
    private void open(String title, Runnable back) {
        cancel();
        if (dialog != null) dialog.dismiss();
        dialog = new Dialog(host,android.R.style.Theme_Material_NoActionBar);
        dialog.setOnDismissListener(d -> { if (d == dialog) cancel(); });
        if (back != null) dialog.setOnCancelListener(d -> { if (d == dialog && !host.isDestroyed()) back.run(); });
        page = new LinearLayout(host);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(12),dp(6),dp(12),dp(6));
        page.setBackgroundColor(colors.bg());
        LinearLayout header = row();
        TextView arrow = text("‹",32,colors.accent());
        arrow.setGravity(Gravity.CENTER);
        arrow.setOnClickListener(v -> dialog.cancel());
        header.addView(arrow,dp(48),-1);
        TextView name = text(title,19,colors.text());
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(name,-1,-1);
        status = text("",13,colors.dim());
        list = new ListView(host);
        list.setDivider(new ColorDrawable(colors.selected()));
        list.setDividerHeight(dp(1));
        dialog.setContentView(page);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
    }
    private void body() {
        page.addView(status,-1,-2);
        page.addView(list,new LinearLayout.LayoutParams(-1,0,1));
    }
    private EditText input(String placeholder, String initial, boolean link, Consumer<String> submit) {
        LinearLayout row = row();
        EditText field = new EditText(host);
        field.setTextColor(colors.text());
        field.setHintTextColor(colors.dim());
        field.setBackgroundTintList(ColorStateList.valueOf(colors.accent()));
        field.setSingleLine();
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | (link
                ? android.text.InputType.TYPE_TEXT_VARIATION_URI : android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        field.setTextSize(15);
        field.setHint(placeholder);
        field.setText(initial);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        row.addView(field,new LinearLayout.LayoutParams(0,-1,4));
        Runnable run = () -> {
            String value = field.getText().toString().trim();
            if (value.isEmpty()) return;
            host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(field.getWindowToken(),0);
            submit.accept(value);
        };
        field.setOnEditorActionListener((v,a,e) -> { run.run(); return true; });
        button(row,link ? tr("Импорт","Import") : tr("Найти","Go"),run).setBackgroundColor(colors.selected());
        return field;
    }
    private void rows(int count,IntFunction<String> name,IntFunction<String> detail,IntConsumer select) {
        list.setAdapter(new BaseAdapter() {
            public int getCount() { return count; }
            public Integer getItem(int i) { return i; }
            public long getItemId(int i) { return i; }
            public View getView(int i,View old,ViewGroup parent) {
                LinearLayout item = new LinearLayout(host);
                item.setBackgroundColor(colors.panel());
                item.setOrientation(LinearLayout.VERTICAL);
                item.setPadding(dp(6),dp(4),dp(6),dp(4));
                TextView title = text(name.apply(i),16,colors.text());
                title.setMaxLines(2);
                item.addView(title);
                item.addView(text(detail.apply(i),13,colors.dim()));
                return item;
            }
        });
        list.setOnItemClickListener((p,v,i,id) -> select.accept(i));
    }

    void search(String initial) {
        open(tr("Поиск онлайн","Online search"),null);
        results.clear();
        int[] selected = {-1};
        EditText query = input(tr("Трек, исполнитель или ссылка","Track, artist or URL"),initial,false,q -> runSearch(q,selected[0]));
        LinearLayout sources = row();
        String[] names = {tr("Поиск","Mix"),"YT Music","SC","Audius","Deezer","iTunes"};
        int[] providers = {-1,Catalog.YT,Catalog.SC,0,1,2};
        for (int i=0; i<names.length; i++) {
            int index = i;
            TextView t = button(sources,names[i],() -> {
                selected[0] = providers[index];
                for (int j=0; j<names.length; j++)
                    sources.getChildAt(j).setBackgroundColor(j == index ? colors.selected() : colors.bg());
                String value = query.getText().toString().trim();
                if (!value.isEmpty()) runSearch(value,selected[0]);
            });
            t.setTextSize(12);
            if (i==0) t.setBackgroundColor(colors.selected());
        }
        body();
        status.setText(tr("Поиск: YouTube Music, SoundCloud и Audius. Отдельно: превью Deezer и iTunes.",
                "Mix: YouTube Music, SoundCloud and Audius. Separate previews on Deezer and iTunes."));
        if (!initial.isEmpty()) runSearch(initial,-1);
    }
    private void runSearch(String query,int source) {
        cancel();
        int[] providers = query.matches("(?i)https?://.*") ? new int[]{-2}
                : source == -1 ? Catalog.FULL : new int[]{source};
        int request = generation, total = providers.length;
        finished = failures = 0;
        results.clear();
        list.setAdapter(null);
        status.setText(tr("Поиск…","Searching…"));
        for (int provider : providers) {
            tasks.add(pool.submit(() -> {
                List<Song> found = new ArrayList<>();
                boolean failed;
                try { found.addAll(provider == -2 ? MusicSearch.link(query) : Catalog.search(provider,query)); failed = false; }
                catch (Exception e) { failed = true; }
                boolean error = failed;
                host.runOnUiThread(() -> {
                    if (generation != request || !dialog.isShowing()) return;
                    if (error) failures++;
                    finished++;
                    results.addAll(found);
                    results.sort(Comparator.comparingInt(s -> s.key().startsWith("kiz://yt/") ? 0
                            : s.key().startsWith("kiz://sc/") ? 1 : 2));
                    status.setText((finished < total ? tr("Поиск… ","Searching… ") : tr("Найдено: ","Found: "))
                            +results.size()+(failures == 0 ? "" : tr(" · Недоступно каталогов: "," · Catalogs unavailable: ")+failures));
                    if (found.isEmpty()) return;
                    int first = list.getFirstVisiblePosition();
                    int top = list.getChildCount()==0 ? 0 : list.getChildAt(0).getTop();
                    rows(results.size(),j -> results.get(j).title(), j -> detail(results.get(j)), j -> {
                        Song song = results.get(j);
                        dialog.dismiss();
                        enqueue.accept(Collections.singletonList(song),0);
                    });
                    list.setSelectionFromTop(first,top);
                });
            }));
        }
    }
    private String detail(Song s) {
        return Catalog.label(s.key(),ru)+(s.seconds()>0 ? String.format(Locale.ROOT,"  %d:%02d",s.seconds()/60,s.seconds()%60) : "")+"  ·  "+s.artist();
    }

    void playlists() {
        open(tr("Плейлисты","Playlists"),null);
        input(tr("Ссылка на плейлист","Playlist URL"),"",true,url -> {
            TextView target = status;
            submit(() -> Collections.singletonList(Playlists.link(url,(done,total) -> {
                if (!Thread.currentThread().isInterrupted()) host.runOnUiThread(() -> {
                    if (target == status) target.setText(tr("Импорт: ","Importing: ")+done+" / "+total);
                });
            })));
        });
        button(row(),tr("+ Импорт CSV или Spotify JSON","+ Import CSV or Spotify JSON"),() ->
                host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),FILE));
        body();
        display(tr("Публичные ссылки: Spotify, YouTube Music, Яндекс Музыка, VK, SoundCloud, Deezer. "
                        +"Загружается доступная часть списка. Удерживайте список для удаления.",
                "Public links: Spotify, YouTube Music, Yandex Music, VK, SoundCloud, Deezer. "
                        +"Only visible entries are imported. Hold a playlist to delete."));
    }
    void importFile(Uri uri) {
        if (dialog == null || !dialog.isShowing()) playlists();
        submit(() -> {
            try (InputStream stream = host.getContentResolver().openInputStream(uri)) {
                List<Album> albums = Playlists.file(new String(Catalog.read(stream,8_000_000),StandardCharsets.UTF_8));
                if (albums.size() == 1 && albums.get(0).name().equals("CSV")) {
                    try (android.database.Cursor c = host.getContentResolver().query(uri,
                            new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)) {
                        if (c != null && c.moveToFirst() && !c.isNull(0))
                            albums.set(0,new Album(c.getString(0).replaceFirst("(?i)\\.csv$",""),albums.get(0).tracks()));
                    }
                }
                return albums;
            }
        });
    }
    private void submit(Callable<List<Album>> load) {
        cancel();
        int request = generation;
        status.setText(tr("Импорт…","Importing…"));
        tasks.add(pool.submit(() -> {
            try {
                List<Album> albums = load.call();
                SharedPreferences.Editor edit = storage.edit();
                int count = 0;
                for (Album album : albums) {
                    if (album.tracks().isEmpty()) continue;
                    JSONArray rows = new JSONArray();
                    for (Song s : album.tracks()) rows.put(new JSONArray().put(s.key()).put(s.artist()).put(s.title()).put(s.seconds()));
                    edit.putString(UUID.randomUUID().toString(),new JSONObject().put("name",album.name())
                            .put("rows",rows).put("time",System.currentTimeMillis()).toString());
                    count += rows.length();
                }
                if (count == 0) throw new IllegalArgumentException();
                int size = count;
                host.runOnUiThread(() -> {
                    if (generation != request || !dialog.isShowing()) return;
                    edit.apply();
                    display(tr("Добавлено треков: ","Tracks added: ")+size);
                });
            } catch (Exception e) {
                host.runOnUiThread(() -> {
                    if (generation == request) status.setText(tr("Список недоступен. Проверьте публичную ссылку или выберите CSV/JSON.",
                            "Unavailable playlist. Check the public URL or choose CSV/JSON."));
                });
            }
        }));
    }

    private record Saved(String id, String name, int count, long time) {}
    private void display(String message) {
        status.setText(message);
        List<Saved> saved = new ArrayList<>();
        for (Map.Entry<String,?> entry : storage.getAll().entrySet()) {
            try {
                JSONObject data = new JSONObject((String)entry.getValue());
                saved.add(new Saved(entry.getKey(),data.getString("name"),data.getJSONArray("rows").length(),data.getLong("time")));
            } catch (JSONException ignored) {}
        }
        saved.sort(Comparator.comparingLong(Saved::time).reversed());
        rows(saved.size(),i -> saved.get(i).name,i -> tr("Треков: ","Tracks: ")+saved.get(i).count,i -> show(saved.get(i)));
        list.setOnItemLongClickListener((p,v,i,id) -> {
            Saved item = saved.get(i);
            new AlertDialog.Builder(host).setTitle(item.name).setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(tr("Удалить","Delete"),(d,w) -> {
                        storage.edit().remove(item.id).apply();
                        display(tr("Плейлист удалён","Playlist deleted"));
                    }).show();
            return true;
        });
    }
    private void show(Saved item) {
        List<Song> songs = new ArrayList<>();
        try {
            JSONArray rows = new JSONObject(storage.getString(item.id,"")).getJSONArray("rows");
            for (int i=0; i<rows.length(); i++) {
                JSONArray r = rows.getJSONArray(i);
                Song song = new Song(r.getString(0),r.getString(1),r.getString(2),r.getInt(3));
                songs.add(song.key().startsWith("kiz://dz/") ? Song.match(song.artist(),song.title(),song.seconds()) : song);
            }
        } catch (JSONException e) { return; }
        open(item.name,this::playlists);
        body();
        status.setText(tr("Подбор: YouTube Music, SoundCloud и Audius. Удерживайте трек для ручного поиска.",
                "Matches use YouTube Music, SoundCloud and Audius. Hold a track to search manually."));
        rows(songs.size(),i -> (i+1)+". "+songs.get(i).title(),i -> detail(songs.get(i)),i -> {
            dialog.dismiss();
            enqueue.accept(songs,i);
        });
        list.setOnItemLongClickListener((p,v,i,id) -> {
            Song s = songs.get(i);
            search(s.artist()+" "+s.title());
            return true;
        });
    }
}
