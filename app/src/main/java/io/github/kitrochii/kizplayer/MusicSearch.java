package io.github.kitrochii.kizplayer;

import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.*;
import static io.github.kitrochii.kizplayer.Catalog.Song;

final class MusicSearch {
    static String videoId(URI uri) {
        String host = String.valueOf(uri.getHost()).toLowerCase(Locale.ROOT);
        String path = uri.getPath();
        if (host.equals("youtu.be") && path.matches("/[\\w-]{11}")) return path.substring(1);
        if (!host.matches("((www|m|music)\\.)?youtube\\.com")) return "";
        if (path.matches("/(shorts|embed)/[\\w-]{11}")) return path.substring(path.lastIndexOf('/')+1);
        Matcher m = Pattern.compile("(?:^|&)v=([\\w-]{11})(?:&|$)").matcher(String.valueOf(uri.getQuery()));
        return path.equals("/watch") && m.find() ? m.group(1) : "";
    }

    static List<Song> link(String value) throws IOException,JSONException {
        URI uri = URI.create(value);
        String video = videoId(uri);
        Playlists.Album result = new Playlists.Album("");
        if (!video.isEmpty()) {
            JSONObject o = new JSONObject(Catalog.get("https://www.youtube.com/oembed?format=json"
                    +"&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D"+video));
            result.direct("yt",video,o.getString("author_name"),o.getString("title"),0,o.optString("thumbnail_url"));
        } else if (String.valueOf(uri.getHost()).matches("(?i)((www|m)\\.)?soundcloud\\.com")
                && uri.getPath().matches("/[\\w-]+/[\\w-]+/?")) {
            String page = Catalog.get("https://soundcloud.com"+uri.getPath());
            String marker = "window.__sc_hydration = ";
            int offset = page.indexOf(marker);
            if (offset < 0) throw new IOException("SoundCloud metadata missing");
            JSONArray blocks = new JSONArray(page.substring(offset+marker.length()));
            for (int i=0; i<blocks.length(); i++) {
                JSONObject block = blocks.getJSONObject(i);
                if (!"sound".equals(block.optString("hydratable"))) continue;
                JSONObject track = block.getJSONObject("data");
                result.direct("sc",track.getString("id"),track.getJSONObject("user").getString("username"),
                        track.getString("title"),track.optInt("duration")/1000,
                        track.optString("artwork_url").replace("-large.","-t500x500."));
                break;
            }
        }
        return result.tracks();
    }
    static List<Song> youtube(String query) throws IOException, JSONException {
        String version = LocalDate.now(ZoneOffset.UTC).minusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE);
        JSONObject client = new JSONObject().put("clientName","WEB_REMIX")
                .put("clientVersion","1."+version+".01.00").put("hl","en");
        JSONObject body = new JSONObject().put("context",new JSONObject().put("client",client))
                .put("query",query).put("params","EgWKAQIIAWoMEA4QChADEAQQCRAF"); // Songs filter
        String origin = "https://music.youtube.com";
        HttpURLConnection conn = (HttpURLConnection)new URL(origin+"/youtubei/v1/search?prettyPrint=false").openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(10000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type","application/json");
        conn.setRequestProperty("Origin",origin);
        conn.setRequestProperty("User-Agent","Mozilla/5.0");
        try {
            try (OutputStream out = conn.getOutputStream()) { out.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
            try (InputStream input = conn.getInputStream()) {
                return youtubeRows(new JSONObject(new String(Catalog.read(input,5_000_000),StandardCharsets.UTF_8)));
            }
        } finally { conn.disconnect(); }
    }

    static List<Song> youtubeRows(JSONObject data) throws JSONException {
        List<Song> songs = new ArrayList<>();
        JSONArray sections = data.getJSONObject("contents").getJSONObject("tabbedSearchResultsRenderer")
                .getJSONArray("tabs").getJSONObject(0).getJSONObject("tabRenderer").getJSONObject("content")
                .getJSONObject("sectionListRenderer").getJSONArray("contents");
        for (int i=0; i<sections.length(); i++) {
            JSONObject shelf = sections.getJSONObject(i).optJSONObject("musicShelfRenderer");
            if (shelf == null) continue;
            JSONArray rows = shelf.getJSONArray("contents");
            for (int j=0; j<rows.length(); j++) {
                try {
                    JSONObject row = rows.getJSONObject(j).getJSONObject("musicResponsiveListItemRenderer");
                    String id = row.getJSONObject("playlistItemData").getString("videoId");
                    if (!id.matches("[\\w-]{11}")) continue;
                    JSONArray columns = row.getJSONArray("flexColumns");
                    String title = runs(columns,0).getJSONObject(0).getString("text");
                    JSONArray meta = runs(columns,1);
                    String artist = meta.getJSONObject(0).getString("text");
                    int seconds = 0;
                    for (int k=1; k<meta.length(); k++) {
                        String value = meta.getJSONObject(k).optString("text");
                        if (value.matches("\\d{1,3}:\\d\\d(:\\d\\d)?")) {
                            for (String part : value.split(":")) seconds=seconds*60+Integer.parseInt(part);
                            break;
                        }
                    }
                    JSONArray images = row.getJSONObject("thumbnail").getJSONObject("musicThumbnailRenderer")
                            .getJSONObject("thumbnail").getJSONArray("thumbnails");
                    String art = images.getJSONObject(images.length()-1).getString("url");
                    songs.add(Catalog.recording("yt",id,artist,title,seconds,art));
                } catch (JSONException ignored) {}
            }
        }
        return songs;
    }
    private static JSONArray runs(JSONArray columns,int i) throws JSONException {
        return columns.getJSONObject(i).getJSONObject("musicResponsiveListItemFlexColumnRenderer")
                .getJSONObject("text").getJSONArray("runs");
    }

    static List<Song> soundcloudRows(String raw) {
        List<Song> songs = new ArrayList<>();
        for (String line : raw.split("\n")) {
            try {
                JSONObject t = new JSONObject(line);
                String id = t.getString("id");
                int seconds = (int)Math.round(t.optDouble("duration",0));
                if (!id.matches("\\d{1,20}") || seconds <= 30) continue;
                String artist = t.optString("artist",t.optString("uploader",""));
                String name = t.optString("track",t.getString("title"));
                String[] pair = name.split(" [–—-] ",2);
                if (pair.length == 2) { artist = pair[0]; name = pair[1]; }
                String art = "";
                JSONArray images = t.optJSONArray("thumbnails");
                for (int i=0; images != null && i<images.length(); i++) {
                    JSONObject image = images.getJSONObject(i);
                    if ("t500x500".equals(image.optString("id"))) art = image.optString("url");
                }
                songs.add(Catalog.recording("sc",id,artist.trim(),name.trim(),seconds,art));
            } catch (JSONException ignored) {}
        }
        return songs;
    }
}
