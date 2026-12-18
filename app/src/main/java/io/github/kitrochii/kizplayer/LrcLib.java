package io.github.kitrochii.kizplayer;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.*;
import org.json.*;

/** Match credits and recording length before using LRCLIB timestamps (desktop live.py). */
final class LrcLib {
    record Query(String title,String artist,int duration) {}
    record Match(String text,boolean timed,int rank) {}

    private static String clean(String title) {
        return title.replaceFirst("(?i)\\.(mp3|m4a|ogg|opus|flac|wav|aac|webm)$","")
                .replaceAll("(?i)\\s*[(\\[](?:feat\\.? .*?|ft\\.? .*?|official (?:music )?(?:audio|video)|lyrics?|текст)[)\\]]","")
                .replaceFirst("(?i)\\s+(?:feat(?:uring)?|ft)\\.?\\s+.*$","").trim();
    }

    static Query query(String title,String artist,long duration) {
        title = clean(title);
        artist = artist.replaceFirst("(?i)(?:\\s*-\\s*Topic|VEVO)$","").trim();
        String[] parts = title.split("\\s+[-–—|]\\s+",2);
        if (parts.length == 2 && (artist.isEmpty() || key(parts[0]).equals(key(artist)))
                && !parts[1].toLowerCase(Locale.ROOT).matches(".*\\b(live|remix|sped up|slowed|acoustic|кавер)\\b.*")) {
            artist = parts[0];
            title = parts[1];
        }
        return new Query(title,artist,(int)Math.round(duration/1000.));
    }

    static String key(String value) {
        StringBuilder text = new StringBuilder();
        String lower = Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replace('ё','е');
        for (int i=0; i<lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN)
                c = Normalizer.normalize(""+c,Normalizer.Form.NFD).charAt(0);
            if (Character.isLetterOrDigit(c)) text.append(c);
        }
        return text.toString();
    }

    private static Set<String> credits(String value) {
        Set<String> names = new HashSet<>();
        for (String part : value.split("(?i)[,;]|\\s+(?:&|x|×|feat(?:uring)?\\.?|ft\\.?|и|with)\\s+")) {
            String name = key(part);
            if (!name.isEmpty()) names.add(name);
        }
        return names;
    }
    private static String field(JSONObject row,String name) {
        return row.isNull(name) ? "" : row.optString(name).trim();
    }
    static Match best(Query q,JSONArray rows) {
        String title = key(q.title), artist = key(q.artist);
        Set<String> wanted = credits(q.artist), artists = new HashSet<>();
        int namesakes = 0;
        Match best = null;
        if (title.isEmpty()) return null;
        for (int i=0; i<rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String name = clean(field(row,"trackName")), by = field(row,"artistName");
            double distance = Math.abs(q.duration-row.optDouble("duration",0));
            boolean aligned = q.duration > 0 && distance <= 3;
            int score;
            if (!title.equals(key(name))) {
                String[] pair = name.split("\\s+[-–—|]\\s+",2);
                if (!aligned || pair.length != 2 || artist.isEmpty()) continue;
                if (!(title.equals(key(pair[1])) && wanted.contains(key(pair[0])))
                        && !(title.equals(key(pair[0])) && wanted.contains(key(pair[1])))) continue;
                score=2;
            } else if (artist.isEmpty()) {
                namesakes++;
                artists.add(key(by));
                if (!aligned) continue;
                score=1;
            } else if (artist.equals(key(by))) score=5;
            else {
                Set<String> offered = credits(by);
                if (offered.isEmpty() || wanted.isEmpty()) continue;
                if (wanted.equals(offered)) score=4;
                else if (aligned && (wanted.containsAll(offered) || offered.containsAll(wanted))) score=3;
                else continue;
            }
            String synced = field(row,"syncedLyrics");
            boolean timed = aligned && !synced.isEmpty();
            String text = timed ? synced : field(row,"plainLyrics");
            if (text.isEmpty() || text.length() > 262144) continue;
            int rank = (timed ? 100000 : 0)+score*10000-(int)Math.min(distance*100,9999);
            if (best == null || rank > best.rank) best = new Match(text,timed,rank);
        }
        if (artist.isEmpty() && (rows.length() >= 20 || namesakes > 5 || artists.size()!=1 || artists.contains("")))
            return null;
        return best;
    }

    private static Match request(Query q,boolean broad) throws IOException,JSONException {
        String by = q.artist.split("[,;]",2)[0].trim();
        String params = broad ? "q="+URLEncoder.encode(by+" "+q.title,"UTF-8")
                : "track_name="+URLEncoder.encode(q.title,"UTF-8")
                    +(by.isEmpty() ? "" : "&artist_name="+URLEncoder.encode(by,"UTF-8"));
        HttpURLConnection conn = (HttpURLConnection)new URL("https://lrclib.net/api/search?"+params).openConnection();
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(7000);
        conn.setRequestProperty("User-Agent","KiZplayer Android/0.3.0 (https://github.com/kitrochii/KiZplayer-Android)");
        try (InputStream stream = conn.getInputStream()) {
            String raw = new String(Catalog.read(stream,2_000_000),StandardCharsets.UTF_8);
            return best(q,new JSONArray(raw));
        } finally { conn.disconnect(); }
    }
    static String lookup(File cache,Query q,boolean refresh) throws IOException,JSONException {
        if (key(q.title).isEmpty()) return "";
        File dir = new File(cache,"lrclib");
        dir.mkdirs();
        File file = new File(dir,UUID.nameUUIDFromBytes(q.toString().getBytes(StandardCharsets.UTF_8))+".lrc");
        if (!refresh && file.isFile()) return new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8);
        Match match = request(q,false);
        if ((match == null || !match.timed) && !q.artist.isEmpty() && !Thread.currentThread().isInterrupted()) {
            try {
                Match other = request(q,true);
                if (other != null && (match == null || other.rank > match.rank)) match = other;
            } catch (IOException | JSONException e) { if (match == null) throw e; }
        }
        if (match == null) return "";
        File tmp = File.createTempFile("lyrics",".tmp",dir);
        try {
            Files.write(tmp.toPath(),match.text.getBytes(StandardCharsets.UTF_8));
            tmp.renameTo(file);
        } finally { tmp.delete(); }
        return match.text;
    }
}
