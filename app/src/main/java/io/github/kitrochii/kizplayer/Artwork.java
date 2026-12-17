package io.github.kitrochii.kizplayer;

import android.content.Context;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import java.io.InputStream;
import static android.graphics.Color.*;
import static java.lang.Math.*;

final class Artwork {
    private static final int[][] GLYPHS = {
            {0,0,0,0,0,4,0}, {0,4,4,0,4,4,0}, {0,0,0,31,0,0,0}, {0,0,31,0,31,0,0},
            {0,4,4,31,4,4,0}, {0,17,10,4,10,17,0}, {10,10,31,10,31,10,10}, {14,17,23,21,23,16,15}
    };

    static Bitmap load(Context context, String id) {
        if (PlaybackService.DEMO.equals(id)) {
            try (InputStream stream = context.getAssets().open("first-light.png")) {
                return BitmapFactory.decodeStream(stream);
            } catch (Exception ignored) { return null; }
        }
        try {
            byte[] data;
            if (id.startsWith("kiz:")) data = Catalog.art(id);
            else {
                MediaMetadataRetriever reader = new MediaMetadataRetriever();
                try {
                    reader.setDataSource(context, Uri.parse(id));
                    data = reader.getEmbeddedPicture();
                } finally { reader.release(); }
            }
            if (data == null) return null;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = 1;
            while (max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1200) opts.inSampleSize *= 2;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Exception ignored) { return null; }
    }

    private static int light(int p) { return (3 * red(p) + 6 * green(p) + blue(p)) / 10; }
    private static int bright(int v) { return min(255, v * 13 / 10 + 12); }
    private static int tone(int v, int l, int edge) {
        return min(255, min(255, max(0, v * 2 - l)) / 2 + edge * 2);
    }

    // Same 8x8 cells and luminance thresholds as native/src/ui/terminal.rs.
    static Bitmap render(Bitmap src, int style) {
        if (src == null || style == 6) return src;
        int n = style == 1 ? 32 : 64, side = n * 8;
        Bitmap grid = Bitmap.createScaledBitmap(src, n, n, true);
        int[] pixels = new int[side * side];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            int p = grid.getPixel(x, y), l = light(p);
            int edge = abs(l - light(grid.getPixel(min(x+1,n-1), y)))
                    + abs(l - light(grid.getPixel(x, min(y+1,n-1))));
            int r = red(p), g = green(p), b = blue(p);
            int color = rgb(bright(r), bright(g), bright(b));
            for (int j = 0; j < 8; j++) for (int i = 0; i < 8; i++) {
                pixels[(y*8+j)*side + x*8+i] = switch (style) {
                    case 0 -> p;
                    case 1 -> i < 7 && j < 7 ? p & 0xffe0e0e0 : BLACK;
                    case 2 -> j < 7 && (GLYPHS[l/32][j] & (64 >> i)) != 0 ? color : BLACK;
                    case 3 -> (i-3)*(i-3)+(j-3)*(j-3) <= 3+l/22 ? color : BLACK;
                    case 4 -> (i+j)%8 < l/33 || l > 165 && (i+8-j)%4 == 0 ? 0xffdfdfff : BLACK;
                    default -> rgb(tone(r,l,edge), tone(g,l,edge), tone(b,l,edge));
                };
            }
        }
        return Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888);
    }
}
