package io.github.kitrochii.kizplayer;

record Palette(String name, int bg, int panel, int ink, int accent, int text, int dim, int selected) {
    static final Palette[] ALL = {
        new Palette("KiZ", 0xff0e0f14, 0xff191a21, 0xff05060a, 0xffbdb8ff, 0xffefeffa, 0xffb2b2c9, 0xff36364f),
        new Palette("AMOLED", 0xff000000, 0xff101010, 0xff000000, 0xfffafafa, 0xffffffff, 0xffbbbbbb, 0xff343434),
        new Palette("Mint", 0xff071715, 0xff112925, 0xff03100e, 0xff70f5c2, 0xffedfff6, 0xffa4c7bb, 0xff235548),
        new Palette("Sunset", 0xff1d101c, 0xff311d2b, 0xff120912, 0xffffb38c, 0xfffff1e9, 0xffd9b7bf, 0xff633144),
        new Palette("Paper", 0xfff3f1fa, 0xffffffff, 0xfffaf9ff, 0xff5541ad, 0xff19152e, 0xff58536b, 0xffe1dbff)
    };
}
