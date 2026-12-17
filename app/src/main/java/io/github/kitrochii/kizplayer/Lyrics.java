package io.github.kitrochii.kizplayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Lyrics {
    static final String DEMO = "[00:00.00]KiZplayer\n[00:02.00]First Light\n"
            + "[00:04.50]По проводам бежит рассвет\n[00:08.00]На чёрном фоне тает ночь\n"
            + "[00:12.00]И город зажигает свет\n[00:16.00]Из сотен крошечных точек\n[00:20.00]♪";
    private static final Pattern TIME = Pattern.compile("\\[(\\d{1,6}):(\\d{1,2})(?:[.:](\\d+))?]");
    private static final Pattern OFFSET = Pattern.compile("\\[offset:([+-]?\\d{1,9})]", Pattern.CASE_INSENSITIVE);
    record Line(long ms, String text) {}
    final List<Line> lines = new ArrayList<>();

    Lyrics(String raw, long duration) {
        String[] rows = raw.replace("\ufeff", "").trim().split("\\r?\\n");
        long offset = 0;
        for (String row : rows) {
            row = row.trim();
            Matcher shift = OFFSET.matcher(row);
            if (shift.matches()) offset = Long.parseLong(shift.group(1));
            Matcher tag = TIME.matcher(row);
            List<Long> times = new ArrayList<>();
            int end = 0;
            while (tag.region(end, row.length()).lookingAt()) {
                String frac = tag.group(3);
                times.add(Long.parseLong(tag.group(1)) * 60000 + Long.parseLong(tag.group(2)) * 1000
                        + (frac == null ? 0 : Integer.parseInt((frac + "000").substring(0, 3))));
                end = tag.end();
            }
            String text = row.substring(end).trim();
            for (long time : times) lines.add(new Line(time, text));
        }
        lines.sort(Comparator.comparingLong(Line::ms));
        if (lines.isEmpty() && !raw.trim().isEmpty()) {
            for (int i = 0; i < rows.length; i++)
                lines.add(new Line(Math.max(0, duration) * i / rows.length, rows[i]));
        } else if (offset != 0) {
            long delta = offset;
            lines.replaceAll(line -> new Line(Math.max(0, line.ms - delta), line.text));
        }
    }

    int current(long position) {
        int lo = 0, hi = lines.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).ms <= position) lo = mid + 1;
            else hi = mid;
        }
        return lo - 1;
    }

    String reveal(int index, long position, long duration, int mode) {
        Line line = lines.get(index);
        String text = line.text;
        if (mode == 2 || text.isEmpty()) return text;
        long end = index + 1 < lines.size() ? lines.get(index + 1).ms : duration;
        double progress = Math.min(1, Math.max(0, (position - line.ms) / Math.max(1., (end - line.ms) * .8)));
        int count = text.codePointCount(0, text.length());
        int stop = text.offsetByCodePoints(0, Math.min(count, 1 + (int)(progress * count)));
        if (mode == 1) while (stop < text.length() && !Character.isWhitespace(text.charAt(stop))) stop++;
        return text.substring(0, stop) + "▌";
    }
}
