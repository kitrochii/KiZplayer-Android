package io.github.kitrochii.kizplayer;

import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;

/** Persistent IDs never contain expiring CDN links. Resolution runs on Media3's loader thread. */
final class Catalog {
    static final int YT = 3, SC = 4;
    static final int[] FULL = {YT, SC, 0};
    static final String AU = "https://api.audius.co/v1/", DZ = "https://api.deezer.com/",
            IT = "https://itunes.apple.com/";
    private static final Map<String, Hit> hits = Collections.synchronizedMap(
            new LinkedHashMap<String,Hit>(256,.75f,true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String,Hit> eldest) {
                    return size() > 4096;
                }
            });
    private record Hit(String provider, String url, String art, long time) {}
    private static final Map<String,Song> recordings = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Song> eldest) { return size()>4096; }
    });
    static void remember(Song s) {
        if (s.key.startsWith("kiz://yt/") || s.key.startsWith("kiz://sc/")) recordings.putIfAbsent(s.key,s);
    }
    static Song recording(String provider,String id,String artist,String title,int seconds,String art) {
        Song song = new Song("kiz://"+provider+"/"+id,artist,title,seconds);
        recordings.put(song.key,song);
        synchronized (hits) {
            Hit prior = hits.get(song.key);
            if (prior == null || prior.art.isEmpty())
                hits.put(song.key,new Hit(provider,"",art,0));
        }
        return song;
    }
    record Song(String key, String artist, String title, int seconds) {
        static Song match(String artist, String title, int seconds) {
            String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    (artist+"\n"+title+"\n"+seconds).getBytes(StandardCharsets.UTF_8));
            return new Song("kiz://match/"+encoded,artist,title,seconds);
        }
    }

    static String label(String key, boolean ru) {
        if (!key.startsWith("kiz://")) return "";
        Hit hit = hits.get(key);
        String provider = hit == null ? key.split("/")[2] : hit.provider;
        if (provider.equals("match")) return ru ? "Подбор" : "Match";
        if (provider.equals("au")) return "Audius";
        if (provider.equals("yt")) return "YouTube Music";
        if (provider.equals("sc")) return "SoundCloud";
        return (provider.equals("dz") ? "Deezer" : "iTunes") + (ru ? " · превью" : " · preview");
    }

    static boolean hasArt(String key) {
        Hit h = hits.get(key);
        return h != null && h.art.startsWith("https://");
    }

    static byte[] art(String key) throws IOException {
        Hit h = hits.get(key);
        return h == null || !hasArt(key) ? null : fetch(h.art, 4_000_000);
    }

    static byte[] read(InputStream input, int limit) throws IOException {
        if (input == null) throw new IOException();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int n;
        while ((n = input.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (data.size()+n > limit) throw new IOException("Size limit");
            data.write(buffer,0,n);
        }
        return data.toByteArray();
    }
    static byte[] fetch(String url, int limit) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        if (!url.startsWith("https://")) throw new IOException();
        HttpURLConnection conn = (HttpURLConnection)new URL(url).openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(9000);
        conn.setRequestProperty("User-Agent","Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36");
        try (InputStream input = conn.getInputStream()) { return read(input,limit); }
        finally { conn.disconnect(); }
    }
    static String get(String url) throws IOException {
        return new String(fetch(url,8_000_000),StandardCharsets.UTF_8);
    }

    static Song parse(int source, JSONObject t) throws JSONException {
        String id, by, title, art, stream, provider;
        int seconds;
        if (source == 0) {
            if (!t.optBoolean("is_streamable") || t.optBoolean("is_stream_gated")) return null;
            provider = "au";
            id = t.getString("id");
            by = t.getJSONObject("user").getString("name");
            title = t.getString("title");
            stream = AU+"tracks/"+id+"/stream?app_name=KiZplayer";
            JSONObject images = t.optJSONObject("artwork");
            art = images == null ? "" : images.optString("480x480");
            seconds = t.optInt("duration");
        } else if (source == 1) {
            provider = "dz";
            id = t.getString("id");
            by = t.getJSONObject("artist").getString("name");
            title = t.getString("title");
            stream = t.optString("preview");
            JSONObject album = t.optJSONObject("album");
            art = album == null ? "" : album.optString("cover_big");
            seconds = t.optInt("duration");
        } else {
            provider = "it";
            id = t.getString("trackId");
            by = t.getString("artistName");
            title = t.getString("trackName");
            stream = t.optString("previewUrl");
            art = t.optString("artworkUrl100").replace("100x100bb","600x600bb");
            seconds = t.optInt("trackTimeMillis") / 1000;
        }
        if (!id.matches("[A-Za-z0-9]+") || !stream.startsWith("https://")) return null;
        String key = "kiz://"+provider+"/"+id;
        hits.put(key,new Hit(provider,stream,art,System.currentTimeMillis()));
        return new Song(key,by,title,seconds);
    }

    static List<Song> search(int source, String query) throws IOException, JSONException {
        if (source == YT) return MusicSearch.youtube(query);
        if (source == SC) return MusicSearch.soundcloudRows(Extractor.search(query));
        String q = URLEncoder.encode(query,"UTF-8");
        String url = switch (source) {
            case 0 -> AU+"tracks/search?query="+q+"&limit=25&app_name=KiZplayer";
            case 1 -> DZ+"search?q="+q+"&limit=25";
            default -> IT+"search?term="+q+"&entity=song&limit=25";
        };
        JSONArray rows = new JSONObject(get(url)).getJSONArray(source == 2 ? "results" : "data");
        List<Song> list = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            try {
                Song song = parse(source, rows.getJSONObject(i));
                if (song != null) list.add(song);
            } catch (JSONException ignored) {}
        }
        return list;
    }

    private static String norm(String text) {
        return Normalizer.normalize(text,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replace('ё','е')
                .replaceAll("\\b(feat|ft|featuring)\\b.*","")
                .replaceAll("[^\\p{L}\\p{N}]+"," ").trim();
    }

    static boolean matches(Song original, Song candidate) {
        for (String marker : new String[]{"remix","live","slowed","sped up","instrumental","cover","nightcore","кавер","ремикс"}) {
            String pattern = ".*\\b"+marker+"\\b.*";
            if (original.title.toLowerCase(Locale.ROOT).matches(pattern)
                    != candidate.title.toLowerCase(Locale.ROOT).matches(pattern)) return false;
        }
        String title = norm(original.title), other = norm(candidate.title);
        String artist = norm(original.artist.split("[,;]",2)[0]), by = norm(candidate.artist);
        if (artist.isEmpty() || title.isEmpty() || !title.equals(other)) return false;
        if (!artist.equals(by) && !artist.equals(norm(candidate.artist.split("[,;&]",2)[0]))) return false;
        return original.seconds <= 0 || candidate.seconds <= 0 ||
                Math.abs(original.seconds-candidate.seconds) <= Math.max(15,original.seconds*.09);
    }

    private static Hit extract(String key) throws IOException {
        String[] parts = key.split("/");
        String url = Extractor.download(parts[2],parts[3]);
        Hit meta = hits.get(key);
        String art = meta == null ? "" : meta.art;
        if (art.isEmpty() && parts[2].equals("yt")) art = "https://i.ytimg.com/vi/"+parts[3]+"/hqdefault.jpg";
        Hit hit = new Hit(parts[2],url,art,System.currentTimeMillis());
        hits.put(key,hit);
        return hit;
    }

    private static volatile long youtubeLoginUntil;
    private static Hit full(String key) throws IOException {
        try { return extract(key); }
        catch (IOException e) {
            // Cool down automatic matches only. Explicit selection always retries YouTube.
            if (key.startsWith("kiz://yt/") && "login".equals(e.getMessage()))
                youtubeLoginUntil = System.currentTimeMillis()+300_000;
            throw e;
        }
    }

    private static String alternative(String key, Song original, int skip) throws IOException {
        String query = original.artist.split("[,;]",2)[0]+" "+norm(original.title);
        for (int source : FULL) {
            if (source == skip || (source == YT && System.currentTimeMillis()<youtubeLoginUntil)) continue;
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            try {
                for (Song candidate : search(source,query)) if (matches(original,candidate)) {
                    Hit result = source == 0 ? hits.get(candidate.key) : full(candidate.key);
                    if (result == null) continue;
                    hits.put(key,result);
                    return result.url;
                }
            } catch (IOException | JSONException ignored) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            }
        }
        throw new FileNotFoundException("No full matching recording");
    }

    static String resolve(String key) throws IOException {
        Hit known = hits.get(key);
        if (known != null && !known.url.isEmpty() && System.currentTimeMillis()-known.time < 600_000
                && (!known.url.startsWith("file:") || new File(URI.create(known.url)).isFile())) return known.url;
        try {
            String[] parts = key.split("/");
            String id = parts[3];
            switch (parts[2]) {
                case "match" -> {
                    String[] fields = new String(Base64.getUrlDecoder().decode(id),StandardCharsets.UTF_8).split("\n");
                    Song original = new Song(key,fields[0],fields[1],Integer.parseInt(fields[2]));
                    return alternative(key,original,-1);
                }
                case "yt","sc" -> {
                    try { return full(key).url; }
                    catch (IOException e) {
                        Song song = recordings.get(key);
                        if (song == null || Thread.currentThread().isInterrupted()) throw e;
                        return alternative(key,song,parts[2].equals("yt") ? YT : SC);
                    }
                }
                case "au" -> parse(0,new JSONObject(get(AU+"tracks/"+id+"?app_name=KiZplayer")).getJSONObject("data"));
                case "dz" -> parse(1,new JSONObject(get(DZ+"track/"+id)));
                case "it" -> parse(2,new JSONObject(get(IT+"lookup?id="+id)).getJSONArray("results").getJSONObject(0));
                default -> throw new IOException();
            }
            Hit fresh = hits.get(key);
            if (fresh == null || fresh == known) throw new IOException("Unavailable stream");
            return fresh.url;
        } catch (JSONException | RuntimeException e) { throw new IOException(e); }
    }
}
