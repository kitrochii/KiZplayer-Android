package io.github.kitrochii.kizplayer;

import android.content.Context;
import android.content.res.AssetManager;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.*;

/** Run the APK's pinned yt-dlp with a private Python runtime and no shell. */
final class Extractor {
    private static File data, cache;
    private static AssetManager assets;
    private static volatile File home;
    private static File bin, audio;
    private static final long LIMIT = 120_000_000;

    static synchronized void attach(Context context) {
        if (assets != null) return;
        Context app = context.getApplicationContext();
        bin = new File(app.getApplicationInfo().nativeLibraryDir);
        data = app.getNoBackupFilesDir();
        cache = app.getCacheDir();
        assets = app.getAssets();
    }

    private static synchronized void init() throws IOException {
        if (home != null) return;
        audio = new File(cache,"tracks");
        audio.mkdirs();
        File root = new File(data,"extractor-"+BuildConfig.VERSION_CODE+"-2");
        if (!new File(root,"yt-dlp").isFile()) {
            File work = new File(data,"extractor.tmp");
            remove(work);
            work.mkdirs();
            try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(
                    new FileInputStream(new File(bin,"libpython.zip.so"))))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    File file = new File(work,entry.getName());
                    if (!file.getCanonicalPath().startsWith(work.getCanonicalPath()+File.separator))
                        throw new IOException("Invalid runtime path");
                    if (entry.isDirectory()) file.mkdirs();
                    else {
                        file.getParentFile().mkdirs();
                        Files.copy(zip,file.toPath());
                    }
                }
            }
            // ZipInputStream exposes Unix symlinks as small text files. Restore only sibling library links.
            File[] links = new File(work,"usr/lib").listFiles(f -> f.isFile() && f.length()<100);
            if (links != null) for (File link : links) {
                String target = new String(Files.readAllBytes(link.toPath()),StandardCharsets.US_ASCII);
                if (!target.matches("lib[\\w.-]+\\.so[.\\d]*")) continue;
                Files.delete(link.toPath());
                Files.createSymbolicLink(link.toPath(),new File(target).toPath());
            }
            try (InputStream input = assets.open("yt-dlp")) {
                Files.copy(input,new File(work,"yt-dlp").toPath());
            }
            Files.move(work.toPath(),root.toPath());
            File[] old = data.listFiles(f -> f.getName().matches("extractor-\\d+(-\\d+)?"));
            if (old != null) for (File f : old) if (!f.equals(root)) remove(f);
        }
        home = root;
    }

    private static void remove(File dir) {
        File[] children = dir.listFiles();
        if (children != null) for (File child : children) remove(child);
        dir.delete();
    }

    static String search(String query) throws IOException {
        return run(30, "--flat-playlist","--print","%(.{id,artist,uploader,title,track,duration,thumbnails})j",
                "--","scsearch18:"+query);
    }

    private static String run(int timeout, String... args) throws IOException {
        if (home == null) init();
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        List<String> cmd = new ArrayList<>(Arrays.asList(new File(bin,"libpython.so").getPath(),
                "-B",new File(home,"yt-dlp").getPath(),"--ignore-config","--quiet","--no-warnings",
                "--no-progress","--socket-timeout","8","--retries","1","--extractor-retries","0",
                "--js-runtimes","quickjs:"+new File(bin,"libqjs.so"),"--cache-dir",new File(cache,"extractor").getPath()));
        Collections.addAll(cmd,args);
        File output = File.createTempFile("extract",".log",cache);
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(audio).redirectErrorStream(true).redirectOutput(output);
        Map<String,String> env = pb.environment();
        env.put("LD_LIBRARY_PATH",home+"/usr/lib");
        env.put("PYTHONHOME",home+"/usr");
        env.put("PYTHONIOENCODING","utf-8");
        env.put("HOME",home.getPath());
        env.put("TMPDIR",cache.getPath());
        env.put("SSL_CERT_FILE",home+"/usr/etc/tls/cert.pem");
        Process proc = null;
        try {
            proc = pb.start();
            if (!proc.waitFor(timeout,TimeUnit.SECONDS)) throw new IOException("Extractor timeout");
            try (InputStream in = new FileInputStream(output)) {
                String result = new String(Catalog.read(in,2_000_000),StandardCharsets.UTF_8);
                if (proc.exitValue() != 0) {
                    String reason = result.contains("Sign in") ? "login" : result.contains("403") ? "403"
                            : result.contains("429") ? "429" : result.contains("CERTIFICATE") ? "tls" : "unavailable";
                    android.util.Log.w("KiZplayer","Extractor: "+reason+" ("+proc.exitValue()+")");
                    throw new IOException(reason);
                }
                return result.trim();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        } finally {
            if (proc != null && proc.isAlive()) proc.destroyForcibly();
            output.delete();
        }
    }

    private static final Object downloadLock = new Object();
    static String download(String provider,String id) throws IOException {
        synchronized (downloadLock) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            return downloadLocked(provider,id);
        }
    }
    private static String downloadLocked(String provider,String id) throws IOException {
        boolean yt = provider.equals("yt");
        if (!id.matches(yt ? "[\\w-]{11}" : "\\d{1,20}")) throw new IOException("Invalid audio ID");
        init();
        String base = provider+"-"+id;
        File cached = new File(audio,base+".audio");
        if (cached.length() > 0) {
            cached.setLastModified(System.currentTimeMillis());
            return cached.toURI().toString();
        }
        File work = new File(audio,base+".tmp");
        remove(work);
        work.mkdirs();
        try {
            String url = yt ? "https://www.youtube.com/watch?v="+id
                    : "https://api.soundcloud.com/tracks/soundcloud%3Atracks%3A"+id;
            run(55,"--no-playlist","--max-filesize","110M","--fragment-retries","1",
                    "--abort-on-unavailable-fragments","-N","6","-f",yt
                            ? "bestaudio[ext=m4a]/bestaudio[ext=webm]"
                            : "bestaudio[ext=m4a][format_id!*=preview]/bestaudio[ext=mp3][format_id!*=preview]",
                    "-o",new File(work,"song.%(ext)s").getPath(),"--",url);
            File[] files = work.listFiles(f -> f.getName().matches("song\\.(m4a|webm|mp3)"));
            if (files == null || files.length != 1 || files[0].length() < 1024 || files[0].length() > LIMIT)
                throw new IOException("Missing audio");
            File track = files[0];
            if (!yt && track.getName().endsWith(".m4a")) track = remux(track,new File(work,"indexed.mp4"));
            Files.move(track.toPath(),cached.toPath());
            trim();
            return cached.toURI().toString();
        } finally { remove(work); }
    }

    // SoundCloud HLS yields fragmented AAC. Rebuild the timeline so Media3 can seek across fragments.
    private static File remux(File source,File dest) throws IOException {
        MediaExtractor reader = new MediaExtractor();
        try {
            reader.setDataSource(source.getPath());
            MediaFormat format = reader.getTrackFormat(0);
            reader.selectTrack(0);
            MediaMuxer writer = new MediaMuxer(dest.getPath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try {
                int track = writer.addTrack(format);
                writer.start();
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                ByteBuffer buffer = ByteBuffer.allocateDirect(65536);
                long first = reader.getSampleTime();
                do {
                    buffer.clear();
                    int count = reader.readSampleData(buffer,0);
                    if (count < 0) break;
                    info.set(0,count,reader.getSampleTime()-first,MediaCodec.BUFFER_FLAG_KEY_FRAME);
                    writer.writeSampleData(track,buffer,info);
                } while (reader.advance());
                writer.stop();
            } finally { writer.release(); }
            return dest;
        } finally { reader.release(); }
    }

    private static void trim() {
        File[] files = audio.listFiles(f -> f.getName().endsWith(".audio"));
        if (files == null) return;
        Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
        long total = 0;
        for (File file : files) {
            total += file.length();
            if (total > 400_000_000) file.delete();
        }
    }
}
