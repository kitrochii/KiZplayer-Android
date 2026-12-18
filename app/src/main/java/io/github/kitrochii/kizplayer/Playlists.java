package io.github.kitrochii.kizplayer;

import org.json.*;
import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.regex.*;
import java.util.function.BiConsumer;
import static io.github.kitrochii.kizplayer.Catalog.*;

/** Read public metadata only. Never hand a file-supplied URL to the player. */
final class Playlists {
    record Album(String name, List<Song> tracks) {
        Album(String name) { this(name, new ArrayList<>()); }
        void add(String by, String title, int seconds) {
            by = by.replace('\u00a0',' ').replaceAll("\\s+"," ").trim();
            title = title.replaceAll("\\s+"," ").trim();
            if (!by.isEmpty() && !title.isEmpty() && by.length() < 500 && title.length() < 500)
                tracks.add(Song.match(by,title,seconds));
        }
        void direct(String provider,String id,String artist, String name, int seconds,String image) {
            String[] pair = name.split(" [–—-] ",2);
            if (pair.length == 2) { artist = pair[0]; name = pair[1]; }
            artist = artist.replaceFirst(" - Topic$","").trim();
            name = name.replaceFirst(
                    "(?i)\\s*[(\\[]?(official )?(music video|video|audio|lyric video|lyrics|visualizer)[)\\]]?$","").trim();
            if (id.matches(provider.equals("yt") ? "[\\w-]{11}" : "\\d{1,20}"))
                tracks.add(recording(provider,id,artist,name,seconds,image));
            else add(artist,name,seconds);
        }
    }

    static List<Album> file(String raw) throws JSONException {
        String text = raw.replace("\ufeff","").trim();
        List<Album> albums = new ArrayList<>();
        if (text.startsWith("{")) {
            JSONArray lists = new JSONObject(text).getJSONArray("playlists");
            for (int i = 0; i < lists.length(); i++) {
                JSONObject list = lists.getJSONObject(i);
                Album album = new Album(list.optString("name","Spotify"));
                JSONArray items = list.getJSONArray("items");
                for (int j = 0; j < items.length(); j++) {
                    JSONObject t = items.getJSONObject(j).optJSONObject("track");
                    if (t != null) album.add(t.optString("artistName"),t.optString("trackName"),0);
                }
                if (!album.tracks.isEmpty()) albums.add(album);
            }
        } else {
            String first = text.split("\\r?\\n",2)[0];
            char sep = ',';
            for (char c : new char[]{';','\t'})
                if (first.chars().filter(x -> x==c).count() > first.length()-first.replace(""+sep,"").length()) sep=c;
            List<String> headers = null;
            ArrayList<String> fields = new ArrayList<>();
            StringBuilder field = new StringBuilder();
            boolean quote = false;
            Album album = new Album("CSV");
            for (int i = 0; i <= text.length(); i++) {
                char c = i == text.length() ? '\n' : text.charAt(i);
                if (c == '"') {
                    if (quote && i+1 < text.length() && text.charAt(i+1)=='"') { field.append('"'); i++; }
                    else quote = !quote;
                } else if (!quote && (c == sep || c == '\n')) {
                    fields.add(field.toString().trim());
                    field.setLength(0);
                    if (c != '\n') continue;
                    if (headers == null) {
                        headers = new ArrayList<>(fields);
                        headers.replaceAll(h -> h.toLowerCase(Locale.ROOT));
                    } else {
                        String name = pick(headers,fields,"track name","title","track","track title","название");
                        String artist = pick(headers,fields,"artist name(s)","artist","artists","artist name","исполнитель");
                        String ms = pick(headers,fields,"duration (ms)","duration_ms");
                        album.add(artist,name,ms.matches("\\d{1,9}") ? Integer.parseInt(ms)/1000 : 0);
                    }
                    fields.clear();
                } else field.append(c);
            }
            if (!album.tracks.isEmpty()) albums.add(album);
        }
        return albums;
    }

    private static String pick(List<String> headers,List<String> fields,String... options) {
        for (String option : options) {
            int i = headers.indexOf(option);
            if (i >= 0 && i < fields.size()) return fields.get(i);
        }
        return "";
    }
    private static String capture(String text,String pattern) throws IOException {
        Matcher m = Pattern.compile(pattern).matcher(text);
        if (!m.find()) throw new IOException("Missing playlist");
        return m.group(1);
    }

    static Album link(String input, BiConsumer<Integer,Integer> progress) throws Exception {
        URI uri = URI.create(input.trim().replaceFirst("^spotify:playlist:","https://open.spotify.com/playlist/"));
        String host = uri.getHost(), path = uri.getPath();
        if (host == null || !uri.getScheme().matches("https?")) throw new IOException();
        host = host.toLowerCase(Locale.ROOT).replaceFirst("^(www|m)\\.","");
        if (host.equals("open.spotify.com")) {
            String id = capture(path,"/playlist/([A-Za-z0-9]{22})/?$");
            return spotify(get("https://open.spotify.com/embed/playlist/"+id));
        }
        if (host.matches("(music\\.)?youtube\\.com|youtu\\.be")) {
            String id = capture(String.valueOf(uri.getQuery()),"(?:^|&)list=([\\w-]+)");
            return youtube(get("https://www.youtube.com/playlist?list="+id));
        }
        if (host.equals("deezer.com")) {
            String id = capture(path,"/playlist/(\\d+)/?$");
            String url = DZ+"playlist/"+id;
            JSONObject root = new JSONObject(get(url));
            Album album = new Album(root.getString("title"));
            int total = root.getInt("nb_tracks");
            for (int offset = 0; offset < Math.min(total,2000); ) {
                JSONArray rows = new JSONObject(get(url+"/tracks?limit=100&index="+offset)).getJSONArray("data");
                if (rows.length() == 0) break;
                for (int i=0; i<rows.length(); i++) {
                    JSONObject t = rows.getJSONObject(i);
                    album.add(t.getJSONObject("artist").getString("name"),t.getString("title"),t.optInt("duration"));
                }
                offset += rows.length();
                progress.accept(offset,total);
            }
            return album;
        }
        if (host.matches("music\\.yandex\\.(ru|by|kz|uz|com)")) {
            String api;
            if (path.matches("/users/[\\w.@-]+/playlists/\\d+")) api = path;
            else api = "/playlist/"+capture(path,"^/playlists/([a-fA-F0-9-]{36})/?$");
            JSONObject list = new JSONObject(get("https://api.music.yandex.net"+api)).getJSONObject("result");
            Album album = new Album(list.getString("title"));
            JSONArray rows = list.getJSONArray("tracks");
            for (int i=0; i<rows.length(); i++) {
                JSONObject t = rows.getJSONObject(i).optJSONObject("track");
                if (t != null && t.has("artists") && t.getJSONArray("artists").length()>0)
                    album.add(t.getJSONArray("artists").getJSONObject(0).getString("name"),
                            t.getString("title"),t.optInt("durationMs")/1000);
            }
            return album;
        }
        if (host.equals("soundcloud.com") && path.matches("/[\\w-]+/sets/[\\w-]+/?")) {
            String page = get("https://soundcloud.com"+path);
            String marker = "window.__sc_hydration = ";
            int start = page.indexOf(marker);
            if (start < 0) throw new IOException();
            JSONArray blocks = new JSONArray(page.substring(start+marker.length()));
            for (int i=0; i<blocks.length(); i++) {
                JSONObject b = blocks.getJSONObject(i);
                if (!"playlist".equals(b.optString("hydratable"))) continue;
                JSONObject list = b.getJSONObject("data");
                Album album = new Album(list.getString("title"));
                JSONArray rows = list.getJSONArray("tracks");
                int misses = 0;
                for (int j=0; j<rows.length(); j++) {
                    JSONObject t = rows.getJSONObject(j);
                    if (t.has("title") && t.has("user")) album.direct("sc",t.optString("id"),t.getJSONObject("user").getString("username"),
                            t.getString("title"),t.optInt("duration")/1000,t.optString("artwork_url").replace("-large.","-t500x500."));
                    else if (t.optLong("id") > 0 && misses < 3) {
                        // Hydration often contains only IDs beyond the first five tracks.
                        try {
                            JSONObject embed = new JSONObject(get("https://soundcloud.com/oembed?format=json"
                                    +"&url=https%3A%2F%2Fapi.soundcloud.com%2Ftracks%2F"+t.getLong("id")));
                            String by = embed.getString("author_name");
                            String name = embed.getString("title");
                            String suffix = " by "+by;
                            if (name.endsWith(suffix)) name = name.substring(0,name.length()-suffix.length());
                            album.direct("sc",t.optString("id"),by,name,0,embed.optString("thumbnail_url"));
                            misses = 0;
                        } catch (IOException | JSONException e) {
                            if (Thread.currentThread().isInterrupted()) throw e;
                            misses++;
                        }
                    }
                    progress.accept(j+1,rows.length());
                }
                return album;
            }
        }
        if (host.matches("(music\\.)?vk\\.(com|ru)")) {
            Matcher id = Pattern.compile("(?:audio_playlist|playlist/)(-?\\d+)_(\\d+)(?:_([\\w-]+))?")
                    .matcher(path+"?"+uri.getQuery());
            if (!id.find()) throw new IOException();
            String page = get("https://vk.com/widget_playlist.php?oid="+id.group(1)+"&playlist_id="+id.group(2)
                    +"&hash="+(id.group(3)==null ? "" : id.group(3)));
            Album album = new Album("VK Music · "+id.group(2));
            Matcher m = Pattern.compile("data-audio=[\"']([^\"']+)[\"']").matcher(page);
            while (m.find()) {
                try {
                    JSONArray t = new JSONArray(android.text.Html.fromHtml(m.group(1),0).toString());
                    album.add(t.getString(4),t.getString(3),t.optInt(5));
                } catch (JSONException ignored) {}
            }
            return album;
        }
        throw new IOException("Unsupported link");
    }

    static Album spotify(String page) throws Exception {
        String json = capture(page,"(?s)<script[^>]*id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>");
        JSONObject entity = new JSONObject(json);
        for (String name : new String[]{"props","pageProps","state","data","entity"}) entity = entity.getJSONObject(name);
        Album album = new Album(entity.getString("name"));
        JSONArray rows = entity.getJSONArray("trackList");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject t = rows.optJSONObject(i);
            if (t != null) album.add(t.optString("subtitle"),t.optString("title"),t.optInt("duration")/1000);
        }
        return album;
    }

    static Album youtube(String page) throws Exception {
        String marker = "var ytInitialData = ";
        int start = page.indexOf(marker);
        if (start < 0) throw new IOException();
        JSONObject root = new JSONObject(page.substring(start+marker.length()));
        Album album = new Album(root.getJSONObject("metadata").getJSONObject("playlistMetadataRenderer").getString("title"));
        JSONArray sections = root.getJSONObject("contents").getJSONObject("twoColumnBrowseResultsRenderer")
                .getJSONArray("tabs").getJSONObject(0).getJSONObject("tabRenderer").getJSONObject("content")
                .getJSONObject("sectionListRenderer").getJSONArray("contents");
        for (int i=0; i<sections.length(); i++) {
            JSONObject section = sections.getJSONObject(i).optJSONObject("itemSectionRenderer");
            if (section == null) continue;
            JSONArray items = section.getJSONArray("contents");
            for (int j=0; j<items.length(); j++) {
                JSONObject item = items.getJSONObject(j);
                if (item.has("playlistVideoListRenderer")) {
                    JSONArray rows = item.getJSONObject("playlistVideoListRenderer").getJSONArray("contents");
                    for (int k=0; k<rows.length(); k++) {
                        JSONObject t = rows.getJSONObject(k).optJSONObject("playlistVideoRenderer");
                        if (t != null && t.has("shortBylineText"))
                            album.direct("yt",t.optString("videoId"),t.getJSONObject("shortBylineText").getJSONArray("runs").getJSONObject(0).getString("text"),
                                    t.getJSONObject("title").getJSONArray("runs").getJSONObject(0).getString("text"),
                                    t.optInt("lengthSeconds"),"");
                    }
                } else if (item.has("lockupViewModel")) {
                    try {
                        JSONObject meta = item.getJSONObject("lockupViewModel").getJSONObject("metadata")
                                .getJSONObject("lockupMetadataViewModel");
                        String by = meta.getJSONObject("metadata").getJSONObject("contentMetadataViewModel")
                                .getJSONArray("metadataRows").getJSONObject(0).getJSONArray("metadataParts")
                                .getJSONObject(0).getJSONObject("text").getString("content");
                        album.direct("yt",item.getJSONObject("lockupViewModel").optString("contentId"),
                                by,meta.getJSONObject("title").getString("content"),0,"");
                    } catch (JSONException ignored) {}
                }
            }
        }
        return album;
    }
}
