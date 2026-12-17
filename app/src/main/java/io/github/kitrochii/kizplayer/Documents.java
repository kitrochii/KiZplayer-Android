package io.github.kitrochii.kizplayer;

import android.content.*;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.OpenableColumns;
import androidx.media3.common.MediaItem;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class Documents {
    static MediaItem audio(Context context, Uri uri) throws Exception {
        ContentResolver resolver = context.getContentResolver();
        String title = uri.getLastPathSegment(), artist = "";
        try (Cursor c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) title = c.getString(0);
        }
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try {
            reader.setDataSource(context, uri);
            String name = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String by = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (name != null && !name.trim().isEmpty()) title = name;
            if (by != null) artist = by;
        } finally { reader.release(); }
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return PlaybackService.track(uri.toString(), title, artist);
    }

    static String lyrics(Context context, Uri uri) throws IOException {
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = input.read(buf)) != -1) {
                if (data.size() + n > 256 * 1024) throw new IOException();
                data.write(buf, 0, n);
            }
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data.toByteArray())).toString();
            if (text.trim().isEmpty() || text.contains("\0")) throw new IOException();
            return text;
        }
    }
}
